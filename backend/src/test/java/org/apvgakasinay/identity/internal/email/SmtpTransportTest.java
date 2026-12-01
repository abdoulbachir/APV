package org.apvgakasinay.identity.internal.email;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.mail.BodyPart;
import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.time.Instant;
import javax.net.ssl.SSLHandshakeException;
import org.eclipse.angus.mail.smtp.SMTPSendFailedException;
import org.junit.jupiter.api.Test;

/** The message of contract/email.md 2.5, and how a failed attempt is classified (2.3) without its text. */
class SmtpTransportTest {

    @Test
    void theMessageIsRelatedAlternativeWithTheLogoByContentId() throws MessagingException, IOException {
        SmtpTransport transport = new SmtpTransport(new EmailSettings(EmailSettingsTest.production()));
        MimeMessage message = transport.build("someone@example.org", "<abc@apv.life>",
                new OutboxCipher.Rendered("fr", "Votre don est confirmé · 7K4M-2QXD", "texte", "<p>html</p>", "https://www.apv.life/email/opt-out#t"),
                Instant.parse("2026-12-01T12:00:00Z"));
        assertThat(message.getHeader("Message-ID")[0]).isEqualTo("<abc@apv.life>");
        assertThat(message.getHeader("Auto-Submitted")[0]).isEqualTo("auto-generated");
        assertThat(message.getHeader("Content-Language")[0]).isEqualTo("fr");
        assertThat(message.getHeader("List-Unsubscribe")[0]).isEqualTo("<https://www.apv.life/email/opt-out#t>");
        assertThat(message.getFrom()[0].toString()).contains("APV-GAKASINAY").contains("info@apv.life");
        assertThat(message.getReplyTo()[0].toString()).isEqualTo("info@apv.life");
        assertThat(message.getSubject()).isEqualTo("Votre don est confirmé · 7K4M-2QXD");

        MimeMultipart related = (MimeMultipart) message.getContent();
        assertThat(related.getContentType()).startsWith("multipart/related");
        assertThat(related.getCount()).isEqualTo(2);
        Multipart alternative = (Multipart) related.getBodyPart(0).getContent();
        assertThat(alternative.getContentType()).startsWith("multipart/alternative");
        assertThat(alternative.getBodyPart(0).getContentType()).startsWith("text/plain").containsIgnoringCase("charset=UTF-8");
        assertThat(alternative.getBodyPart(1).getContentType()).startsWith("text/html").containsIgnoringCase("charset=UTF-8");
        BodyPart logo = related.getBodyPart(1);
        assertThat(logo.getContentType()).startsWith("image/png");
        assertThat(logo.getHeader("Content-ID")[0]).isEqualTo("<" + EmailLayout.LOGO_CONTENT_ID + ">");
        assertThat(logo.getDisposition()).isEqualTo("inline");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        logo.getDataHandler().writeTo(out);
        assertThat(out.toByteArray()).isEqualTo(SmtpTransport.logoBytes());
    }

    @Test
    void theLogoIsTheApprovedPng_unaltered() {
        byte[] logo = SmtpTransport.logoBytes();
        assertThat(java.util.HexFormat.of().formatHex(sha256(logo))).isEqualTo("6194dfbc56e026cfb3aa449a476507a4bb7669e8826d8198bc3b62dfd08a3b7d");
    }

    private static byte[] sha256(byte[] value) {
        try {
            return java.security.MessageDigest.getInstance("SHA-256").digest(value);
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    @Test
    void failuresAreClassifiedWithoutTheServersText() {
        assertThat(SmtpTransport.classify(new MessagingException("x", new ConnectException()))).isEqualTo(SmtpTransport.Result.CONNECTION);
        assertThat(SmtpTransport.classify(new MessagingException("x", new SocketTimeoutException()))).isEqualTo(SmtpTransport.Result.TIMEOUT);
        assertThat(SmtpTransport.classify(new MessagingException("x", new SSLHandshakeException("bad")))).isEqualTo(SmtpTransport.Result.TLS);
        assertThat(SmtpTransport.classify(new MessagingException("STARTTLS is required but host does not support STARTTLS")))
                .isEqualTo(SmtpTransport.Result.TLS);
        assertThat(SmtpTransport.classify(new SMTPSendFailedException("RCPT", 550, "no such user someone@example.org", null, null, null, null)))
                .isEqualTo(SmtpTransport.Result.PERMANENT);
        assertThat(SmtpTransport.classify(new SMTPSendFailedException("RCPT", 451, "try later", null, null, null, null)))
                .isEqualTo(SmtpTransport.Result.TEMPORARY);
    }
}
