package org.apvgakasinay.identity.internal.email;

import java.nio.charset.StandardCharsets;

/**
 * A subject written entirely as RFC 2047 encoded words ({@code =?UTF-8?Q?...?=}), even when it is
 * plain ASCII; every message the site sends has its subject written so (SmtpTransport). A subject
 * can carry typed text, a contact name anyone can type, a case title, a staff display name, a
 * payment method's name, and such text can itself look like an encoded word
 * ({@code =?utf-8?q?...?=}): left as it is, a mail program would decode it and show whatever it
 * hides, a direction override, a line break, other words. Inside an encoded word it is ordinary
 * text, and a mail program decodes a header once, so the text shows exactly as typed.
 *
 * <p>Each encoded word holds whole characters (never part of one, never half of a surrogate pair)
 * and is at most 75 characters long; the words are folded one to a line, so no line of the header,
 * "Subject: " included, is longer than 76 characters (RFC 2047 2). Only letters, digits and
 * {@code ! * + - /} stay as they are (the set RFC 2047 5(3) allows everywhere); a space is
 * {@code _}; everything else is {@code =XX}.
 */
final class EncodedWords {

    /** The longest encoded word, and the longest header line that holds one (RFC 2047 2). */
    static final int WORD = 75;
    static final int LINE = 76;

    private static final String OPEN = "=?UTF-8?Q?";
    private static final String CLOSE = "?=";
    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    private EncodedWords() {
    }

    /**
     * The value of a header named {@code name}, every character of {@code text} in encoded words,
     * folded with CRLF and a space between words; empty for an empty text (an encoded word is never
     * empty).
     */
    static String header(String name, String text) {
        StringBuilder folded = new StringBuilder();
        StringBuilder word = new StringBuilder();
        // The first line also holds "Name: ".
        int room = Math.min(WORD, LINE - name.length() - 2) - OPEN.length() - CLOSE.length();
        for (int i = 0; i < text.length(); ) {
            int point = text.codePointAt(i);
            i += Character.charCount(point);
            String encoded = encode(point);
            if (word.length() + encoded.length() > room) {
                close(folded, word);
                room = WORD - OPEN.length() - CLOSE.length();
            }
            word.append(encoded);
        }
        if (!word.isEmpty()) {
            close(folded, word);
        }
        return folded.toString();
    }

    private static void close(StringBuilder folded, StringBuilder word) {
        if (!folded.isEmpty()) {
            folded.append("\r\n ");
        }
        folded.append(OPEN).append(word).append(CLOSE);
        word.setLength(0);
    }

    private static String encode(int point) {
        if ((point >= 'A' && point <= 'Z') || (point >= 'a' && point <= 'z') || (point >= '0' && point <= '9') || point == '!' || point == '*'
                || point == '+' || point == '-' || point == '/') {
            return Character.toString(point);
        }
        if (point == ' ') {
            return "_";
        }
        // A lone surrogate has no UTF-8 form: it is written as U+FFFD, as Java would.
        byte[] bytes = Character.toString(Character.isSurrogate((char) point) && point <= 0xFFFF ? 0xFFFD : point)
                .getBytes(StandardCharsets.UTF_8);
        StringBuilder out = new StringBuilder(bytes.length * 3);
        for (byte b : bytes) {
            out.append('=').append(HEX[(b >> 4) & 0xF]).append(HEX[b & 0xF]);
        }
        return out.toString();
    }
}
