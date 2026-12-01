package org.apvgakasinay.identity.internal.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * E1 of the email review: Spring writes each answer to the log at DEBUG and TRACE by its text.
 * The answer of the sign-up link check holds the address, so its text never does.
 */
class EmailAnswersTest {

    @Test
    void theLinkChecksAnswerNeverPrintsTheAddress() {
        String text = new EmailController.LinkCheck("ignatius.feverfew@example.org").toString();
        assertThat(text).isEqualTo("LinkCheck[not shown]");
    }
}
