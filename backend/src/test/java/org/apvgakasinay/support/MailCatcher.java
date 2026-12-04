package org.apvgakasinay.support;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads what the application sent, through the local mail catcher's HTTP API, as the acceptance
 * harness does (contract/email.md 2.1): the messages of one test address, their plain text and
 * HTML parts, their headers. A link is found by the configured public origin followed by its
 * path; a token is never read from the database or a log.
 */
public final class MailCatcher {

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    public static final String ORIGIN = "https://www.apv.life";

    /** One message as the catcher shows it. */
    public record Mail(String id, String to, String subject, String text, String html, JsonNode summary) {

        /** The link to this path in the plain text part, with its token in the fragment; null when there is none. */
        public String link(String path) {
            Matcher matcher = Pattern.compile(Pattern.quote(ORIGIN + path) + "#([A-Za-z0-9_-]+)").matcher(text);
            return matcher.find() ? ORIGIN + path + "#" + matcher.group(1) : null;
        }

        /** The token of the link to this path. */
        public String token(String path) {
            String link = link(path);
            return link == null ? null : link.substring(link.indexOf('#') + 1);
        }
    }

    private MailCatcher() {
    }

    private static String get(String path) {
        try {
            HttpResponse<String> response = HTTP.send(HttpRequest.newBuilder(URI.create(SharedMailpit.api() + path)).GET().build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                throw new IllegalStateException("mail catcher answered " + response.statusCode() + " for " + path);
            }
            return response.body();
        } catch (java.io.IOException | InterruptedException failure) {
            throw new IllegalStateException(failure);
        }
    }

    /** Deletes every message. */
    public static void clear() {
        try {
            HTTP.send(HttpRequest.newBuilder(URI.create(SharedMailpit.api() + "/api/v1/messages")).DELETE().build(),
                    HttpResponse.BodyHandlers.discarding());
        } catch (java.io.IOException | InterruptedException failure) {
            throw new IllegalStateException(failure);
        }
    }

    /** Every message sent to an address, newest first. */
    public static List<Mail> to(String address) {
        String query = URLEncoder.encode("to:\"" + address + "\"", StandardCharsets.UTF_8);
        JsonNode found = JSON.readTree(get("/api/v1/search?query=" + query + "&limit=200"));
        List<Mail> mails = new ArrayList<>();
        for (JsonNode summary : found.path("messages")) {
            String id = summary.path("ID").asText();
            JsonNode message = JSON.readTree(get("/api/v1/message/" + id));
            String to = message.path("To").path(0).path("Address").asText();
            if (!to.equalsIgnoreCase(address)) {
                continue;
            }
            Mail mail = new Mail(id, to, message.path("Subject").asText(), message.path("Text").asText(), message.path("HTML").asText(), message);
            spelled(mail);
            mails.add(mail);
        }
        return mails;
    }

    /** Every message in the catcher, newest first. */
    public static List<Mail> all() {
        JsonNode found = JSON.readTree(get("/api/v1/messages?limit=500"));
        List<Mail> mails = new ArrayList<>();
        for (JsonNode summary : found.path("messages")) {
            String id = summary.path("ID").asText();
            JsonNode message = JSON.readTree(get("/api/v1/message/" + id));
            Mail mail = new Mail(id, message.path("To").path(0).path("Address").asText(), message.path("Subject").asText(),
                    message.path("Text").asText(), message.path("HTML").asText(), message);
            spelled(mail);
            mails.add(mail);
        }
        return mails;
    }

    private static final Pattern SPACED = Pattern.compile("F(\\s|\\u00A0|\\u202F|&nbsp;|&#160;|&#8239;)+CFA");
    private static final Pattern BEFORE =
            Pattern.compile("FCFA([ \\u00A0\\u202F]|&nbsp;|&#160;|&#8239;)*\\d");

    /**
     * Currencies 7.6 (contract/currencies.md 1, 0.11.1), on every email a test reads here: FCFA in
     * one word, after the number, never "F CFA" and never before a number, in the subject, the
     * text and the HTML.
     */
    private static void spelled(Mail mail) {
        for (String part : List.of(mail.subject(), mail.text(), mail.html())) {
            if (SPACED.matcher(part).find() || BEFORE.matcher(part).find()) {
                throw new AssertionError("FCFA not written as contract/currencies.md 1 says, in the email \"" + mail.subject() + "\"");
            }
        }
    }

    /** Every message in the catcher. */
    public static int count() {
        return JSON.readTree(get("/api/v1/messages?limit=1")).path("messages_count").asInt();
    }

    /** The newest message to an address, or null. */
    public static Mail newest(String address) {
        List<Mail> mails = to(address);
        return mails.isEmpty() ? null : mails.get(0);
    }

    /** The headers of a message, as the catcher reads them from the raw message. */
    public static JsonNode headers(String id) {
        return JSON.readTree(get("/api/v1/message/" + id + "/headers"));
    }

    /** The raw message, as sent. */
    public static String raw(String id) {
        return get("/api/v1/message/" + id + "/raw");
    }
}
