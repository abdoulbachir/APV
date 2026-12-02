package org.apvgakasinay.caseadmin.internal;

import java.nio.file.Path;
import org.apvgakasinay.media.StoredFiles;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Where case pictures are kept (contract/case-administration.md 8.2): a directory of the storage
 * service of its own, named by APV_CASE_PICTURE_ROOT. Served by nothing directly: the public route
 * reads a picture from here only while it is public ({@link CasePictures}).
 */
@Component
class CasePictureStore extends StoredFiles {

    CasePictureStore(Environment environment) {
        super(root(environment));
        if (root(environment) == null) {
            org.slf4j.LoggerFactory.getLogger(CasePictureStore.class).warn(
                    "APV_CASE_PICTURE_ROOT is not set: cases can be managed, but no picture can be uploaded until it names a private directory");
        }
    }

    private static Path root(Environment environment) {
        String root = environment.getProperty("apv.cases.picture-root", "").trim();
        return root.isEmpty() ? null : Path.of(root).toAbsolutePath().normalize();
    }
}
