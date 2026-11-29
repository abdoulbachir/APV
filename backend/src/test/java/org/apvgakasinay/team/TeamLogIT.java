package org.apvgakasinay.team;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.apvgakasinay.identity.Browser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;

/**
 * Nothing of a member's texts reaches the log, at any level (contract/team-members.md, section
 * 9; independent acceptance at 9134338, finding T1). The web framework writes every answer it
 * sends to the log at TRACE by the answer's {@code toString}, and the team's answers printed
 * themselves whole. A whole journey of the team is run here with everything turned up to TRACE,
 * and the whole log is searched.
 */
@ExtendWith({org.apvgakasinay.support.RestoreLogLevels.class, OutputCaptureExtension.class})
@TestPropertySource(properties = {
        // A context of its own: one shared with another class that turns levels up would be reused after
        // RestoreLogLevels has put them back, and that class would then capture nothing.
        "apv.test.context=team-log",
        "logging.level.org.apvgakasinay=TRACE",
        "logging.level.org.springframework.security=TRACE",
        "logging.level.org.springframework.session=TRACE",
        "logging.level.org.springframework.web=TRACE",
        "logging.level.org.springframework.http=TRACE",
        "logging.level.org.springframework.jdbc=TRACE",
        "logging.level.org.springframework.transaction=TRACE",
        "logging.level.org.apache.coyote=TRACE",
        "logging.level.org.apache.tomcat=TRACE",
        "logging.level.org.apache.catalina=TRACE",
        "logging.level.org.postgresql=TRACE",
        "logging.level.com.zaxxer.hikari=TRACE"})
class TeamLogIT extends TeamIntegration {

    @Test
    void t9_3_t1_noTextOfAMemberIsWrittenToTheLogAtTrace(CapturedOutput output) throws Exception {
        int from = output.getAll().length();

        // A member that is never published: its name may not be written anywhere either. Every word is found nowhere else.
        Browser.Answer created = create(memberBody("Zephyrine Marlowquist", text("Oboist Treasurer", "Hautboïste trésorière"),
                text("Collects quinces for the kestrels.", "Ramasse des coings pour les crécerelles."),
                text("Portrait under a bergamot tree", "Portrait sous un bergamotier")));
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        String hidden = created.json().get("id").asText();
        ownerBrowser().post("/api/admin/team/members/" + hidden, body(memberBody("Zephyrine Marlowquist", text("Lutenist Clerk", "Luthiste greffière"),
                text("Mends kites in winter.", "Répare des cerfs-volants en hiver."), text("Portrait beside a quince", "Portrait près d'un cognassier"))));
        assertThat(uploadPng(hidden, 300, 300, false).status()).isEqualTo(200);
        bytes("/api/admin/team/members/" + hidden + "/photo", ownerBrowser());

        // A published member: its name is public, its titles, texts and description are still never logged.
        Browser.Answer shown = create(memberBody("Public Ocelot", text("Archivist Ferryman", "Archiviste passeur"),
                text("Counts lanterns at dusk.", "Compte les lanternes au crépuscule."), text("Portrait by a lighthouse", "Portrait près d'un phare")));
        String published = shown.json().get("id").asText();
        assertThat(uploadPng(published, 320, 320, false).status()).isEqualTo(200);
        assertThat(publish(published, true).status()).isEqualTo(200);
        assertThat(uploadPng(published, 330, 330, true).status()).isEqualTo(200);
        String url = publicUrl("Public Ocelot");
        bytes(url, null);
        roster();
        ownerBrowser().post("/api/admin/team/order", body(map("memberIds", List.of(published, hidden))));
        ownerBrowser().postEmpty("/api/admin/team/members/" + published + "/photo/delete");

        String log = output.getAll().substring(from);
        List<String> never = List.of(
                "Zephyrine", "Marlowquist",
                "Oboist", "Hautboïste", "Lutenist", "Luthiste", "Archivist", "Archiviste",
                "quinces", "coings", "kites", "cerfs-volants", "lanterns", "lanternes",
                "bergamot", "cognassier", "quince", "lighthouse", "phare");
        for (String word : never) {
            assertThat(log).as(word).doesNotContain(word);
        }
        // And the capture is working.
        assertThat(log).as("the capture is working: answers are written at TRACE, as what they say of themselves")
                .contains("Writing [").contains("Detail[not shown]").contains("Roster[not shown]").contains("PublicList[not shown]");
        // What an answer says of itself holds no identifier and no token either.
        String token = url.split("/")[3];
        assertThat(log.lines().filter(line -> line.contains("Writing [")).toList())
                .noneMatch(line -> line.contains(hidden) || line.contains(published) || line.contains(token) || line.contains("Text[en="));
    }
}
