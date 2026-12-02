package org.apvgakasinay.cases;

/** Public view of a category. Both labels are always present. */
public record CategoryResponse(String id, Labels labels, int position, boolean active) {

    /** Never its texts: Spring writes answers to the log at TRACE, and a withdrawn case's texts must disappear (F3 of the M4 review). */
    @Override
    public String toString() {
        return "CategoryResponse[not shown]";
    }


    public record Labels(String en, String fr) {
    }
}
