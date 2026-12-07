package org.apvgakasinay.donations.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.sql.SQLException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.apvgakasinay.donations.DonationIntegration;
import org.apvgakasinay.donations.Pictures;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.CommitOutcomeUnknown;
import org.apvgakasinay.support.SharedPostgres;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

/**
 * A screenshot is a row and a file, written and removed one after the other, and a daily task
 * clears the evidence directory of the files that are left by themselves. That task decides
 * from the database it is connected to, so it must never be able to clear the directory of
 * the screenshots themselves (independent re-check of the audit-before-session branch,
 * "evidence sweep risk": against the wrong or an empty database it deleted every stored
 * screenshot, and it deleted a file that was not its own).
 *
 * <p>Every test runs the daily task as the application's scheduler runs it, and looks at the
 * directory, the log and the audit log afterwards. The directory is emptied before each test:
 * what the task may do depends on everything that is in it.
 */
@ExtendWith(OutputCaptureExtension.class)
class EvidenceFilesIT extends DonationIntegration {

    private static final Path ROOT = SharedPostgres.evidenceRoot();

    @Autowired
    private DonationRepository gifts;
    @Autowired
    private EvidenceStore store;
    @Autowired
    private DonationKeys keys;
    @Autowired
    private Brakes brakes;
    @Autowired
    private DonationAudit audit;
    @Autowired
    private DonationClock donationClock;
    @Autowired
    private org.apvgakasinay.media.PictureDecoder decoder;
    @Autowired
    private DonationMaintenance maintenance;

    /** The super administrator who reads screenshots in a test, signed in once. */
    private Staff reviewer;

