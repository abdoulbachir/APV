package org.apvgakasinay.identity.internal.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/** The start-up rules of contract/email.md 2.1, 2.2 and 2.4. A refusal names a setting, never a value. */
class EmailSettingsTest {

    static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);
    static final String OTHER_KEY = Base64.getEncoder().encodeToString("another key of exactly 32 bytes!".getBytes());
    static final String TOKEN = "smtp-token-value-never-printed";

    static MockEnvironment production() {
        return new MockEnvironment()
                .withProperty("apv.email.enabled", "true")
                .withProperty("apv.email.smtp.host", "smtp.protonmail.ch")
                .withProperty("apv.email.smtp.username", "info@apv.life")
                .withProperty("apv.email.smtp.token", TOKEN)
                .withProperty("apv.email.from-address", "info@apv.life")
                .withProperty("apv.email.reply-to", "info@apv.life")
                .withProperty("apv.email.public-origin", "https://www.apv.life")
                .withProperty("apv.email.outbox-key", KEY);
    }

    @Test
    void aCompleteProductionConfigurationStarts() {
        EmailSettings settings = new EmailSettings(production());
        assertThat(settings.enabled()).isTrue();
        assertThat(settings.publicOrigin()).isEqualTo("https://www.apv.life");
        assertThat(settings.port()).isEqualTo(587);
        assertThat(EmailSettings.completeForProduction(production())).isTrue();
    }

    @Test
    void eachMissingSettingIsNamedAndNoValueIsPrinted() {
        for (String setting : new String[] {"apv.email.smtp.host", "apv.email.smtp.username", "apv.email.smtp.token", "apv.email.from-address",
                "apv.email.reply-to", "apv.email.public-origin"}) {
            MockEnvironment environment = production().withProperty(setting, "");
            assertThatThrownBy(() -> new EmailSettings(environment)).as(setting).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("missing").hasMessageNotContaining(TOKEN).hasMessageNotContaining("info@apv.life");
            assertThat(EmailSettings.completeForProduction(environment)).isFalse();
        }
    }

    @Test
    void theOutboxKeyIsRequiredWithEmailOn_andMustBe32Bytes() {
        assertThatThrownBy(() -> new EmailSettings(production().withProperty("apv.email.outbox-key", "")))
                .hasMessageContaining("APV_EMAIL_OUTBOX_KEY");
        assertThatThrownBy(() -> new EmailSettings(production().withProperty("apv.email.outbox-key", "not base64 !")))
                .hasMessageContaining("APV_EMAIL_OUTBOX_KEY");
        assertThatThrownBy(() -> new EmailSettings(production().withProperty("apv.email.outbox-key", Base64.getEncoder().encodeToString(new byte[16]))))
                .hasMessageContaining("32 bytes");
        // With email off it is not needed.
        assertThat(new EmailSettings(new MockEnvironment()).enabled()).isFalse();
    }

    @Test
    void theOriginIsHttpsOutsideDevAndTest_andNothingButAnOrigin() {
        assertThatThrownBy(() -> new EmailSettings(production().withProperty("apv.email.public-origin", "http://www.apv.life")))
                .hasMessageContaining("HTTPS");
        for (String bad : new String[] {"https://www.apv.life/path", "https://www.apv.life?x=1", "https://user@www.apv.life", "ftp://www.apv.life", "www.apv.life"}) {
            assertThatThrownBy(() -> new EmailSettings(production().withProperty("apv.email.public-origin", bad))).as(bad)
                    .isInstanceOf(IllegalStateException.class);
        }
        assertThat(EmailSettings.completeForProduction(production().withProperty("apv.email.public-origin", "http://www.apv.life"))).isFalse();
    }

    @Test
    void theLibrarysDebugOutputIsRefused() {
        assertThatThrownBy(() -> new EmailSettings(production().withProperty("mail.debug", "true"))).hasMessageContaining("mail.debug");
    }

    @Test
    void aTrustedCertificateIsForDevAndTestOnly() {
        assertThatThrownBy(() -> new EmailSettings(production().withProperty("apv.email.smtp.trusted-certificate", "dev/mailpit/local-catcher-cert.pem")))
                .hasMessageContaining("dev and test");
    }

    @Test
    void devAndTestHaveEmailOnByDefault_withAGeneratedOutboxKey() {
        MockEnvironment dev = new MockEnvironment()
                .withProperty("apv.email.smtp.host", "localhost").withProperty("apv.email.smtp.username", "dev")
                .withProperty("apv.email.smtp.token", "x").withProperty("apv.email.from-address", "info@apv.life")
                .withProperty("apv.email.reply-to", "info@apv.life").withProperty("apv.email.public-origin", "http://localhost:5173");
        dev.setActiveProfiles("dev");
        EmailSettings settings = new EmailSettings(dev);
        assertThat(settings.enabled()).isTrue();
        assertThat(settings.currentKey()).isNotNull();
    }

    @Test
    void rotation_previousKeysStayReadable_identifiedByFingerprintOnly() {
        EmailSettings settings = new EmailSettings(production().withProperty("apv.email.outbox-key", OTHER_KEY)
                .withProperty("apv.email.outbox-previous-keys", KEY));
        assertThat(settings.keyIds()).hasSize(2).first().isEqualTo(EmailSettings.fingerprint(Base64.getDecoder().decode(OTHER_KEY)));
        assertThat(settings.keyIds().get(0)).hasSize(16).doesNotContain(OTHER_KEY);
    }
}
