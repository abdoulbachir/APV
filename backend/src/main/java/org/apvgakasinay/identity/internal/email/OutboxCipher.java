package org.apvgakasinay.identity.internal.email;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * Encrypts what an outbox row holds until it is sent: the recipient address and the rendered
 * message (contract/email.md 2.2), with AES-256-GCM under the outbox key, which is its own
 * secret and shared with no other use (2.1). Each sealed value starts with a random nonce; the
 * row names the key by its identifier, so a key can be replaced while rows wait (rotation).
 */
@Component
public class OutboxCipher {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final byte[] CONTEXT = "apv/email-outbox/v1".getBytes(StandardCharsets.UTF_8);

    /**
     * A message as rendered when it was queued. {@code listUnsubscribe} is empty when the message
     * has none. {@code replyTo} is the message's own Reply-To, or null for the configured one: only
     * the organisers' copy of a contact message has its own, the sender's address
     * (contract/site-administration.md 4.5), sealed with the rest.
     */
    public record Rendered(String language, String subject, String text, String html, String listUnsubscribe, byte[] picture,
                           String pictureType, String replyTo) {

        /** A message with no picture attached. */
        public Rendered(String language, String subject, String text, String html, String listUnsubscribe) {
            this(language, subject, text, html, listUnsubscribe, null, null, null);
        }

        public Rendered(String language, String subject, String text, String html, String listUnsubscribe, byte[] picture, String pictureType) {
            this(language, subject, text, html, listUnsubscribe, picture, pictureType, null);
        }

        /** Never the message. */
        @Override
        public String toString() {
            return "Rendered[not shown]";
        }
    }

    /** Raised when a row's key is no longer configured, or its value does not decrypt with it. */
    public static class KeyMissing extends RuntimeException {
        KeyMissing() {
            super("the outbox key of this row is not configured");
        }
    }

    private final EmailSettings settings;

    public OutboxCipher(EmailSettings settings) {
        this.settings = settings;
    }

    /** The identifier of the key new rows are sealed with. */
    public String currentKeyId() {
        if (settings.currentKey() == null) {
            throw new IllegalStateException("no outbox key is configured");
        }
        return settings.currentKey().id();
    }

    public byte[] sealText(String value) {
        return seal(value.getBytes(StandardCharsets.UTF_8));
    }

    public String openText(String keyId, byte[] sealed) {
        return new String(open(keyId, sealed), StandardCharsets.UTF_8);
    }

    public byte[] sealMessage(Rendered message) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            // Version 2 adds the case picture (CA 12.5) after the five texts; version 3 the message's own
            // Reply-To after it (site-administration.md 4.5), empty for none. Versions 1 and 2 are still read.
            out.writeByte(3);
            for (String part : new String[] {message.language(), message.subject(), message.text(), message.html(), message.listUnsubscribe()}) {
                byte[] utf8 = part.getBytes(StandardCharsets.UTF_8);
                out.writeInt(utf8.length);
                out.write(utf8);
            }
            byte[] type = message.picture() == null ? new byte[0] : message.pictureType().getBytes(StandardCharsets.UTF_8);
            byte[] picture = message.picture() == null ? new byte[0] : message.picture();
            out.writeInt(type.length);
            out.write(type);
            out.writeInt(picture.length);
            out.write(picture);
            byte[] replyTo = message.replyTo() == null ? new byte[0] : message.replyTo().getBytes(StandardCharsets.UTF_8);
            out.writeInt(replyTo.length);
            out.write(replyTo);
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
        return seal(bytes.toByteArray());
    }

    public Rendered openMessage(String keyId, byte[] sealed) {
        try (DataInputStream in = new DataInputStream(new java.io.ByteArrayInputStream(open(keyId, sealed)))) {
            byte version = in.readByte();
            if (version < 1 || version > 3) {
                throw new KeyMissing();
            }
            String[] parts = new String[5];
            for (int i = 0; i < parts.length; i++) {
                byte[] utf8 = new byte[in.readInt()];
                in.readFully(utf8);
                parts[i] = new String(utf8, StandardCharsets.UTF_8);
            }
            if (version == 1) {
                return new Rendered(parts[0], parts[1], parts[2], parts[3], parts[4]);
            }
            byte[] type = new byte[in.readInt()];
            in.readFully(type);
            byte[] picture = new byte[in.readInt()];
            in.readFully(picture);
            String replyTo = null;
            if (version == 3) {
                byte[] utf8 = new byte[in.readInt()];
                in.readFully(utf8);
                replyTo = utf8.length == 0 ? null : new String(utf8, StandardCharsets.UTF_8);
            }
            return picture.length == 0 ? new Rendered(parts[0], parts[1], parts[2], parts[3], parts[4], null, null, replyTo)
                    : new Rendered(parts[0], parts[1], parts[2], parts[3], parts[4], picture, new String(type, StandardCharsets.UTF_8), replyTo);
        } catch (IOException damaged) {
            throw new KeyMissing();
        }
    }

    private byte[] seal(byte[] plain) {
        EmailSettings.OutboxKey key = settings.currentKey();
        if (key == null) {
            throw new IllegalStateException("no outbox key is configured");
        }
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            RANDOM.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key.key(), "AES"), new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(CONTEXT);
            byte[] sealed = cipher.doFinal(plain);
            return ByteBuffer.allocate(nonce.length + sealed.length).put(nonce).put(sealed).array();
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("encryption failed", failure);
        }
    }

    private byte[] open(String keyId, byte[] sealed) {
        EmailSettings.OutboxKey key = keyId == null ? null : settings.key(keyId);
        if (key == null || sealed == null || sealed.length <= NONCE_BYTES) {
            throw new KeyMissing();
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key.key(), "AES"), new GCMParameterSpec(TAG_BITS, sealed, 0, NONCE_BYTES));
            cipher.updateAAD(CONTEXT);
            return cipher.doFinal(Arrays.copyOfRange(sealed, NONCE_BYTES, sealed.length));
        } catch (GeneralSecurityException failure) {
            throw new KeyMissing();
        }
    }
}
