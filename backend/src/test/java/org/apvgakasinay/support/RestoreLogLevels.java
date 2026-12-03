package org.apvgakasinay.support;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.slf4j.LoggerFactory;
import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

/**
 * For a test class that changes log levels: puts them back when the class is done.
 *
 * Log levels belong to the whole JVM, not to one application context. A class that starts an
 * application with {@code logging.level.*} properties leaves those levels behind for every
 * class that runs after it, and which classes those are depends on the order of the run.
 * Every such class registers this extension, so no test sees levels another one chose.
 *
 * <p>What it puts back is always the application's own logging configuration: logback-spring.xml
 * and the {@code logging.level.*} of application.yaml and of the test profile, among them the
 * pool's warning about a broken connection, kept at ERROR. When no application has configured
 * logging yet (this class is the first of the run, or the last application started was closed),
 * it first configures it as the application does, and keeps those levels.
 *
 * <p>It used to clear every level in that case. The first class of a run then took the pool's
 * level away from the shared application context, which outlives the class, and every test
 * after it that cuts a connection ({@link ConnectionCut}) found the pool's warning and its stack
 * trace in its log: whether it did depended only on the order of the run.
 */
public final class RestoreLogLevels implements BeforeAllCallback, AfterAllCallback {

    /** The object Spring Boot leaves on the logger context once it has configured logging. */
    private static final String CONFIGURED_BY_BOOT = "org.springframework.boot.logging.LoggingSystem";

    private final Map<String, Level> before = new HashMap<>();

    private static LoggerContext loggers() {
        return (LoggerContext) LoggerFactory.getILoggerFactory();
    }

    @Override
    public void beforeAll(ExtensionContext context) {
        LoggerContext loggers = loggers();
        if (loggers.getObject(CONFIGURED_BY_BOOT) == null) {
            configureAsTheApplicationDoes();
        }
        before.clear();
        for (Logger logger : loggers.getLoggerList()) {
            if (logger.getLevel() != null) {
                before.put(logger.getName(), logger.getLevel());
            }
        }
    }

    @Override
    public void afterAll(ExtensionContext context) {
        for (Logger logger : loggers().getLoggerList()) {
            Level level = before.get(logger.getName());
            boolean root = Logger.ROOT_LOGGER_NAME.equals(logger.getName());
            // Exactly what was there: the levels of the application's own logging configuration.
            logger.setLevel(root && level == null ? Level.INFO : level);
        }
    }

    /**
     * Spring Boot configures logging when an application starts: here from the same files and
     * with the same profile as the integration tests' shared application context. Closing it
     * leaves the levels as they are.
     */
    private static void configureAsTheApplicationDoes() {
        new SpringApplicationBuilder(NoBeans.class).web(WebApplicationType.NONE).profiles("test")
                .bannerMode(Banner.Mode.OFF).logStartupInfo(false).registerShutdownHook(false)
                .run().close();
    }

    /** The application's configuration files with none of its beans. Not annotated, so no component scan picks it up. */
    static final class NoBeans {
    }
}
