package org.apvgakasinay.identity.internal;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.apvgakasinay.audit.AuditService.Outcome;
import org.apvgakasinay.identity.StaffAccess;
import org.apvgakasinay.media.MediaPath;
import org.apvgakasinay.media.PictureDecoder;
import org.apvgakasinay.media.PictureEncoding;
import org.apvgakasinay.media.StoredFiles;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.ApiOperation;
import org.apvgakasinay.shared.DatabaseUnavailable;
import org.apvgakasinay.shared.Timestamps;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The profile picture of the signed-in person (contract/donor-accounts.md 6): read its settings
 * and its stored copy, upload or replace it, describe it and choose whether it is shown, remove
 * it; and remove it inside another operation's transaction, for an account deletion (5) or for
 * the super administrator (6.5).
 *
 * <p>As for the team's photos: the picture is read from the request, decoded and written to the
 * storage service while no transaction is open, and only then is the transaction opened that
 * makes it the account's picture. Every change re-reads the account under a shared lock first
 * (I&S 6.3), so it either committed before a deletion or is refused after it. The audit record of
 * a change is written in its transaction.
 */
@Component
public class PictureService {

    private static final Logger LOG = LoggerFactory.getLogger(PictureService.class);

    static final String PERMISSION = "account.picture";
    /** Stored to fit 256 by 256; at least 128 pixels on the shorter side as sent (owner question 5c, approved). */
    static final int SIDE = 256;
    static final int MIN_SIDE = 128;

    private static final SecureRandom RANDOM = new SecureRandom();

    /** The answer of the picture operations, exactly the contract's {@code ProfilePicture}. */
    public record View(String format, int width, int height, long bytes, String uploadedAt, Description description, boolean shown, String url) {

        @Override
        public String toString() {
            return "ProfilePicture[not shown]";
        }
    }

    /** The contract's {@code PictureDescription}. */
    public record Description(String text, String language) {

        @Override
        public String toString() {
            return "Description[not shown]";
        }
    }

    /** The stored copy, for the person's own screen. */
    public record Stored(byte[] bytes, String format) {

        @Override
        public String toString() {
            return "Stored[not shown]";
        }
    }

    private final PictureRepository pictures;
    private final PictureStore store;
    private final PictureSettings settings;
    private final StaffAccess accounts;
    private final PictureDecoder decoder;
    private final Audit audit;
    private final IdentityClock clock;
    private final TransactionTemplate transaction;
    private final TransactionTemplate reading;

