package org.apvgakasinay.ledger;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.apvgakasinay.ledger.internal.LedgerWriteRepository;
import org.apvgakasinay.ledger.internal.LedgerWriteRepository.LockedDonation;
import org.apvgakasinay.shared.ApiException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The write side of the ledger (ADR 0001: only the ledger writes ledger entries). Other modules
 * ask it to record a confirmed gift or a correction and pass a case already resolved to its id;
 * the ledger never reads a case code (ArchUnit {@code ledgerDoesNotKnowCases}).
 *
 * <p>Every method runs in the caller's transaction, so a confirmation or a correction and the
 * entry it writes commit together or not at all (9.1). The database triggers remain the final
 * guard: this service pre-checks what it must to answer with the contract's codes, and maps the
 * platform-bound constraint should a race reach it.
 */
@Service
@Transactional
public class LedgerWriteService {

    private final LedgerWriteRepository repository;

    public LedgerWriteService(LedgerWriteRepository repository) {
        this.repository = repository;
    }

    /**
     * Writes the one {@code donation} entry of a confirmed gift on the resolved case, for the
     * confirmed amount, dated at {@code at} (truncated to whole seconds, 9.1), and the donor
     * listing that goes with it. A write that would pass the platform bound answers 409
     * {@code platform_limit_reached} (6.3).
     */
    public RecordedDonation recordDonation(long caseId, long amountCents, Instant at, DonorListing listing) {
        return recordDonation(caseId, amountCents, at, listing, null);
    }

    /**
     * The same, for a gift that may be in another currency (contract/currencies.md 4.3, 7): the
     * entry is written for {@code amountCents}, the F CFA it counts for, and {@code paid}, when not
     * null, records what it was in its own currency and at which rate, with the entry.
     */
    public RecordedDonation recordDonation(long caseId, long amountCents, Instant at, DonorListing listing, GiftPayment paid) {
        Instant effectiveAt = at.truncatedTo(ChronoUnit.SECONDS);
        guardPlatformBound(amountCents);
        String entryPublicId = LedgerWriteRepository.publicId("led_");
        long entryId = insert(() -> repository.insertDonation(caseId, amountCents, effectiveAt, entryPublicId));
        if (paid != null) {
            repository.insertPayment(entryId, paid.currency(), paid.paidMinor(), paid.rate());
        }
        String listingPublicId = LedgerWriteRepository.publicId("lst_");
        repository.insertListing(entryId, listingPublicId, listing.visibility().stored(),
                listing.visibility() == ListingVisibility.NAMED ? listing.donorName() : null);
        return new RecordedDonation(entryId, entryPublicId, listingPublicId);
    }

    /**
     * Writes a correction (reversal or refund) of a gift's {@code donation} entry, recorded on the
     * case the gift was confirmed for and dated at {@code at}. The gift's entry is locked while the
     * remaining amount is checked, so two simultaneous corrections cannot both pass (8.2); a
     * request for more than what still stands answers 409 {@code correction_exceeds_remaining}.
     *
     * <p>The caller holds the lock on the gift row and has verified the gift is {@code confirmed};
     * this adds the lock on the ledger entry, keeping the order gift, entry, case, platform total.
     */
    public RecordedCorrection recordCorrection(long donationEntryId, CorrectionKind kind, long amountCents, Instant at) {
        return recordCorrection(donationEntryId, kind, amountCents, at, null);
    }

    /**
     * The same, for a gift that may be in another currency: {@code amountCents} is the F CFA the
     * correction removes (contract/currencies.md 4.4), and {@code paid}, when not null, what it
     * was in the gift's currency, at the gift's rate.
     */
    public RecordedCorrection recordCorrection(long donationEntryId, CorrectionKind kind, long amountCents, Instant at, GiftPayment paid) {
        if (amountCents < 1) {
            throw new IllegalArgumentException("a correction is for at least one cent");
        }
        Instant effectiveAt = at.truncatedTo(ChronoUnit.SECONDS);
        LockedDonation target = repository.lockDonation(donationEntryId);
        long remaining = target.amountCents() - repository.correctionsTotal(donationEntryId);
        if (amountCents > remaining) {
            throw ApiException.of(HttpStatus.CONFLICT, "correction_exceeds_remaining",
                    "a correction is for at most what still stands of the gift");
        }
        guardPlatformBound(amountCents);
        String entryPublicId = LedgerWriteRepository.publicId("led_");
        long entryId = insert(() -> repository.insertCorrection(target.caseId(), donationEntryId, kind.stored(), amountCents, effectiveAt, entryPublicId));
        if (paid != null) {
            repository.insertPayment(entryId, paid.currency(), paid.paidMinor(), paid.rate());
        }
        return new RecordedCorrection(entryId, entryPublicId, remaining - amountCents);
    }

