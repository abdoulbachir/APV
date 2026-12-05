package org.apvgakasinay.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** One real PostgreSQL, started once by Testcontainers and shared by the integration tests. */
public final class SharedPostgres {

    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(System.getProperty("apv.postgres.image", "postgres:18.7"))
                    // The test database is explicitly marked disposable when it is created.
                    .withInitScript("disposable-database.sql")
                    // Every cached application context keeps a pool of ten connections, and the run caches several
                    // (one per set of test properties): 100, PostgreSQL's default, was nearly all used before milestone 7
                    // added one more. fsync stays off, as Testcontainers starts it.
                    .withCommand("postgres", "-c", "fsync=off", "-c", "max_connections=300");

    static {
        POSTGRES.start();
    }

    private SharedPostgres() {
    }

    public static void register(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        // The container is disposable, so the destructive fixture loader may use it wherever it runs.
        registry.add("apv.fixtures.allowed-hosts", () -> "localhost,127.0.0.1,[::1]," + POSTGRES.getHost());
        registry.add("apv.media.dev-root", () -> TestMedia.root().toString());
        // Screenshots of test gifts go to a directory of their own, and the daily retention task
        // never runs by itself during the tests: the tests that cover it call it.
        registry.add("apv.donations.evidence-root", () -> EVIDENCE.toString());
        registry.add("apv.donations.retention-initial-delay", () -> "PT24H");
        // The same for the team's photos and their daily sweep.
        registry.add("apv.team.photo-root", () -> TEAM_PHOTOS.toString());
        registry.add("apv.team.sweep-initial-delay", () -> "PT24H");
        // And for the profile pictures (contract/donor-accounts.md 6).
        registry.add("apv.identity.picture-root", () -> PROFILE_PICTURES.toString());
        registry.add("apv.identity.picture-sweep-initial-delay", () -> "PT24H");
        // And for case pictures (contract/case-administration.md 8); the case sweep waits a day.
        registry.add("apv.cases.picture-root", () -> CASE_PICTURES.toString());
        registry.add("apv.cases.sweep-initial-delay", () -> "PT24H");
        // Every integration test sends email to the one local mail catcher (contract/email.md 2.1).
        SharedMailpit.register(registry);
    }

    private static final java.nio.file.Path PROFILE_PICTURES = directory("apv-test-profile-pictures");
    private static final java.nio.file.Path CASE_PICTURES = directory("apv-test-case-pictures");

    /** The directory the application stores case pictures in during the tests. */
    public static java.nio.file.Path casePictureRoot() {
        return CASE_PICTURES;
    }

    /** The directory the application stores profile pictures in during the tests. */
    public static java.nio.file.Path profilePictureRoot() {
        return PROFILE_PICTURES;
    }

    private static final java.nio.file.Path TEAM_PHOTOS = directory("apv-test-team-photos");

    /** The directory the application stores the team's photos in during the tests. */
    public static java.nio.file.Path teamPhotoRoot() {
        return TEAM_PHOTOS;
    }

    private static java.nio.file.Path directory(String prefix) {
        try {
            return java.nio.file.Files.createTempDirectory(prefix);
        } catch (java.io.IOException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static final java.nio.file.Path EVIDENCE = evidenceDirectory();

    /** The private directory the application stores test screenshots in. */
    public static java.nio.file.Path evidenceRoot() {
        return EVIDENCE;
    }

    private static java.nio.file.Path evidenceDirectory() {
        try {
            return java.nio.file.Files.createTempDirectory("apv-test-evidence");
        } catch (java.io.IOException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
