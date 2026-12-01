package org.apvgakasinay.support;

import java.nio.file.Path;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * One local mail catcher (Mailpit), started once by Testcontainers and shared by the integration
 * tests (contract/email.md 2.1). It requires STARTTLS with the certificate of backend/dev/mailpit,
 * which the application trusts in the test profile only, so the tests run the production code
 * path. It accepts any credentials: no real token is ever used.
 */
public final class SharedMailpit {

    static final Path CERTIFICATE = Path.of("dev/mailpit/local-catcher-cert.pem");
    static final Path KEY = Path.of("dev/mailpit/local-catcher-key.pem");

    @SuppressWarnings("resource")
    private static final GenericContainer<?> MAILPIT =
            new GenericContainer<>(DockerImageName.parse(System.getProperty("apv.mailpit.image", "axllent/mailpit:v1.20.0")))
                    .withExposedPorts(1025, 8025)
                    .withCopyFileToContainer(MountableFile.forHostPath(CERTIFICATE), "/certs/cert.pem")
                    .withCopyFileToContainer(MountableFile.forHostPath(KEY), "/certs/key.pem")
                    .withEnv("MP_SMTP_TLS_CERT", "/certs/cert.pem")
                    .withEnv("MP_SMTP_TLS_KEY", "/certs/key.pem")
                    .withEnv("MP_SMTP_REQUIRE_STARTTLS", "true")
                    .withEnv("MP_SMTP_AUTH_ACCEPT_ANY", "true")
                    .withEnv("MP_MAX_MESSAGES", "20000")
                    .waitingFor(Wait.forHttp("/api/v1/info").forPort(8025));

    static {
        MAILPIT.start();
    }

    private SharedMailpit() {
    }

    public static void register(DynamicPropertyRegistry registry) {
        registry.add("apv.email.smtp.host", MAILPIT::getHost);
        registry.add("apv.email.smtp.port", () -> MAILPIT.getMappedPort(1025));
    }

    /** The catcher's HTTP API, for reading what was sent. */
    public static String api() {
        return "http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(8025);
    }
}