    /** What still stands of a confirmed gift: its entry amount less every correction. Locks the entry. */
    public long remaining(long donationEntryId) {
        LockedDonation target = repository.lockDonation(donationEntryId);
        return target.amountCents() - repository.correctionsTotal(donationEntryId);
    }

    /** Lowers how a confirmed gift is listed (8.4). The caller guarantees this shows no more than before. */
    public void restrictListing(long donationEntryId, ListingVisibility to) {
        if (to == ListingVisibility.NAMED) {
            throw new IllegalArgumentException("restricting a listing can only show less, never a name");
        }
        repository.restrictListing(donationEntryId, to.stored());
    }

    // ------------------------------------------------------------------ money out (contract/money-out.md)

    /** An entry this service wrote: its row and its public identifier. */
    public record WrittenEntry(long entryId, String publicId) {
    }

    /** The two entries of a transfer or of its undoing: the side money left, and the side it reached. */
    public record WrittenTransfer(WrittenEntry out, WrittenEntry in) {
    }

    /**
     * What the case holds now (financial-terms.md 3): received less delivered. The caller holds the
     * case's lock, so nothing can change it before the entry it decides about is written (MO 13).
     */
    public long available(long caseId) {
        return repository.available(caseId);
    }

    /**
     * Writes a disbursement on a case the caller has locked, dated at {@code effectiveAt} (the start
     * of the day the help was handed over, MO 3.1). Refused with 409 {@code money_exceeds_available}
     * when it would leave the case's {@code available} below zero (FT 6).
     */
    public WrittenEntry recordDisbursement(long caseId, long amountCents, Instant effectiveAt) {
        requireAvailable(caseId, amountCents);
        guardPlatformBound(amountCents);
        String publicId = LedgerWriteRepository.publicId("led_");
        long id = insert(() -> repository.insertEntry(caseId, "disbursement", amountCents, effectiveAt.truncatedTo(ChronoUnit.SECONDS), publicId,
                null, null));
        return new WrittenEntry(id, publicId);
    }

    /**
     * Locks a disbursement's entry until the transaction ends, so that what is attached to it, its
     * proof, changes one request at a time (MO 3.2): a second upload waits for the first and then
     * replaces its proof. The entry itself never changes. The caller holds its case's lock already,
     * taken first as a correction takes it, so the two never wait for each other in turn.
     */
    public void lockDisbursement(long disbursementEntryId) {
        repository.lockEntry(disbursementEntryId, "disbursement")
                .orElseThrow(() -> new IllegalStateException("no disbursement entry " + disbursementEntryId));
    }

    /**
     * Writes a {@code disbursement_reversal} correcting a disbursement, on the disbursement's case,
     * dated at {@code at} (MO 3.3). The disbursement's entry is locked while what still stands of it
     * is checked: 409 {@code correction_exceeds_remaining} above that. Never refused for a shortfall.
     * The caller holds the case's lock already.
     */
    public WrittenEntry recordDisbursementCorrection(long disbursementEntryId, long amountCents, Instant at) {
        LedgerWriteRepository.LockedEntry target = repository.lockEntry(disbursementEntryId, "disbursement")
                .orElseThrow(() -> new IllegalStateException("no disbursement entry " + disbursementEntryId));
        if (amountCents > target.amountCents() - repository.correctionsTotal(disbursementEntryId)) {
            throw correctionExceedsRemaining();
        }
        guardPlatformBound(amountCents);
        String publicId = LedgerWriteRepository.publicId("led_");
        long id = insert(() -> repository.insertEntry(target.caseId(), "disbursement_reversal", amountCents, at.truncatedTo(ChronoUnit.SECONDS),
                publicId, disbursementEntryId, null));
        return new WrittenEntry(id, publicId);
    }

