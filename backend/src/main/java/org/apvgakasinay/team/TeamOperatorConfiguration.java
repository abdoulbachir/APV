package org.apvgakasinay.team;

import org.apvgakasinay.team.internal.TeamClock;
import org.apvgakasinay.team.internal.TeamCommands;
import org.apvgakasinay.team.internal.TeamPhotoRows;
import org.apvgakasinay.team.internal.TeamPhotoStore;
import org.apvgakasinay.team.internal.TeamPhotoSweep;
import org.apvgakasinay.team.internal.TeamSettings;
import org.springframework.context.annotation.Import;

/**
 * The beans the operator command needs for letting one run of the team photo sweep pass
 * ({@code operator team-photo-sweep}), and nothing else of this module: no controller, no
 * filter and nothing that listens. The application's entry point adds this to the operator
 * command's own configuration.
 *
 * <p>Deliberately not a stereotype-annotated class, so the web application's component scan
 * ignores it; there the same beans are found by that scan.
 */
@Import({TeamClock.class, TeamSettings.class, TeamPhotoStore.class, TeamPhotoRows.class, TeamPhotoSweep.class, TeamCommands.class})
public class TeamOperatorConfiguration {
}
