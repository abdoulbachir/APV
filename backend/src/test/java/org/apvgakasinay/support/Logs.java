package org.apvgakasinay.support;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Reading captured log output by its records, not by words that also occur in class names. */
public final class Logs {

    /** The start of a log record of the application's format: timestamp, level, process id, "---". */
    private static final Pattern RECORD = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}T\\S+\\s+(TRACE|DEBUG|INFO|WARN|ERROR)\\s+\\d+\\s+---\\s.*");

    /**
     * The pool's warning that it threw away a connection that {@link ConnectionCut} ended on
     * purpose (the database backend terminated: SQLSTATE 57P01).
     */
    private static final Pattern CUT_CONNECTION_THROWN_AWAY = Pattern.compile(
            "(com\\.zaxxer|c\\.z)\\.hikari\\.pool\\.ProxyConnection\\s+: .* marked as broken because of SQLSTATE\\(57P01\\)");

    private Logs() {
    }

    /**
     * The lines of the output without the pool's records of connections a test cut on purpose,
     * each with the stack trace printed under it (every line up to the next record). The
     * application keeps that warning at ERROR (application.yaml), but a test that cuts a
     * connection must not depend on the levels another test class left behind. Every other line
     * stays, the application's own record of the lost connection among them.
     */
    public static List<String> withoutCutConnections(String output) {
        List<String> kept = new ArrayList<>();
        boolean dropping = false;
        for (String line : output.lines().toList()) {
            var record = RECORD.matcher(line);
            if (record.matches()) {
                dropping = record.group(1).equals("WARN") && CUT_CONNECTION_THROWN_AWAY.matcher(line).find();
            }
            if (!dropping) {
                kept.add(line);
            }
        }
        return kept;
    }

    /** The records of one level, each cut to a readable length. */
    public static List<String> records(String output, String level) {
        List<String> found = new ArrayList<>();
        for (String line : output.split("\\R")) {
            var matcher = RECORD.matcher(line);
            if (matcher.matches() && matcher.group(1).equals(level)) {
                found.add(line.substring(0, Math.min(line.length(), 500)));
            }
        }
        return found;
    }

    /** Records at ERROR: what the application logs when a request fails unexpectedly. */
    public static List<String> errorRecords(String output) {
        return records(output, "ERROR");
    }

    /** Lines of a printed stack trace that pass through the application's own code. */
    public static List<String> applicationStackFrames(String output) {
        List<String> found = new ArrayList<>();
        for (String line : output.split("\\R")) {
            if (line.startsWith("\tat org.apvgakasinay.")) {
                found.add(line);
            }
        }
        return found;
    }
}
