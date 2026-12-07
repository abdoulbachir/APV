package org.apvgakasinay.siteadmin.internal;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.OptionalLong;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.apvgakasinay.identity.DerivedKeys;
import org.apvgakasinay.shared.AddressLimiter;
import org.apvgakasinay.shared.RequestWork;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The per-address counters of the contact form (contract/site-administration.md 4.3), counted at
 * step 5 before the body is read, so every attempt counts, a refused one included (D12): 3 in a
 * clock hour and 10 in a UTC day, fixed windows of the counters (DL 12.2). Keyed hashes of the
 * client address, never the address, in a table of their own whose rows are kept 25 hours after
 * they last counted. A refusal waits until its window ends, and says so in at most 60 minutes.
 *
 * <p>It also counts, per clock hour, the refusals of the site bound, so that one audit record an
 * hour says the form is paused (4.3, as the brakes of DL 12.3).
 */
@Component
public class ContactLimiter implements AddressLimiter {

    /** The name {@code ApiOperation.limit} uses for {@code POST /contact}. */
    public static final String LIMIT = "contact";

    static final String HOUR = "contact.address.hour";
    static final String DAY = "contact.address.day";
    static final String PAUSED = "contact.paused";

    /** Counter rows not counted for this long can never matter again: the longest window is a day (B1). */
    static final Duration RETENTION = Duration.ofHours(25);

    private final JdbcClient jdbc;
    private final SiteAdminClock clock;
    private final ContactSettings settings;
    private final TransactionTemplate transaction;
    private final byte[] key;

    ContactLimiter(JdbcClient jdbc, SiteAdminClock clock, ContactSettings settings, PlatformTransactionManager transactions, DerivedKeys keys) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.settings = settings;
        this.transaction = new TransactionTemplate(transactions);
        this.key = keys.derive("apv/site-admin/contact-throttle/v1");
    }

    @Override
    public OptionalLong count(String limit, String clientAddress) {
        if (!LIMIT.equals(limit)) {
            return OptionalLong.empty();
        }
        return OptionalLong.of(alone(() -> counted(clientAddress)));
    }

    private long counted(String clientAddress) {
        Instant now = clock.now();
        byte[] hash = hash("address|" + clientAddress);
        // One address at a time, on every instance: two counters advanced together.
        jdbc.sql("select pg_advisory_xact_lock(:lock)").param("lock", ByteBuffer.wrap(hash).getLong()).query((rs, row) -> 0).list();
        Duration hour = Duration.ofHours(1);
        Duration day = Duration.ofDays(1);
        Instant hourStart = windowStart(now, hour);
        Instant dayStart = windowStart(now, day);
        int inHour = increment(HOUR, hash, hourStart);
        int inDay = increment(DAY, hash, dayStart);
        long wait = 0;
        if (inHour > settings.perAddressPerHour()) {
            wait = Math.max(wait, Duration.between(now, hourStart.plus(hour)).toSeconds());
        }
        if (inDay > settings.perAddressPerDay()) {
            // Refused until the UTC day ends, said an hour at a time (B1).
            wait = Math.max(wait, Math.min(3600, Duration.between(now, dayStart.plus(day)).toSeconds()));
        }
        return wait == 0 ? 0 : Math.max(1, Math.min(3600, wait));
    }

    /**
     * Counts one refusal of the site bound in the current clock hour, in a transaction of its own;
     * true for the first of the hour, which is the one the audit log records.
     */
    boolean firstPauseOfTheHour() {
        return alone(() -> increment(PAUSED, hash("site"), windowStart(clock.now(), Duration.ofHours(1))) == 1);
    }

    /** Removes counter rows that have not counted for 25 hours, a bounded number per call. */
    int removeExpired(int atMost) {
        return alone(() -> jdbc.sql("""
                        delete from contact_throttle
                         where ctid in (select ctid from contact_throttle where counted_at < :before limit :atMost)
                        """)
                .param("before", Timestamp.from(clock.now().minus(RETENTION))).param("atMost", atMost).update());
    }

    private int increment(String scope, byte[] hash, Instant windowStart) {
        return jdbc.sql("""
                        insert into contact_throttle (scope, key_hash, window_start, attempts, counted_at)
                        values (:scope, :key, :window, 1, :now)
                        on conflict (scope, key_hash, window_start)
                        do update set attempts = contact_throttle.attempts + 1, counted_at = excluded.counted_at
                        returning attempts
                        """)
                .param("scope", scope).param("key", hash).param("window", Timestamp.from(windowStart)).param("now", Timestamp.from(clock.now()))
                .query(Integer.class).single();
    }

    /** Fixed windows aligned on the epoch: the clock hour, and the UTC day. */
    private static Instant windowStart(Instant now, Duration window) {
        long seconds = window.toSeconds();
        return Instant.ofEpochSecond(Math.floorDiv(now.getEpochSecond(), seconds) * seconds);
    }

    private byte[] hash(String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (java.security.GeneralSecurityException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** Runs the work in a transaction of its own, which there must be no other transaction around. */
    private <T> T alone(java.util.function.Supplier<T> work) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("a counter is never advanced from inside another transaction");
        }
        return transaction.execute(status -> {
            // A counted attempt is not something the request did (shared/RequestWork).
            RequestWork.thisTransactionOnlyCounts();
            return work.get();
        });
    }
}
