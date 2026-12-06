package org.apvgakasinay.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * The one test of "no white space at either end" (the M8 review's F4, the owner's decision of
 * 2026-12-06): every Unicode white space, the no-break spaces U+00A0, U+2007 and U+202F included,
 * at the start or the end of a name is refused with {@code invalid_format}; inside, a no-break
 * space is text like any other.
 */
class TextRulesTest {

    /** Unicode's White_Space property, as the JDK's tables give it. */
    private static final Pattern UNICODE_WHITE_SPACE = Pattern.compile("\\p{IsWhite_Space}");

    private static List<Integer> unicodeWhiteSpace() {
        List<Integer> points = new ArrayList<>();
        for (int point = 0; point <= Character.MAX_CODE_POINT; point++) {
            if (!Character.isSurrogate((char) point) || point > 0xFFFF) {
                if (UNICODE_WHITE_SPACE.matcher(Character.toString(point)).matches()) {
                    points.add(point);
                }
            }
        }
        return points;
    }

    private static String refusal(String value) {
        try {
            TextRules.name("labels.en", value, 1, 80);
            return null;
        } catch (ApiException refused) {
            return refused.fieldName() + " " + refused.fieldCode();
        }
    }

    @Test
    void theNoBreakSpacesAreUnicodeWhiteSpaceThatStripMisses() {
        List<Integer> points = unicodeWhiteSpace();
        assertThat(points).contains(0x00A0, 0x2007, 0x202F, 0x0020, 0x0009, 0x3000);
        for (String space : List.of("\u00A0", "\u2007", "\u202F")) {
            // What the checks used before: String.strip() keeps them.
            assertThat(("Housing" + space).strip()).isEqualTo("Housing" + space);
            assertThat(TextRules.outerWhiteSpace("Housing" + space)).isTrue();
            assertThat(TextRules.outerWhiteSpace(space + "Housing")).isTrue();
        }
    }

    @Test
    void everyUnicodeWhiteSpaceAtEitherEndIsRefusedAndInsideAccepted() {
        List<String> wrong = new ArrayList<>();
        for (int point : unicodeWhiteSpace()) {
            String space = Character.toString(point);
            String name = String.format("U+%04X", point);
            for (String value : List.of(space + "Housing", "Housing" + space)) {
                if (!"labels.en invalid_format".equals(refusal(value))) {
                    wrong.add(name + " at an end: " + refusal(value));
                }
                if (TextRules.plainLine(value)) {
                    wrong.add(name + " at an end: accepted by plainLine");
                }
            }
            // U+0085 is a control character as well, which every text refuses wherever it is.
            if (point != 0x0085 && !TextRules.outerWhiteSpace(space + "Housing")) {
                wrong.add(name + ": not counted as white space");
            }
        }
        assertThat(wrong).isEmpty();
        for (String space : List.of("\u00A0", "\u2007", "\u202F")) {
            assertThat(refusal("Clean" + space + "water")).isNull();
            assertThat(TextRules.plainLine("Sample" + space + "Person")).isTrue();
            assertThat(TextRules.outerWhiteSpace("Clean" + space + "water")).isFalse();
        }
        assertThat(TextRules.outerWhiteSpace("")).isFalse();
        assertThat(TextRules.outerWhiteSpace("Housing")).isFalse();
    }

    @Test
    void theOperatorCommandsTrimEverySpaceSeparatorAndKeepTheRestToBeRefused() {
        // A space separator at an end is trimmed, as the screens trim; the white space left is a control
        // character or a line or paragraph separator, which stays and is refused (contract 0.12.1, R1).
        for (int point : unicodeWhiteSpace()) {
            String space = Character.toString(point);
            String trimmed = TextRules.trimSpaces(space + "Sample Admin" + space);
            if (Character.getType(point) == Character.SPACE_SEPARATOR) {
                assertThat(trimmed).as("U+%04X", point).isEqualTo("Sample Admin");
            } else {
                assertThat(TextRules.plainLine(trimmed)).as("U+%04X", point).isFalse();
            }
        }
    }
}
