package org.apvgakasinay.support;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LogsTest {

    /** A verbose line that names an exception class is not an error; a record at ERROR is. */
    @Test
    void anErrorIsARecordAtErrorNotAWordInAClassName() {
        String verbose = """
                2026-11-25T17:20:42.604-06:00 TRACE 666517 --- [apv-backend] [nio-1] o.s.security.web.FilterChainProxy        : Invoking ExceptionTranslationFilter (12/14)
                2026-11-25T17:20:42.605-06:00 DEBUG 666517 --- [apv-backend] [nio-1] o.s.w.s.m.m.a.ExceptionHandlerExceptionResolver : Using @ExceptionHandler ERROR Exception
                2026-11-25T17:20:42.606Z  WARN 666517 --- [apv-backend] [nio-1] o.a.c.Example : something ERROR something
                """;
        assertThat(Logs.errorRecords(verbose)).isEmpty();
        assertThat(Logs.records(verbose, "WARN")).hasSize(1);
        String failing = verbose + """
                2026-11-25T17:20:42.607-06:00 ERROR 666517 --- [apv-backend] [nio-1] o.a.shared.RequestIdFilter : Unexpected error
                java.lang.IllegalStateException: no
                \tat org.apvgakasinay.shared.RequestIdFilter.doFilterInternal(RequestIdFilter.java:1)
                \tat org.apache.catalina.Example.run(Example.java:1)
                """;
        assertThat(Logs.errorRecords(failing)).hasSize(1);
        assertThat(Logs.applicationStackFrames(failing)).hasSize(1);
    }

    /**
     * The pool's record of a connection a test cut on purpose goes, with its stack trace and
     * nothing else; the same warning for another SQLSTATE stays, as does every other record.
     */
    @Test
    void theCutConnectionsAreLeftOut_recordAndStackTraceTogether() {
        String application = "2026-12-03T12:29:59.640-06:00  WARN 185128 --- [apv-backend] [mcat-handler-77] o.a.shared.DatabaseUnavailable          "
                + ": Session's last use not noted: Database connection lost (SQLSTATE 57P01), request 0123456789abcdef";
        String otherState = "2026-12-03T12:29:59.650-06:00  WARN 185128 --- [apv-backend] [mcat-handler-78] com.zaxxer.hikari.pool.ProxyConnection   "
                + ": HikariPool-1 - Connection org.postgresql.jdbc.PgConnection@2a2a2a2a marked as broken because of SQLSTATE(08006), ErrorCode(0)";
        String error = "2026-12-03T12:29:59.660-06:00 ERROR 185128 --- [apv-backend] [mcat-handler-79] o.a.shared.RequestIdFilter               : Unexpected error";
        String output = """
                2026-12-03T12:29:59.631-06:00  WARN 185128 --- [apv-backend] [mcat-handler-77] com.zaxxer.hikari.pool.ProxyConnection   \
                : HikariPool-1 - Connection org.postgresql.jdbc.PgConnection@1912297c marked as broken because of SQLSTATE(57P01), ErrorCode(0)

                org.postgresql.util.PSQLException: FATAL: terminating connection due to administrator command
                  Where: SQL statement "SELECT pg_terminate_backend(pg_backend_pid())"
                PL/pgSQL function apv_test_connection_cut() line 3 at PERFORM
                \tat org.postgresql.core.v3.QueryExecutorImpl.receiveErrorResponse(QueryExecutorImpl.java:2993)
                \tat com.zaxxer.hikari.pool.HikariProxyPreparedStatement.executeUpdate(HikariProxyPreparedStatement.java)
                \tat org.apvgakasinay.shared.RequestIdFilter.doFilterInternal(RequestIdFilter.java:1)
                Caused by: java.io.EOFException: null
                \t... 42 common frames omitted
                %s
                %s
                java.sql.SQLException: kept
                \tat org.postgresql.Example.run(Example.java:1)
                %s
                """.formatted(application, otherState, error);

        assertThat(Logs.withoutCutConnections(output))
                .containsExactly(application, otherState, "java.sql.SQLException: kept", "\tat org.postgresql.Example.run(Example.java:1)", error);
        assertThat(Logs.withoutCutConnections(application + "\n" + error)).containsExactly(application, error);
    }
}
