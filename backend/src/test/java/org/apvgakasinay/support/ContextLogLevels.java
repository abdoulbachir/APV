package org.apvgakasinay.support;

import java.util.Map;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.test.context.junit.jupiter.SpringExtension;

/**
 * For a test class that reads the log at the levels it asks for in {@code logging.level.*}: sets
 * them again before each test, from the properties of the test's own application context.
 *
 * <p>Spring Boot sets those levels once, when the context starts. A context is cached and shared
 * by every class with the same configuration, and {@link RestoreLogLevels} puts the levels back
 * after each class that changed them. So a class that gets the context another class started
 * would see the levels of the application, not its own, and which class starts it depends only
 * on the order of the run. With this extension every class sees its own levels whichever ran
 * first. Register it after {@link RestoreLogLevels}, which then puts them back after the class.
 */
public final class ContextLogLevels implements BeforeEachCallback {

    @Override
    public void beforeEach(ExtensionContext context) {
        var application = SpringExtension.getApplicationContext(context);
        LoggingSystem logging = LoggingSystem.get(ContextLogLevels.class.getClassLoader());
        Map<String, LogLevel> levels = Binder.get(application.getEnvironment())
                .bind("logging.level", Bindable.mapOf(String.class, LogLevel.class)).orElse(Map.of());
        // As Spring Boot sets them at start: "root" is the root logger.
        levels.forEach((name, level) -> logging.setLogLevel(name.equalsIgnoreCase(LoggingSystem.ROOT_LOGGER_NAME) ? null : name, level));
    }
}
