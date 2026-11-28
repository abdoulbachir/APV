package org.apvgakasinay.shared;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.apache.catalina.Context;
import org.apache.catalina.startup.Tomcat;
import org.apache.tomcat.util.descriptor.web.FilterDef;
import org.apache.tomcat.util.descriptor.web.FilterMap;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;

/**
 * A failure after the answer has started to leave, on the real server (independent check of
 * the re-check branch, finding P2). The status and what was already sent cannot be taken back.
 * What can be done is shown here: the connection is ended, so the client sees an answer that
 * stopped and not one that looks whole; no second status follows; and the log has one line
 * from the application and nothing from the server. The same servlet without the application's
 * filter shows what the server does by itself: the stack trace the reviewer saw.
 */
@ExtendWith(OutputCaptureExtension.class)
class AnswerEndedHalfWayTest {

    private static final List<LogRecord> SERVER_LOG = new CopyOnWriteArrayList<>();
    private static final Handler LISTENER = new Handler() {
        @Override
        public void publish(LogRecord record) {
            SERVER_LOG.add(record);
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    };

    private static Tomcat tomcat;
    private static int port;

    /** Starts its answer, sends the first bytes, and then loses the database. */
    private static final class StartsThenFails extends HttpServlet {

        @Override
        protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
            response.setContentType("application/json");
            response.getOutputStream().write("{\"first\":".getBytes(StandardCharsets.UTF_8));
            response.flushBuffer();
            throw new DataAccessResourceFailureException("PreparedStatementCallback; ...",
                    new SQLException("FATAL: terminating connection due to administrator command", "57P01"));
        }
    }

    @BeforeAll
    static void start() throws Exception {
        Path base = Files.createTempDirectory("apv-half-way-test");
        tomcat = new Tomcat();
        tomcat.setBaseDir(base.toString());
        tomcat.setPort(0);
        tomcat.getConnector();
        Context context = tomcat.addContext("", base.toString());
        Tomcat.addServlet(context, "startsThenFails", new StartsThenFails());
        context.addServletMappingDecoded("/filtered/*", "startsThenFails");
        context.addServletMappingDecoded("/bare/*", "startsThenFails");
        FilterDef definition = new FilterDef();
        definition.setFilterName("requestId");
        definition.setFilter(new RequestIdFilter());
        context.addFilterDef(definition);
        FilterMap mapping = new FilterMap();
        mapping.setFilterName("requestId");
        mapping.addURLPattern("/filtered/*");
        context.addFilterMap(mapping);
        tomcat.start();
        port = tomcat.getConnector().getLocalPort();
        Logger.getLogger("").addHandler(LISTENER);
    }

    @AfterAll
    static void stop() throws Exception {
        Logger.getLogger("").removeHandler(LISTENER);
        tomcat.stop();
        tomcat.destroy();
    }

    @BeforeEach
    void forget() {
        SERVER_LOG.clear();
    }

    /** Everything the server sends for one request, until it closes the connection. */
    private static String everythingSentFor(String path) throws IOException {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(30_000);
            OutputStream out = socket.getOutputStream();
            out.write(("GET " + path + " HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
            // A keep-alive request: only a server that ends the connection lets this return.
            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static List<LogRecord> severe() {
        return SERVER_LOG.stream().filter(record -> record.getLevel().intValue() >= Level.SEVERE.intValue()).toList();
    }

    @Test
    void theConnectionIsEndedNoSecondStatusFollowsAndOneLineIsLogged(CapturedOutput output) throws Exception {
        int from = output.getAll().length();
        String sent = everythingSentFor("/filtered/x");

        assertThat(sent).startsWith("HTTP/1.1 200").contains("{\"first\":");
        assertThat(sent.indexOf("HTTP/1.1", 1)).as("one status line").isEqualTo(-1);
        assertThat(sent).as("no error body under the status that left").doesNotContain("\"error\"");
        // The answer was sent in chunks; the chunk that says "that was all" never comes.
        assertThat(sent.toLowerCase()).contains("transfer-encoding: chunked");
        assertThat(sent).as("the client can tell the answer stopped").doesNotEndWith("0\r\n\r\n");

        List<String> logged = output.getAll().substring(from).lines().toList();
        List<String> errors = logged.stream().filter(line -> line.contains("ERROR") || line.contains("SEVERE")).toList();
        assertThat(errors).hasSize(1);
        assertThat(errors.get(0)).contains("Answer ended half-way, its status already sent: Database connection lost (SQLSTATE 57P01), request ");
        assertThat(logged).as("no stack trace").noneMatch(line -> line.startsWith("\tat ") || line.startsWith("Caused by: "));
        assertThat(severe()).as("the server logs nothing of its own").isEmpty();
    }

    @Test
    void withoutTheFilterTheServerLogsTheFailureWithItsStackTrace() throws Exception {
        String sent = everythingSentFor("/bare/x");

        assertThat(sent).startsWith("HTTP/1.1 200").doesNotEndWith("0\r\n\r\n");
        assertThat(severe()).hasSize(1);
        assertThat(severe().get(0).getThrown()).isInstanceOf(DataAccessResourceFailureException.class);
    }
}
