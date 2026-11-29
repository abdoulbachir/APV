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
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;
import org.apvgakasinay.donations.DonationIntegration;
import org.apvgakasinay.donations.Pictures;
import org.apvgakasinay.support.SharedPostgres;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * How an operator lets one run of the evidence sweep pass on purpose when the daily task
 * refuses: the command "operator evidence-sweep", which shows what the task sees and goes on
 * only when the operator types the number of files that will be held. The command object is
 * called here as the operator command calls it; that the operator command refuses a database
 * marked disposable is its own rule and is tested with it.
 */
class EvidenceSweepOverrideIT extends DonationIntegration {

    private static final Path ROOT = SharedPostgres.evidenceRoot();

    @Autowired
    private EvidenceCommands commands;
    @Autowired
    private DonationMaintenance maintenance;

    private final List<Path> unknown = new ArrayList<>();

    @BeforeEach
    void threeFilesThisDatabaseDoesNotKnow() throws Exception {
        if (Files.isDirectory(ROOT)) {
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
        for (int i = 0; i < 3; i++) {
            String name = HexFormat.of().formatHex(Codes.random(20));
            Path file = ROOT.resolve(name.substring(0, 2)).resolve(name + ".png");
            Files.createDirectories(file.getParent());
            Files.write(file, Pictures.png(8, 8));
            Files.setLastModifiedTime(file, FileTime.from(clock.now().minus(Duration.ofDays(2))));
            unknown.add(file);
        }
    }

    private record Ran(int exit, String printed) {
    }

    private Ran run(String typed) throws IOException {
        ByteArrayOutputStream printed = new ByteArrayOutputStream();
        int exit = commands.run("evidence-sweep", "test-operator", new BufferedReader(new StringReader(typed)),
                new PrintStream(printed, true, StandardCharsets.UTF_8));
        return new Ran(exit, printed.toString(StandardCharsets.UTF_8));
    }

    private long heldFiles() throws IOException {
        Path area = ROOT.resolve("held");
        if (!Files.isDirectory(area)) {
            return 0;
        }
        try (Stream<Path> all = Files.walk(area)) {
            return all.filter(Files::isRegularFile).count();
        }
    }

    @Test
    void theOperatorLetsOneRunPassByTypingTheNumberOfFilesItWillHold() throws Exception {
        // The daily task refuses: the database has no screenshot row at all.
        maintenance.daily();
        assertThat(unknown).allSatisfy(file -> assertThat(file).exists());

        Ran ran = run("3\n");

        assertThat(ran.exit()).as(ran.printed()).isZero();
        assertThat(ran.printed()).contains("this database does not know: 3").contains("no screenshot row at all").contains("Held: 3");
        assertThat(unknown).as("held, not deleted").allSatisfy(file -> assertThat(file).doesNotExist());
        assertThat(heldFiles()).isEqualTo(3);
        // Recorded as the operator's own act.
        assertThat(jdbc.sql("""
                select actor_operator || ' ' || outcome || ' ' || (details ->> 'held') || ' ' || (details ->> 'override')
                  from audit_event where event_type = 'donation.evidence_sweep' order by id desc limit 1
                """).query(String.class).single()).isEqualTo("test-operator success 3 true");
        assertThat(ran.printed()).as("no file name on the terminal either").doesNotContain(".png");
    }

    @Test
    void anythingButTheExactNumberStopsTheCommandAndChangesNothing() throws Exception {
        for (String typed : List.of("yes\n", "2\n", "\n", "")) {
            Ran ran = run(typed);
            assertThat(ran.exit()).as(typed).isEqualTo(1);
            assertThat(ran.printed()).contains("Stopped. Nothing was changed.");
        }
        assertThat(unknown).allSatisfy(file -> assertThat(file).exists());
        assertThat(heldFiles()).isZero();
        assertThat(count("select count(*) from audit_event where event_type = 'donation.evidence_sweep'")).isZero();
    }
}
