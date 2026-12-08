package org.apvgakasinay.identity.internal.email;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.mail.Address;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.Random;
import org.apvgakasinay.shared.EmailAddresses;
import org.apvgakasinay.support.EmailAddressList;
import org.junit.jupiter.api.Test;

/**
 * Test 1.4c of contract/tests/security-acceptance.md (contract 0.13.1): the rule and the sender
 * agree. Every address the rule accepts is one the mail library takes as {@link SmtpTransport}
 * makes it: as the recipient of any message, and as the Reply-To of the organisers' copy of a
 * contact message, which is how the contact form's address reaches the library (the M8 cleanup
 * check's P1: such a copy was abandoned). The contract's list first, then addresses drawn at
 * random from everything the rule accepts. EmailAddressRuleIT sends some over the mail catcher.
 */
class AddressRuleAndSenderTest {

    private static final Instant AT = Instant.parse("2026-12-07T12:00:00Z");
    private static final String ATEXT = "abcxyzABCXYZ0189!#$%&'*+/=?^_`{|}~-";
    private static final String LABEL = "abz09-";

    private final SmtpTransport transport = new SmtpTransport(new EmailSettings(EmailSettingsTest.production()));

    @Test
    void everyAcceptedAddressOfTheContractsListIsARecipientAndAReplyToAsTyped() throws Exception {
        for (EmailAddressList.Entry entry : EmailAddressList.accepted()) {
            takenAsTyped(entry.address(), entry.named());
        }
    }

    @Test
    void everyAddressTheRuleAcceptsIsTakenUnchanged() throws Exception {
        // Seeded, so a failure comes back on every run; the drawn addresses are fictional.
        Random random = new Random(20261207L);
        int taken = 0;
        for (int drawn = 0; taken < 20_000; drawn++) {
            String address = drawn(random);
            if (!EmailAddresses.accepted(address)) {
                continue;
            }
            assertThat(new InternetAddress(address).getAddress()).as("drawn address %d", drawn).isEqualTo(address);
            if (taken % 500 == 0) {
                takenAsTyped(address, "drawn address " + drawn);
            }
            taken++;
        }
    }

    /** The message is built as the outbox builds it, then written out as it is sent. */
    private void takenAsTyped(String address, String named) throws MessagingException, IOException {
        MimeMessage toIt = transport.build(address, "<to@apv.life>", new OutboxCipher.Rendered("en", "Confirm your email address", "text",
                "<p>html</p>", ""), AT);
        Address[] recipients = toIt.getRecipients(Message.RecipientType.TO);
        assertThat(recipients).as(named).hasSize(1);
        assertThat(((InternetAddress) recipients[0]).getAddress()).as(named).isEqualTo(address);
        assertThat(header(written(toIt), "To")).as(named).isEqualTo(address);

        MimeMessage copy = transport.build("info@apv.life", "<copy@apv.life>", new OutboxCipher.Rendered("en", "Contact form: a gift", "text",
                "<p>html</p>", "", null, null, address), AT);
        Address[] replyTo = copy.getReplyTo();
        assertThat(replyTo).as(named).hasSize(1);
        assertThat(((InternetAddress) replyTo[0]).getAddress()).as(named).isEqualTo(address);
        assertThat(header(written(copy), "Reply-To")).as(named).isEqualTo(address);
    }

    private static String written(MimeMessage message) throws MessagingException, IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        message.writeTo(out);
        return out.toString(java.nio.charset.StandardCharsets.US_ASCII);
    }

    /** A header's value as a mail program reads it: unfolded (a long line is folded before the address), white space at the ends removed. */
    private static String header(String raw, String name) {
        String headers = "\r\n" + raw.substring(0, raw.indexOf("\r\n\r\n")).replaceAll("\r\n(?=[ \t])", "") + "\r\n";
        int start = headers.indexOf("\r\n" + name + ":");
        assertThat(start).as(name).isNotNegative();
        return headers.substring(start + 2 + name.length() + 1, headers.indexOf("\r\n", start + 2)).strip();
    }

    /** An address near the rule: dot-atoms with every special character, single and double dots, labels with hyphens and digits. */
    private static String drawn(Random random) {
        StringBuilder address = new StringBuilder();
        int local = 1 + random.nextInt(random.nextInt(8) == 0 ? 64 : 12);
        for (int i = 0; i < local; i++) {
            address.append(random.nextInt(6) == 0 ? '.' : ATEXT.charAt(random.nextInt(ATEXT.length())));
        }
        address.append('@');
        int labels = 2 + random.nextInt(3);
        for (int l = 0; l < labels; l++) {
            if (l > 0) {
                address.append('.');
            }
            int length = 1 + random.nextInt(random.nextInt(10) == 0 ? 63 : 8);
            for (int i = 0; i < length; i++) {
                address.append(LABEL.charAt(random.nextInt(LABEL.length())));
            }
        }
        return address.toString();
    }
}
