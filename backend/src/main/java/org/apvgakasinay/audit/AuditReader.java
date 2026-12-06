package org.apvgakasinay.audit;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the audit log for the super administrator's screen (contract/site-administration.md 3).
 * Newest first, paged by the event's number, which increases with time: an event written while
 * someone pages is never shown twice and never skipped. Runs in the caller's transaction.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class AuditReader {

    /** One recorded event. {@code clientAddress} and {@code requestId} are shown only when one event is opened (3.3). */
    public record Event(long id, Instant occurredAt, String type, String kind, String outcome, Long actorAccountId, String actorOperator,
                        Long targetAccountId, Map<String, String> details, String clientAddress, String requestId) {

        @Override
        public String toString() {
            return "Event[" + id + " " + type + "]";
        }
    }

    /**
     * The filters of a search (3.1), each null when not given. {@code from} and {@code until} are
     * instants, {@code until} excluded; {@code person} an account's number.
     */
    public record Filter(Instant from, Instant until, String kind, Long person, String outcome) {
    }

    private static final String KIND = AuditKinds.sqlCase();

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public AuditReader(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** At most {@code limit} events matching the filter, newest first, older than {@code before} when it is set. */
    public List<Event> search(Filter filter, Long before, int limit) {
        StringBuilder sql = new StringBuilder("select * from audit_event where true");
        Map<String, Object> params = new java.util.HashMap<>();
        if (before != null) {
            sql.append(" and id < :before");
            params.put("before", before);
        }
        if (filter.from() != null) {
            sql.append(" and occurred_at >= :from");
            params.put("from", Timestamp.from(filter.from()));
        }
        if (filter.until() != null) {
            sql.append(" and occurred_at < :until");
            params.put("until", Timestamp.from(filter.until()));
        }
        if (filter.kind() != null) {
            sql.append(" and (").append(KIND).append(") = :kind");
            params.put("kind", filter.kind());
        }
        if (filter.person() != null) {
            sql.append(" and (actor_account_id = :person or target_account_id = :person)");
            params.put("person", filter.person());
        }
        if (filter.outcome() != null) {
            sql.append(" and outcome = :outcome");
            params.put("outcome", filter.outcome());
        }
        sql.append(" order by id desc limit :limit");
        params.put("limit", limit);
        JdbcClient.StatementSpec statement = jdbc.sql(sql.toString());
        for (Map.Entry<String, Object> param : params.entrySet()) {
            statement = statement.param(param.getKey(), param.getValue());
        }
        return statement.query((rs, row) -> event(rs)).list();
    }

    /** One event by its number. */
    public Optional<Event> one(long id) {
        return jdbc.sql("select * from audit_event where id = :id").param("id", id).query((rs, row) -> event(rs)).optional();
    }

    private Event event(ResultSet rs) throws SQLException {
        String type = rs.getString("event_type");
        return new Event(rs.getLong("id"), rs.getTimestamp("occurred_at").toInstant(), type, AuditKinds.of(type), rs.getString("outcome"),
                (Long) rs.getObject("actor_account_id"), rs.getString("actor_operator"), (Long) rs.getObject("target_account_id"),
                details(rs.getString("details")), rs.getString("client_address"), rs.getString("request_id"));
    }

    /** The details as recorded, by name. Every value is text; anything else is shown as its JSON text. */
    private Map<String, String> details(String recorded) {
        Map<String, String> values = new TreeMap<>();
        JsonNode node = json.readTree(recorded == null ? "{}" : recorded);
        Iterator<Map.Entry<String, JsonNode>> fields = node.properties().iterator();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            JsonNode value = field.getValue();
            values.put(field.getKey(), value.isString() ? value.asString() : value.toString());
        }
        return values;
    }
}
