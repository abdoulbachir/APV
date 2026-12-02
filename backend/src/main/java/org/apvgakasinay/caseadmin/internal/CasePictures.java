package org.apvgakasinay.caseadmin.internal;

import java.util.Optional;
import org.apvgakasinay.media.PublicPictures;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Case pictures on the public route (contract/case-administration.md 8.4): served only while public,
 * under the token issued when it became public, at its two sizes ({@code display}, {@code thumb}).
 * Decided from the database at each request, so a retired address answers 404 from the next one.
 */
@Component
class CasePictures implements PublicPictures {

    private final CasePictureRepository pictures;
    private final CasePictureStore store;
    private final TransactionTemplate reading;

    CasePictures(CasePictureRepository pictures, CasePictureStore store, PlatformTransactionManager transactions) {
        this.pictures = pictures;
        this.store = store;
        this.reading = new TransactionTemplate(transactions);
        this.reading.setReadOnly(true);
    }

    @Override
    public Optional<Picture> find(String token, String variant, String format) {
        if (!(variant.equals("display") || variant.equals("thumb")) || !(format.equals("jpg") || format.equals("png")) || !store.available()) {
            return Optional.empty();
        }
        Optional<CasePictureRepository.Picture> picture = reading.execute(status -> pictures.publicByToken(token));
        if (picture.isEmpty() || !(picture.get().format().equals("jpeg") ? "jpg" : "png").equals(format)) {
            return Optional.empty();
        }
        String key = variant.equals("display") ? picture.get().displayKey() : picture.get().thumbKey();
        // Read once the transaction has given its connection back.
        return store.read(key).map(bytes -> new Picture(new ByteArrayResource(bytes), format.equals("jpg") ? MediaType.IMAGE_JPEG : MediaType.IMAGE_PNG));
    }
}
