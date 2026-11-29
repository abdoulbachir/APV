package org.apvgakasinay.team.internal;

import org.apvgakasinay.media.StoredFiles;
import org.springframework.stereotype.Component;

/**
 * Where the photos of the team are kept (contract/team-members.md, 6.4): a directory of the
 * storage service of its own, named by APV_TEAM_PHOTO_ROOT, apart from the private evidence
 * directory. It is served by nothing directly: the public route reads a photo from here only
 * while its member is published with it ({@link TeamPictures}).
 */
@Component
public class TeamPhotoStore extends StoredFiles {

    TeamPhotoStore(TeamSettings settings) {
        super(settings.photoRoot());
        if (settings.photoRoot() == null) {
            org.slf4j.LoggerFactory.getLogger(TeamPhotoStore.class).warn(
                    "APV_TEAM_PHOTO_ROOT is not set: the team can be managed, but no photo can be uploaded until it names a private directory");
        }
    }
}
