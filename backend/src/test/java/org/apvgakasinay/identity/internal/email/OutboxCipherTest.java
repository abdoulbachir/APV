package org.apvgakasinay.identity.internal.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** Outbox rows are sealed under the outbox key, readable through a rotation, and never readable once their key is gone (2.2). */
class OutboxCipherTest {

    static final OutboxCipher.Rendered MESSAGE = new OutboxCipher.Rendered("fr", "Sujet é", "texte", "<p>html</p>", "");

    @Test
    void sealedValuesOpenWithTheirKey_andHoldNothingInClear() {
        EmailSettings settings = new EmailSettings(EmailSettingsTest.production());
        OutboxCipher cipher = new OutboxCipher(settings);
        byte[] sealed = cipher.sealText("someone@example.org");
        assertThat(new String(sealed, StandardCharsets.ISO_8859_1)).doesNotContain("someone");
        assertThat(cipher.openText(cipher.currentKeyId(), sealed)).isEqualTo("someone@example.org");
        assertThat(cipher.openMessage(cipher.currentKeyId(), cipher.sealMessage(MESSAGE))).isEqualTo(MESSAGE);
        // A fresh nonce each time.
        assertThat(cipher.sealText("same")).isNotEqualTo(cipher.sealText("same"));
    }

    @Test
    void aRowSealedBeforeARotationStaysReadableWhileTheOldKeyIsPrevious_andNotAfter() {
        OutboxCipher before = new OutboxCipher(new EmailSettings(EmailSettingsTest.production()));
        String oldId = before.currentKeyId();
        byte[] sealed = before.sealMessage(MESSAGE);

        OutboxCipher during = new OutboxCipher(new EmailSettings(EmailSettingsTest.production()
                .withProperty("apv.email.outbox-key", EmailSettingsTest.OTHER_KEY)
                .withProperty("apv.email.outbox-previous-keys", EmailSettingsTest.KEY)));
        assertThat(during.currentKeyId()).isNotEqualTo(oldId);
        assertThat(during.openMessage(oldId, sealed)).isEqualTo(MESSAGE);

        OutboxCipher after = new OutboxCipher(new EmailSettings(EmailSettingsTest.production()
                .withProperty("apv.email.outbox-key", EmailSettingsTest.OTHER_KEY)));
        assertThatThrownBy(() -> after.openMessage(oldId, sealed)).isInstanceOf(OutboxCipher.KeyMissing.class);
    }

    @Test
    void aDamagedValueIsRefused() {
        OutboxCipher cipher = new OutboxCipher(new EmailSettings(EmailSettingsTest.production()));
        byte[] sealed = cipher.sealText("someone@example.org");
        sealed[sealed.length - 1] ^= 1;
        assertThatThrownBy(() -> cipher.openText(cipher.currentKeyId(), sealed)).isInstanceOf(OutboxCipher.KeyMissing.class);
    }
}