    @BeforeEach
    void anEmptyEvidenceDirectory() throws Exception {
        if (!Files.isDirectory(ROOT)) {
            return;
        }
        Files.walkFileTree(ROOT, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path directory, IOException failure) throws IOException {
                if (!directory.equals(ROOT)) {
                    Files.delete(directory);
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }

    // ------------------------------------------------------------------ what the tests are made of

    private void attach(Reported gift) {
        Browser browser = visitor();
        browser.extraHeaders.put("X-Evidence-Token", gift.uploadToken());
        assertThat(browser.sendBytes("POST", "/api/donations/evidence", Pictures.png(120, 120), "image/png", browser.token).status()).isEqualTo(204);
    }

    /** A gift with a stored screenshot, whose file is old enough for the sweep to look at. */
    private Path aStoredScreenshot(String details, long amount) throws Exception {
        Reported gift = report("HELP-904", amount, details);
        attach(gift);
        Path file = fileOf(gift);
        writtenAgo(file, Duration.ofDays(2));
        return file;
    }

    private Path fileOf(Reported gift) {
        String key = jdbc.sql("select v.storage_key from donation_evidence v join donation d on d.id = v.donation_id where d.reference = :reference")
                .param("reference", gift.reference()).query(String.class).single();
        return ROOT.resolve(key);
    }

    private void writtenAgo(Path file, Duration ago) throws Exception {
        Files.setLastModifiedTime(file, FileTime.from(clock.now().minus(ago)));
    }

    /** A file exactly where and as the storage service names its own, which no row of the database has. */
    private Path anUnknownFile(Duration age) throws Exception {
        String name = HexFormat.of().formatHex(Codes.random(20));
        Path file = ROOT.resolve(name.substring(0, 2)).resolve(name + ".png");
        Files.createDirectories(file.getParent());
        Files.write(file, Pictures.png(8, 8));
        writtenAgo(file, age);
        return file;
    }

    private Path aFileAt(String relative, Duration age) throws Exception {
        Path file = ROOT.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.write(file, new byte[] {1, 2, 3});
        writtenAgo(file, age);
        return file;
    }

    /** Where the sweep keeps a file it took out of its place today. */
    private Path heldToday(Path file) {
        String key = ROOT.relativize(file).toString();
        return ROOT.resolve("held").resolve(LocalDate.ofInstant(clock.now(), ZoneOffset.UTC).toString()).resolve(key);
    }

    private List<Path> heldFiles() throws Exception {
        Path area = ROOT.resolve("held");
        if (!Files.isDirectory(area)) {
            return List.of();
        }
        try (Stream<Path> all = Files.walk(area)) {
            return all.filter(Files::isRegularFile).toList();
        }
    }

    private List<Map<String, Object>> sweepRecords() {
        return jdbc.sql("select outcome, actor_operator, details::text as details from audit_event where event_type = 'donation.evidence_sweep' order by id")
                .query().listOfRows();
    }

    private String lastRecord(String key) {
        return jdbc.sql("select details ->> :key from audit_event where event_type = 'donation.evidence_sweep' order by id desc limit 1")
                .param("key", key).query(String.class).single();
    }

    private Browser.Answer staffReads(Path file) {
        String key = ROOT.relativize(file).toString();
        String id = jdbc.sql("select d.public_id from donation d join donation_evidence v on v.donation_id = d.id where v.storage_key = :key")
                .param("key", key).query(String.class).single();
        if (reviewer == null) {
            reviewer = owner();
        }
        return reviewer.browser().get("/api/admin/donations/" + id + "/evidence");
    }

    // ------------------------------------------------------------------ 1. own files only

    @Test
    void p1_onlyFilesTheStorageServiceWroteAreTouchedAndTheRestIsReportedOnce(CapturedOutput output) throws Exception {
        Path live = aStoredScreenshot(zelle(), 5000);
        Path unknown = anUnknownFile(Duration.ofHours(3));
        // None of these is a file the storage service could have written, by its place or by its name.
        List<Path> foreign = new ArrayList<>(List.of(
                aFileAt("zz/notes.txt", Duration.ofDays(9)),
                aFileAt("restore-me.tar", Duration.ofDays(9)),
                aFileAt("ab/portrait.jpg", Duration.ofDays(9)),
                aFileAt("ab/ab00000000000000000000000000000000000000.gif", Duration.ofDays(9)),
                aFileAt("ab/cd00000000000000000000000000000000000000.png", Duration.ofDays(9)),
                aFileAt("ab/deeper/ab11111111111111111111111111111111111111.png", Duration.ofDays(9)),
                aFileAt("backup/ab/ab22222222222222222222222222222222222222.png", Duration.ofDays(9))));
        Path outside = Files.write(Files.createTempFile("apv-not-evidence", ".png"), new byte[] {9});
        Path link = Files.createSymbolicLink(ROOT.resolve("ab").resolve("ab33333333333333333333333333333333333333.png"), outside);
        int from = output.getAll().length();

        maintenance.daily();

        assertThat(foreign).as("left exactly where they were").allSatisfy(file -> assertThat(file).exists());
        assertThat(link).as("a link is not followed and not removed").isSymbolicLink();
        assertThat(outside).exists();
        assertThat(live).exists();
        // Its own file that the database does not know is the one thing it took, and it only moved it.
        assertThat(unknown).doesNotExist();
        assertThat(heldToday(unknown)).exists();
        List<String> warnings = output.getAll().substring(from).lines().filter(line -> line.contains(" WARN ") && line.contains("Evidence directory")).toList();
        assertThat(warnings).as("one line for all of them").hasSize(1);
        assertThat(warnings.get(0)).contains("were left alone");
        assertThat(output.getAll().substring(from)).as("no file name in the log").doesNotContain("notes.txt").doesNotContain("restore-me").doesNotContain("portrait");
        Files.delete(outside);
    }

    // ------------------------------------------------------------------ 2. a mass removal is refused

    @Test
    void p2_withNoScreenshotRowInTheDatabaseNothingIsRemoved(CapturedOutput output) throws Exception {
        // The directory of a real site, and a database that knows none of it: the wrong one, an empty one, or one whose rows are not restored yet.
        List<Path> screenshots = List.of(anUnknownFile(Duration.ofDays(3)), anUnknownFile(Duration.ofDays(20)), anUnknownFile(Duration.ofHours(2)));
        assertThat(count("select count(*) from donation_evidence")).isZero();
        int from = output.getAll().length();

        maintenance.daily();

        assertThat(screenshots).as("every file is where it was").allSatisfy(file -> assertThat(file).exists());
        assertThat(heldFiles()).isEmpty();
        List<String> errors = output.getAll().substring(from).lines().filter(line -> line.contains(" ERROR ")).toList();
        assertThat(errors).hasSize(1);
        assertThat(errors.get(0)).contains("Evidence sweep refused").contains("no screenshot row at all").contains("3 files");
        assertThat(sweepRecords()).hasSize(1);
        assertThat(sweepRecords().get(0).get("outcome")).isEqualTo("refused");
        assertThat(lastRecord("spared")).isEqualTo("3");
        assertThat(lastRecord("held")).isEqualTo("0");
        assertThat(lastRecord("reason")).isEqualTo("no_evidence_rows");

        // It tries again at its next run, and refuses again while nothing changed.
        maintenance.daily();
        assertThat(screenshots).allSatisfy(file -> assertThat(file).exists());
        assertThat(sweepRecords()).hasSize(2);
    }

    @Test
    void p2_moreUnknownFilesThanTheBoundAreAllSpared(CapturedOutput output) throws Exception {
        Path live = aStoredScreenshot(zelle(), 5000);
        // Four stored files, of which the database knows one: the bound is two files.
        List<Path> unknown = new ArrayList<>(List.of(anUnknownFile(Duration.ofDays(3)), anUnknownFile(Duration.ofDays(3)), anUnknownFile(Duration.ofDays(3))));
        int from = output.getAll().length();

        maintenance.daily();

        assertThat(unknown).allSatisfy(file -> assertThat(file).exists());
        assertThat(live).exists();
        assertThat(heldFiles()).isEmpty();
        assertThat(output.getAll().substring(from).lines().filter(line -> line.contains(" ERROR ")).toList())
                .singleElement().asString().contains("Evidence sweep refused").contains("more than the bound of 2").contains("3 files");
        assertThat(lastRecord("reason")).isEqualTo("over_bound");
        assertThat(lastRecord("spared")).isEqualTo("3");

        // Two is within the bound: they are held, and the stored screenshot is still served.
        Files.delete(unknown.remove(0));
        maintenance.daily();
        assertThat(unknown).allSatisfy(file -> assertThat(file).doesNotExist());
        assertThat(heldFiles()).hasSize(2);
        assertThat(staffReads(live).status()).isEqualTo(200);
        assertThat(lastRecord("held")).isEqualTo("2");
    }

    @Test
    void p2_theBoundGrowsWithTheNumberOfStoredFiles() throws Exception {
        aStoredScreenshot(zelle(), 5000);
        // 54 stored files in all: one run may hold five of them, a tenth.
        for (int i = 0; i < 47; i++) {
            anUnknownFile(Duration.ofMinutes(5));
        }
        List<Path> old = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            old.add(anUnknownFile(Duration.ofDays(2)));
        }

        maintenance.daily();
        assertThat(old).as("six is more than a tenth of 54").allSatisfy(file -> assertThat(file).exists());
        assertThat(lastRecord("bound")).isEqualTo("5");

        Files.delete(old.remove(0));
        maintenance.daily();
        assertThat(old).as("five is not more than a tenth of 53").allSatisfy(file -> assertThat(file).doesNotExist());
        assertThat(heldFiles()).hasSize(5);
    }

    // ------------------------------------------------------------------ 3. held before removed

    @Test
    void p3_anUnknownFileIsHeldForItsPeriodAndOnlyThenDeleted() throws Exception {
        aStoredScreenshot(zelle(), 5000);
        Path unknown = anUnknownFile(Duration.ofHours(2));
        byte[] content = Files.readAllBytes(unknown);

        maintenance.daily();

        Path held = heldToday(unknown);
        assertThat(unknown).doesNotExist();
        assertThat(held).as("moved, inside the private directory, under the name it had").exists().hasBinaryContent(content);
        assertThat(lastRecord("held")).isEqualTo("1");
        assertThat(lastRecord("holding")).isEqualTo("1");
        long records = sweepRecords().size();

        // Seven days later it is still there: it is kept seven whole days.
        clock.pin(START.plus(Duration.ofDays(7)));
        maintenance.daily();
        assertThat(held).exists();
        assertThat(sweepRecords()).as("a run that changed nothing writes no record").hasSize((int) records);

        clock.pin(START.plus(Duration.ofDays(8)));
        maintenance.daily();
        assertThat(held).doesNotExist();
        assertThat(lastRecord("expired")).isEqualTo("1");
        assertThat(lastRecord("holding")).isEqualTo("0");
    }

    @Test
    void p3_aHeldFileGoesBackByItselfOnceTheDatabaseKnowsIt() throws Exception {
        String details = zelle();
        aStoredScreenshot(details, 5000);
        Path screenshot = aStoredScreenshot(details, 6000);
        String key = ROOT.relativize(screenshot).toString();
        // The database stops knowing a stored screenshot, as when the task is pointed at another database for a day.
        jdbc.sql("update donation_evidence set storage_key = :elsewhere where storage_key = :key").param("elsewhere", "ff/" + "f".repeat(40) + ".png")
                .param("key", key).update();
        maintenance.daily();
        assertThat(screenshot).doesNotExist();
        assertThat(heldToday(screenshot)).exists();

        // The right database is back.
        jdbc.sql("update donation_evidence set storage_key = :key where storage_key = :elsewhere").param("elsewhere", "ff/" + "f".repeat(40) + ".png")
                .param("key", key).update();
        clock.pin(START.plus(Duration.ofDays(1)));
        maintenance.daily();

        assertThat(screenshot).as("back in its place").exists();
        assertThat(heldFiles()).isEmpty();
        assertThat(lastRecord("put_back")).isEqualTo("1");
        assertThat(staffReads(screenshot).status()).isEqualTo(200);
    }

    @Test
    void p3_aFilePutBackByHandIsAStoredScreenshotAgain() throws Exception {
        String details = zelle();
        aStoredScreenshot(details, 5000);
        Path screenshot = aStoredScreenshot(details, 6000);
        Path held = heldToday(screenshot);
        Files.createDirectories(held.getParent());
        // What the README tells the operator to do, the other way round and back: one move, same name.
        Files.move(screenshot, held);
        assertThat(staffReads(screenshot).status()).isEqualTo(404);
        Files.move(held, screenshot);

        maintenance.daily();

        assertThat(screenshot).exists();
        assertThat(staffReads(screenshot).status()).isEqualTo(200);
    }

    @Test
    void p3_evidenceThatWasDeletedIsNeverHeld(CapturedOutput output) throws Exception {
        String details = zelle();
        aStoredScreenshot(details, 5000);
        Path deleted = aStoredScreenshot(details, 6000);
        // What a deletion by retention or by staff leaves when its file could not be removed: the row marked, the file still there.
        jdbc.sql("update donation_evidence set deleted_at = :now where storage_key = :key").param("now", java.sql.Timestamp.from(clock.now()))
                .param("key", ROOT.relativize(deleted).toString()).update();
        // And enough unknown files for the run to be refused.
        List<Path> unknown = List.of(anUnknownFile(Duration.ofDays(2)), anUnknownFile(Duration.ofDays(2)), anUnknownFile(Duration.ofDays(2)));

        maintenance.daily();

        assertThat(deleted).as("deleted at once: the database itself says this screenshot is deleted").doesNotExist();
        assertThat(heldFiles()).as("and never kept in the holding area").isEmpty();
        assertThat(unknown).as("the unknown files of a refused run stay").allSatisfy(file -> assertThat(file).exists());
        assertThat(lastRecord("deleted_marked")).isEqualTo("1");
        assertThat(lastRecord("spared")).isEqualTo("3");
    }

    @Test
    void p3_aPartialFileOfAStoppedServerIsDeletedAndARecentOneIsNot() throws Exception {
        aStoredScreenshot(zelle(), 5000);
        Path old = aFileAt("ab/incoming-1234567890.part", Duration.ofHours(2));
        Path recent = aFileAt("ab/incoming-987654321.part", Duration.ofMinutes(5));

        maintenance.daily();

        assertThat(old).doesNotExist();
        assertThat(recent).exists();
        assertThat(heldFiles()).isEmpty();
        assertThat(lastRecord("deleted_partial")).isEqualTo("1");
    }

    // ------------------------------------------------------------------ 4. a row still in flight

    /** Runs the daily task while the upload's transaction is still open, with the upload's file made to look two hours old. */
    private PlatformTransactionManager sweepingBeforeItCommits() {
        return new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return transactions.getTransaction(definition);
            }

            @Override
            public void commit(TransactionStatus status) {
                try (Stream<Path> all = Files.walk(ROOT)) {
                    for (Path file : all.filter(Files::isRegularFile).toList()) {
                        Files.setLastModifiedTime(file, FileTime.from(clock.now().minus(Duration.ofHours(2))));
                    }
                } catch (IOException failure) {
                    throw new IllegalStateException(failure);
                }
                // On another thread, as the scheduler runs it: this one holds the upload's connection.
                Thread task = new Thread(maintenance::daily);
                task.start();
                try {
                    task.join();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                transactions.commit(status);
            }

            @Override
            public void rollback(TransactionStatus status) {
                transactions.rollback(status);
            }
        };
    }

