package org.apvgakasinay.caseadmin.internal;

/**
 * The neutral notice that replaces the texts of a case withdrawn from view (contract/case-administration.md
 * 6.6; financial-terms.md 7). It says that the case was withdrawn and that its numbers stay
 * public, nothing about the person. The French goes through the translation review with the
 * rest of the milestone's wording.
 */
final class CaseNotice {

    static final String TITLE_EN = "Case withdrawn";
    static final String TITLE_FR = "Cas retiré";
    static final String TEXT_EN = "This case was withdrawn at the request of the person concerned. Its totals and its record of gifts stay public.";
    static final String TEXT_FR = "Ce cas a été retiré à la demande de la personne concernée. Ses montants et l'historique de ses dons restent publics.";

    private CaseNotice() {
    }
}
