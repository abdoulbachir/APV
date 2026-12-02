package org.apvgakasinay.caseadmin.internal;

import org.apvgakasinay.identity.StaffAccess;
import org.apvgakasinay.shared.ApiException;
import org.springframework.http.HttpStatus;

/**
 * Who may do what to a case, decided at step 8 from the case's state (contract/case-administration.md
 * 13): the table of operation × state × who, and the order of its answers. The state is checked
 * first, for everyone (409 {@code case_state_conflict} when nobody may do it in that state), then
 * this account's authority over the case in that state (403 {@code forbidden}).
 *
 * <p>"Published" is {@code active}, {@code funded}, {@code delivered} or {@code closed}; a withdrawn
 * case is a column of its own, whatever its status.
 */
final class CaseRules {

    static final String MANAGE = "cases.manage";
    static final String REVIEW = "cases.review";
    static final String POST_UPDATES = "case_updates.post";

    /** The columns of the table. */
    enum State {
        DRAFT, IN_REVIEW, PUBLISHED, WITHDRAWN;

        static State of(String status, boolean withdrawn) {
            if (withdrawn) {
                return WITHDRAWN;
            }
            return switch (status) {
                case "draft" -> DRAFT;
                case "in_review" -> IN_REVIEW;
                default -> PUBLISHED;
            };
        }
    }

    /** The rows of the table. */
    enum Operation {
        /** Texts, the private record, pictures (upload, replace, order, describe). */
        EDIT,
        /** Removing a picture: on a published case any holder may (taking content down). */
        REMOVE_PICTURE,
        CONSENT_NARROW,
        CONSENT_WIDEN,
        SUBMIT,
        WITHDRAW_SUBMISSION,
        REVIEW,
        DELETE,
        /** Pause, resume, end the collection, deliver, close, reopen, clear the review flag, the handover picture. */
        LIFECYCLE,
        POST_UPDATE,
        /** Translate or remove an update, describe an update picture. */
        MANAGE_UPDATE,
        WITHDRAW
    }

    private CaseRules() {
    }

    static ApiException stateConflict() {
        return ApiException.of(HttpStatus.CONFLICT, "case_state_conflict", "The case is not in a state that allows this");
    }

    static ApiException forbidden() {
        return ApiException.of(HttpStatus.FORBIDDEN, "forbidden", "Not allowed for this account");
    }

    /**
     * Refuses the operation, or returns normally. {@code author} is whether the account created
     * the case.
     */
    static void check(Operation operation, State state, StaffAccess.Staff staff, boolean author) {
        if (!possible(operation, state)) {
            throw stateConflict();
        }
        if (!allowed(operation, state, staff, author)) {
            throw forbidden();
        }
    }

    /** Whether anyone may do it in this state. */
    static boolean possible(Operation operation, State state) {
        return switch (operation) {
            case EDIT, CONSENT_NARROW, CONSENT_WIDEN, REMOVE_PICTURE -> state != State.WITHDRAWN;
            case SUBMIT, DELETE -> state == State.DRAFT;
            case WITHDRAW_SUBMISSION, REVIEW -> state == State.IN_REVIEW;
            case LIFECYCLE, POST_UPDATE, MANAGE_UPDATE, WITHDRAW -> state == State.PUBLISHED;
        };
    }

    /** Whether this account may, the state allowing it for someone. */
    static boolean allowed(Operation operation, State state, StaffAccess.Staff staff, boolean author) {
        boolean reviewer = staff.holds(REVIEW);
        return switch (operation) {
            case EDIT, CONSENT_NARROW, CONSENT_WIDEN -> switch (state) {
                case DRAFT -> author || reviewer;
                case PUBLISHED -> operation == Operation.CONSENT_NARROW || reviewer;
                default -> reviewer;
            };
            case REMOVE_PICTURE -> switch (state) {
                case DRAFT -> author || reviewer;
                case PUBLISHED -> staff.holds(MANAGE);
                default -> reviewer;
            };
            case SUBMIT, WITHDRAW_SUBMISSION -> author;
            case REVIEW -> reviewer;
            case DELETE -> author || reviewer;
            case LIFECYCLE, WITHDRAW, MANAGE_UPDATE -> staff.holds(MANAGE);
            case POST_UPDATE -> staff.holds(POST_UPDATES);
        };
    }
}
