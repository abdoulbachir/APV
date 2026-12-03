package org.apvgakasinay.donations.internal;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.apvgakasinay.cases.CaseResolver;
import org.apvgakasinay.donations.internal.DonationRepository.MineCorrection;
import org.apvgakasinay.donations.internal.DonationRepository.Tracked;
import org.apvgakasinay.identity.StaffAccess;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.Language;
import org.apvgakasinay.shared.Page;
import org.apvgakasinay.shared.PageRequest;
import org.apvgakasinay.shared.Timestamps;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The signed-in person's own gifts (contract/donor-accounts.md 2) and claiming a guest gift with
 * its tracking code (3).
 *
 * <p>What a gift shows here is what its status page shows, its corrections and how it is listed:
 * nothing more about a person ({@link DonationRepository.Mine} selects nothing else). So claiming
 * a gift never shows more than its tracking code already did.
 *
 * <p>A claim holds no transaction while it counts: the counters are advanced in transactions of
 * their own, then the gift is looked up, then, for a right code, one transaction re-reads the
 * account under a lock, locks every record of the payment and links them.
 */
@Service
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class MyGiftsService {

    static final String PERMISSION = "donations.read_own";
    private static final byte[] NO_SECRET = new byte[32];

    private final DonationRepository gifts;
    private final CaseResolver cases;
    private final DonationThrottle throttle;
    private final DonationKeys keys;
    private final DonationAudit audit;
    private final DonationClock clock;
    private final StaffAccess accounts;
    private final TransactionTemplate transaction;
    private final TransactionTemplate reading;

    MyGiftsService(DonationRepository gifts, CaseResolver cases, DonationThrottle throttle, DonationKeys keys, DonationAudit audit,
                   DonationClock clock, StaffAccess accounts, PlatformTransactionManager transactions) {
        this.gifts = gifts;
        this.cases = cases;
        this.throttle = throttle;
        this.keys = keys;
        this.audit = audit;
        this.clock = clock;
        this.accounts = accounts;
        this.transaction = new TransactionTemplate(transactions);
        this.reading = new TransactionTemplate(transactions);
        this.reading.setReadOnly(true);
    }

    /**
     * The account's gifts, newest first, in one snapshot. The account is the session's, as step 6
     * found it at the start of this request: there is no way to name another.
     */
    public Page<Mine.Gift> list(ApiCaller caller, PageRequest page, Language language) {
        return reading.execute(status -> {
            long account = caller.accountId();
            List<DonationRepository.Mine> rows = gifts.mine(account, page.pageSize(), page.offset());
            return Page.of(views(rows, language), page, gifts.countMine(account));
        });
    }

    /**
     * Links the guest gift a tracking code names to the session's account (3). Step 8, in the
     * contract's order: the counters keyed on the reference and on the account; the code, answered
     * exactly as a status lookup answers it; then the link.
     */
    public Mine.Gift claim(String typed, ApiCaller caller, Language language) {
        String bare = typed == null || typed.length() > 64 ? "" : typed.replace("-", "").replace(" ", "").toUpperCase(Locale.ROOT);
        String code = Codes.normalize(bare, 20);
        String referenceSymbols = bare.length() >= 8 ? Codes.normalize(bare.substring(0, 8), 8) : null;
        String reference = referenceSymbols == null ? null : Codes.dashed(referenceSymbols);
        String account = String.valueOf(caller.accountId());

        // Shared with status lookups: trying codes by claiming is no cheaper than by looking up.
        if (reference != null) {
            long wait = throttle.count(DonationThrottle.STATUS_WRONG_BY_REFERENCE, reference);
            if (wait > 0) {
                throw DonationThrottle.tooMany(wait);
            }
        }
        long wait = throttle.count(DonationThrottle.CLAIM_WRONG_BY_ACCOUNT, account);
        if (wait > 0) {
            throw DonationThrottle.tooMany(wait);
        }
        Tracked gift = code == null ? null : gifts.trackedByReference(reference).orElse(null);
        // The same work whether or not there is such a gift.
        String expected = keys.trackingTail(gift == null ? NO_SECRET : gift.secret());
        boolean right = DonationKeys.same(expected, code == null ? "" : code.substring(8)) && gift != null
                && gift.origin().equals("reported");
        if (!right) {
            throw ApiException.of(HttpStatus.NOT_FOUND, "donation_not_found", "Gift not found");
        }
        if (reference != null) {
            throttle.forgive(DonationThrottle.STATUS_WRONG_BY_REFERENCE, reference);
        }
        throttle.forgive(DonationThrottle.CLAIM_WRONG_BY_ACCOUNT, account);
        return transaction.execute(status -> link(gift, caller, language));
    }

    private Mine.Gift link(Tracked gift, ApiCaller caller, Language language) {
        // The account is read again under a lock: a deletion of it either committed before this
        // claim, and the claim is refused, or waits for it and unlinks what it linked (I&S 6.3).
        StaffAccess.Actor actor = accounts.require(caller, PERMISSION);
        // One payment, every record: the gift and, after a wrong-case correction, its re-entry (8.3).
        List<Long> chain = new ArrayList<>(List.of(gift.id()));
        List<String> publicIds = new ArrayList<>(List.of(gift.publicId()));
        Tracked record = gift;
        for (int hops = 0; hops < 16; hops++) {
            Optional<Tracked> reentry = gifts.trackedReentryOf(record.id());
            if (reentry.isEmpty()) {
                break;
            }
            record = reentry.get();
            chain.add(record.id());
            publicIds.add(record.publicId());
        }
        Map<Long, Long> links = gifts.lockLinks(chain);
        boolean otherAccount = links.values().stream().anyMatch(linked -> linked != null && linked != actor.id());
        if (otherAccount) {
            // Which account is never said, in the answer or in this record's details.
            audit.refused("donation.claim_refused", caller, actor.id(), DonationAudit.details().gift(gift.publicId())
                    .put("reason", "linked_to_another_account"));
            throw ApiException.of(HttpStatus.CONFLICT, "donation_already_linked", "This gift is linked to another account");
        }
        Instant now = clock.now();
        if (gifts.claim(chain, actor.id(), now) > 0) {
            audit.changed("donation.claimed", caller, actor.id(), DonationAudit.details().gift(gift.publicId())
                    .put("reentry", chain.size() > 1 ? publicIds.get(publicIds.size() - 1) : null));
        }
        // The payment as it stands now: the last record of the chain, as the status page follows it.
        DonationRepository.Mine shown = gifts.mineById(chain.get(chain.size() - 1)).orElseThrow();
        return views(List.of(shown), language).get(0);
    }

    private List<Mine.Gift> views(List<DonationRepository.Mine> rows, Language language) {
        Set<String> codes = new HashSet<>();
        List<Long> ids = new ArrayList<>();
        for (DonationRepository.Mine row : rows) {
            codes.add(row.caseCode());
            if (row.confirmedCaseCode() != null) {
                codes.add(row.confirmedCaseCode());
            }
            ids.add(row.id());
        }
        Map<String, String> titles = cases.titles(codes, language);
        Map<Long, String> currencies = new HashMap<>();
        rows.forEach(row -> currencies.put(row.id(), row.currency()));
        Map<Long, List<Mine.Correction>> corrections = new HashMap<>();
        for (MineCorrection correction : gifts.corrections(ids)) {
            // What it removed in F CFA, for a gift in another currency only (contract/currencies.md 4.4).
            Long counted = org.apvgakasinay.shared.Rates.KEPT.equals(currencies.get(correction.donationId())) ? null : correction.counted();
            corrections.computeIfAbsent(correction.donationId(), id -> new ArrayList<>())
                    .add(new Mine.Correction(counted, correction.kind(), correction.amount(), Timestamps.format(correction.at())));
        }
        List<Mine.Gift> views = new ArrayList<>();
        for (DonationRepository.Mine row : rows) {
            boolean confirmed = row.state().equals("confirmed");
            Views.Foreign foreign = Views.Foreign.of(row.currency(), confirmed ? row.counted() : null, confirmed ? row.rate() : null,
                    confirmed ? row.netCounted() : null);
            views.add(new Mine.Gift(foreign, row.reference(), row.state(), row.linkedBy(), row.caseCode(), titles.get(row.caseCode()),
                    row.reportedAmount(), Timestamps.format(row.recordedAt()), Timestamps.format(row.decidedAt()),
                    confirmed ? row.confirmedAmount() : null, confirmed ? row.confirmedCaseCode() : null,
                    confirmed ? titles.get(row.confirmedCaseCode()) : null, confirmed ? row.netAmount() : null,
                    corrections.getOrDefault(row.id(), List.of()), row.state().equals("rejected") ? row.rejectionReason() : null,
                    confirmed ? row.listing() : null, row.reentryOfReference(), row.evidenceAttached()));
        }
        return views;
    }
}
