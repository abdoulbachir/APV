package org.apvgakasinay.siteadmin.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Optional;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.apvgakasinay.identity.DerivedKeys;
import org.springframework.stereotype.Component;

/**
 * The cursor of the audit log's "Older" (contract/site-administration.md 3.1): it carries the
 * number of the search's {@code audit.searched} record and of the last event shown, and a
 * signature over those two numbers, the account that searched and the filters as checked (the
 * address lower-cased). Never the filters themselves. The key is the site's hash key under a
 * label of its own, as the tracking code and the upload token use (DL 3.6): no new secret.
 */
@Component
public class AuditCursors {

    /** Where a recorded search's next page starts. */
    public record Position(long search, long lastShown) {
    }

    private static final Pattern NUMBERS = Pattern.compile("^([1-9][0-9]{0,17}):([1-9][0-9]{0,17})$");
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private final byte[] key;

    AuditCursors(DerivedKeys keys) {
        this.key = keys.derive("apv/site-admin/audit-cursor/v1");
    }

    public String issue(Position position, long account, String filters) {
        return cursor(position.search() + ":" + position.lastShown(), account, filters);
    }

    private String cursor(String numbers, long account, String filters) {
        return ENCODER.encodeToString(numbers.getBytes(StandardCharsets.UTF_8)) + "." + ENCODER.encodeToString(signature(numbers, account, filters));
    }

    /** The position a cursor names, when this server issued it for this account and these filters; empty otherwise. */
    public Optional<Position> verify(String cursor, long account, String filters) {
        int dot = cursor.indexOf('.');
        if (dot <= 0 || dot != cursor.lastIndexOf('.')) {
            return Optional.empty();
        }
        String numbers;
        try {
            numbers = new String(DECODER.decode(cursor.substring(0, dot)), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException notBase64) {
            return Optional.empty();
        }
        var matched = NUMBERS.matcher(numbers);
        if (!matched.matches()) {
            return Optional.empty();
        }
        // Only the cursor exactly as issued (SI: a cursor this server did not give is refused). The
        // last character of a part can carry bits that no byte uses, and the decoder ignores them, so
        // one cursor has other spellings that decode alike: the numbers and the signature are issued
        // again and the whole text compared, in constant time, never the decoded bytes alone.
        byte[] issued = cursor(numbers, account, filters).getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(issued, cursor.getBytes(StandardCharsets.UTF_8))) {
            return Optional.empty();
        }
        return Optional.of(new Position(Long.parseLong(matched.group(1)), Long.parseLong(matched.group(2))));
    }

    private byte[] signature(String numbers, long account, String filters) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(("v1|" + numbers + "|" + account + "|" + filters).getBytes(StandardCharsets.UTF_8));
        } catch (java.security.GeneralSecurityException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
