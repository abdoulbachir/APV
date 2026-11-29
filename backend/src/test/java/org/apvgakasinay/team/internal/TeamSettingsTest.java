package org.apvgakasinay.team.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;

/**
 * The backend refuses to start when the team's photo directory and the evidence directory are
 * the same or one inside the other (independent acceptance at 9134338, finding L3): each sweep
 * would hold the other's files. The settings are read once at start-up, so this is where it is
 * refused, in the server and in the operator command alike.
 */
class TeamSettingsTest {

    @TempDir
    Path base;

    private TeamSettings settings(String photos, String evidence) {
        return new TeamSettings(new MockEnvironment().withProperty("apv.team.photo-root", photos)
                .withProperty("apv.donations.evidence-root", evidence));
    }

    @Test
    void theSameDirectoryIsRefusedWrittenAnyWay() throws Exception {
        Path shared = Files.createDirectory(base.resolve("files"));
        for (String photos : new String[] {shared.toString(), shared + "/", shared + "/./", base + "/other/../files"}) {
            assertThatThrownBy(() -> settings(photos, shared.toString()))
                    .as(photos).isInstanceOf(IllegalStateException.class).hasMessageContaining("are the same directory");
        }
        // Through a link: the directory it is.
        Path link = Files.createSymbolicLink(base.resolve("alias"), shared);
        assertThatThrownBy(() -> settings(link.toString(), shared.toString())).hasMessageContaining("are the same directory");
    }

    @Test
    void oneInsideTheOtherIsRefusedEitherWay() throws Exception {
        Path outer = Files.createDirectory(base.resolve("outer"));
        Path inner = outer.resolve("inner");
        assertThatThrownBy(() -> settings(inner.toString(), outer.toString())).hasMessageContaining("one inside the other");
        assertThatThrownBy(() -> settings(outer.toString(), inner.toString())).hasMessageContaining("one inside the other");
    }

    @Test
    void twoDirectoriesOfTheirOwnAreAccepted() {
        assertThat(settings(base.resolve("team-photos").toString(), base.resolve("evidence").toString()).photoRoot())
                .isEqualTo(base.resolve("team-photos"));
        // A shared start of the name is not one inside the other.
        assertThat(settings(base.resolve("files-team").toString(), base.resolve("files").toString()).photoRoot()).isNotNull();
        // Either one unset: nothing to compare.
        assertThat(settings("", base.resolve("evidence").toString()).photoRoot()).isNull();
        assertThat(settings(base.resolve("team-photos").toString(), "").photoRoot()).isNotNull();
    }
}
