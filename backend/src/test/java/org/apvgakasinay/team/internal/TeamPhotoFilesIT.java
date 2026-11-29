package org.apvgakasinay.team.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.sql.SQLException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;
import org.apvgakasinay.donations.Pictures;
import org.apvgakasinay.identity.StaffAccess;
import org.apvgakasinay.media.PictureDecoder;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.CommitOutcomeUnknown;
import org.apvgakasinay.team.TeamIntegration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

/**
 * A team photo is a row and a file, and they are reconciled under the guards of the evidence
 * sweep (media/GuardedSweep): only the storage service's own files, a refused run when the
 * database knows too few of them, a holding area before anything unknown is deleted, work in
 * progress left alone, one audit record with counts. And one thing of its own: a file whose key
 * the database lists as discarded (the photo of a deleted member, a replaced or removed photo)
 * is deleted at once, never held.
 */
@ExtendWith(OutputCaptureExtension.class)
class TeamPhotoFilesIT extends TeamIntegration {

    @Autowired
    private TeamMaintenance maintenance;
    @Autowired
    private TeamCommands commands;
    @Autowired
    private TeamRepository members;
    @Autowired
    private TeamPhotoStore store;
    @Autowired
    private StaffAccess staffAccess;
    @Autowired
    private TeamAudit teamAudit;
    @Autowired
    private TeamClock teamClock;
    @Autowired
    private PictureDecoder decoder;

    private void writtenAgo(Path file, Duration ago) throws IOException {
        Files.setLastModifiedTime(file, FileTime.from(clock.now().minus(ago)));
    }

    /** A file where and as the storage service names its own, which no row has. */
    private Path anUnknownFile(Duration age) throws IOException {
        String name = HexFormat.of().formatHex(randomBytes());
        Path file = PHOTOS.resolve(name.substring(0, 2)).resolve(name + ".png");
        Files.createDirectories(file.getParent());
        Files.write(file, Pictures.png(8, 8));
        writtenAgo(file, age);
        return file;
    }

    private Path heldToday(Path file) {
        return PHOTOS.resolve("held").resolve(LocalDate.ofInstant(clock.now(), ZoneOffset.UTC).toString()).resolve(PHOTOS.relativize(file).toString());
    }

    private static byte[] randomBytes() {
        byte[] bytes = new byte[20];
        new java.security.SecureRandom().nextBytes(bytes);
        return bytes;
    }

    private String lastSweep(String key) {
        return jdbc.sql("select details ->> :key from audit_event where event_type = 'team.photo_sweep' order by id desc limit 1")
                .param("key", key).query(String.class).single();
    }

    /** A member with a photo whose file is over a day old, so the sweep looks at it. */
    private Path anOldPhoto(String name) throws IOException {
        String id = member(name);
        assertThat(uploadPng(id, 300, 300, false).status()).isEqualTo(200);
        Path file = PHOTOS.resolve(storageKey(id));
        writtenAgo(file, Duration.ofDays(2));
        return file;
    }

    @Test
    void ownFilesOnlyAndTheRestIsReportedOnce(CapturedOutput output) throws Exception {
        Path live = anOldPhoto("Live Photo");
        Path foreign = PHOTOS.resolve("zz").resolve("notes.txt");
        Files.createDirectories(foreign.getParent());
        Files.writeString(foreign, "not a photo");
        writtenAgo(foreign, Duration.ofDays(9));
        int from = output.getAll().length();

        maintenance.daily();

        assertThat(foreign).exists();
        assertThat(live).exists();
        assertThat(output.getAll().substring(from).lines().filter(line -> line.contains(" WARN ") && line.contains("Team photo directory")).toList())
                .singleElement().asString().contains("1 entries");
    }

    @Test
    void withNoPhotoRowInTheDatabaseNothingIsRemoved(CapturedOutput output) throws Exception {
        List<Path> files = List.of(anUnknownFile(Duration.ofDays(3)), anUnknownFile(Duration.ofDays(3)), anUnknownFile(Duration.ofDays(3)));
        int from = output.getAll().length();

        maintenance.daily();

        assertThat(files).allSatisfy(file -> assertThat(file).exists());
        assertThat(output.getAll().substring(from).lines().filter(line -> line.contains(" ERROR ")).toList())
                .singleElement().asString().contains("Team photo sweep refused").contains("no team photo row at all");
        assertThat(lastSweep("reason")).isEqualTo("no_photo_rows");
        assertThat(lastSweep("spared")).isEqualTo("3");
    }

