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
 */
public final class EmailAddressList {

    /** One address of the list; {@code code} is the field code of a refused one, null for an accepted one. */
    public record Entry(String address, String why, String code) {

        /** How a failure names the entry: why it is listed and its length, never its control characters raw. */
        public String named() {
            return "\"" + why + "\" (" + address.length() + " characters)";
        }
    }

    private static final Set<String> CODES = Set.of("too_short", "too_long", "invalid_format");

    private EmailAddressList() {
    }

    public static List<Entry> accepted() {
        return entries("accepted");
    }

    public static List<Entry> refused() {
        return entries("refused");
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
            entries.add(new Entry(entry.get("address").asText(), entry.get("why").asText(), code));
        }
        assertThat(entries).as("the list's " + part + " addresses").isNotEmpty();
        for (Entry entry : entries) {
            if (part.equals("refused")) {
                assertThat(CODES).as("the code of " + entry.named()).contains(entry.code());
            } else {
                assertThat(entry.code()).as("an accepted address has no code: " + entry.named()).isNull();
            }
        }
        return List.copyOf(entries);
    }
}
