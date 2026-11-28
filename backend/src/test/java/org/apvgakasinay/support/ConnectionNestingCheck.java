package org.apvgakasinay.support;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Applied to every test of the build (registered in META-INF/services, switched on in
 * junit-platform.properties): a test fails when, while it ran, any thread of the application
 * asked for a database connection while already holding one (see {@link ConnectionNesting}), a
 * request wrote to the database outside any transaction (see {@link WritesOutsideTransactions}),
 * or a request asked for a database connection after its answer had started to leave (see
 * {@link AfterTheAnswerStarted}).
 */
public final class ConnectionNestingCheck implements BeforeEachCallback, AfterEachCallback {

    @Override
    public void beforeEach(ExtensionContext context) {
        // What an earlier test class left unreported (in a hook that ran after its last check) is not this test's.
        ConnectionNesting.drain();
        WritesOutsideTransactions.drain();
        AfterTheAnswerStarted.drain();
    }

    @Override
    public void afterEach(ExtensionContext context) {
        List<String> found = ConnectionNesting.drain();
        if (!found.isEmpty()) {
            Set<String> distinct = new LinkedHashSet<>(found);
            throw new AssertionError(found.size() + " time(s), in " + distinct.size() + " place(s), " + String.join("\n", distinct));
        }
        List<String> written = WritesOutsideTransactions.drain();
        if (!written.isEmpty()) {
            Set<String> distinct = new LinkedHashSet<>(written);
            throw new AssertionError(written.size() + " time(s), in " + distinct.size() + " place(s), " + String.join("\n", distinct));
        }
        List<String> late = AfterTheAnswerStarted.drain();
        if (!late.isEmpty()) {
            Set<String> distinct = new LinkedHashSet<>(late);
            throw new AssertionError(late.size() + " time(s), in " + distinct.size() + " place(s), " + String.join("\n", distinct));
        }
    }
}
