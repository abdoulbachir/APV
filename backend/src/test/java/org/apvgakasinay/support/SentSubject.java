package org.apvgakasinay.support;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.mail.internet.MimeUtility;
import java.io.UnsupportedEncodingException;
import java.util.regex.Pattern;

/**
 * A message's Subject as it was sent, read from the mail catcher's raw copy: every message's subject
 * is in RFC 2047 encoded words since the M8 cleanup (SmtpTransport, EncodedWords).
 */
public final class SentSubject {

    private static final Pattern WORD = Pattern.compile("=\\?UTF-8\\?Q\\?[A-Za-z0-9!*+\\-/_=]+\\?=");

    private SentSubject() {
    }

    /**
     * The Subject of the message, checked: every line within 76 characters, one encoded word a line,
     * each within 75 characters and decoding on its own to whole characters. Returns it decoded once,
     * as a mail program shows it.
     */
    public static String shown(String id) {
        String header = header(headers(id), "Subject");
        String[] lines = ("Subject: " + header).split("\r\n", -1);
        for (int i = 0; i < lines.length; i++) {
            assertThat(lines[i].length()).as("a Subject line within 76 characters").isLessThanOrEqualTo(76);
            String word = i == 0 ? lines[i].substring("Subject: ".length()) : lines[i].substring(1);
            assertThat(i == 0 || lines[i].startsWith(" ")).as("a folded line starts with a space").isTrue();
            assertThat(WORD.matcher(word).matches()).as("one encoded word a line").isTrue();
            assertThat(word.length()).as("an encoded word within 75 characters").isLessThanOrEqualTo(75);
            String alone = decode(word);
            assertThat(alone.contains("\uFFFD") || alone.codePoints().anyMatch(point -> point >= 0xD800 && point <= 0xDFFF))
                    .as("each word whole characters").isFalse();
        }
        return decode(MimeUtility.unfold(header));
    }

    /** The message's header block as sent, with CRLF line ends. */
    public static String headers(String id) {
        String raw = MailCatcher.raw(id).replaceAll("\r?\n", "\r\n");
        return raw.substring(0, raw.indexOf("\r\n\r\n") + 2);
    }

    private static String decode(String text) {
        try {
            return MimeUtility.decodeText(text);
        } catch (UnsupportedEncodingException impossible) {
            throw new AssertionError("a charset Java does not know", impossible);
        }
    }

    /** A header's value as written, folded lines included. */
    private static String header(String headers, String name) {
        String block = "\r\n" + headers;
        int start = block.indexOf("\r\n" + name + ": ");
        assertThat(start).as(name).isNotNegative();
        int lineEnd = block.indexOf("\r\n", start + 2);
        StringBuilder value = new StringBuilder(block.substring(start + 2 + name.length() + 2, lineEnd));
        int next = lineEnd + 2;
        while (next < block.length() && (block.charAt(next) == ' ' || block.charAt(next) == '\t')) {
            int end = block.indexOf("\r\n", next);
            value.append("\r\n").append(block, next, end);
            next = end + 2;
        }
        return value.toString();
    }
}
