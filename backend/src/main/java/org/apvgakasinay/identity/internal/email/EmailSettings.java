package org.apvgakasinay.identity.internal.email;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * The email settings of contract/email.md 2.1, read once at start-up, with the rules that refuse
 * a start: an incomplete configuration with email on, an origin that is not HTTPS outside the
 * dev and test profiles, a missing or malformed outbox key, the SMTP library's debug output, and
 * a development-only trusted certificate in production. A refusal names the setting, never its
 * value.
 *
 * <p>In the dev and test profiles email is on by default and points at the local mail catcher
 * (2.1): sign-up is closed whenever email is off, in every profile.
 */
@Component
public class EmailSettings {

    /** One outbox key: its identifier (a short fingerprint, never the key) and the key itself. */
    public record OutboxKey(String id, byte[] key) {

        /** Never the key. */
        @Override
        public String toString() {
            return "OutboxKey[not shown]";
        }
    }

    private static final SecureRandom RANDOM = new SecureRandom();

    private final boolean development;
    private final boolean enabled;
    private final String host;
    private final int port;
    private final String username;
    private final String token;
    private final String fromAddress;
    private final String fromName;
    private final String replyTo;
    private final String publicOrigin;
    private final int maxPerHour;
    private final int maxPerDay;
    private final Path trustedCertificate;
    private final OutboxKey currentKey;
    private final Map<String, OutboxKey> keys;
    private final int connectTimeoutMillis;
    private final int readTimeoutMillis;
    private final Duration runBudget;

