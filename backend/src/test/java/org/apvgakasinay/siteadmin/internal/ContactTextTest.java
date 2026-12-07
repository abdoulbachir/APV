package org.apvgakasinay.siteadmin.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * SI 4.1 and D11: a whole tracking code is one standing alone, with no letter or digit right before
 * or right after it. The M8 re-check's R1: a letter or digit outside the Basic Multilingual Plane
 * counts like any other. Failures name the case, never the text, which holds a code.
 */
class ContactTextTest {

    /** A fictional code of the code's alphabet (DL 5), as in ContactFormIT. */
    private static final String CODE = "K7QM-3XRT-9PZB-HW4N-CD2F";

    private static final String BOLD_CAPITAL_A = Character.toString(0x1D400);
    private static final String DESERET_SMALL_YEE = Character.toString(0x10437);
    private static final String BOLD_DIGIT_ZERO = Character.toString(0x1D7CE);
    private static final String EARTH_GLOBE = Character.toString(0x1F30D);
    private static final String LONE_HIGH = String.valueOf((char) 0xD835);
    private static final String LONE_LOW = String.valueOf((char) 0xDC00);

    /** The rule as it was written before R1, kept here to show nothing else changed. */
    private static final String SYMBOL = "[0-9A-HJKMNP-TV-Za-hjkmnp-tv-z]";
    private static final Pattern BEFORE_R1 = Pattern.compile(
            "(?<![\\p{L}\\p{N}])" + SYMBOL + "{4}(?:[- ]?" + SYMBOL + "{4}){4}(?![\\p{L}\\p{N}])");

    /** The cases read the wrong way, by name: each test lists them all, then fails if there is one. */
    private final List<String> wrong = new ArrayList<>();

    private void accepted(String text, String what) {
        if (ContactText.holdsTrackingCode(text)) {
            wrong.add(what + ": refused, should be accepted");
        }
    }

    private void refused(String text, String what) {
        if (!ContactText.holdsTrackingCode(text)) {
            wrong.add(what + ": accepted, should be refused");
        }
    }

    @AfterEach
    void noCaseReadTheWrongWay() {
        assertThat(wrong).isEmpty();
    }

    @Test
    void anAstralLetterOrDigitRightBeforeACodeMeansItDoesNotStandAlone() {
        accepted("Item " + BOLD_CAPITAL_A + CODE + ".", "U+1D400 right before");
        accepted(DESERET_SMALL_YEE + CODE + " was printed on the box.", "U+10437 right before, at the start");
        accepted("Line " + BOLD_DIGIT_ZERO + CODE + ".", "U+1D7CE right before");
        accepted("Item " + BOLD_CAPITAL_A + CODE.toLowerCase(java.util.Locale.ROOT).replace('-', ' ') + ".",
                "U+1D400 right before a lower-case code with spaces");
    }

    @Test
    void anAstralLetterOrDigitRightAfterACodeMeansItDoesNotStandAlone() {
        accepted("Item " + CODE + BOLD_CAPITAL_A + ".", "U+1D400 right after");
        accepted("Item " + CODE + DESERET_SMALL_YEE, "U+10437 right after, at the end");
        accepted("Line " + CODE + BOLD_DIGIT_ZERO + ".", "U+1D7CE right after");
    }

    @Test
    void aLoneSurrogateOrAnAstralSymbolIsNeitherALetterNorADigit() {
        for (String[] around : List.of(new String[] {LONE_HIGH, "a lone high surrogate"}, new String[] {LONE_LOW, "a lone low surrogate"},
                new String[] {EARTH_GLOBE, "U+1F30D"})) {
            refused("Item " + around[0] + CODE + ".", around[1] + " right before");
            refused("Item " + CODE + around[0] + ".", around[1] + " right after");
            refused(around[0] + CODE, around[1] + " right before, at the start");
            refused(CODE + around[0], around[1] + " right after, at the end");
        }
        // Half of an astral letter whose other half is on the far side of the code: still lone.
        refused(LONE_HIGH + CODE + LONE_LOW, "a high surrogate before and a low one after");
    }

    @Test
    void aLetterOrDigitInsideTheBmpIsUnchanged() {
        for (String[] around : List.of(new String[] {"\u00E9", "e with acute"}, new String[] {"7", "a digit"},
                new String[] {"\u0661", "an Arabic-Indic digit"}, new String[] {"x", "a letter"})) {
            accepted("Item " + around[0] + CODE + ".", around[1] + " right before");
            accepted("Item " + CODE + around[0] + ".", around[1] + " right after");
        }
        refused("My code is " + CODE + ".", "a code standing alone");
        refused("Code: " + CODE.toLowerCase(java.util.Locale.ROOT).replace('-', ' '), "a lower-case code with spaces");
        refused(CODE.replace("-", ""), "a code with nothing between the groups, alone");
    }

    @Test
    void aCodeAfterAnAstralLetterAndASpaceStandsAlone() {
        refused("Item " + BOLD_CAPITAL_A + " " + CODE + ".", "U+1D400, a space, then a code");
        refused(DESERET_SMALL_YEE + "-" + CODE, "U+10437, a dash, then a code");
    }

    @Test
    void aCandidateThatDoesNotStandAloneNeverHidesACodeLaterInTheText() {
        // Six groups after an astral letter: the five from the first group do not stand alone, the
        // five from the second do (a dash before, a space after). They overlap.
        refused("Item " + BOLD_CAPITAL_A + "ABCD-EFGH-JKMN-PQRS-TVWX-YZ01 thanks", "a code inside a longer candidate");
        refused("Item " + BOLD_CAPITAL_A + CODE + ", and my code is " + CODE + ".", "a code after a candidate");
        accepted("Item " + BOLD_CAPITAL_A + "ABCD-EFGH-JKMN-PQRS-TVWX" + BOLD_DIGIT_ZERO, "a candidate with astral characters on both sides");
    }

    @Test
    void insideTheBmpTheRuleIsTheOneWrittenBefore() {
        // Random texts of code symbols, separators, BMP letters and digits, punctuation and spaces:
        // the code-point rule and the expression it replaces agree on every one.
        String[] pieces = {"K7QM", "3XRT", "9PZB", "hw4n", "cd2f", "-", " ", "--", "\u00E9", "7", "\u0661", "I", "O", ".", ",", "x", "\n",
            CODE, "ABCD-EFGH-JKMN-PQRS-TVWX-YZ01"};
        Random random = new Random(20261206L);
        List<Integer> differing = new ArrayList<>();
        int found = 0;
        for (int round = 0; round < 20_000; round++) {
            StringBuilder text = new StringBuilder();
            int length = 1 + random.nextInt(12);
            for (int i = 0; i < length; i++) {
                text.append(pieces[random.nextInt(pieces.length)]);
            }
            boolean before = BEFORE_R1.matcher(text).find();
            if (before) {
                found++;
            }
            if (ContactText.holdsTrackingCode(text.toString()) != before) {
                differing.add(round);
            }
        }
        assertThat(differing).as("rounds where the two rules differ").isEmpty();
        assertThat(found).as("rounds holding a code").isBetween(1_000, 19_000);
    }
}
