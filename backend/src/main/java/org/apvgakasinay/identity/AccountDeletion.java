package org.apvgakasinay.identity;

import java.time.Instant;

/**
 * What another module does when a donor deletes their own account (contract/donor-accounts.md
 * 5). The identity module cannot know the modules that build on it; each that keeps something
 * linked to an account says here what it does with it. Called inside the deletion's transaction,
 * after the account's row is locked and before it is erased: whatever a listener writes is stored
 * with the deletion or not at all.
 */
public interface AccountDeletion {

    /** What a listener did, for the deletion's audit record: counts only. */
    record Effect(int giftsUnlinked, int listingsHidden) {

        public static final Effect NONE = new Effect(0, 0);

        Effect plus(Effect other) {
            return new Effect(giftsUnlinked + other.giftsUnlinked, listingsHidden + other.listingsHidden);
        }
    }

    /**
     * @param hideNameOnGifts the donor's choice: list every linked gift that shows a name without it from now on
     */
    Effect deleting(long accountId, boolean hideNameOnGifts, Instant now);

    /** Adds two effects. */
    static Effect sum(Effect a, Effect b) {
        return a.plus(b);
    }
}
