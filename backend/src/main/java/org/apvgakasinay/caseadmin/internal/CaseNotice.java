package org.apvgakasinay.caseadmin.internal;

import org.apvgakasinay.cases.WithdrawnNotice;

/**
 * The neutral notice that replaces the texts of a case withdrawn from view (contract/case-administration.md
 * 6.6; financial-terms.md 7), as the cases module publishes it ({@link WithdrawnNotice}): the money
 * operations write the same sentence as a transfer's public reason (contract/money-out.md 3.4).
 */
final class CaseNotice {

    static final String TITLE_EN = WithdrawnNotice.TITLE_EN;
    static final String TITLE_FR = WithdrawnNotice.TITLE_FR;
    static final String TEXT_EN = WithdrawnNotice.TEXT_EN;
    static final String TEXT_FR = WithdrawnNotice.TEXT_FR;

    private CaseNotice() {
    }
}
