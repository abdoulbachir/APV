package org.apvgakasinay.identity;

import java.util.function.BooleanSupplier;

/**
 * Work the email worker does before it sends, for another module (contract/case-administration.md
 * 12.9): turning due case email jobs into outbox rows. Called on the email worker's thread, with no
 * transaction open; it stops before its next item once {@code stopping} says so.
 */
public interface EmailJobs {

    /** Handles what is due. Returns how many jobs were handled. */
    int handleDue(BooleanSupplier stopping);
}
