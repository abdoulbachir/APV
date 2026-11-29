package org.apvgakasinay.donations.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;
import org.apvgakasinay.donations.DonationIntegration;
import org.apvgakasinay.donations.Pictures;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.support.SharedPostgres;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * The sweep never moves a file through a link (independent re-check of the evidence sweep
 * guard at 6342fa4, finding L1). Listing the directory never followed a link, but moving a file
 * into the holding area, or back to its place, did: with {@code held} a link to another
 * directory, held files left the evidence directory, and later runs counted {@code held} as one
 * foreign entry, so nothing ever brought them back or deleted them.
 *
 * <p>Now, if the holding area, its directory for the day or a directory in it is not a real
 * directory, the run holds nothing, logs one error that says why, and is audited as refused; no
 * operator override lets such a run pass. A held file whose place is under a link stays held.
 */
@ExtendWith(OutputCaptureExtension.class)
class EvidenceHoldingAreaIT extends DonationIntegration {

    private static final Path ROOT = SharedPostgres.evidenceRoot();

    @Autowired
    private DonationMaintenance maintenance;
    @Autowired
    private EvidenceCommands commands;

    /** Somewhere outside the evidence directory, where a link can point. */
    private Path elsewhere;

    @BeforeEach
    void anEmptyEvidenceDirectoryAndSomewhereElse() throws Exception {
        empty(ROOT, false);
        elsewhere = Files.createTempDirectory("apv-not-the-evidence-directory");
    }

    @AfterEach
    void removeWhatTheTestMade() throws Exception {
        empty(ROOT, false);
        empty(elsewhere, true);
    }

