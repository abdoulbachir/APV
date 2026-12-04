package org.apvgakasinay.identity;

import java.time.LocalDate;
import java.util.List;

/**
 * The emails of contract/super-administration.md 5.1 about payment methods, published by the
 * identity module for the donations module, which decides when they are sent and gives what they
 * say. The identity module sends each to every usable super administrator (I&S 8.6), the one who
 * made the change included, in each one's language, as a security notice through the outbox
 * (EM 2.2, 8). Every method runs in the caller's transaction, the change's own, and returns how
 * many were queued: none when this server does not send email or when there is no usable super
 * administrator yet.
 *
 * <p>{@code who} is the display name of the account that made the change, or null when the
 * operator command did.
 */
public interface SuperAdminMail {

    /** A method as the emails name it: its identifier and both names. */
    record Method(String id, String nameEn, String nameFr) {
    }

    /** One recipient field, in full (D7): recipient details are public by nature (DL 2.2). */
    record Field(String labelEn, String labelFr, String value) {
    }

    /** A details version, as the emails show it. */
    record Details(int revision, List<Field> fields) {
    }

    /** The eligibility attestation of an activation (DL 2.5). */
    record Attestation(String checkedBy, LocalDate checkedOn, String notes) {
    }

    /** True when this server sends email (EM 2.4); otherwise nothing is ever queued. */
    boolean sending();

    int methodCreated(String who, Method method, String currency);

    int methodRenamed(String who, Method before, Method after);

    int methodsReordered(String who, List<Method> order);

    int currencyChanged(String who, Method method, String before, String after);

    /** {@code before} is null for a method's first version. */
    int detailsPublished(String who, Method method, Details newer, Details before);

    /** {@code attestation} is null when the method was activated without one (dev and test). */
    int methodActivated(String who, Method method, Attestation attestation);

    int methodDeactivated(String who, Method method);
}
