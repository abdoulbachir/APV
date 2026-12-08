package org.apvgakasinay.siteadmin.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.apvgakasinay.identity.DerivedKeys;
import org.junit.jupiter.api.Test;

/**
 * A cursor of the audit log's "Older" is accepted only exactly as this server issued it (SI 3.1:
 * a cursor this server did not give is refused). Each of its two parts is base64url without
 * padding; when a part's length leaves bits in its last character that no byte uses, Java's
 * decoder ignores them, so other spellings of that character decode to the same bytes. The flaky
 * AuditLogIT.a3_2b of PR #64 changed that character and sometimes changed nothing.
 */
class AuditCursorsTest {

    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";

    private final AuditCursors cursors = new AuditCursors(new DerivedKeys(null) {
        @Override
        public byte[] derive(String label) {
            return new byte[32];
        }
    });

    @Test
    void everyOtherSpellingOfEachPartsLastCharacterIsRefused() {
        // Numbers parts of 7, 15 and 6 characters leave 2, 2 and 4 unused bits (4, 4 and 16 spellings); 4 and 8 leave none.
        for (AuditCursors.Position position : List.of(new AuditCursors.Position(61, 60), new AuditCursors.Position(123456, 7890),
                new AuditCursors.Position(12, 3), new AuditCursors.Position(7, 1), new AuditCursors.Position(12, 345))) {
            String issued = cursors.issue(position, 4, "filters");
            assertThat(cursors.verify(issued, 4, "filters")).contains(position);
            int dot = issued.indexOf('.');
            List<String> others = new ArrayList<>();
            others.addAll(spellings(issued, dot - 1));
            others.addAll(spellings(issued, issued.length() - 1));
            // The signature's 43 characters leave 2 unused bits: its last character has 4 spellings, 3 of them others.
            assertThat(spellings(issued, issued.length() - 1)).hasSize(3);
            for (String other : others) {
                assertThat(cursors.verify(other, 4, "filters")).as("another spelling of %s", position).isEmpty();
            }
        }
    }

    @Test
    void aChangedMiddleCharacterPaddingOrAnotherSearchIsRefused() {
        AuditCursors.Position position = new AuditCursors.Position(61, 60);
        String issued = cursors.issue(position, 4, "filters");
        int dot = issued.indexOf('.');
        int middle = dot + 1 + (issued.length() - dot - 1) / 2;
        char at = issued.charAt(middle);
        String changed = issued.substring(0, middle) + ALPHABET.charAt((ALPHABET.indexOf(at) + 1) % 64) + issued.substring(middle + 1);
        assertThat(cursors.verify(changed, 4, "filters")).isEmpty();
        String numbersChanged = ALPHABET.charAt((ALPHABET.indexOf(issued.charAt(0)) + 1) % 64) + issued.substring(1);
        assertThat(cursors.verify(numbersChanged, 4, "filters")).isEmpty();
        assertThat(cursors.verify(issued + "=", 4, "filters")).isEmpty();
        assertThat(cursors.verify(issued.substring(0, dot) + "=." + issued.substring(dot + 1), 4, "filters")).isEmpty();
        assertThat(cursors.verify(issued, 5, "filters")).isEmpty();
        assertThat(cursors.verify(issued, 4, "other filters")).isEmpty();
        assertThat(cursors.verify("not a cursor", 4, "filters")).isEmpty();
        assertThat(cursors.verify(issued, 4, "filters")).contains(position);
    }

    /** The other characters that leave the decoded bytes of the part ending at {@code last} unchanged. */
    private static List<String> spellings(String cursor, int last) {
        int start = cursor.lastIndexOf('.', last) + 1;
        int unusedBits = (last - start + 1) * 6 % 8;
        int same = 1 << unusedBits;
        int index = ALPHABET.indexOf(cursor.charAt(last));
        List<String> others = new ArrayList<>();
        for (int other = index & ~(same - 1); other < (index & ~(same - 1)) + same; other++) {
            if (other != index) {
                others.add(cursor.substring(0, last) + ALPHABET.charAt(other) + cursor.substring(last + 1));
            }
        }
        return others;
    }
}