    public EmailSettings(Environment environment) {
        Set<String> profiles = Set.of(environment.getActiveProfiles());
        this.development = profiles.contains("dev") || profiles.contains("test");
        if ("true".equalsIgnoreCase(System.getProperty("mail.debug")) || environment.getProperty("mail.debug", Boolean.class, false)) {
            // Jakarta Mail's debug output prints the whole SMTP conversation: the token and every message (2.1).
            throw new IllegalStateException("mail.debug must not be switched on: it would print the SMTP token and every message.");
        }
        this.enabled = environment.getProperty("apv.email.enabled", Boolean.class, development);
        this.host = environment.getProperty("apv.email.smtp.host", "").strip();
        this.port = environment.getProperty("apv.email.smtp.port", Integer.class, 587);
        this.username = environment.getProperty("apv.email.smtp.username", "").strip();
        this.token = environment.getProperty("apv.email.smtp.token", "");
        this.fromAddress = environment.getProperty("apv.email.from-address", "").strip();
        this.fromName = environment.getProperty("apv.email.from-name", "APV-GAKASINAY").strip();
        this.replyTo = environment.getProperty("apv.email.reply-to", "").strip();
        this.publicOrigin = environment.getProperty("apv.email.public-origin", "").strip();
        this.maxPerHour = environment.getProperty("apv.email.max-per-hour", Integer.class, 200);
        // The daily limit beside the hourly one (contract/case-administration.md 12.7), set below the provider's real figures.
        this.maxPerDay = environment.getProperty("apv.email.max-per-day", Integer.class, 1000);
        this.connectTimeoutMillis = environment.getProperty("apv.email.smtp.connect-timeout-millis", Integer.class, 10_000);
        this.readTimeoutMillis = environment.getProperty("apv.email.smtp.read-timeout-millis", Integer.class, 30_000);
        // How long one run of the worker may go on taking rows (E3 of the email review): a mail server that hangs
        // costs at most this and one attempt's timeouts, never the whole batch.
        this.runBudget = duration(environment.getProperty("apv.email.worker-run-budget", "PT1M").strip(), "apv.email.worker-run-budget");
        String trusted = environment.getProperty("apv.email.smtp.trusted-certificate", "").strip();
        this.trustedCertificate = trusted.isEmpty() ? null : Path.of(trusted);

        if (runBudget.isNegative() || runBudget.isZero()) {
            throw new IllegalStateException("apv.email.worker-run-budget must be positive.");
        }
        if (maxPerHour < 1) {
            throw new IllegalStateException("apv.email.max-per-hour must be at least 1.");
        }
        if (maxPerDay < 1) {
            throw new IllegalStateException("apv.email.max-per-day must be at least 1.");
        }
        if (trustedCertificate != null && !development) {
            // A certificate trusted instead of the public ones is for the local mail catcher only.
            throw new IllegalStateException("apv.email.smtp.trusted-certificate is allowed in the dev and test profiles only.");
        }

        String current = environment.getProperty("apv.email.outbox-key", "").strip();
        String previous = environment.getProperty("apv.email.outbox-previous-keys", "").strip();
        Map<String, OutboxKey> known = new LinkedHashMap<>();
        OutboxKey currentKey = null;
        if (!current.isEmpty()) {
            currentKey = key("APV_EMAIL_OUTBOX_KEY", current);
        } else if (enabled) {
            if (!development) {
                throw new IllegalStateException("APV_EMAIL_OUTBOX_KEY must be set when email is on (32 random bytes, Base64). It is generated only in the dev and test profiles.");
            }
            // Development only: a key that lives as long as this process. Unsent messages do not survive a restart.
            byte[] generated = new byte[32];
            RANDOM.nextBytes(generated);
            currentKey = new OutboxKey(fingerprint(generated), generated);
        }
        if (currentKey != null) {
            known.put(currentKey.id(), currentKey);
        }
        for (String value : previous.split(",")) {
            if (!value.isBlank()) {
                OutboxKey old = key("APV_EMAIL_OUTBOX_PREVIOUS_KEYS", value.strip());
                known.putIfAbsent(old.id(), old);
            }
        }
        this.currentKey = currentKey;
        this.keys = Map.copyOf(known);

        if (enabled) {
            List<String> missing = new ArrayList<>();
            if (host.isEmpty()) {
                missing.add("APV_SMTP_HOST");
            }
            if (username.isEmpty()) {
                missing.add("APV_SMTP_USERNAME");
            }
            if (token.isEmpty()) {
                missing.add("APV_SMTP_TOKEN");
            }
            if (fromAddress.isEmpty()) {
                missing.add("APV_EMAIL_FROM");
            }
            if (replyTo.isEmpty()) {
                missing.add("APV_EMAIL_REPLY_TO");
            }
            if (publicOrigin.isEmpty()) {
                missing.add("APV_PUBLIC_ORIGIN");
            }
            if (!missing.isEmpty()) {
                throw new IllegalStateException("Email is on but these settings are missing: " + String.join(", ", missing) + ".");
            }
            if (port < 1 || port > 65535) {
                throw new IllegalStateException("apv.email.smtp.port is not a port number.");
            }
            checkOrigin(publicOrigin, development);
            if (trustedCertificate != null && !Files.isReadable(trustedCertificate)) {
                throw new IllegalStateException("apv.email.smtp.trusted-certificate names a file that cannot be read.");
            }
        }
    }

    /**
     * True when email is fully configured for production (contract/email.md 2.4): every setting
     * of 2.1 present, the origin HTTPS, an outbox key. Public sign-up may be opened in production
     * only then. Read from the environment, so the identity settings can ask before this class exists.
     */
    public static boolean completeForProduction(Environment environment) {
        if (!environment.getProperty("apv.email.enabled", Boolean.class, false)) {
            return false;
        }
        for (String name : List.of("apv.email.smtp.host", "apv.email.smtp.username", "apv.email.smtp.token", "apv.email.from-address",
                "apv.email.reply-to", "apv.email.public-origin", "apv.email.outbox-key")) {
            if (environment.getProperty(name, "").isBlank()) {
                return false;
            }
        }
        return environment.getProperty("apv.email.public-origin", "").strip().startsWith("https://");
    }

    private static void checkOrigin(String origin, boolean development) {
        URI uri;
        try {
            uri = new URI(origin);
        } catch (java.net.URISyntaxException invalid) {
            throw new IllegalStateException("APV_PUBLIC_ORIGIN is not an origin.");
        }
        boolean shape = uri.getScheme() != null && uri.getHost() != null && uri.getUserInfo() == null
                && (uri.getRawPath() == null || uri.getRawPath().isEmpty()) && uri.getRawQuery() == null && uri.getRawFragment() == null;
        if (!shape || !(uri.getScheme().equals("https") || uri.getScheme().equals("http"))) {
            throw new IllegalStateException("APV_PUBLIC_ORIGIN must be a scheme, a host and an optional port, nothing else.");
        }
        if (!development && !uri.getScheme().equals("https")) {
            throw new IllegalStateException("APV_PUBLIC_ORIGIN must be HTTPS outside the dev and test profiles.");
        }
    }

