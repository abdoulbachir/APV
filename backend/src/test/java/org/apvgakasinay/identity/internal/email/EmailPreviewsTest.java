package org.apvgakasinay.identity.internal.email;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apvgakasinay.identity.GiftMail;
import org.apvgakasinay.shared.Language;
import org.junit.jupiter.api.Test;

/**
 * Writes local previews of every email, from synthetic data only, to target/email-previews:
 * the confirmed-gift email in its eight combinations (contract/email.md 6.5), and every other
 * email (section 16) in English and French, each as the HTML part (the logo, attached by
 * Content-ID in a real message, is a file beside it here) and the plain text part, with an
 * index. For the owner's review; nothing is sent.
 */
class EmailPreviewsTest {

    static final String ORIGIN = "https://www.apv.life";
    static final String TOKEN = "SyntheticTokenForPreviewOnly000000000000000";
    static final LocalDate DAY = LocalDate.of(2026, 12, 1);

    @Test
    void writeThePreviews() throws IOException {
        Path out = Path.of("target", "email-previews");
        Files.createDirectories(out);
        Files.write(out.resolve("apv-logo-email.png"), SmtpTransport.logoBytes());
        Wording wording = new Wording(ORIGIN);
        Map<String, EmailMessage> all = new LinkedHashMap<>();
        String optOut = ORIGIN + "/email/opt-out#" + TOKEN;
        for (String destination : new String[] {"case", "fund"}) {
            for (String recipient : new String[] {"account", "guest"}) {
                for (Language language : Language.values()) {
                    GiftMail.Gift gift = new GiftMail.Gift(1, GiftMail.Kind.CONFIRMED, "7K4M-2QXD", destination.equals("fund") ? "FUND" : "HELP-014",
                            "School fees and uniforms for three children in Niamey", "Frais de scolarité et uniformes pour trois enfants à Niamey",
                            5000, null, null, "USD", null, DAY);
                    all.put("confirmed-" + destination + "-" + recipient + "-" + language.tag(), wording.gift(gift, language,
                            recipient.equals("account") ? Wording.Recipient.ofAccount() : Wording.Recipient.ofGuest(optOut)));
                }
            }
        }
        for (Language language : Language.values()) {
            String l = language.tag();
            all.put("rejected-case-guest-" + l, wording.gift(new GiftMail.Gift(1, GiftMail.Kind.REJECTED, "7K4M-2QXD", "HELP-014",
                    "School fees and uniforms for three children in Niamey", "Frais de scolarité et uniformes pour trois enfants à Niamey",
                    0, null, null, "USD", "not_received", DAY), language, Wording.Recipient.ofGuest(optOut)));
            all.put("rejected-fund-account-" + l, wording.gift(new GiftMail.Gift(1, GiftMail.Kind.REJECTED, "7K4M-2QXD", "FUND", null, null,
                    0, null, null, "USD", "duplicate", DAY), language, Wording.Recipient.ofAccount()));
            all.put("refunded-case-account-" + l, wording.gift(new GiftMail.Gift(1, GiftMail.Kind.REFUNDED, "7K4M-2QXD", "HELP-014",
                    "School fees and uniforms for three children in Niamey", "Frais de scolarité et uniformes pour trois enfants à Niamey",
                    5000, 2000L, 3000L, "USD", null, DAY), language, Wording.Recipient.ofAccount()));
            all.put("reversed-fund-guest-" + l, wording.gift(new GiftMail.Gift(1, GiftMail.Kind.REVERSED, "7K4M-2QXD", "FUND", null, null,
                    5000, null, 0L, "USD", null, DAY), language, Wording.Recipient.ofGuest(optOut)));
            all.put("signup-" + l, wording.confirmSignUp(language, ORIGIN + "/auth/verify-email#" + TOKEN));
            all.put("already-registered-" + l, wording.alreadyRegistered(language, true));
            all.put("reset-" + l, wording.resetPassword(language, ORIGIN + "/auth/set-password#" + TOKEN));
            all.put("staff-reset-" + l, wording.staffReset(language));
            all.put("confirm-new-address-" + l, wording.confirmNewAddress(language, ORIGIN + "/auth/confirm-email#" + TOKEN));
            all.put("prove-address-" + l, wording.proveAddress(language, ORIGIN + "/auth/confirm-email#" + TOKEN));
            all.put("notice-password-changed-" + l, wording.passwordChanged(language, DAY));
            all.put("notice-password-reset-" + l, wording.passwordReset(language, DAY));
            all.put("notice-address-changed-" + l, wording.addressChanged(language, DAY, EmailFormats.masked("new.address@example.org")));
            all.put("notice-account-deleted-" + l, wording.accountDeleted(language, DAY));
        }
        StringBuilder index = new StringBuilder("<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"UTF-8\"><title>APV email previews</title></head>"
                + "<body style=\"font-family:system-ui,sans-serif;max-width:900px;margin:24px auto;padding:0 16px\"><h1>APV-GAKASINAY email previews</h1>"
                + "<p>Synthetic data only. The confirmed-gift wording is approved (contract/email.md 6.5); the others are for the owner's translation review (16).</p><ul>");
        for (Map.Entry<String, EmailMessage> entry : all.entrySet()) {
            String html = EmailLayout.html(entry.getValue(), ORIGIN, "info@apv.life").replace("cid:" + EmailLayout.LOGO_CONTENT_ID, "apv-logo-email.png");
            Files.writeString(out.resolve(entry.getKey() + ".html"), html, StandardCharsets.UTF_8);
            Files.writeString(out.resolve(entry.getKey() + ".txt"), "Subject: " + entry.getValue().subject() + "\n\n"
                    + EmailLayout.text(entry.getValue(), ORIGIN, "info@apv.life"), StandardCharsets.UTF_8);
            index.append("<li><a href=\"").append(entry.getKey()).append(".html\">").append(entry.getKey()).append("</a> · <a href=\"")
                    .append(entry.getKey()).append(".txt\">text</a> — ").append(EmailLayout.escape(entry.getValue().subject())).append("</li>");
        }
        Files.writeString(out.resolve("index.html"), index.append("</ul></body></html>").toString(), StandardCharsets.UTF_8);
        assertThat(all).hasSize(8 + 14 * 2);
    }
}
