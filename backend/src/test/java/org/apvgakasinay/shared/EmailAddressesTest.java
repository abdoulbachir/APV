package org.apvgakasinay.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.apvgakasinay.support.Contract;
import org.apvgakasinay.support.EmailAddressList;
import org.junit.jupiter.api.Test;

/**
 * The one address rule (I&S 2.1, contract 0.13.1) against the contract's own list,
 * {@code contract/tests/email-addresses.json}, read from the repository: every accepted address
 * passes, every refused one fails, and for the reason its code names. The length is counted in
 * code points, as the contract counts it.
 */
class EmailAddressesTest {

    @Test
    void everyAcceptedAddressOfTheContractsListPasses() {
        for (EmailAddressList.Entry entry : EmailAddressList.accepted()) {
            assertThat(EmailAddresses.wellFormed(entry.address())).as(entry.named()).isTrue();
            assertThat(EmailAddresses.accepted(entry.address())).as(entry.named()).isTrue();
        }
    }

    @Test
    void everyRefusedAddressOfTheContractsListFailsForTheReasonItsCodeNames() {
        for (EmailAddressList.Entry entry : EmailAddressList.refused()) {
            String address = entry.address();
            assertThat(EmailAddresses.accepted(address)).as(entry.named()).isFalse();
            // The length first: too_short and too_long, then the form, invalid_format.
            assertThat(EmailAddresses.refusal(address).map(EmailAddresses.Refusal::code)).as(entry.named()).contains(entry.code());
            if (entry.code().equals("invalid_format")) {
                assertThat(EmailAddresses.wellFormed(address)).as(entry.named()).isFalse();
            }
        }
        for (EmailAddressList.Entry entry : EmailAddressList.accepted()) {
            assertThat(EmailAddresses.refusal(entry.address())).as(entry.named()).isEmpty();
        }
    }

    @Test
    void theLengthIsCountedInCodePointsAtItsEdges() {
        // I&S 2.1 "6 to 254 characters"; openapi.yaml minLength and maxLength are JSON Schema lengths, in code points.
        assertThat(EmailAddresses.length(Character.toString(0x1F600) + "@b.c")).isEqualTo(5);
        for (EmailAddressList.Entry entry : EmailAddressList.lengthEdges()) {
            assertThat(EmailAddresses.refusal(entry.address()).map(EmailAddresses.Refusal::code)).as(entry.named()).contains(entry.code());
            assertThat(EmailAddresses.accepted(entry.address())).as(entry.named()).isFalse();
        }
        // The same addresses with the character outside the BMP replaced by an ASCII letter are short, accepted, accepted, long.
        List<Boolean> plain = EmailAddressList.lengthEdges().stream()
                .map(entry -> EmailAddresses.accepted(entry.address().replace(Character.toString(0x1F600), "x"))).toList();
        assertThat(plain).containsExactly(false, true, true, false);
    }

    @Test
    void theOperatorCommandsTrimTakesExactlyTheEntriesMarkedOperator() {
        // The commands trim the space separators of what is typed (TextRules.trimSpaces, DL 3.3), then apply
        // the rule: what that takes of the refused entries is what the list's trimmedBy says, no more.
        for (EmailAddressList.Entry entry : EmailAddressList.refused()) {
            assertThat(EmailAddresses.accepted(TextRules.trimSpaces(entry.address()))).as(entry.named())
                    .isEqualTo(entry.takenByTheOperatorTrimmed());
        }
    }

    @Test
    void theRuleIsTheContractsPatternAndLengths() {
        JsonNode schema = Contract.get().schema("EmailAddress");
        assertThat(EmailAddresses.PATTERN).isEqualTo(schema.get("pattern").asText());
        assertThat(EmailAddresses.MIN_LENGTH).isEqualTo(schema.get("minLength").asInt());
        assertThat(EmailAddresses.MAX_LENGTH).isEqualTo(schema.get("maxLength").asInt());
    }

    @Test
    void aLineBreakLastOrADomainOutsideAsciiIsRefused() {
        // Java's "$" also matches before a final line break; matches() still needs the whole value.
        assertThat(EmailAddresses.accepted("sample.donor@example.org\n")).isFalse();
        assertThat(EmailAddresses.accepted("sample.donor@example.org\r\n")).isFalse();
        assertThat(EmailAddresses.accepted("donor@example.123\n")).isFalse();
        assertThat(EmailAddresses.accepted("donor@b" + Character.toString(0xFC) + "cher.example")).isFalse();
        assertThat(EmailAddresses.accepted("donor@xn--bcher-kva.example")).isTrue();
        assertThat(EmailAddresses.accepted(null)).isFalse();
    }
}