    private static OutboxKey key(String name, String value) {
        byte[] key;
        try {
            key = Base64.getDecoder().decode(value);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalStateException(name + " is not valid Base64.");
        }
        if (key.length != 32) {
            throw new IllegalStateException(name + " must be exactly 32 bytes, Base64-encoded.");
        }
        return new OutboxKey(fingerprint(key), key);
    }

    /** A short identifier for a key: the first 8 bytes of its SHA-256, in hex. Says nothing usable about the key. */
    static String fingerprint(byte[] key) {
        try {
            return HexFormat.of().formatHex(Arrays.copyOf(MessageDigest.getInstance("SHA-256").digest(key), 8));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public boolean development() {
        return development;
    }

    public boolean enabled() {
        return enabled;
    }

    public String host() {
        return host;
    }

    public int port() {
        return port;
    }

    public String username() {
        return username;
    }

    String token() {
        return token;
    }

    public String fromAddress() {
        return fromAddress;
    }

    public String fromName() {
        return fromName;
    }

    public String replyTo() {
        return replyTo;
    }

    /** The configured public origin, with no trailing slash. Every link in every email starts with it. */
    public String publicOrigin() {
        return publicOrigin.endsWith("/") ? publicOrigin.substring(0, publicOrigin.length() - 1) : publicOrigin;
    }

    public int maxPerHour() {
        return maxPerHour;
    }

    /**
     * How many sign-up emails (class 3) may be handed over in one hour (contract/email.md 2.3,
     * 0.8.4): half of {@link #maxPerHour()}, rounded down, never below one.
     */
    public int signupShare() {
        return Math.max(1, maxPerHour / 2);
    }

    /** Messages handed to the mail server in any 24 hours, every class together (CA 12.7). */
    public int maxPerDay() {
        return maxPerDay;
    }

    /**
     * The shares of classes 3 and 4 together, and of class 4 alone, in a window whose limit is
     * {@code limit} (CA 12.7): half, and half of that, each rounded down and never below one.
     */
    public static int sharedHalf(int limit) {
        return Math.max(1, limit / 2);
    }

    public static int announcementQuarter(int limit) {
        return Math.max(1, sharedHalf(limit) / 2);
    }

    private static Duration duration(String value, String name) {
        try {
            return Duration.parse(value);
        } catch (java.time.format.DateTimeParseException wrong) {
            throw new IllegalStateException(name + " is not a duration such as PT1M.");
        }
    }

    /** How long one worker run may go on taking rows. */
    public Duration runBudget() {
        return runBudget;
    }

    /**
     * How long a row stays claimed by the send in progress: longer than any one SMTP conversation
     * can take with the configured timeouts. A claim that lapses (the process stopped mid-send)
     * lets the row be tried again.
     */
    public Duration sendingLease() {
        return Duration.ofMillis(connectTimeoutMillis + 6L * readTimeoutMillis).plusMinutes(1);
    }

    Path trustedCertificate() {
        return trustedCertificate;
    }

    int connectTimeoutMillis() {
        return connectTimeoutMillis;
    }

    int readTimeoutMillis() {
        return readTimeoutMillis;
    }

    OutboxKey currentKey() {
        return currentKey;
    }

    /** The key a row names, or null when it is no longer configured. */
    OutboxKey key(String id) {
        return keys.get(id);
    }

    /** The identifiers of every configured key, the current one first. */
    public List<String> keyIds() {
        List<String> ids = new ArrayList<>();
        if (currentKey != null) {
            ids.add(currentKey.id());
        }
        keys.keySet().stream().filter(id -> currentKey == null || !id.equals(currentKey.id())).forEach(ids::add);
        return ids;
    }
}