    @Test
    void anUnknownFileIsHeldThenDeletedAfterItsPeriod() throws Exception {
        anOldPhoto("Known Photo");
        Path unknown = anUnknownFile(Duration.ofHours(2));

        maintenance.daily();
        assertThat(unknown).doesNotExist();
        Path held = heldToday(unknown);
        assertThat(held).exists();

        clock.pin(START.plus(Duration.ofDays(8)));
        maintenance.daily();
        assertThat(held).doesNotExist();
        assertThat(lastSweep("expired")).isEqualTo("1");
    }

    @Test
    void thePhotoOfADeletedMemberIsDeletedAtOnceWhenItsRemovalFailed() throws Exception {
        String id = publishedWithPhoto("Asked To Be Removed");
        Path file = PHOTOS.resolve(storageKey(id));
        byte[] content = Files.readAllBytes(file);
        assertThat(ownerBrowser().postEmpty("/api/admin/team/members/" + id + "/delete").status()).isEqualTo(204);
        assertThat(file).doesNotExist();
        // As if removing the file right after the commit had failed: the file is back where it was.
        Files.createDirectories(file.getParent());
        Files.write(file, content);
        writtenAgo(file, Duration.ofHours(2));
        // A live photo too, so the run is not refused.
        anOldPhoto("Stays");

        maintenance.daily();

        assertThat(file).as("deleted at once: the database lists its key as discarded").doesNotExist();
        assertThat(Files.exists(heldToday(file))).as("and never held").isFalse();
        assertThat(lastSweep("deleted_marked")).isEqualTo("1");
        assertThat(count("select count(*) from team_photo_discarded")).as("the key is forgotten once its file is gone").isZero();
    }

    @Test
    void aFileWhoseRowIsStillBeingCommittedIsNotSwept() throws Exception {
        anOldPhoto("Already There");
        String id = member("Being Attached");
        ownerBrowser();
        ApiCaller caller = new ApiCaller(jdbc.sql("select id from account where email = 'sample.owner@example.org'").query(Long.class).single(),
                jdbc.sql("select security_version from account where email = 'sample.owner@example.org'").query(Long.class).single(),
                "203.0.113.9", "0123456789abcdef");
        TeamService upload = new TeamService(members, store, staffAccess, teamAudit, teamClock, decoder, sweepingBeforeItCommits());

        upload.upload(id, false, new ByteArrayInputStream(Pictures.png(300, 300)), caller);

        Path file = PHOTOS.resolve(storageKey(id));
        assertThat(file).exists();
        assertThat(heldFiles()).isEmpty();
    }

    @Test
    void anUploadWhoseCommitWasLostKeepsItsFileAndTheSweepHoldsItIfTheRowIsNotThere() throws Exception {
        anOldPhoto("Already Stored");
        String id = member("Lost Commit");
        ownerBrowser();
        ApiCaller caller = new ApiCaller(jdbc.sql("select id from account where email = 'sample.owner@example.org'").query(Long.class).single(),
                jdbc.sql("select security_version from account where email = 'sample.owner@example.org'").query(Long.class).single(),
                "203.0.113.9", "0123456789abcdef");
        TeamService upload = new TeamService(members, store, staffAccess, teamAudit, teamClock, decoder, losingTheConnectionAtCommit());

        assertThatThrownBy(() -> upload.upload(id, false, new ByteArrayInputStream(Pictures.png(300, 300)), caller))
                .isInstanceOf(CommitOutcomeUnknown.class);

        assertThat(count("select count(*) from team_member_photo")).isEqualTo(1);
        Path kept;
        try (Stream<Path> all = Files.walk(PHOTOS)) {
            kept = all.filter(Files::isRegularFile).max(java.util.Comparator.comparing(file -> file.toFile().lastModified())).orElseThrow();
        }
        writtenAgo(kept, Duration.ofHours(2));
        maintenance.daily();
        assertThat(kept).doesNotExist();
        assertThat(heldToday(kept)).exists();
    }

