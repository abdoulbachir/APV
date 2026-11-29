package org.apvgakasinay.media;

import java.util.Optional;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;

/**
 * A module that has public pictures says here which picture, if any, a public address names at
 * this moment (contract/media-and-privacy.md, section 2). The public route asks every module that
 * has one, and serves the first answer; with none it answers 404, the same as for a token that
 * never existed.
 *
 * <p>An answer is decided at the moment of the request, from the database, never from a token
 * having once existed. A module answers only for a picture that is public now.
 */
public interface PublicPictures {

    /** The picture to send: its content, and its type as stored. */
    record Picture(Resource content, MediaType type) {
    }

    /**
     * @param token   the random part of the address, already of the shape of {@link MediaPath}
     * @param variant the size asked for, for example {@code display}
     * @param format  the extension asked for: {@code jpg}, {@code png}, {@code webp} or {@code avif}
     */
    Optional<Picture> find(String token, String variant, String format);
}