    PictureService(PictureRepository pictures, PictureStore store, PictureSettings settings, StaffAccess accounts, PictureDecoder decoder,
                   Audit audit, IdentityClock clock, PlatformTransactionManager transactions) {
        this.pictures = pictures;
        this.store = store;
        this.settings = settings;
        this.accounts = accounts;
        this.decoder = decoder;
        this.audit = audit;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactions);
        this.reading = new TransactionTemplate(transactions);
        this.reading.setReadOnly(true);
    }

    static ApiException notFound() {
        return ApiException.of(HttpStatus.NOT_FOUND, "picture_not_found", "No picture");
    }

    private static ApiException invalid() {
        return ApiException.of(HttpStatus.BAD_REQUEST, "picture_invalid", "The picture is not a JPEG or PNG that can be used");
    }

    private static ApiException unavailable(long retryAfter) {
        return ApiException.of(HttpStatus.SERVICE_UNAVAILABLE, "unavailable", "Service unavailable").header("Retry-After", String.valueOf(retryAfter));
    }

    private static Caller caller(ApiCaller api) {
        return new Caller(api.address(), api.requestId());
    }

    // ------------------------------------------------------------------ reads

    // A read takes the session's account as step 6 found it, from the database, at the start of
    // this request (I&S 6.3: a read whose check ran before a change may finish under the old state).

    public View get(ApiCaller caller) {
        return reading.execute(status -> view(pictures.find(caller.accountId()).orElseThrow(PictureService::notFound)));
    }

    public Stored file(ApiCaller caller) {
        PictureRepository.Picture picture = reading.execute(status -> pictures.find(caller.accountId()).orElseThrow(PictureService::notFound));
        // Read once the transaction has given its connection back.
        byte[] bytes = store.available() ? store.read(picture.storageKey()).orElse(null) : null;
        if (bytes == null) {
            throw notFound();
        }
        return new Stored(bytes, picture.format());
    }

    // ------------------------------------------------------------------ changes

    /**
     * Uploads the person's picture, or replaces it (6.1). A new picture always starts not shown and
     * without a description; a replaced picture's public address is retired in the same
     * transaction.
     */
    public View upload(InputStream body, ApiCaller caller) throws IOException {
        if (!store.available()) {
            throw unavailable(600);
        }
        // Only now is the body read, and never past the limit.
        byte[] sent = body.readNBytes(ApiOperation.IMAGE_MAX_BYTES + 1);
        if (sent.length > ApiOperation.IMAGE_MAX_BYTES) {
            throw ApiException.of(HttpStatus.PAYLOAD_TOO_LARGE, "payload_too_large", "Picture too large");
        }
        if (reading.execute(status -> pictures.totalBytes()) + SIDE * SIDE * 4L > settings.maxTotalBytes()) {
            // The bound on all pictures together (6.4): checked before a picture is decoded.
            audit.event("account.picture_refused", Outcome.REFUSED, caller.accountId(), caller(caller), Map.of("reason", "storage_full"));
            throw unavailable(3600);
        }
        PictureEncoding.Encoded picture;
        try {
            picture = decoder.reencode(sent, SIDE, MIN_SIDE);
        } catch (PictureDecoder.Busy busy) {
            throw unavailable(5);
        } catch (PictureEncoding.Invalid notUsable) {
            audit.event("account.picture_refused", Outcome.REFUSED, caller.accountId(), caller(caller), Map.of("reason", "content"));
            throw invalid();
        }

        String key = StoredFiles.newKey(picture.format());
        // From before the file exists until its row is committed or given up, the sweep leaves this key alone.
        store.attaching(key);
        try {
            store.write(key, picture.bytes());
            Uploaded uploaded;
            try {
                uploaded = transaction.execute(status -> attach(key, picture, caller));
            } catch (RuntimeException failure) {
                // When the connection was lost during the commit, nobody can say whether the row is
                // stored: the file is kept, and if the row is not there the sweep removes it.
                if (!DatabaseUnavailable.commitOutcomeUnknown(failure)) {
                    store.delete(key);
                }
                throw failure;
            }
            removeFile(uploaded.previousKey());
            return uploaded.view();
        } finally {
            store.attached(key);
        }
    }

    private record Uploaded(View view, String previousKey) {

        @Override
        public String toString() {
            return "Uploaded[not shown]";
        }
    }

    private Uploaded attach(String key, PictureEncoding.Encoded picture, ApiCaller caller) {
        StaffAccess.Actor account = accounts.require(caller, PERMISSION);
        Instant now = clock.now();
        PictureRepository.Picture previous = pictures.lock(account.id()).orElse(null);
        if (previous != null) {
            if (previous.publicToken() != null) {
                pictures.retire(previous.publicToken(), now);
            }
            pictures.discard(previous.storageKey(), now);
        }
        byte[] sha256 = sha256(picture.bytes());
        pictures.store(account.id(), key, picture.format(), picture.width(), picture.height(), picture.bytes().length, sha256, now);
        Map<String, String> details = new LinkedHashMap<>();
        details.put("format", picture.format());
        details.put("width", String.valueOf(picture.width()));
        details.put("height", String.valueOf(picture.height()));
        details.put("bytes", String.valueOf(picture.bytes().length));
        details.put("sha256", HexFormat.of().formatHex(sha256));
        details.put("replaced", String.valueOf(previous != null));
        audit.eventWithin("account.picture_uploaded", Outcome.SUCCESS, account.id(), caller(caller), details);
        return new Uploaded(view(pictures.find(account.id()).orElseThrow()), previous == null ? null : previous.storageKey());
    }

    /**
     * Describes the picture and chooses whether it is shown (6.2). Showing it issues a new public
     * address when it was not shown; hiding it retires its address at once.
     *
     * @param description null to remove it, which is only possible while the picture is not shown
     */
    public View settings(boolean shown, Description description, ApiCaller caller) {
        return transaction.execute(status -> {
            StaffAccess.Actor account = accounts.require(caller, PERMISSION);
            Instant now = clock.now();
            PictureRepository.Picture picture = pictures.lock(account.id()).orElseThrow(PictureService::notFound);
            boolean wasShown = picture.publicToken() != null;
            String token = picture.publicToken();
            Instant shownAt = picture.shownAt();
            if (shown && !wasShown) {
                token = newToken();
                pictures.issue(token, now);
                shownAt = now;
            } else if (!shown && wasShown) {
                pictures.retire(token, now);
                token = null;
                shownAt = null;
            }
            pictures.settings(account.id(), description == null ? null : description.text(), description == null ? null : description.language(),
                    shownAt, token);
            Map<String, String> details = new LinkedHashMap<>();
            details.put("shown_from", String.valueOf(wasShown));
            details.put("shown_to", String.valueOf(shown));
            details.put("description_language", description == null ? "none" : description.language());
            audit.eventWithin("account.picture_settings_changed", Outcome.SUCCESS, account.id(), caller(caller), details);
            return view(pictures.find(account.id()).orElseThrow());
        });
    }

    /** Removes the person's picture. A shown one stops answering at once. */
    public void delete(ApiCaller caller) {
        String key = transaction.execute(status -> {
            StaffAccess.Actor account = accounts.require(caller, PERMISSION);
            String discarded = discardWithin(account.id(), clock.now()).orElseThrow(PictureService::notFound);
            audit.eventWithin("account.picture_removed", Outcome.SUCCESS, account.id(), caller(caller), Map.of("by", "account"));
            return discarded;
        });
        removeFile(key);
    }

    /**
     * Inside the caller's transaction: removes the account's picture, retiring its public address,
     * and names its file to be removed. Empty when the account has no picture.
     *
     * @return the storage key of the file to delete once the transaction has committed ({@link #removeFile})
     */
    public Optional<String> discardWithin(long accountId, Instant now) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("a picture is removed inside the transaction of what removes it");
        }
        PictureRepository.Picture picture = pictures.lock(accountId).orElse(null);
        if (picture == null) {
            return Optional.empty();
        }
        if (picture.publicToken() != null) {
            pictures.retire(picture.publicToken(), now);
        }
        pictures.discard(picture.storageKey(), now);
        pictures.delete(accountId);
        return Optional.of(picture.storageKey());
    }

    /** Removes a file whose row is gone, once that has committed. If it cannot be removed now, the sweep removes it. */
    public void removeFile(String storageKey) {
        if (storageKey == null || !store.available()) {
            return;
        }
        try {
            store.delete(storageKey);
        } catch (RuntimeException failure) {
            LOG.warn("A profile picture that is no longer used could not be removed now; the daily sweep removes it: {}",
                    failure.getClass().getSimpleName());
        }
    }

    // ------------------------------------------------------------------ the rest

    static View view(PictureRepository.Picture picture) {
        return new View(picture.format(), picture.width(), picture.height(), picture.bytes(), Timestamps.format(picture.uploadedAt()),
                picture.description() == null ? null : new Description(picture.description(), picture.descriptionLanguage()),
                picture.publicToken() != null, url(picture.publicToken(), picture.format()));
    }

    static String url(String token, String format) {
        return MediaPath.of(token, extension(format), MediaPath.THUMBNAIL);
    }

    static String extension(String format) {
        return format.equals("jpeg") ? "jpg" : "png";
    }

    /** A new public token: 128 random bits, never one that was issued before (M&P section 4). */
    private String newToken() {
        while (true) {
            byte[] bytes = new byte[16];
            RANDOM.nextBytes(bytes);
            String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            if (!pictures.tokenEverIssued(token)) {
                return token;
            }
        }
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
