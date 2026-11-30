package org.apvgakasinay.identity.internal;

import java.util.Optional;
import org.apvgakasinay.media.PublicPictures;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The profile pictures on the public picture route (contract/donor-accounts.md 6.3,
 * media-and-privacy.md 2): a picture is served only while its owner shows it and the account is
 * neither deleted nor disabled, under the token issued when it was last shown. Decided from the database at each
 * request, so a retired address answers 404 from the next request, like one that never existed.
 */
@Component
class PicturePublic implements PublicPictures {

    private final PictureRepository pictures;
    private final PictureStore store;
    private final TransactionTemplate reading;

    PicturePublic(PictureRepository pictures, PictureStore store, PlatformTransactionManager transactions) {
        this.pictures = pictures;
        this.store = store;
        this.reading = new TransactionTemplate(transactions);
        this.reading.setReadOnly(true);
    }

    @Override
    public Optional<Picture> find(String token, String variant, String format) {
        // One size is stored, and served as the thumbnail; its extension is the stored format's.
        if (!variant.equals("thumb") || !(format.equals("jpg") || format.equals("png")) || !store.available()) {
            return Optional.empty();
        }
        Optional<PictureRepository.Shown> shown = reading.execute(status -> pictures.shown(token));
        if (shown.isEmpty() || !PictureService.extension(shown.get().format()).equals(format)) {
            return Optional.empty();
        }
        // Read once the transaction has given its connection back.
        return store.read(shown.get().storageKey())
                .map(bytes -> new Picture(new ByteArrayResource(bytes), format.equals("jpg") ? MediaType.IMAGE_JPEG : MediaType.IMAGE_PNG));
    }
}
