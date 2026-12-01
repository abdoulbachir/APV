package org.apvgakasinay.donations.internal;

import java.time.Instant;
import org.apvgakasinay.identity.AccountDeletion;
import org.apvgakasinay.ledger.LedgerWriteService;
import org.apvgakasinay.ledger.ListingVisibility;
import org.springframework.stereotype.Component;

/**
 * What a donor's account deletion does to their gifts (contract/donor-accounts.md 5), inside the
 * deletion's transaction: every linked gift is unlinked and stays counted and listed as it is; with
 * {@code hideNameOnGifts}, every linked gift listed by name, or asking to be, is listed without the
 * name from then on: the "show less" of contract/donation-lifecycle.md 8.4 for a confirmed gift, and
 * for a gift not confirmed yet (reported, or rejected and able to be reopened) its request is changed
 * to anonymous, so a confirmation "as the donor asked" never shows the name. Recorded as asked by the
 * donor.
 *
 * <p>Lock order as everywhere: the gift, then the ledger entry. Nothing here opens a transaction.
 */
@Component
class GiftsOfDeletedAccount implements AccountDeletion {

    private final DonationRepository gifts;
    private final LedgerWriteService ledger;
    private final DonationAudit audit;

    GiftsOfDeletedAccount(DonationRepository gifts, LedgerWriteService ledger, DonationAudit audit) {
        this.gifts = gifts;
        this.ledger = ledger;
        this.audit = audit;
    }

    @Override
    public Effect deleting(long accountId, boolean hideNameOnGifts, Instant now) {
        int hidden = 0;
        if (hideNameOnGifts) {
            for (DonationRepository.Gift gift : gifts.lockNamedOf(accountId)) {
                ledger.restrictListing(gift.ledgerEntryId(), ListingVisibility.ANONYMOUS);
                gifts.restrictListing(gift.id(), "anonymous", now);
                // Nobody of the staff did this: the history names no one, the audit record the donor.
                gifts.history(gift.id(), "listing_restricted", null, now);
                audit.changed("donation.listing_restricted", null, accountId, DonationAudit.details().gift(gift.publicId())
                        .put("from", "named").put("to", "anonymous").put("by", "account_deletion"));
                hidden++;
            }
            for (DonationRepository.Gift gift : gifts.lockNamedRequestsOf(accountId)) {
                gifts.requestAnonymous(gift.id(), now);
                gifts.history(gift.id(), "listing_restricted", null, now);
                audit.changed("donation.listing_restricted", null, accountId, DonationAudit.details().gift(gift.publicId())
                        .put("from", "named").put("to", "anonymous").put("state", gift.state()).put("by", "account_deletion"));
                hidden++;
            }
        }
        return new Effect(gifts.unlinkAll(accountId, now), hidden);
    }
}
