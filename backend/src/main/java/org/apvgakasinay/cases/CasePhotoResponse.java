package org.apvgakasinay.cases;

/** An additional public picture of a case. */
public record CasePhotoResponse(String id, String url, String thumbnailUrl, String alt, String altLanguage, int position) {

    /** Never its texts: Spring writes answers to the log at TRACE, and a withdrawn case's texts must disappear (F3 of the M4 review). */
    @Override
    public String toString() {
        return "CasePhotoResponse[not shown]";
    }

}
