package org.apvgakasinay.cases;

/** Public view of an update posted on a case. */
public record CaseUpdateResponse(
        String id,
        String caseCode,
        String text,
        String textLanguage,
        String photoUrl,
        String photoAlt,
        String photoAltLanguage,
        String date,
        String author,
        String authorAvatarUrl) {

    /** Never its texts: Spring writes answers to the log at TRACE, and a withdrawn case's texts must disappear (F3 of the M4 review). */
    @Override
    public String toString() {
        return "CaseUpdateResponse[not shown]";
    }

}