    /**
     * Writes a transfer: {@code transfer_out} on the source and {@code transfer_in} on the
     * destination, one amount, one instant, one pair, and its public reason (MO 5, 8). The caller
     * has locked both cases, in code order. Refused with 409 {@code money_exceeds_available} above
     * the source's {@code available}.
     */
    public WrittenTransfer recordTransfer(long fromCaseId, long toCaseId, long amountCents, Instant effectiveAt, String reasonEn, String reasonFr) {
        requireAvailable(fromCaseId, amountCents);
        guardPlatformBound(2 * amountCents);
        Instant at = effectiveAt.truncatedTo(ChronoUnit.SECONDS);
        String pair = LedgerWriteRepository.publicId("tp_");
        String outId = LedgerWriteRepository.publicId("led_");
        String inId = LedgerWriteRepository.publicId("led_");
        long out = insert(() -> repository.insertEntry(fromCaseId, "transfer_out", amountCents, at, outId, null, pair));
        long in = insert(() -> repository.insertEntry(toCaseId, "transfer_in", amountCents, at, inId, null, pair));
        repository.insertReason(out, reasonEn, reasonFr);
        return new WrittenTransfer(new WrittenEntry(out, outId), new WrittenEntry(in, inId));
    }

    /**
     * Undoes a transfer in whole or in part (MO 5): {@code transfer_out_reversal} on the source and
     * {@code transfer_in_reversal} on the destination, dated at {@code at}, with their public
     * reason. The caller has locked both cases in code order; this locks the two entries. 409
     * {@code correction_exceeds_remaining} above what still stands of the transfer, then 409
     * {@code money_exceeds_available} when the destination would go below zero (FT 6).
     */
    public WrittenTransfer recordTransferReversal(long transferOutEntryId, long amountCents, Instant at, String reasonEn, String reasonFr) {
        LedgerWriteRepository.LockedEntry out = repository.lockEntry(transferOutEntryId, "transfer_out")
                .orElseThrow(() -> new IllegalStateException("no transfer entry " + transferOutEntryId));
        LedgerWriteRepository.LockedEntry in = repository.lockPartner(out.pairId(), out.id())
                .orElseThrow(() -> new IllegalStateException("a transfer without its other side " + transferOutEntryId));
        if (amountCents > out.amountCents() - repository.correctionsTotal(out.id())) {
            throw correctionExceedsRemaining();
        }
        requireAvailable(in.caseId(), amountCents);
        guardPlatformBound(2 * amountCents);
        Instant when = at.truncatedTo(ChronoUnit.SECONDS);
        String pair = LedgerWriteRepository.publicId("tp_");
        String outId = LedgerWriteRepository.publicId("led_");
        String inId = LedgerWriteRepository.publicId("led_");
        long outReversal = insert(() -> repository.insertEntry(out.caseId(), "transfer_out_reversal", amountCents, when, outId, out.id(), pair));
        long inReversal = insert(() -> repository.insertEntry(in.caseId(), "transfer_in_reversal", amountCents, when, inId, in.id(), pair));
        repository.insertReason(outReversal, reasonEn, reasonFr);
        return new WrittenTransfer(new WrittenEntry(outReversal, outId), new WrittenEntry(inReversal, inId));
    }

    /** The neutral notice over every public reason of a transfer touching a withdrawn case (MO 3.4). Returns how many. */
    public int overwriteTransferReasons(long caseId, String noticeEn, String noticeFr) {
        return repository.overwriteReasons(caseId, noticeEn, noticeFr);
    }

    private void requireAvailable(long caseId, long amountCents) {
        if (amountCents > repository.available(caseId)) {
            throw ApiException.of(HttpStatus.CONFLICT, "money_exceeds_available", "Not enough money available");
        }
    }

    private static ApiException correctionExceedsRemaining() {
        return ApiException.of(HttpStatus.CONFLICT, "correction_exceeds_remaining", "A correction is for at most what still stands");
    }

    /** Refuses before the insert when the platform-wide total would pass its bound. */
    private void guardPlatformBound(long amountCents) {
        if (repository.platformGross() + amountCents > LedgerWriteRepository.PLATFORM_BOUND_CENTS) {
            throw platformLimitReached();
        }
    }

    /** Runs an insert, mapping the platform-bound constraint a concurrent writer may trip to its code. */
    private long insert(java.util.function.LongSupplier insert) {
        try {
            return insert.getAsLong();
        } catch (DataIntegrityViolationException violation) {
            if (isPlatformBound(violation)) {
                throw platformLimitReached();
            }
            throw violation;
        }
    }

    private static ApiException platformLimitReached() {
        return ApiException.of(HttpStatus.CONFLICT, "platform_limit_reached", "the platform-wide movement total is at its bound");
    }

    /**
     * True when the failure is the platform-bound check constraint tripping. The database names the
     * constraint in the message of the chained SQL error, so matching it needs no JDBC-driver type.
     */
    private static boolean isPlatformBound(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            String message = cause.getMessage();
            if (message != null && message.contains(LedgerWriteRepository.PLATFORM_BOUND_CONSTRAINT)) {
                return true;
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        return false;
    }
}