    @Test
    void p4_aFileWhoseRowIsStillBeingCommittedIsNotSweptHoweverOldItLooks() throws Exception {
        String details = zelle();
        aStoredScreenshot(details, 5000);
        Reported gift = report("HELP-904", 6000, details);
        EvidenceService upload = new EvidenceService(gifts, store, keys, brakes, audit, donationClock, decoder, sweepingBeforeItCommits());

        upload.attach(gift.uploadToken(), new ByteArrayInputStream(Pictures.png(120, 120)), new ApiCaller(null, 0, "203.0.113.9", "0123456789abcdef"));

        // The reviewer's case: the commit arrived after the task had looked. The screenshot is stored and served.
        Path file = fileOf(gift);
        assertThat(file).exists();
        assertThat(heldFiles()).isEmpty();
        assertThat(staffReads(file).status()).isEqualTo(200);
    }

    // ------------------------------------------------------------------ 5. one audit record, counts only

    @Test
    void p5_everyRunThatRemovesOrSparesWritesOneRecordOfCountsAndNoName() throws Exception {
        String details = zelle();
        aStoredScreenshot(details, 5000);
        maintenance.daily();
        assertThat(sweepRecords()).as("nothing to do, nothing to record").isEmpty();

        Path unknown = anUnknownFile(Duration.ofHours(2));
        aFileAt("zz/notes.txt", Duration.ofDays(9));
        maintenance.daily();

        List<Map<String, Object>> records = sweepRecords();
        assertThat(records).hasSize(1);
        assertThat(records.get(0).get("outcome")).isEqualTo("success");
        // A scheduled task (contract/site-administration.md 3.1, B2): no actor and no operator, its name as the task detail.
        assertThat(records.get(0).get("actor_operator")).isNull();
        com.fasterxml.jackson.databind.JsonNode written = org.apvgakasinay.support.Json.parse(String.valueOf(records.get(0).get("details")));
        assertThat(written.get("task").asText()).isEqualTo("retention-task");
        ((com.fasterxml.jackson.databind.node.ObjectNode) written).remove("task");
        List<String> names = new ArrayList<>();
        written.fieldNames().forEachRemaining(names::add);
        assertThat(names).containsExactlyInAnyOrder("stored", "bound", "held", "spared", "deleted_marked", "deleted_partial", "expired",
                "put_back", "holding", "foreign");
        assertThat(written).as("counts, and nothing else").allSatisfy(value -> assertThat(value.asText()).matches("[0-9]+"));
        assertThat(written.get("held").asText()).isEqualTo("1");
        assertThat(written.get("foreign").asText()).isEqualTo("1");
        String everything = String.valueOf(records.get(0).get("details"));
        assertThat(everything).doesNotContain(unknown.getFileName().toString()).doesNotContain("notes").doesNotContain(".png").doesNotContain("/");
    }

