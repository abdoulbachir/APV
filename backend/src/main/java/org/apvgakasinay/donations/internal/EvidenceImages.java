package org.apvgakasinay.donations.internal;

import org.apvgakasinay.media.PictureEncoding;

/**
 * The limits of a stored screenshot (contract/donation-lifecycle.md, 4.1 and 4.3): at most
 * 2,400 pixels on its longer side, on the site's one picture encoder ({@link PictureEncoding}).
 */
final class EvidenceImages {

    static final long MAX_PIXELS = PictureEncoding.MAX_PIXELS;
    static final int MAX_SIDE = 2400;
    /** A screenshot may be of any size down to one pixel. */
    static final int MIN_SHORTER_SIDE = 1;

    /** The content is not a JPEG or PNG that can be decoded within the limits. */
    static final class Invalid extends Exception {
        private static final long serialVersionUID = 1L;

        Invalid(String why) {
            super(why);
        }
    }

    /** The picture as it is stored. {@code format} is {@code jpeg} or {@code png}. */
    record Encoded(byte[] bytes, String format, int width, int height) {
    }

    private EvidenceImages() {
    }

    /** {@code jpeg}, {@code png}, or null: read from the first bytes of the content. */
    static String sniff(byte[] sent) {
        return PictureEncoding.sniff(sent);
    }

    static Encoded reencode(byte[] sent) throws Invalid {
        try {
            PictureEncoding.Encoded encoded = PictureEncoding.reencode(sent, MAX_SIDE, MIN_SHORTER_SIDE);
            return new Encoded(encoded.bytes(), encoded.format(), encoded.width(), encoded.height());
        } catch (PictureEncoding.Invalid invalid) {
            throw new Invalid(invalid.getMessage());
        }
    }

    /** The orientation a JPEG's EXIF block states, 1 to 8, or 1 when it states none. */
    static int orientation(byte[] jpeg) {
        return PictureEncoding.orientation(jpeg);
    }
}
