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
 * asked for a database connection while already holding one. See {@link ConnectionNesting}.
 */
public final class ConnectionNestingCheck implements BeforeEachCallback, AfterEachCallback {

    @Override
    public void beforeEach(ExtensionContext context) {
        // What an earlier test class left unreported (in a hook that ran after its last check) is not this test's.
        ConnectionNesting.drain();
    }

    @Override
    public void afterEach(ExtensionContext context) {
        List<String> found = ConnectionNesting.drain();
        if (!found.isEmpty()) {
            Set<String> distinct = new LinkedHashSet<>(found);
            throw new AssertionError(found.size() + " time(s), in " + distinct.size() + " place(s), " + String.join("\n", distinct));
        }
    }
}