    // ------------------------------------------------------------------ the two cases this task exists for

    /** Commits or rolls back for real, as told, and then reports what a connection lost during the commit looks like from here. */
    private PlatformTransactionManager losingTheConnectionAtCommit(boolean theCommitReachedTheDatabase) {
        return new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return transactions.getTransaction(definition);
            }

            @Override
            public void commit(TransactionStatus status) {
                if (theCommitReachedTheDatabase) {
                    transactions.commit(status);
                } else {
                    transactions.rollback(status);
                }
                throw new CommitOutcomeUnknown(new SQLException("An I/O error occurred while sending to the backend.", "08006"));
            }

            @Override
            public void rollback(TransactionStatus status) {
                transactions.rollback(status);
            }
        };
    }

    @Test
    void e1_anUploadWhoseCommitWasLostOnTheWayBackKeepsTheFileOfItsStoredRow() throws Exception {
        Reported gift = report("HELP-904", 5000, zelle());
        EvidenceService upload = new EvidenceService(gifts, store, keys, brakes, audit, donationClock, decoder, losingTheConnectionAtCommit(true));

        assertThatThrownBy(() -> upload.attach(gift.uploadToken(), new ByteArrayInputStream(Pictures.png(120, 120)),
                new ApiCaller(null, 0, "203.0.113.9", "0123456789abcdef"))).isInstanceOf(CommitOutcomeUnknown.class);

        // The row is stored, and so is its picture; the task leaves it alone at any age.
        Path file = fileOf(gift);
        writtenAgo(file, Duration.ofDays(3));
        maintenance.daily();
        assertThat(file).exists();
        assertThat(staffReads(file).status()).isEqualTo(200);
    }

    @Test
    void e1_anUploadWhoseCommitNeverReachedTheDatabaseLeavesAFileThatIsHeldThenDeleted() throws Exception {
        String details = zelle();
        aStoredScreenshot(details, 5000);
        Reported gift = report("HELP-904", 6000, details);
        EvidenceService upload = new EvidenceService(gifts, store, keys, brakes, audit, donationClock, decoder, losingTheConnectionAtCommit(false));

        assertThatThrownBy(() -> upload.attach(gift.uploadToken(), new ByteArrayInputStream(Pictures.png(120, 120)),
                new ApiCaller(null, 0, "203.0.113.9", "0123456789abcdef"))).isInstanceOf(CommitOutcomeUnknown.class);

        assertThat(count("select count(*) from donation_evidence")).isEqualTo(1);
        Path kept;
        try (Stream<Path> all = Files.walk(ROOT)) {
            kept = all.filter(Files::isRegularFile).max(java.util.Comparator.comparing(file -> file.toFile().lastModified())).orElseThrow();
        }
        // Not within the hour: an upload in progress has its file before its row.
        writtenAgo(kept, Duration.ofMinutes(59));
        maintenance.daily();
        assertThat(kept).exists();
        writtenAgo(kept, Duration.ofMinutes(61));
        maintenance.daily();
        assertThat(kept).doesNotExist();
        assertThat(heldToday(kept)).exists();
        // The token was not spent: the donor can attach the screenshot.
        attach(gift);
        assertThat(count("select count(*) from donation_evidence where deleted_at is null")).isEqualTo(2);
    }
}
