package org.apvgakasinay.team;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.apvgakasinay.donations.DonationIntegration;
import org.apvgakasinay.donations.Pictures;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.support.SharedPostgres;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

/**
 * Base of the team tests (contract/tests/team-acceptance.md): the whole application over HTTP
 * against real PostgreSQL, as the donation tests run, with no member, no photo, no token and an
 * empty photo directory at the start of every test.
 *
 * <p>It extends the donation base for what both need: a signed-in super administrator, a
 * visitor, JSON bodies, and the staff counters, which the team shares with donation review.
 */
public abstract class TeamIntegration extends DonationIntegration {

    protected static final Path PHOTOS = SharedPostgres.teamPhotoRoot();
    private static final HttpClient RAW = HttpClient.newHttpClient();

    /** The super administrator of the test, signed in once. */
    private Staff owner;

    @BeforeEach
    void noTeam() throws IOException {
        clearTeam();
    }

    @AfterEach
    void leaveNoTeamBehind() throws IOException {
        clearTeam();
    }

    private void clearTeam() throws IOException {
        // TRUNCATE fires no row trigger: the rule that a token is never deleted holds for every statement but this reset.
        jdbc.sql("truncate table team_member_photo, team_member, team_photo_token, team_photo_discarded restart identity cascade").update();
        if (!Files.isDirectory(PHOTOS)) {
            return;
        }
        Files.walkFileTree(PHOTOS, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path directory, IOException failure) throws IOException {
                if (!directory.equals(PHOTOS)) {
                    Files.delete(directory);
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }

    @Override
    protected boolean isPicture(String method, String path) {
        return super.isPicture(method, path) || (path.startsWith("/api/admin/team/") && path.endsWith("/photo") && method.equals("GET"));
    }

    @Override
    protected String successSchema(String method, String path) {
        if (!path.startsWith("/api/admin/team/")) {
            return super.successSchema(method, path);
        }
        return (method.equals("GET") && path.equals("/api/admin/team/members")) || path.equals("/api/admin/team/order") ? "TeamRoster" : "TeamMemberDetail";
    }

    /** Every answer of the public read is valid against its schema and revalidated like the other public reads. */
    @AfterEach
    void everyPublicTeamAnswerMatchesTheContract() {
        for (Browser.Answer answer : List.copyOf(Browser.RECORDED)) {
            if (!answer.path().equals("/api/team") || !answer.method().equals("GET") || answer.status() != 200) {
                continue;
            }
            assertThat(answer.header("Cache-Control")).as(answer.body()).isEqualTo("no-cache");
            assertThat(answer.header("ETag")).isNotBlank();
            assertThat(contract.violations("TeamMemberList", answer.body())).as(answer.body()).isEmpty();
        }
    }

    /** The browser of the test's super administrator, fully signed in with both factors. */
    protected Browser ownerBrowser() {
        if (owner == null) {
            owner = owner();
        }
        return owner.browser();
    }

    protected Staff ownerStaff() {
        ownerBrowser();
        return owner;
    }

    // ------------------------------------------------------------------ bodies

    protected static Map<String, Object> text(String en, String fr) {
        Map<String, Object> text = new LinkedHashMap<>();
        text.put("en", en);
        text.put("fr", fr);
        return text;
    }

    /** A whole member text: a name, a title, and the short text and description of the photo, or null. */
    protected static Map<String, Object> memberBody(String name, Map<String, Object> title, Map<String, Object> bio, Map<String, Object> photoAlt) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("title", title);
        body.put("bio", bio);
        body.put("photoAlt", photoAlt);
        return body;
    }

    protected static Map<String, Object> memberBody(String name) {
        return memberBody(name, text("Founder", "Fondatrice"), text("Checks every gift by hand.", "Vérifie chaque don à la main."),
                text("Portrait of " + name, "Portrait de " + name));
    }

    // ------------------------------------------------------------------ operations

    protected Browser.Answer create(Map<String, Object> body) {
        return ownerBrowser().post("/api/admin/team/members", body(body));
    }

    /** Creates a member with a name, a title, a short text and a photo description, and returns its identifier. */
    protected String member(String name) {
        Browser.Answer created = create(memberBody(name));
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        return created.json().get("id").asText();
    }

    protected Browser.Answer publish(String id, boolean photo) {
        return ownerBrowser().post("/api/admin/team/members/" + id + "/publish", body(map("consentAttested", true, "photoConsentAttested", photo)));
    }

    protected Browser.Answer upload(String id, byte[] picture, String type, String attestation) {
        Browser browser = ownerBrowser();
        if (attestation != null) {
            browser.extraHeaders.put("X-Photo-Consent-Attested", attestation);
        }
        try {
            return browser.sendBytes("POST", "/api/admin/team/members/" + id + "/photo", picture, type, browser.token);
        } finally {
            browser.extraHeaders.remove("X-Photo-Consent-Attested");
        }
    }

    protected Browser.Answer uploadPng(String id, int width, int height, boolean attested) {
        return upload(id, Pictures.png(width, height), "image/png", attested ? "true" : null);
    }

    /** A member published with a photo of 400 by 400 pixels; returns its identifier. */
    protected String publishedWithPhoto(String name) {
        String id = member(name);
        assertThat(uploadPng(id, 400, 400, false).status()).isEqualTo(200);
        Browser.Answer published = publish(id, true);
        assertThat(published.status()).as(published.body()).isEqualTo(200);
        return id;
    }

    protected Browser.Answer roster() {
        return ownerBrowser().get("/api/admin/team/members");
    }

    protected JsonNode detail(String id) {
        for (JsonNode member : roster().json().get("members")) {
            if (member.get("id").asText().equals(id)) {
                return member;
            }
        }
        throw new AssertionError("no member " + id);
    }

    /** {@code GET /team} from a browser that holds no session. */
    protected Browser.Answer team() {
        return browser().get("/api/team");
    }

    /** The public address of a member's photo as the public read gives it, or null. */
    protected String publicUrl(String name) {
        for (JsonNode member : team().json().get("members")) {
            if (member.get("name").asText().equals(name)) {
                return member.get("photo").isNull() ? null : member.at("/photo/url").asText();
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ raw answers

    /** A GET whose body is bytes: a picture. With the browser's cookie when one is given. */
    protected HttpResponse<byte[]> bytes(String path, Browser browser) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET();
        if (browser != null && browser.sessionId != null) {
            request.header("Cookie", browser.cookieName + "=" + browser.sessionId);
            request.header("X-Forwarded-For", browser.address);
        }
        try {
            return RAW.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        } catch (Exception failure) {
            throw new AssertionError("request failed: GET " + path, failure);
        }
    }

    protected List<Path> photoFiles() throws IOException {
        if (!Files.isDirectory(PHOTOS)) {
            return List.of();
        }
        try (Stream<Path> all = Files.walk(PHOTOS)) {
            return all.filter(Files::isRegularFile).toList();
        }
    }

    protected String storageKey(String memberId) {
        return jdbc.sql("select p.storage_key from team_member_photo p join team_member m on m.id = p.member_id where m.public_id = :id")
                .param("id", memberId).query(String.class).single();
    }

    protected long auditCount(String eventType) {
        return count("select count(*) from audit_event where event_type = '" + eventType + "'");
    }
}
