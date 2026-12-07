package org.apvgakasinay.identity.internal.email;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeUtility;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * The subject in RFC 2047 encoded words, first for the organisers' copy (the M8 review's F3), since
 * the M8 cleanup for every message: a name that looks like an encoded word shows as typed once a
 * mail program decodes the header, and the header keeps to RFC 2047's lengths.
 */
class EncodedWordsTest {

    /** The names of F3: a direction override, a line break before "Bcc:", other words. */
    static final List<String> TRICKS = List.of("=?utf-8?q?Zo=C3=A9_=E2=80=AEevil?=", "=?utf-8?q?Zoe=0D=0ABcc:_x@evil.example?=",
            "=?utf-8?b?" + Base64.getEncoder().encodeToString("Olive Owner (staff)".getBytes(StandardCharsets.UTF_8)) + "?=");

    private static final Pattern WORD = Pattern.compile("=\\?UTF-8\\?Q\\?([A-Za-z0-9!*+\\-/_=]*)\\?=");

    /** Decoded once, as a mail program does. */
    static String decodedOnce(String folded) throws UnsupportedEncodingException {
        return MimeUtility.decodeText(MimeUtility.unfold(folded));
    }

    /** Every line of the header within 76 characters, every encoded word within 75, each of whole characters. */
    static void wellFormed(String name, String folded) throws UnsupportedEncodingException {
        String[] lines = (name + ": " + folded).split("\r\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            assertThat(line.length()).as(line).isLessThanOrEqualTo(76);
            String words = i == 0 ? line.substring(name.length() + 2) : line.substring(1);
            if (i > 0) {
                assertThat(line).startsWith(" ");
            }
            Matcher word = WORD.matcher(words);
            assertThat(word.matches()).as("one encoded word a line: " + line).isTrue();
            assertThat(words.length()).isLessThanOrEqualTo(75);
            // Each word decodes on its own to whole characters: never part of a UTF-8 sequence.
            String alone = MimeUtility.decodeText(words);
            assertThat(alone).doesNotContain("�");
            assertThat(alone.codePoints().noneMatch(point -> point >= 0xD800 && point <= 0xDFFF)).as("no lone surrogate").isTrue();
        }
    }

    @Test
    void aNameThatLooksLikeAnEncodedWordShowsAsTyped() throws UnsupportedEncodingException {
        for (String name : TRICKS) {
            String subject = "Contact form: something else, from " + name;
            String folded = EncodedWords.header("Subject", subject);
            wellFormed("Subject", folded);
            String shown = decodedOnce(folded);
            assertThat(shown).isEqualTo(subject).doesNotContain("\u202E").doesNotContain("\r").doesNotContain("\n")
                    .doesNotContain("Olive Owner (staff)");
        }
    }

    @Test
    void plainAsciiNonAsciiAndLongSubjectsAreFoldedWithinTheLimits() throws UnsupportedEncodingException {
        List<String> subjects = new ArrayList<>(List.of("Contact form: a gift, from Sample Sender",
                "Formulaire de contact : un don, de Zoé Ngô-Ɓàrtélémy 黎 🌍",
                "Contact form: something else, from " + "Ébène-Héloïse Çà".repeat(5),
                "Contact form: a case, from " + "🌍".repeat(80),
                "Contact form: a case, from " + "é".repeat(40),
                "x"));
        for (String subject : subjects) {
            String folded = EncodedWords.header("Subject", subject);
            wellFormed("Subject", folded);
            assertThat(decodedOnce(folded)).isEqualTo(subject);
        }
        assertThat(EncodedWords.header("Subject", "")).isEmpty();
        // Even plain ASCII is in encoded words, a space as "_".
        assertThat(EncodedWords.header("Subject", "Contact form: a gift")).isEqualTo("=?UTF-8?Q?Contact_form=3A_a_gift?=");
        assertThat(EncodedWords.header("Subject", "Contact form: something else, from " + "Ébène-Héloïse Çà".repeat(5)).split("\r\n").length)
                .isGreaterThan(2);
    }

    @Test
    void theOrganisersCopyAndOtherMessagesAreBuiltWithTheEncodedSubject() throws MessagingException, IOException {
        SmtpTransport transport = new SmtpTransport(new EmailSettings(EmailSettingsTest.production()));
        for (String name : TRICKS) {
            String subject = "Contact form: something else, from " + name;
            MimeMessage message = transport.build("info@apv.life", "<copy@apv.life>",
                    new OutboxCipher.Rendered("en", subject, "text", "<p>html</p>", "", null, null, "sample.sender@example.org"),
                    Instant.parse("2026-12-01T12:00:00Z"));
            String raw = raw(message);
            String header = header(raw, "Subject");
            wellFormed("Subject", header);
            assertThat(decodedOnce(header)).isEqualTo(subject);
            assertThat(message.getSubject()).isEqualTo(subject);
            // The name appears nowhere in the headers as typed: it is only inside encoded words.
            assertThat(raw.substring(0, raw.indexOf("\r\n\r\n"))).doesNotContain(name);
            assertThat(header(raw, "Reply-To")).isEqualTo("sample.sender@example.org");
        }
        // A message without its own Reply-To: the same path since the M8 cleanup, a plain ASCII subject
        // in encoded words too, decoded to itself (every kind in EverySubjectTest).
        MimeMessage other = transport.build("someone@example.org", "<other@apv.life>",
                new OutboxCipher.Rendered("en", "Confirm your email address", "text", "<p>html</p>", ""), Instant.parse("2026-12-01T12:00:00Z"));
        String plain = header(raw(other), "Subject");
        assertThat(plain).isEqualTo("=?UTF-8?Q?Confirm_your_email_address?=");
        wellFormed("Subject", plain);
        assertThat(decodedOnce(plain)).isEqualTo("Confirm your email address");
        assertThat(other.getSubject()).isEqualTo("Confirm your email address");
    }

    static String raw(MimeMessage message) throws MessagingException, IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        message.writeTo(out);
        return out.toString(StandardCharsets.US_ASCII);
    }

    /** A header's value as written, folded lines included, from a message with CRLF line ends. */
    static String header(String raw, String name) {
        String headers = "\r\n" + raw.substring(0, raw.indexOf("\r\n\r\n") + 2);
        int start = headers.indexOf("\r\n" + name + ": ");
        assertThat(start).as(name).isNotNegative();
        int lineEnd = headers.indexOf("\r\n", start + 2);
        StringBuilder value = new StringBuilder(headers.substring(start + 2 + name.length() + 2, lineEnd));
        int next = lineEnd + 2;
        while (next < headers.length() && (headers.charAt(next) == ' ' || headers.charAt(next) == '\t')) {
            int end = headers.indexOf("\r\n", next);
            value.append("\r\n").append(headers, next, end);
            next = end + 2;
        }
        return value.toString();
    }
}
