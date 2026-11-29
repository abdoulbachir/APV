package org.apvgakasinay.team.internal;

import java.util.Optional;
import org.apvgakasinay.media.PublicPictures;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The photos of the team on the public picture route (contract/team-members.md, 6.5): a photo
 * is served only while its member is published with an attestation that covers it, under the
 * token issued when that picture became public. Decided from the database at each request, so
 * an address that was retired answers 404 from the next request, the same as one that never
 * existed.
 */
@Component
class TeamPictures implements PublicPictures {

    private final TeamRepository members;
    private final TeamPhotoStore store;
    private final TransactionTemplate reading;

    TeamPictures(TeamRepository members, TeamPhotoStore store, PlatformTransactionManager transactions) {
        this.members = members;
        this.store = store;
        this.reading = new TransactionTemplate(transactions);
        this.reading.setReadOnly(true);
    }

    @Override
    public Optional<Picture> find(String token, String variant, String format) {
        // One size is stored, and served as the display size; its extension is the stored format's.
        if (!variant.equals("display") || !(format.equals("jpg") || format.equals("png")) || !store.available()) {
            return Optional.empty();
        }
        Optional<TeamRepository.Photo> photo = reading.execute(status -> members.publicPhoto(token));
        if (photo.isEmpty() || !TeamService.extension(photo.get().format()).equals(format)) {
            return Optional.empty();
        }
        // Read once the transaction has given its connection back.
        return store.read(photo.get().storageKey())
                .map(bytes -> new Picture(new ByteArrayResource(bytes), format.equals("jpg") ? MediaType.IMAGE_JPEG : MediaType.IMAGE_PNG));
    }
}
