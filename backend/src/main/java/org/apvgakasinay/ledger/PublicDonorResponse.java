package org.apvgakasinay.ledger;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Public view of one donor listing. The amount is net of refunds and reversals.
 *
 * <p>{@code avatarAlt} and {@code avatarAltLanguage} (contract 0.7.0) are present exactly when the
 * picture is an account's, which always has a description (contract/donor-accounts.md 6.3), and
 * absent otherwise, so an answer without such a picture is the answer of version 0.6.0.
 */
public record PublicDonorResponse(String id, String name, long amount, String date, String avatarUrl,
                                  @JsonInclude(JsonInclude.Include.NON_NULL) String avatarAlt,
                                  @JsonInclude(JsonInclude.Include.NON_NULL) String avatarAltLanguage) {

    /** Never its texts: Spring writes answers to the log at TRACE, and a withdrawn case's texts must disappear (F3 of the M4 review). */
    @Override
    public String toString() {
        return "PublicDonorResponse[not shown]";
    }

}
