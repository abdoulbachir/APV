package org.apvgakasinay.donations.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import org.apvgakasinay.donations.DonationIntegration;
import org.apvgakasinay.donations.Pictures;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.CommitOutcomeUnknown;
import org.apvgakasinay.support.SharedPostgres;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

/**
 * A screenshot is a row and a file, written and removed one after the other. When the
 * connection is lost while the row's transaction is committing, nobody knows whether the row
 * is stored (independent re-check of the P1 and P2 corrections, observations E1 and E2).
 *
 * <p>An upload used to delete its file then, and a row that had in fact been stored was left
 * without its picture. Now the file is kept. A file that ends up belonging to no stored
 * screenshot, from an upload whose row was not stored or a deletion whose file was left, is
 * removed by the daily sweep of the evidence directory once it is an hour old.
 */
class EvidenceFilesIT extends DonationIntegration {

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
    private DonationSettings settings;
    @Autowired
    private DonationMaintenance maintenance;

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

    private EvidenceService uploadsThatLoseTheirCommit(boolean theCommitReachedTheDatabase) {
        return new EvidenceService(gifts, store, keys, brakes, audit, donationClock, settings, losingTheConnectionAtCommit(theCommitReachedTheDatabase));
    }

    private static ApiCaller aVisitor() {
        return new ApiCaller(null, 0, "203.0.113.9", "0123456789abcdef");
    }

    private void attach(Reported gift) {
        Browser browser = visitor();
        browser.extraHeaders.put("X-Evidence-Token", gift.uploadToken());
        assertThat(browser.sendBytes("POST", "/api/donations/evidence", Pictures.png(120, 120), "image/png", browser.token).status()).isEqualTo(204);
    }

    private Path fileOf(Reported gift) {
        String key = jdbc.sql("select v.storage_key from donation_evidence v join donation d on d.id = v.donation_id where d.reference = :reference")
                .param("reference", gift.reference()).query(String.class).single();
        return SharedPostgres.evidenceRoot().resolve(key);
    }

    /** The newest file of the evidence directory: the one the upload just wrote. */
    private Path newestFile() throws Exception {
        try (java.util.stream.Stream<Path> all = Files.walk(SharedPostgres.evidenceRoot())) {
            return all.filter(Files::isRegularFile).max(java.util.Comparator.comparing(file -> file.toFile().lastModified())).orElseThrow();
        }
    }

    private void writtenAgo(Path file, Duration ago) throws Exception {
        Files.setLastModifiedTime(file, FileTime.from(clock.now().minus(ago)));
    }

    private Path strayFile(String name) throws Exception {
        Path directory = Files.createDirectories(SharedPostgres.evidenceRoot().resolve("zz"));
        return Files.write(directory.resolve(name), new byte[] {1, 2, 3});
    }

    @Test
    void e1_anUploadWhoseCommitWasLostOnTheWayBackKeepsTheFileOfItsStoredRow() throws Exception {
        Reported gift = report("HELP-904", 5000, zelle());

        assertThatThrownBy(() -> uploadsThatLoseTheirCommit(true).attach(gift.uploadToken(), new ByteArrayInputStream(Pictures.png(120, 120)), aVisitor()))
                .isInstanceOf(CommitOutcomeUnknown.class);

        // The row is stored, and so is its picture: staff can read it.
        assertThat(count("select count(*) from donation_evidence where deleted_at is null")).isEqualTo(1);
        assertThat(fileOf(gift)).exists();
        Staff owner = owner();
        Browser.Answer picture = owner.browser().get("/api/admin/donations/" + giftId(gift.reference()) + "/evidence");
        assertThat(picture.status()).as(picture.body()).isEqualTo(200);
        // The sweep leaves it alone at any age: it belongs to a stored screenshot.
        writtenAgo(fileOf(gift), Duration.ofDays(3));
        maintenance.removeStrayFiles();
        assertThat(fileOf(gift)).exists();
    }

    @Test
    void e1_anUploadWhoseCommitWasLostBeforeItReachedTheDatabaseLeavesAFileTheSweepRemoves() throws Exception {
        Reported gift = report("HELP-904", 5000, zelle());

        assertThatThrownBy(() -> uploadsThatLoseTheirCommit(false).attach(gift.uploadToken(), new ByteArrayInputStream(Pictures.png(120, 120)), aVisitor()))
                .isInstanceOf(CommitOutcomeUnknown.class);

        assertThat(count("select count(*) from donation_evidence")).isZero();
        Path kept = newestFile();
        // Not at once: an upload in progress has its file before its row.
        writtenAgo(kept, Duration.ofMinutes(59));
        maintenance.removeStrayFiles();
        assertThat(kept).exists();
        writtenAgo(kept, Duration.ofMinutes(61));
        assertThat(maintenance.removeStrayFiles()).isGreaterThanOrEqualTo(1);
        assertThat(kept).doesNotExist();
        // The token was not spent: the donor can attach the screenshot.
        attach(gift);
        assertThat(count("select count(*) from donation_evidence where deleted_at is null")).isEqualTo(1);
    }

    @Test
    void e2_aFileWhoseRowSaysDeletedIsRemovedByTheSweep() throws Exception {
        String details = zelle();
        Reported deleted = report("HELP-904", 5000, details);
        Reported stored = report("HELP-904", 6000, details);
        attach(deleted);
        attach(stored);
        Path left = fileOf(deleted);
        Path live = fileOf(stored);
        // What a deletion leaves when its commit is lost on the way back: the row marked, the file still there.
        jdbc.sql("update donation_evidence v set deleted_at = :now from donation d where d.id = v.donation_id and d.reference = :reference")
                .param("now", java.sql.Timestamp.from(clock.now())).param("reference", deleted.reference()).update();
        Path partial = strayFile("incoming-1234.part");
        Path recent = strayFile("0000000000000000000000000000000000000000.png");
        for (Path old : new Path[] {left, live, partial}) {
            writtenAgo(old, Duration.ofHours(2));
        }
        writtenAgo(recent, Duration.ofMinutes(5));

        int removed = maintenance.removeStrayFiles();

        assertThat(removed).isGreaterThanOrEqualTo(2);
        assertThat(left).as("the file of a screenshot marked deleted").doesNotExist();
        assertThat(partial).as("a partial file a stopped server left").doesNotExist();
        assertThat(live).as("the file of a stored screenshot").exists();
        assertThat(recent).as("a file written less than an hour ago").exists();
        Files.delete(recent);
        // Nothing left to do.
        assertThat(maintenance.removeStrayFiles()).isZero();
    }
}
