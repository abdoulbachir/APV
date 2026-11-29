package org.apvgakasinay.media.internal;

import java.time.Duration;
import java.util.Optional;
import org.apvgakasinay.media.PublicPictures;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * The public picture route, {@code /media/public/<token>/<variant>.<format>}
 * (contract/media-and-privacy.md, sections 1 to 3). It serves a picture only when a module that
 * has public pictures says the address names one that is public now ({@link PublicPictures});
 * anything else is 404 with no body, whatever the reason.
 *
 * <p>Five minutes of caching, as the contract says: it bounds how long a picture that stopped
 * being public can linger in a browser or a proxy. The picture is the copy the server wrote,
 * never a file as it was sent.
 */
@RestController
class PublicMediaController {

    private final ObjectProvider<PublicPictures> sources;

    PublicMediaController(ObjectProvider<PublicPictures> sources) {
        this.sources = sources;
    }

    @GetMapping("/media/public/{token:[A-Za-z0-9_-]{22,64}}/{variant:[a-z0-9-]{1,32}}.{format:webp|jpg|png|avif}")
    ResponseEntity<Resource> picture(@PathVariable String token, @PathVariable String variant, @PathVariable String format) {
        for (PublicPictures source : sources) {
            Optional<PublicPictures.Picture> picture = source.find(token, variant, format);
            if (picture.isPresent()) {
                return ResponseEntity.ok()
                        .cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePublic())
                        .contentType(picture.get().type())
                        .body(picture.get().content());
            }
        }
        return ResponseEntity.notFound().build();
    }
}
