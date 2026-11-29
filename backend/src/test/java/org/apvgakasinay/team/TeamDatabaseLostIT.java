package org.apvgakasinay.team;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.List;
import org.apvgakasinay.donations.Pictures;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.support.AfterTheAnswerStarted;
import org.apvgakasinay.support.ConnectionCut;
import org.apvgakasinay.support.NoConnectionFor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * What the review rounds of milestone 2B established, from the start, for the team: an audit
 * record of a success is in the transaction of the work it describes; 503 {@code unavailable}
 * only when the request recorded nothing; nothing is asked of the database once an answer has
 * started. The connection is lost at a chosen statement as the reviewer did
 * ({@link ConnectionCut}); a database out of reach is staged with {@link NoConnectionFor}.
 *
 * <p>The other two rules, no second connection while one is held and no write outside a
 * transaction, are checked after every test of the build, these included.
 */
class TeamDatabaseLostIT extends TeamIntegration {

    @AfterEach
    void noCutLeftBehind() {
        ConnectionCut.nowhere(jdbc);
    }

    @Test
    void aPublicationWhoseRecordCannotBeWrittenPublishesNothing() {
        String id = member("Not Recorded");
        assertThat(uploadPng(id, 300, 300, false).status()).isEqualTo(200);

        ConnectionCut.at(jdbc, "audit_event", "insert", "new.event_type = 'team.member_published'");
        Browser.Answer answer = publish(id, true);
        ConnectionCut.nowhere(jdbc);

        // Nothing of the publication was stored: no attestation, no token, no public photo. So "nothing was done" is true.
        assertError(answer, 503, "unavailable");
        assertThat(count("select count(*) from team_member where published_at is not null")).isZero();
        assertThat(count("select count(*) from team_photo_token")).isZero();
        assertThat(team().json().get("members")).isEmpty();
        assertThat(publish(id, true).status()).as("sent again, it publishes").isEqualTo(200);
        assertThat(auditCount("team.member_published")).isEqualTo(1);
    }

    @Test
    void aMemberIsNotCreatedWithoutItsRecord() {
        ownerBrowser();
        ConnectionCut.at(jdbc, "audit_event", "insert", "new.event_type = 'team.member_created'");
        Browser.Answer answer = create(memberBody("Unrecorded Member"));
        ConnectionCut.nowhere(jdbc);

        assertError(answer, 503, "unavailable");
        assertThat(count("select count(*) from team_member")).isZero();
    }

    @Test
    void aReplacementWhoseRecordCannotBeWrittenLeavesThePhotoItsAddressAndTheAttestation() throws Exception {
        String id = publishedWithPhoto("Kept As It Was");
        String url = publicUrl("Kept As It Was");
        String key = storageKey(id);

        ConnectionCut.at(jdbc, "audit_event", "insert", "new.event_type = 'team.photo_uploaded'");
        Browser.Answer answer = upload(id, Pictures.jpeg(500, 500), "image/jpeg", "true");
        ConnectionCut.nowhere(jdbc);

        assertError(answer, 503, "unavailable");
        assertThat(storageKey(id)).isEqualTo(key);
        assertThat(publicUrl("Kept As It Was")).isEqualTo(url);
        assertThat(bytes(url, null).statusCode()).isEqualTo(200);
        assertThat(photoFiles()).as("the new file went with the row that was not stored").hasSize(1);
        assertThat(count("select count(*) from team_photo_token")).isEqualTo(1);
    }

    @Test
    void aDeletionWhoseRecordCannotBeWrittenDeletesNothing() throws Exception {
        String id = publishedWithPhoto("Not Deleted");
        ConnectionCut.at(jdbc, "audit_event", "insert", "new.event_type = 'team.member_deleted'");
        Browser.Answer answer = ownerBrowser().postEmpty("/api/admin/team/members/" + id + "/delete");
        ConnectionCut.nowhere(jdbc);

        assertError(answer, 503, "unavailable");
        assertThat(count("select count(*) from team_member")).isEqualTo(1);
        assertThat(photoFiles()).hasSize(1);
        assertThat(bytes(publicUrl("Not Deleted"), null).statusCode()).isEqualTo(200);
    }

    @Test
    void thePublicReadOutOfReachOfTheDatabaseIsAnsweredUnavailable() {
        publishedWithPhoto("Out Of Reach");
        Browser.Answer answer = NoConnectionFor.callsFrom("org.apvgakasinay.team.internal.TeamService", () -> browser().get("/api/team"));
        assertThat(answer.status()).isEqualTo(503);
        assertThat(answer.code()).isEqualTo("unavailable");
        assertThat(answer.header("Retry-After")).isNotBlank();
    }

    @Test
    void everyTeamAnswerIsCompleteWithNoConnectionToBeHadOnceItHasStarted() {
        String id = publishedWithPhoto("Whole Answers");
        String url = publicUrl("Whole Answers");

        Browser.Answer publicRead = AfterTheAnswerStarted.refusing(this::team);
        Browser.Answer list = AfterTheAnswerStarted.refusing(this::roster);
        Browser.Answer created = AfterTheAnswerStarted.refusing(() -> create(memberBody("Another")));
        Browser.Answer replaced = AfterTheAnswerStarted.refusing(() -> uploadPng(id, 350, 350, true));
        String newUrl = replaced.json().at("/photo/url").asText();
        HttpResponse<byte[]> picture = AfterTheAnswerStarted.refusing(() -> bytes(newUrl, null));
        HttpResponse<byte[]> staffPicture = AfterTheAnswerStarted.refusing(() -> bytes("/api/admin/team/members/" + id + "/photo", ownerBrowser()));
        Browser.Answer refused = AfterTheAnswerStarted.refusing(() -> publish(id, true));

        for (Browser.Answer answer : List.of(publicRead, list, created, replaced)) {
            assertThat(answer.status()).as(answer.path() + " " + answer.body()).isBetween(200, 201);
        }
        assertThat(picture.statusCode()).isEqualTo(200);
        assertThat(staffPicture.statusCode()).isEqualTo(200);
        assertThat(refused.status()).isEqualTo(409);
        assertThat(bytes(url, null).statusCode()).isEqualTo(404);
        assertThat(AfterTheAnswerStarted.drain()).as("nothing was asked of the database after an answer had started").isEmpty();
    }
}
