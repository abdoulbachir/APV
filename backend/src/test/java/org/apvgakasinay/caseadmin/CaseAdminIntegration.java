package org.apvgakasinay.caseadmin;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Map;
import org.apvgakasinay.donations.DonationIntegration;
import org.apvgakasinay.donations.Pictures;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.support.SharedPostgres;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

/**
 * Base of the case administration tests (contract/tests/case-acceptance.md): the whole application
 * over HTTP against real PostgreSQL, from contract/fixtures/example.json (the general fund,
 * HELP-901 and HELP-904 active, HELP-902 a draft from before 0.9.0, HELP-903 delivered), with an
 * empty case picture directory. Every name, text and picture is fictional and generated.
 *
 * <p>Test names start with the scenario they cover, for example {@code ca2_8_...} for 2.8.
 */
public abstract class CaseAdminIntegration extends DonationIntegration {

    protected static final Path CASE_PICTURES = SharedPostgres.casePictureRoot();

    protected static final String STORY_EN = "A fictional family needs help with school fees and supplies for the new term, so the children can stay in school.";
    protected static final String STORY_FR = "Une famille fictive a besoin d’aide pour les frais et fournitures scolaires du nouveau trimestre, pour que les enfants restent à l’école.";
    protected static final String SUMMARY_EN = "School fees and supplies for three children.";
    protected static final String SUMMARY_FR = "Frais et fournitures scolaires pour trois enfants.";

    private Staff admin;
    private Staff secondAdmin;
    private Staff owner;

    @BeforeEach
    void emptyCasePictureDirectory() throws IOException {
        clearDirectory(CASE_PICTURES);
    }

    @AfterEach
    void leaveNoCasePictureBehind() throws IOException {
        clearDirectory(CASE_PICTURES);
    }

    static void clearDirectory(Path root) throws IOException {
        if (!Files.isDirectory(root)) {
            return;
        }
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path directory, IOException failure) throws IOException {
                if (!directory.equals(root)) {
                    Files.delete(directory);
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }

    // ------------------------------------------------------------------ people

    protected Staff admin() {
        if (admin == null) {
            admin = staff("sample.admin@example.org", "admin");
        }
        return admin;
    }

    protected Staff secondAdmin() {
        if (secondAdmin == null) {
            secondAdmin = staff("other.admin@example.org", "admin");
        }
        return secondAdmin;
    }

    /** After the clock moved past a staff session's idle time: every cached staff member signs in again. */
    protected void signInAgain() {
        if (admin != null) {
            admin = new Staff(admin.email(), signedInAgain(admin), admin.secret(), admin.recoveryCodes());
        }
        if (secondAdmin != null) {
            secondAdmin = new Staff(secondAdmin.email(), signedInAgain(secondAdmin), secondAdmin.secret(), secondAdmin.recoveryCodes());
        }
        if (owner != null) {
            owner = new Staff(owner.email(), signedInAgain(owner), owner.secret(), owner.recoveryCodes());
        }
    }

    private String paymentDetails;

    /** The one payment method of the test, created on first use. */
    protected String details() {
        if (paymentDetails == null) {
            paymentDetails = zelle();
        }
        return paymentDetails;
    }

    protected Staff theOwner() {
        if (owner == null) {
            owner = owner();
        }
        return owner;
    }

    // ------------------------------------------------------------------ requests

    protected static Map<String, Object> texts(String titleEn, String titleFr, String summaryEn, String summaryFr, String storyEn, String storyFr) {
        return map("category", "education", "title", map("en", titleEn, "fr", titleFr), "summary", map("en", summaryEn, "fr", summaryFr),
                "story", map("en", storyEn, "fr", storyFr), "publicName", "", "goal", 120000, "deadline", null);
    }

    protected static Map<String, Object> englishOnly() {
        return texts("School fees for a family", null, SUMMARY_EN, null, STORY_EN, null);
    }

    protected static Map<String, Object> complete() {
        return texts("School fees for a family", "Frais de scolarité pour une famille", SUMMARY_EN, SUMMARY_FR, STORY_EN, STORY_FR);
    }

    /** The administrator creates a draft with these texts; its code is returned. */
    protected String draft(Staff author, Map<String, Object> texts) {
        Browser.Answer answer = author.browser().post("/api/admin/cases", body(texts));
        assertThat(answer.status()).as(answer.body()).isEqualTo(201);
        return answer.json().get("code").asText();
    }

    protected Browser.Answer consent(Staff staff, String code, boolean story, boolean name, boolean pictures, boolean emails) {
        return staff.browser().post("/api/admin/cases/" + code + "/consent", body(map("story", story, "name", name, "pictures", pictures,
                "picturesInEmails", emails, "guardian", false, "consentGivenOn", TODAY)));
    }

    /** A POST without a body, as the operations that define none take it. */
    protected Browser.Answer postEmpty(Staff staff, String path) {
        return staff.browser().postEmpty(path);
    }

    /** A complete draft by the administrator, submitted, attested by the owner and approved. */
    protected String published(boolean pictures) {
        String code = draft(admin(), complete());
        assertThat(postEmpty(admin(), "/api/admin/cases/" + code + "/submit").status()).isEqualTo(200);
        assertThat(consent(theOwner(), code, true, false, pictures, false).status()).isEqualTo(200);
        Browser.Answer approved = postEmpty(theOwner(), "/api/admin/cases/" + code + "/approve");
        assertThat(approved.status()).as(approved.body()).isEqualTo(200);
        return code;
    }

    protected JsonNode detail(Staff staff, String code) {
        Browser.Answer answer = staff.browser().get("/api/admin/cases/" + code);
        assertThat(answer.status()).as(answer.body()).isEqualTo(200);
        return answer.json();
    }

    protected Browser.Answer upload(Staff staff, String path, byte[] picture, String type) {
        Browser browser = staff.browser();
        return browser.sendBytes("POST", path, picture, type, browser.csrf());
    }

    protected Browser.Answer uploadJpeg(Staff staff, String path) {
        return upload(staff, path, Pictures.jpeg(800, 600), "image/jpeg");
    }

    protected static Map<String, Object> alt(String id, String en, String fr) {
        return map("id", id, "alt", map("en", en, "fr", fr));
    }

    // ------------------------------------------------------------------ the contract of every answer

    @Override
    protected boolean isPicture(String method, String path) {
        return super.isPicture(method, path) || (method.equals("GET") && path.matches("^/api/admin/cases/[^/]+/pictures/[^/]+$"));
    }

    @Override
    protected String successSchema(String method, String path) {
        if (path.equals("/api/admin/featured")) {
            return "FeaturedCases";
        }
        if (path.equals("/api/admin/fund")) {
            return "FundText";
        }
        if (!path.startsWith("/api/admin/cases")) {
            return super.successSchema(method, path);
        }
        if (path.equals("/api/admin/cases") && method.equals("GET")) {
            return "StaffCaseList";
        }
        if (path.endsWith("/private")) {
            return "CasePrivateRecord";
        }
        if (path.endsWith("/consent") && method.equals("GET")) {
            return "StaffCaseConsentHistory";
        }
        if (path.endsWith("/updates") && method.equals("GET")) {
            return "StaffCaseUpdateList";
        }
        if (path.contains("/updates")) {
            return "StaffCaseUpdate";
        }
        return "StaffCaseDetail";
    }
}
