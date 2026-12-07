package org.apvgakasinay.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * {@code contract/tests/email-addresses.json} (contract 0.13.1, I&S 2.1): the one list of
 * addresses the rule accepts and refuses, shared by the contract's check, the backend and the
 * frontend. Read from the repository each time, never a copy. Every address in it is fictional.
 * The server never trims; {@code trimmedBy} names where a refused address is typed and trimmed
 * first, and then taken: the operator commands trim the space separators (DL 3.3), the screens
 * as String.prototype.trim() does.
 *
 * <p>{@link #lengthEdges} is not the contract's list: it is built here, at the edges of the
 * length counted in code points.
 */
public final class EmailAddressList {

    /**
     * One address of the list; {@code code} is the field code of a refused one, null for an accepted
     * one; {@code trimmedBy} the sides that take a refused one once trimmed ("operator", "screens").
     */
    public record Entry(String address, String why, String code, List<String> trimmedBy) {

        /** Whether the operator commands take it, trimmed, as I&S 2.1 says. */
        public boolean takenByTheOperatorTrimmed() {
            return trimmedBy.contains("operator");
        }

        /** An operator command reads one line per answer: a line break cannot be typed into it (1.4b). */
        public boolean typable() {
            return address.indexOf('\n') < 0 && address.indexOf('\r') < 0;
        }

        /** How a failure names the entry: why it is listed and its length, never its control characters raw. */
        public String named() {
            int codePoints = address.codePointCount(0, address.length());
            return "\"" + why + "\" (" + codePoints + " code points"
                    + (codePoints == address.length() ? "" : ", " + address.length() + " UTF-16 units") + ")";
        }
    }

    private static final Set<String> CODES = Set.of("too_short", "too_long", "invalid_format");
    private static final Set<String> SIDES = Set.of("operator", "screens");

    private EmailAddressList() {
    }

    public static List<Entry> accepted() {
        return entries("accepted");
    }

    public static List<Entry> refused() {
        return entries("refused");
    }

    /**
     * The edges of the length, which I&S 2.1 and openapi.yaml count in code points (6 to 254
     * characters; minLength and maxLength are JSON Schema lengths): a character outside the Basic
     * Multilingual Plane is one code point but two UTF-16 units. All refused, each with the code
     * every reader gives. Not in the contract's list.
     */
    public static List<Entry> lengthEdges() {
        String astral = Character.toString(0x1F600);
        String labels = ("a".repeat(63) + ".").repeat(3);
        List<Entry> edges = List.of(
                new Entry(astral + "@b.c", "5 code points and 6 UTF-16 units: too short", "too_short", List.of()),
                new Entry(astral + "@b.co", "6 code points with a character outside the BMP: long enough, not the rule", "invalid_format", List.of()),
                new Entry("d" + astral + "@" + labels + "a".repeat(59),
                        "254 code points and 255 UTF-16 units: not too long, not the rule", "invalid_format", List.of()),
                new Entry("d" + astral + "@" + labels + "a".repeat(60), "255 code points: too long", "too_long", List.of()));
        int[] codePoints = {5, 6, 254, 255};
        for (int i = 0; i < edges.size(); i++) {
            String address = edges.get(i).address();
            assertThat(address.codePointCount(0, address.length())).as(edges.get(i).named()).isEqualTo(codePoints[i]);
            assertThat(address.length()).as(edges.get(i).named()).isEqualTo(codePoints[i] + 1);
        }
        return edges;
    }

    private static List<Entry> entries(String part) {
        JsonNode list;
        try {
            list = Json.parse(Files.readString(Repo.contract("tests/email-addresses.json")));
        } catch (IOException unreadable) {
            throw new AssertionError("cannot read contract/tests/email-addresses.json", unreadable);
        }
        List<Entry> entries = new ArrayList<>();
        for (JsonNode entry : list.path(part)) {
            String code = entry.hasNonNull("code") ? entry.get("code").asText() : null;
            List<String> trimmedBy = new ArrayList<>();
            entry.path("trimmedBy").forEach(side -> trimmedBy.add(side.asText()));
            entries.add(new Entry(entry.get("address").asText(), entry.get("why").asText(), code, List.copyOf(trimmedBy)));
        }
        assertThat(entries).as("the list's " + part + " addresses").isNotEmpty();
        for (Entry entry : entries) {
            if (part.equals("refused")) {
                assertThat(CODES).as("the code of " + entry.named()).contains(entry.code());
                assertThat(SIDES).as("the trimmedBy of " + entry.named()).containsAll(entry.trimmedBy());
            } else {
                assertThat(entry.code()).as("an accepted address has no code: " + entry.named()).isNull();
                assertThat(entry.trimmedBy()).as("an accepted address is taken as typed: " + entry.named()).isEmpty();
            }
        }
        return List.copyOf(entries);
    }
}
