package org.apvgakasinay.identity.internal;

import org.apvgakasinay.media.StoredFiles;
import org.springframework.stereotype.Component;

/**
 * Where the profile pictures are kept (contract/donor-accounts.md 6): a directory of the storage
 * service of its own, named by APV_PROFILE_PICTURE_ROOT. It is served by nothing directly: the
 * public route reads a picture from here only while its owner shows it ({@link PicturePublic}).
 */
@Component
public class PictureStore extends StoredFiles {

    PictureStore(PictureSettings settings) {
        super(settings.root());
        if (settings.root() == null) {
            org.slf4j.LoggerFactory.getLogger(PictureStore.class).warn(
                    "APV_PROFILE_PICTURE_ROOT is not set: accounts work, but no profile picture can be uploaded until it names a private directory");
        }
    }
}
