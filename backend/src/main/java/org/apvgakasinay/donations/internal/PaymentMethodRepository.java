package org.apvgakasinay.donations.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/**
 * All SQL of payment methods (contract/donation-lifecycle.md, section 2). A method is a record;
 * its recipient details are versions that are never edited: publishing supersedes the current
 * version and inserts the next, in one transaction.
 */
@Repository
public class PaymentMethodRepository {

    /** Both languages of one text. */
    public record Localized(String en, String fr) {
    }

    /** One recipient detail shown to the donor. {@code format} is {@code text} or {@code link}. */
    public record RecipientField(Localized labels, String value, String format) {
    }

    /** {@code currency} is the one every gift by this method is paid in (contract/currencies.md 4.1). */
    public record Method(String id, String nameEn, String nameFr, int position, boolean active, Instant deactivatedAt,
                         String eligibilityCheckedBy, LocalDate eligibilityCheckedOn, String eligibilityNotes, String currency, Instant createdAt) {
    }

    /** {@code publishedByAccountId} is the account that published it through the screens; null when the operator command did (V16). */
    public record Details(long id, String publicId, String methodId, int revision, Localized instructions,
                          List<RecipientField> recipient, Instant publishedAt, Instant supersededAt, Long publishedByAccountId) {
    }

    /** A details version with what its method is doing now. */
    public record ShownDetails(Details details, Method method) {
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final String METHOD = """
            select m.id, m.name_en, m.name_fr, m.position, m.active, m.deactivated_at,
                   m.eligibility_checked_by, m.eligibility_checked_on, m.eligibility_notes, m.currency, m.created_at
              from payment_method m
            """;

    private static final String DETAILS = """
            select d.id as details_id, d.public_id, d.method_id, d.revision, d.instructions_en, d.instructions_fr,
                   d.recipient::text as recipient, d.published_at, d.superseded_at, d.published_by_account_id
              from payment_method_details d
            """;

    private final JdbcClient jdbc;

    public PaymentMethodRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static Method method(ResultSet rs, int row) throws SQLException {
        Timestamp deactivated = rs.getTimestamp("deactivated_at");
        return new Method(rs.getString("id"), rs.getString("name_en"), rs.getString("name_fr"), rs.getInt("position"),
                rs.getBoolean("active"), deactivated == null ? null : deactivated.toInstant(),
                rs.getString("eligibility_checked_by"), rs.getObject("eligibility_checked_on", LocalDate.class),
                rs.getString("eligibility_notes"), rs.getString("currency"), rs.getTimestamp("created_at").toInstant());
    }

    private static Details details(ResultSet rs, int row) throws SQLException {
        Timestamp superseded = rs.getTimestamp("superseded_at");
        return new Details(rs.getLong("details_id"), rs.getString("public_id"), rs.getString("method_id"), rs.getInt("revision"),
                new Localized(rs.getString("instructions_en"), rs.getString("instructions_fr")),
                recipient(rs.getString("recipient")), rs.getTimestamp("published_at").toInstant(),
                superseded == null ? null : superseded.toInstant(), rs.getObject("published_by_account_id", Long.class));
    }

    @SuppressWarnings("unchecked")
    static List<RecipientField> recipient(String json) {
        List<RecipientField> fields = new ArrayList<>();
        for (Object item : JSON.readValue(json, List.class)) {
            Map<String, Object> field = (Map<String, Object>) item;
            Map<String, Object> labels = (Map<String, Object>) field.get("labels");
            fields.add(new RecipientField(new Localized((String) labels.get("en"), (String) labels.get("fr")),
                    (String) field.get("value"), (String) field.get("format")));
        }
        return fields;
    }

    static String json(List<RecipientField> fields) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (RecipientField field : fields) {
            Map<String, Object> labels = new LinkedHashMap<>();
            labels.put("en", field.labels().en());
            labels.put("fr", field.labels().fr());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("labels", labels);
            item.put("value", field.value());
            item.put("format", field.format());
            out.add(item);
        }
        return JSON.writeValueAsString(out);
    }

    // ------------------------------------------------------------------ reads

    /**
     * Active methods in display order, each with its current details version. A method without
     * one is not listed, nor one whose currency has no rate yet: nobody can be asked to pay in a
     * currency the site cannot count (contract/currencies.md 3.4).
     */
    public List<ShownDetails> activeWithCurrentDetails() {
        return jdbc.sql("""
                        select m.id, m.name_en, m.name_fr, m.position, m.active, m.deactivated_at,
                               m.eligibility_checked_by, m.eligibility_checked_on, m.eligibility_notes, m.currency, m.created_at,
                               d.id as details_id, d.public_id, d.method_id, d.revision, d.instructions_en, d.instructions_fr,
                               d.recipient::text as recipient, d.published_at, d.superseded_at, d.published_by_account_id
                          from payment_method m
                          join payment_method_details d on d.method_id = m.id and d.superseded_at is null
                         where m.active
                           and (m.currency = 'XOF' or exists (select 1 from exchange_rate e where e.currency = m.currency))
                         order by m.position, m.id
                        """)
                .query((rs, row) -> new ShownDetails(details(rs, row), method(rs, row))).list();
    }

    public List<Method> methods() {
        return jdbc.sql(METHOD + " order by m.position, m.id").query(PaymentMethodRepository::method).list();
    }

    public Optional<Method> method(String id) {
        return jdbc.sql(METHOD + " where m.id = :id").param("id", id).query(PaymentMethodRepository::method).optional();
    }

    /**
     * Reads a method under a shared lock held until the transaction ends: a gift recorded with it
     * is recorded in the currency read here, and its currency cannot change meanwhile
     * (contract/currencies.md 4.1).
     */
    public Optional<Method> shareMethod(String id) {
        return jdbc.sql(METHOD + " where m.id = :id for share").param("id", id).query(PaymentMethodRepository::method).optional();
    }

