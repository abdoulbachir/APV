package org.apvgakasinay.identity.internal.email;

import jakarta.activation.DataHandler;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import jakarta.mail.util.ByteArrayDataSource;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.Date;
import java.util.Properties;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.eclipse.angus.mail.smtp.SMTPSendFailedException;
import org.eclipse.angus.mail.smtp.SMTPSenderFailedException;
import org.springframework.stereotype.Component;

/**
 * SMTP submission (contract/email.md 2.1): STARTTLS required, never opportunistic; the server's
 * certificate verified for the configured host; authentication only inside TLS; TLS 1.2 at
 * least; bounded timeouts; the library's debug output off.
 *
 * <p>A failure is reported as a class (connection, timeout, tls, temporary, permanent, other),
 * never with the server's text: a reply can quote the address (2.6).
 */
@Component
public class SmtpTransport {

    /** What became of one attempt. */
    public enum Result {
        SENT, CONNECTION, TIMEOUT, TLS, TEMPORARY, PERMANENT, OTHER;

        public boolean permanent() {
            return this == PERMANENT;
        }

        /** The stored name of a failure class. */
        public String stored() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    private static final byte[] LOGO = logo();

    private final EmailSettings settings;
    private final Session session;

    public SmtpTransport(EmailSettings settings) {
        this.settings = settings;
        this.session = settings.enabled() ? Session.getInstance(properties(settings)) : null;
        if (session != null) {
            session.setDebug(false);
        }
    }

    private static Properties properties(EmailSettings settings) {
        Properties properties = new Properties();
        properties.put("mail.transport.protocol", "smtp");
        properties.put("mail.smtp.host", settings.host());
        properties.put("mail.smtp.port", String.valueOf(settings.port()));
        properties.put("mail.smtp.auth", "true");
        properties.put("mail.smtp.starttls.enable", "true");
        // Required: a server that does not offer STARTTLS is a failed attempt, never a plaintext send.
        properties.put("mail.smtp.starttls.required", "true");
        properties.put("mail.smtp.ssl.checkserveridentity", "true");
        properties.put("mail.smtp.ssl.protocols", "TLSv1.3 TLSv1.2");
        properties.put("mail.smtp.connectiontimeout", String.valueOf(settings.connectTimeoutMillis()));
        properties.put("mail.smtp.timeout", String.valueOf(settings.readTimeoutMillis()));
        properties.put("mail.smtp.writetimeout", String.valueOf(settings.readTimeoutMillis()));
        properties.put("mail.debug", "false");
        if (settings.trustedCertificate() != null) {
            // The local mail catcher's certificate, trusted in the dev and test profiles only (EmailSettings refuses it elsewhere).
            properties.put("mail.smtp.ssl.socketFactory", trusting(settings));
        }
        return properties;
    }

    private static SSLSocketFactory trusting(EmailSettings settings) {
        try (InputStream in = Files.newInputStream(settings.trustedCertificate())) {
            X509Certificate certificate = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(in);
            KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
            store.load(null, null);
            store.setCertificateEntry("mail-catcher", certificate);
            TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trust.init(store);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, trust.getTrustManagers(), null);
            return context.getSocketFactory();
        } catch (Exception failure) {
            throw new IllegalStateException("apv.email.smtp.trusted-certificate cannot be read as an X.509 certificate.");
        }
    }

    private static byte[] logo() {
        try (InputStream in = SmtpTransport.class.getResourceAsStream("/email/apv-logo-email.png")) {
            if (in == null) {
                throw new IllegalStateException("the email logo is missing from the application");
            }
            return in.readAllBytes();
        } catch (IOException failure) {
            throw new IllegalStateException("the email logo cannot be read", failure);
        }
    }

    /** The bytes of the logo attached to every message. */
    public static byte[] logoBytes() {
        return LOGO.clone();
    }

