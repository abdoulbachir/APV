package org.apvgakasinay.donations.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.LocalDate;
import org.apvgakasinay.donations.internal.EvidenceStore.Held;
import org.apvgakasinay.donations.internal.EvidenceStore.Inventory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;

/**
 * What the storage service recognises as its own in the evidence directory, with certainty,
 * and what it does with a file it holds. No database: the directory is a temporary one.
 */
class EvidenceStoreTest {

    private static final Instant NOW = Instant.parse("2026-11-24T12:00:00Z");
    private static final LocalDate TODAY = LocalDate.parse("2026-11-24");

    @TempDir
    Path root;
    private EvidenceStore store;

    @BeforeEach
    void aStore() {
        store = new EvidenceStore(new DonationSettings(new MockEnvironment().withProperty("apv.donations.evidence-root", root.toString())));
    }

    private Path file(String relative, Instant written) throws Exception {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.write(file, new byte[] {1});
        Files.setLastModifiedTime(file, FileTime.from(written));
        return file;
    }

    private Inventory inventory() {
        return store.inventory(NOW.minusSeconds(3600));
    }

    @Test
    void aStoredFileIsRecognisedByItsPlaceAndItsNameTogether() throws Exception {
        String key = EvidenceStore.newKey("png");
        store.write(key, new byte[] {1, 2, 3});
        Files.setLastModifiedTime(root.resolve(key), FileTime.from(NOW.minusSeconds(7200)));
        String jpeg = EvidenceStore.newKey("jpeg");
        store.write(jpeg, new byte[] {1, 2, 3});

        Inventory found = inventory();

        assertThat(found.stored()).isEqualTo(2);
        assertThat(found.storedOld()).as("the one written over an hour ago").containsExactly(key);
        assertThat(found.foreign()).isZero();
    }

    @Test
    void everythingElseIsForeignAndCounted() throws Exception {
        Instant old = NOW.minusSeconds(86_400);
        file("notes.txt", old);                                               // at the top
        file("zz/notes.txt", old);                                            // a directory that is not two hex digits
        file("ab/portrait.jpg", old);                                         // the right place, another name
        file("ab/cd" + "0".repeat(38) + ".png", old);                         // a name that does not start with its directory
        file("ab/ab" + "0".repeat(38) + ".gif", old);                         // another type
        file("ab/AB" + "0".repeat(38) + ".png", old);                         // not lower case
        file("ab/ab" + "0".repeat(37) + ".png", old);                         // one digit short
        file("ab/deeper/ab" + "1".repeat(38) + ".png", old);                  // one level too deep: the directory counts once
        file("held/not-a-day/ab/ab" + "2".repeat(38) + ".png", old);          // in the holding area, under no day
        file("held/2026-11-20/ab/portrait.jpg", old);                         // in the holding area, another name
        Path outside = Files.write(Files.createTempFile("apv-not-evidence", ".png"), new byte[] {9});
        Files.createSymbolicLink(root.resolve("ab").resolve("ab" + "3".repeat(38) + ".png"), outside);

        Inventory found = inventory();

        assertThat(found.stored()).isZero();
        assertThat(found.storedOld()).isEmpty();
        assertThat(found.partialOld()).isEmpty();
        assertThat(found.held()).isEmpty();
        assertThat(found.foreign()).isEqualTo(11);
        Files.delete(outside);
    }

    @Test
    void aPartialFileIsItsOwnOnceItIsOldAndNeverAStoredOne() throws Exception {
        file("ab/incoming-1234567890.part", NOW.minusSeconds(7200));
        file("ab/incoming-42.part", NOW.minusSeconds(60));
        file("ab/incoming-.part", NOW.minusSeconds(7200));
        file("ab/incoming-12ab.part", NOW.minusSeconds(7200));

        Inventory found = inventory();

        assertThat(found.partialOld()).containsExactly("ab/incoming-1234567890.part");
        assertThat(found.stored()).isZero();
        assertThat(found.foreign()).as("the two that only look like one").isEqualTo(2);
    }

    @Test
    void aKeyBeingAttachedIsNotOldHoweverOldItsFileLooks() throws Exception {
        String key = EvidenceStore.newKey("png");
        store.attaching(key);
        store.write(key, new byte[] {1});
        Files.setLastModifiedTime(root.resolve(key), FileTime.from(NOW.minusSeconds(86_400)));

        assertThat(inventory().storedOld()).isEmpty();
        assertThat(inventory().stored()).as("it is still one of the stored files").isEqualTo(1);

        store.attached(key);
        assertThat(inventory().storedOld()).containsExactly(key);
    }

    @Test
    void aHeldFileKeepsItsNameAndCanGoBackOrGoForGood() throws Exception {
        String key = EvidenceStore.newKey("jpeg");
        store.write(key, new byte[] {4, 5, 6});

        store.hold(key, TODAY);

        assertThat(root.resolve(key)).doesNotExist();
        assertThat(root.resolve("held").resolve("2026-11-24").resolve(key)).hasBinaryContent(new byte[] {4, 5, 6});
        assertThat(store.read(key)).as("no longer read as a screenshot").isEmpty();
        Inventory found = inventory();
        assertThat(found.stored()).isZero();
        assertThat(found.held()).containsExactly(new Held(TODAY, key));
        assertThat(found.foreign()).isZero();

        assertThat(store.putBack(new Held(TODAY, key))).isTrue();
        assertThat(store.read(key).orElseThrow()).isEqualTo(new byte[] {4, 5, 6});
        assertThat(root.resolve("held").resolve("2026-11-24")).as("the emptied directories are removed").doesNotExist();

        store.hold(key, TODAY);
        store.deleteHeld(new Held(TODAY, key));
        assertThat(inventory().held()).isEmpty();
        assertThat(store.read(key)).isEmpty();
    }

    @Test
    void aHeldFileIsNotPutBackOverAFileThatIsThere() throws Exception {
        String key = EvidenceStore.newKey("png");
        store.write(key, new byte[] {1});
        store.hold(key, TODAY);
        store.write(key, new byte[] {2});

        assertThat(store.putBack(new Held(TODAY, key))).isFalse();
        assertThat(store.read(key).orElseThrow()).isEqualTo(new byte[] {2});
        assertThat(inventory().held()).hasSize(1);
    }

    @Test
    void onlyAStoredFileCanBeHeld() {
        assertThatThrownBy(() -> store.hold("../outside.png", TODAY)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> store.hold("zz/notes.txt", TODAY)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theBoundsOfTheSweepAreCheckedAtStart() {
        MockEnvironment environment = new MockEnvironment();
        DonationSettings defaults = new DonationSettings(environment);
        assertThat(defaults.sweepSharePercent()).isEqualTo(10);
        assertThat(defaults.sweepFloor()).isEqualTo(2);
        assertThat(defaults.sweepHoldDays()).isEqualTo(7);
        assertThatThrownBy(() -> new DonationSettings(new MockEnvironment().withProperty("apv.donations.sweep.hold-days", "31")))
                .hasMessageContaining("apv.donations.sweep.hold-days must be from 1 to 30");
        assertThatThrownBy(() -> new DonationSettings(new MockEnvironment().withProperty("apv.donations.sweep.hold-days", "0")))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new DonationSettings(new MockEnvironment().withProperty("apv.donations.sweep.share-percent", "101")))
                .isInstanceOf(IllegalStateException.class);
    }
}
