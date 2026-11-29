package org.apvgakasinay.team.internal;

/**
 * The text of a member as a request gives it: all four fields of TeamMemberWriteRequest, the
 * short text and the description of the photo null when there is none. Each pair is both
 * languages or none; the request validated every value under the rule of
 * contract/team-members.md 1.3.
 */
public record TeamText(String name, String titleEn, String titleFr, String bioEn, String bioFr, String altEn, String altFr) {

    /** Never the text itself, in any log (contract/team-members.md, section 9). */
    @Override
    public String toString() {
        return "TeamText[not shown]";
    }
}
