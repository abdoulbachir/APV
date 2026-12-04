package org.apvgakasinay.shared;

/**
 * The budget of staff work of one account (contract/donation-lifecycle.md 12.2): one count of
 * reads and one of writes, shared by every staff screen whichever module serves it. The donations
 * module keeps the counters; a module that does not know it asks for this.
 *
 * <p>Each count runs before the operation's transaction, in a transaction of its own, and answers
 * 429 with Retry-After when the minute's budget is spent.
 */
public interface StaffWork {

    /** Counts one staff read of the caller's account. */
    void read(ApiCaller caller);

    /** Counts one staff write of the caller's account. */
    void write(ApiCaller caller);
}
