package org.apvgakasinay.identity;

import java.time.Instant;
import java.util.Optional;
import org.apvgakasinay.identity.internal.PictureService;
import org.springframework.stereotype.Component;

/**
 * What another module may do with an account's profile picture: remove it, inside that module's
 * own transaction, when the super administrator removes the picture shown beside a gift
 * (contract/donor-accounts.md 6.5). The account is named by its internal number, which the other
 * module read from its own rows; nothing here reveals which account a picture belongs to.
 */
@Component
public class ProfilePictures {

    private final PictureService pictures;

    ProfilePictures(PictureService pictures) {
        this.pictures = pictures;
    }

    /**
     * Inside the caller's transaction: removes the account's picture and retires its address.
     *
     * @return the storage key to pass to {@link #removeFile} once the transaction has committed; empty when there is no picture
     */
    public Optional<String> removeWithin(long accountId, Instant now) {
        return pictures.discardWithin(accountId, now);
    }

    /** Deletes the file of a removed picture, after the transaction that removed it committed. */
    public void removeFile(String storageKey) {
        pictures.removeFile(storageKey);
    }
}
