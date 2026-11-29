package org.apvgakasinay.shared;

import java.util.HashSet;
import java.util.Set;

/**
 * The characters a name may not hold, beyond the control characters every text field refuses:
 * one list for the team's texts (contract/team-members.md 1.3) and for a donor's names
 * (contract/donation-lifecycle.md 3.3), so the two rules cannot drift apart. A value holding one
 * is refused, never repaired.
 */
public final class NameCharacters {

    /** Characters that change the direction of text: U+061C, U+200E, U+200F, U+202A to U+202E, U+2066 to U+2069. */
    static final Set<Integer> DIRECTION;

    /**
     * Characters that show as nothing (owner decision of 2026-11-29): U+200B, U+FEFF, U+00AD,
     * U+2060 to U+2064, U+180E, U+034F, and the Hangul fillers U+115F, U+1160, U+3164, U+FFA0,
     * which count as letters. ZWNJ and ZWJ (U+200C, U+200D) and the variation selectors are not
     * here: names in Persian and Indic scripts, and emoji, need them.
     */
    static final Set<Integer> INVISIBLE = Set.of(0x200B, 0xFEFF, 0x00AD, 0x2060, 0x2061, 0x2062, 0x2063, 0x2064, 0x180E, 0x034F,
            0x115F, 0x1160, 0x3164, 0xFFA0);

    static {
        Set<Integer> direction = new HashSet<>(Set.of(0x061C, 0x200E, 0x200F));
        for (int point = 0x202A; point <= 0x202E; point++) {
            direction.add(point);
        }
        for (int point = 0x2066; point <= 0x2069; point++) {
            direction.add(point);
        }
        DIRECTION = Set.copyOf(direction);
    }

    private NameCharacters() {
    }

    /** True when the text holds a character that turns the direction of text or shows as nothing. */
    public static boolean refused(String text) {
        return text.codePoints().anyMatch(point -> DIRECTION.contains(point) || INVISIBLE.contains(point));
    }
}