    private static void empty(Path directory, boolean itself) throws IOException {
        if (directory == null || !Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        Files.walkFileTree(directory, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attributes) throws IOException {
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                // A link is removed, never what it points at.
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException failure) throws IOException {
                if (itself || !dir.equals(directory)) {
                    Files.delete(dir);
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private void writtenAgo(Path file, Duration ago) throws IOException {
        Files.setLastModifiedTime(file, FileTime.from(clock.now().minus(ago)));
    }

    /** A gift with a stored screenshot, its file old enough for the sweep to look at. */
    private Path aStoredScreenshot(String details, long amount) throws IOException {
        Reported gift = report("HELP-904", amount, details);
        Browser browser = visitor();
        browser.extraHeaders.put("X-Evidence-Token", gift.uploadToken());
        assertThat(browser.sendBytes("POST", "/api/donations/evidence", Pictures.png(120, 120), "image/png", browser.token).status()).isEqualTo(204);
        String key = jdbc.sql("select v.storage_key from donation_evidence v join donation d on d.id = v.donation_id where d.reference = :reference")
                .param("reference", gift.reference()).query(String.class).single();
        Path file = ROOT.resolve(key);
        writtenAgo(file, Duration.ofDays(2));
        return file;
    }

    /** A file where and as the storage service names its own, which no row has. */
    private Path anUnknownFile() throws IOException {
        String name = HexFormat.of().formatHex(Codes.random(20));
        Path file = ROOT.resolve(name.substring(0, 2)).resolve(name + ".png");
        Files.createDirectories(file.getParent());
        Files.write(file, Pictures.png(8, 8));
        writtenAgo(file, Duration.ofHours(3));
        return file;
    }

    private String today() {
        return LocalDate.ofInstant(clock.now(), ZoneOffset.UTC).toString();
    }

    private List<Path> filesElsewhere() throws IOException {
        try (Stream<Path> all = Files.walk(elsewhere)) {
            return all.filter(Files::isRegularFile).toList();
        }
    }

    private String lastRecord(String key) {
        return jdbc.sql("select details ->> :key from audit_event where event_type = 'donation.evidence_sweep' order by id desc limit 1")
                .param("key", key).query(String.class).single();
    }

    private void assertRefusedAndNothingMoved(CapturedOutput output, int from, List<Path> unknown) throws IOException {
        assertThat(unknown).as("the files the database does not know are where they were").allSatisfy(file -> assertThat(file).exists());
        assertThat(filesElsewhere()).as("nothing left the evidence directory through a link").isEmpty();
        List<String> errors = output.getAll().substring(from).lines().filter(line -> line.contains(" ERROR ")).toList();
        assertThat(errors).hasSize(1);
        assertThat(errors.get(0)).contains("Evidence sweep refused").contains("not a real directory").contains("never moved through a link");
        assertThat(jdbc.sql("select outcome from audit_event where event_type = 'donation.evidence_sweep' order by id desc limit 1")
                .query(String.class).single()).isEqualTo("refused");
        assertThat(lastRecord("reason")).isEqualTo("holding_area_unsafe");
        assertThat(lastRecord("held")).isEqualTo("0");
    }

    @Test
    void l1_aHoldingAreaThatIsALinkHoldsNothing(CapturedOutput output) throws Exception {
        aStoredScreenshot(zelle(), 5000);
        List<Path> unknown = List.of(anUnknownFile(), anUnknownFile());
        Files.createSymbolicLink(ROOT.resolve("held"), elsewhere);
        int from = output.getAll().length();

        maintenance.daily();

        assertRefusedAndNothingMoved(output, from, unknown);
        // And again at the next run: refused while the link is there.
        int again = output.getAll().length();
        maintenance.daily();
        assertRefusedAndNothingMoved(output, again, unknown);
    }

    @Test
    void l1_aDayDirectoryOfTheHoldingAreaThatIsALinkHoldsNothing(CapturedOutput output) throws Exception {
        aStoredScreenshot(zelle(), 5000);
        List<Path> unknown = List.of(anUnknownFile(), anUnknownFile());
        Files.createDirectories(ROOT.resolve("held"));
        Files.createSymbolicLink(ROOT.resolve("held").resolve(today()), elsewhere);
        int from = output.getAll().length();

        maintenance.daily();

        assertRefusedAndNothingMoved(output, from, unknown);
    }

    @Test
    void l1_aTwoCharacterDirectoryOfTheHoldingAreaThatIsALinkHoldsNothing(CapturedOutput output) throws Exception {
        aStoredScreenshot(zelle(), 5000);
        Path one = anUnknownFile();
        List<Path> unknown = List.of(one);
        String level = one.getParent().getFileName().toString();
        Files.createDirectories(ROOT.resolve("held").resolve(today()));
        Files.createSymbolicLink(ROOT.resolve("held").resolve(today()).resolve(level), elsewhere);
        int from = output.getAll().length();

        maintenance.daily();

        assertRefusedAndNothingMoved(output, from, unknown);
    }

    @Test
    void l1_aHeldFileWhosePlaceIsUnderALinkStaysHeld() throws Exception {
        String details = zelle();
        aStoredScreenshot(details, 5000);
        Path screenshot = aStoredScreenshot(details, 6000);
        Path level = screenshot.getParent();
        Path held = ROOT.resolve("held").resolve(today()).resolve(ROOT.relativize(screenshot).toString());
        Files.createDirectories(held.getParent());
        Files.move(screenshot, held);
        // Its place: the two-character directory, now a link to somewhere else. (The other screenshot may share it: moved along.)
        try (Stream<Path> rest = Files.list(level)) {
            for (Path file : rest.toList()) {
                Files.move(file, elsewhere.resolve(file.getFileName()));
            }
        }
        Files.delete(level);
        Files.createSymbolicLink(level, elsewhere);
        int before = filesElsewhere().size();

        maintenance.daily();

        assertThat(held).as("not put back through the link").exists();
        assertThat(filesElsewhere()).hasSize(before);
    }

    /** Independent acceptance of the team at 9134338, finding L2: a read followed a link, in the evidence directory too. */
    @Test
    void l2_aScreenshotThatIsALinkIsAnsweredAsMissing(CapturedOutput output) throws Exception {
        Path screenshot = aStoredScreenshot(zelle(), 5000);
        String key = ROOT.relativize(screenshot).toString();
        String gift = jdbc.sql("select d.public_id from donation d join donation_evidence v on v.donation_id = d.id where v.storage_key = :key")
                .param("key", key).query(String.class).single();
        Path outside = Files.write(elsewhere.resolve("private.png"), Pictures.png(90, 90));
        Files.delete(screenshot);
        Files.createSymbolicLink(screenshot, outside);
        int from = output.getAll().length();

        Browser.Answer read = owner().browser().get("/api/admin/donations/" + gift + "/evidence");

        assertThat(read.status()).as("answered as a missing file, never with what the link points at").isEqualTo(404);
        assertThat(output.getAll().substring(from).lines().filter(line -> line.contains(" WARN ") && line.contains("never follows a link")).toList())
                .hasSize(1);
        Files.delete(screenshot);
    }

    @Test
    void l1_theOperatorCannotLetARunPassThroughALink() throws Exception {
        List<Path> unknown = List.of(anUnknownFile(), anUnknownFile(), anUnknownFile());
        Files.createSymbolicLink(ROOT.resolve("held"), elsewhere);
        ByteArrayOutputStream printed = new ByteArrayOutputStream();

        int exit = commands.run("evidence-sweep", "test-operator", new BufferedReader(new StringReader("3\n")),
                new PrintStream(printed, true, StandardCharsets.UTF_8));

        assertThat(exit).isEqualTo(1);
        assertThat(printed.toString(StandardCharsets.UTF_8)).contains("not a real directory").contains("Nothing was changed");
        assertThat(unknown).allSatisfy(file -> assertThat(file).exists());
        assertThat(filesElsewhere()).isEmpty();
    }
}