    /**
     * Locks every method's row, in identifier order, until the transaction ends, and returns them
     * in display order: a creation or an order holds the whole set, so two creations get
     * consecutive positions and an order never misses a method created meanwhile
     * (contract/super-administration.md 6.1).
     */
    public List<Method> lockAllMethods() {
        List<Method> locked = jdbc.sql(METHOD + " order by m.id for update").query(PaymentMethodRepository::method).list();
        return locked.stream().sorted(java.util.Comparator.comparingInt(Method::position).thenComparing(Method::id)).toList();
    }

    /** Reads a method and locks its row until the transaction ends: one change to a method at a time. */
    public Optional<Method> lockMethod(String id) {
        return jdbc.sql(METHOD + " where m.id = :id for update").param("id", id).query(PaymentMethodRepository::method).optional();
    }

    public Optional<Details> currentDetails(String methodId) {
        return jdbc.sql(DETAILS + " where d.method_id = :method and d.superseded_at is null").param("method", methodId)
                .query(PaymentMethodRepository::details).optional();
    }

    public List<Details> allDetails(String methodId) {
        return jdbc.sql(DETAILS + " where d.method_id = :method order by d.revision").param("method", methodId)
                .query(PaymentMethodRepository::details).list();
    }

    public Optional<Details> detailsByPublicId(String publicId) {
        return jdbc.sql(DETAILS + " where d.public_id = :id").param("id", publicId).query(PaymentMethodRepository::details).optional();
    }

    public Optional<Details> detailsById(long id) {
        return jdbc.sql(DETAILS + " where d.id = :id").param("id", id).query(PaymentMethodRepository::details).optional();
    }

    // ------------------------------------------------------------------ writes

    public boolean insertMethod(String id, String nameEn, String nameFr, int position, String currency, Instant now) {
        return jdbc.sql("""
                        insert into payment_method (id, name_en, name_fr, position, active, created_at, currency)
                        values (:id, :en, :fr, :position, false, :now, :currency)
                        on conflict (id) do nothing
                        """)
                .param("id", id).param("en", nameEn).param("fr", nameFr).param("position", position)
                .param("now", Timestamp.from(now)).param("currency", currency).update() == 1;
    }

    /** True once a gift names the method: its currency is then fixed (contract/currencies.md 4.1). */
    public boolean namedByAGift(String id) {
        return jdbc.sql("select exists (select 1 from donation where payment_method_id = :id)").param("id", id).query(Boolean.class).single();
    }

    public void setCurrency(String id, String currency) {
        jdbc.sql("update payment_method set currency = :currency where id = :id").param("id", id).param("currency", currency).update();
    }

    public boolean positionTaken(int position) {
        return jdbc.sql("select exists (select 1 from payment_method where position = :position)").param("position", position)
                .query(Boolean.class).single();
    }

    public void supersede(long detailsId, Instant at) {
        jdbc.sql("update payment_method_details set superseded_at = :at where id = :id and superseded_at is null")
                .param("at", Timestamp.from(at)).param("id", detailsId).update();
    }

    /** @param publishedBy the account that published it through the screens, or null for the operator command */
    public void insertDetails(String publicId, String methodId, int revision, Localized instructions, List<RecipientField> recipient, Instant at,
                              Long publishedBy) {
        jdbc.sql("""
                        insert into payment_method_details (public_id, method_id, revision, instructions_en, instructions_fr, recipient, published_at,
                                                            published_by_account_id)
                        values (:publicId, :method, :revision, :en, :fr, :recipient::jsonb, :at, :by)
                        """)
                .param("publicId", publicId).param("method", methodId).param("revision", revision)
                .param("en", instructions.en()).param("fr", instructions.fr()).param("recipient", json(recipient))
                .param("at", Timestamp.from(at)).param("by", publishedBy).update();
    }

    public void rename(String id, String nameEn, String nameFr) {
        jdbc.sql("update payment_method set name_en = :en, name_fr = :fr where id = :id").param("en", nameEn).param("fr", nameFr).param("id", id).update();
    }

    /** Positions 1, 2, 3… in the order given. The unique position is checked when the transaction commits. */
    public void setPositions(List<String> ids) {
        for (int i = 0; i < ids.size(); i++) {
            jdbc.sql("update payment_method set position = :position where id = :id").param("position", i + 1).param("id", ids.get(i)).update();
        }
    }

    /** True once any gift names any version of the method's details, or the method itself (contract/currencies.md 4.1). */
    public java.util.Set<String> namedByAGift() {
        return new java.util.HashSet<>(jdbc.sql("select distinct payment_method_id from donation where payment_method_id is not null")
                .query(String.class).list());
    }

    /** The organization's time zone (the site module's settings), read where the server and the operator command both can. */
    public java.time.ZoneId organizationZone() {
        return java.time.ZoneId.of(jdbc.sql("select timezone from organization_settings").query(String.class).single());
    }

    /**
     * Activates a method with the attestation of this activation, which replaces the previous one
     * (contract/super-administration.md 3.6): none, in dev and test, leaves none.
     */
    public void activate(String id, String checkedBy, LocalDate checkedOn, String notes) {
        jdbc.sql("""
                        update payment_method
                           set active = true, deactivated_at = null,
                               eligibility_checked_by = :by, eligibility_checked_on = :on, eligibility_notes = :notes
                         where id = :id
                        """)
                .param("by", checkedBy).param("on", checkedOn).param("notes", notes).param("id", id).update();
    }

    public void deactivate(String id, Instant at) {
        jdbc.sql("update payment_method set active = false, deactivated_at = :at where id = :id")
                .param("at", Timestamp.from(at)).param("id", id).update();
    }
}
