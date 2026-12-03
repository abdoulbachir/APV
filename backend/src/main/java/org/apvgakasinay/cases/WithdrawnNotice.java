package org.apvgakasinay.cases;

/**
 * The neutral notice that replaces the texts of a case withdrawn from view (contract/case-administration.md
 * 6.6; financial-terms.md 7). It says that the case was withdrawn and that its numbers stay
 * public, nothing about the person. Case administration writes it over the case's texts; the
 * money operations write its sentence as the public reason of a transfer touching such a case
 * (contract/money-out.md 3.4). The French goes through the translation review with the rest of
 * the wording.
 */
public final class WithdrawnNotice {

    public static final String TITLE_EN = "Case withdrawn";
    public static final String TITLE_FR = "Cas retiré";
    public static final String TEXT_EN = "This case was withdrawn at the request of the person concerned. Its totals and its record of gifts stay public.";
    public static final String TEXT_FR = "Ce cas a été retiré à la demande de la personne concernée. Ses montants et l'historique de ses dons restent publics.";

    private WithdrawnNotice() {
    }
}
