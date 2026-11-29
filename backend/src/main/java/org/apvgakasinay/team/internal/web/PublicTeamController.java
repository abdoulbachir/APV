package org.apvgakasinay.team.internal.web;

import org.apvgakasinay.team.internal.TeamService;
import org.apvgakasinay.team.internal.TeamViews;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /team}, the eighth public read (contract/team-members.md, section 2): the
 * published members in display order. Like the other public reads it is outside the order of
 * checks of identity operations, never looks at the session, and is cached with
 * {@code no-cache} and an ETag; it depends on nobody who asks.
 */
@RestController
class PublicTeamController {

    private final TeamService team;

    PublicTeamController(TeamService team) {
        this.team = team;
    }

    @GetMapping("/api/team")
    TeamViews.PublicList members() {
        return team.published();
    }
}