    /**
     * Builds the message of contract/email.md 2.5: multipart/related holding
     * multipart/alternative (plain text, then HTML) and the logo by Content-ID.
     */
    public MimeMessage build(String recipient, String messageId, OutboxCipher.Rendered rendered, Instant date) throws MessagingException {
        MimeMessage message = new MimeMessage(session != null ? session : Session.getInstance(new Properties())) {
            @Override
            protected void updateMessageID() throws MessagingException {
                setHeader("Message-ID", messageId);
            }
        };
        try {
            message.setFrom(new InternetAddress(settings.fromAddress(), settings.fromName(), "UTF-8"));
        } catch (UnsupportedEncodingException impossible) {
            throw new IllegalStateException(impossible);
        }
        // The configured Reply-To, except for a message that carries its own: the organisers' copy of a
        // contact message, answered to its sender (contract/site-administration.md 4.5).
        message.setReplyTo(new InternetAddress[] {new InternetAddress(rendered.replyTo() == null ? settings.replyTo() : rendered.replyTo())});
        message.setRecipient(Message.RecipientType.TO, new InternetAddress(recipient));
        if (rendered.replyTo() == null) {
            message.setSubject(rendered.subject(), "UTF-8");
        } else {
            // The organisers' copy (the only message with its own Reply-To): its subject holds a name
            // anyone can type, which may look like an encoded word. Always in encoded words, so a mail
            // program shows it as typed (EncodedWords). The Reply-To above is the sender's address alone,
            // checked as identity-and-security.md 2.1 says (a dot-atom, no display name).
            message.setHeader("Subject", EncodedWords.header("Subject", rendered.subject()));
        }
        message.setSentDate(Date.from(date));
        message.setHeader("Auto-Submitted", "auto-generated");
        message.setHeader("Content-Language", rendered.language());
        if (!rendered.listUnsubscribe().isEmpty()) {
            message.setHeader("List-Unsubscribe", "<" + rendered.listUnsubscribe() + ">");
        }

        MimeMultipart alternative = new MimeMultipart("alternative");
        MimeBodyPart text = new MimeBodyPart();
        text.setText(rendered.text(), "UTF-8", "plain");
        alternative.addBodyPart(text);
        MimeBodyPart html = new MimeBodyPart();
        html.setText(rendered.html(), "UTF-8", "html");
        alternative.addBodyPart(html);
        MimeBodyPart alternativePart = new MimeBodyPart();
        alternativePart.setContent(alternative);

        MimeMultipart related = new MimeMultipart("related");
        related.addBodyPart(alternativePart);
        MimeBodyPart logo = new MimeBodyPart();
        logo.setDataHandler(new DataHandler(new ByteArrayDataSource(LOGO, "image/png")));
        logo.setContentID("<" + EmailLayout.LOGO_CONTENT_ID + ">");
        logo.setDisposition(MimeBodyPart.INLINE);
        logo.setFileName("apv-logo.png");
        related.addBodyPart(logo);
        if (rendered.picture() != null) {
            // A case picture, inside the message like the logo: never a remote image (CA 12.5).
            MimeBodyPart picture = new MimeBodyPart();
            picture.setDataHandler(new DataHandler(new ByteArrayDataSource(rendered.picture(), rendered.pictureType())));
            picture.setContentID("<" + EmailLayout.PICTURE_CONTENT_ID + ">");
            picture.setDisposition(MimeBodyPart.INLINE);
            picture.setFileName(rendered.pictureType().equals("image/png") ? "case-picture.png" : "case-picture.jpg");
            related.addBodyPart(picture);
        }
        message.setContent(related);
        message.saveChanges();
        return message;
    }

    /** Sends one message. Never throws for a delivery problem: the result says what happened. */
    public Result send(MimeMessage message) {
        if (session == null) {
            return Result.OTHER;
        }
        try (Transport transport = session.getTransport("smtp")) {
            transport.connect(settings.host(), settings.port(), settings.username(), settings.token());
            transport.sendMessage(message, message.getAllRecipients());
            return Result.SENT;
        } catch (MessagingException failure) {
            return classify(failure);
        }
    }

    static Result classify(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause() == cause ? null : cause.getCause()) {
            if (cause instanceof SMTPAddressFailedException address) {
                return code(address.getReturnCode());
            }
            if (cause instanceof SMTPSenderFailedException sender) {
                return code(sender.getReturnCode());
            }
            if (cause instanceof SMTPSendFailedException sent) {
                return code(sent.getReturnCode());
            }
            if (cause instanceof SocketTimeoutException) {
                return Result.TIMEOUT;
            }
            if (cause instanceof SSLException) {
                return Result.TLS;
            }
            if (cause instanceof ConnectException || cause instanceof UnknownHostException) {
                return Result.CONNECTION;
            }
            if (cause instanceof jakarta.mail.MessagingException messaging && messaging.getMessage() != null
                    && messaging.getMessage().contains("STARTTLS")) {
                // "STARTTLS is required but host does not support STARTTLS": never a plaintext send.
                return Result.TLS;
            }
        }
        return Result.OTHER;
    }

    private static Result code(int code) {
        if (code >= 500 && code < 600) {
            return Result.PERMANENT;
        }
        return Result.TEMPORARY;
    }
}