    /** The same guard as the evidence directory's (finding L1 of the sweep guard re-check): a file is never moved through a link. */
    @Test
    void aHoldingAreaThatIsALinkHoldsNothing(CapturedOutput output) throws Exception {
        anOldPhoto("Known Photo");
        Path unknown = anUnknownFile(Duration.ofHours(3));
        Path elsewhere = Files.createTempDirectory("apv-not-the-photo-directory");
        Files.createSymbolicLink(PHOTOS.resolve("held"), elsewhere);
        int from = output.getAll().length();
        try {
            maintenance.daily();

            assertThat(unknown).exists();
            try (Stream<Path> all = Files.walk(elsewhere)) {
                assertThat(all.filter(Files::isRegularFile).toList()).isEmpty();
            }
            assertThat(output.getAll().substring(from).lines().filter(line -> line.contains(" ERROR ")).toList())
                    .singleElement().asString().contains("Team photo sweep refused").contains("not a real directory");
            assertThat(lastSweep("reason")).isEqualTo("holding_area_unsafe");
        } finally {
            Files.delete(PHOTOS.resolve("held"));
            Files.delete(elsewhere);
        }
    }

    @Test
    void theOperatorLetsOneRefusedRunPass() throws Exception {
        List<Path> files = List.of(anUnknownFile(Duration.ofDays(3)), anUnknownFile(Duration.ofDays(3)), anUnknownFile(Duration.ofDays(3)));
        ByteArrayOutputStream printed = new ByteArrayOutputStream();
        int stopped = commands.run("team-photo-sweep", "test-operator", new BufferedReader(new StringReader("yes\n")),
                new PrintStream(printed, true, StandardCharsets.UTF_8));
        assertThat(stopped).isEqualTo(1);
        assertThat(files).allSatisfy(file -> assertThat(file).exists());

        int ran = commands.run("team-photo-sweep", "test-operator", new BufferedReader(new StringReader("3\n")),
                new PrintStream(printed, true, StandardCharsets.UTF_8));
        assertThat(ran).as(printed.toString(StandardCharsets.UTF_8)).isZero();
        assertThat(files).allSatisfy(file -> assertThat(file).doesNotExist());
        assertThat(heldFiles()).hasSize(3);
        assertThat(jdbc.sql("""
                select actor_operator || ' ' || (details ->> 'held') || ' ' || (details ->> 'override')
                  from audit_event where event_type = 'team.photo_sweep' order by id desc limit 1
                """).query(String.class).single()).isEqualTo("test-operator 3 true");
    }

    // ------------------------------------------------------------------ transaction managers that stage what cannot be reached over HTTP

    private List<Path> heldFiles() throws IOException {
        Path area = PHOTOS.resolve("held");
        if (!Files.isDirectory(area)) {
            return List.of();
        }
        try (Stream<Path> all = Files.walk(area)) {
            return all.filter(Files::isRegularFile).toList();
        }
    }

    /** Runs the daily task while the upload's transaction is still open, with every file made to look two hours old. */
    private PlatformTransactionManager sweepingBeforeItCommits() {
        return new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return transactions.getTransaction(definition);
            }

            @Override
            public void commit(TransactionStatus status) {
                if (!status.isReadOnly()) {
                    try (Stream<Path> all = Files.walk(PHOTOS)) {
                        for (Path file : all.filter(Files::isRegularFile).toList()) {
                            Files.setLastModifiedTime(file, FileTime.from(clock.now().minus(Duration.ofHours(2))));
                        }
                    } catch (IOException failure) {
                        throw new IllegalStateException(failure);
                    }
                    Thread task = new Thread(maintenance::daily);
                    task.start();
                    try {
                        task.join();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                }
                transactions.commit(status);
            }

            @Override
            public void rollback(TransactionStatus status) {
                transactions.rollback(status);
            }
        };
    }

    /** Rolls the write back for real, and then reports what a connection lost during the commit looks like from here. */
    private PlatformTransactionManager losingTheConnectionAtCommit() {
        return new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return transactions.getTransaction(definition);
            }

            @Override
            public void commit(TransactionStatus status) {
                if (status.isReadOnly()) {
                    transactions.commit(status);
                    return;
                }
                transactions.rollback(status);
                throw new CommitOutcomeUnknown(new SQLException("An I/O error occurred while sending to the backend.", "08006"));
            }

            @Override
            public void rollback(TransactionStatus status) {
                transactions.rollback(status);
            }
        };
    }
}
