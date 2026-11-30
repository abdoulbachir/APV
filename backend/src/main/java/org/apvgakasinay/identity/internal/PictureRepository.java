package org.apvgakasinay.identity.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** All SQL of the profile pictures (contract/donor-accounts.md 6; tables of migration V9). */
@Repository
public class PictureRepository {

    /** One account's picture as stored. */
    public record Picture(long accountId, String storageKey, String format, int width, int height, int bytes, Instant uploadedAt,
                          String description, String descriptionLanguage, Instant shownAt, String publicToken) {

        @Override
        public String toString() {
            return "Picture[not shown]";
        }
    }

    /** What the public route needs of a picture that is shown now. */
    public record Shown(String storageKey, String format) {
    }

    private static final String SELECT = """
            select account_id, storage_key, format, width, height, bytes, uploaded_at, description, description_language, shown_at, public_token
              from account_picture
            """;

    private final JdbcClient jdbc;

    PictureRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static Picture picture(ResultSet rs, int row) throws SQLException {
        Timestamp shown = rs.getTimestamp("shown_at");
        return new Picture(rs.getLong("account_id"), rs.getString("storage_key"), rs.getString("format"), rs.getInt("width"),
                rs.getInt("height"), rs.getInt("bytes"), rs.getTimestamp("uploaded_at").toInstant(), rs.getString("description"),
                rs.getString("description_language"), shown == null ? null : shown.toInstant(), rs.getString("public_token"));
    }

    Optional<Picture> find(long accountId) {
        return jdbc.sql(SELECT + " where account_id = :id").param("id", accountId).query(PictureRepository::picture).optional();
    }

    /** Reads an account's picture and locks its row until the transaction ends. */
    Optional<Picture> lock(long accountId) {
        return jdbc.sql(SELECT + " where account_id = :id for update").param("id", accountId).query(PictureRepository::picture).optional();
    }

    /** Stores a new picture for the account, replacing the row of the previous one: not shown, no description. */
    void store(long accountId, String key, String format, int width, int height, int bytes, byte[] sha256, Instant now) {
        jdbc.sql("""
                        insert into account_picture (account_id, storage_key, format, width, height, bytes, sha256, uploaded_at)
                        values (:account, :key, :format, :width, :height, :bytes, :sha256, :now)
                        on conflict (account_id) do update
                           set storage_key = excluded.storage_key, format = excluded.format, width = excluded.width,
                               height = excluded.height, bytes = excluded.bytes, sha256 = excluded.sha256,
                               uploaded_at = excluded.uploaded_at, description = null, description_language = null,
                               shown_at = null, public_token = null
                        """)
                .param("account", accountId).param("key", key).param("format", format).param("width", width).param("height", height)
                .param("bytes", bytes).param("sha256", sha256).param("now", Timestamp.from(now)).update();
    }

    void settings(long accountId, String description, String language, Instant shownAt, String token) {
        jdbc.sql("""
                        update account_picture
                           set description = :description, description_language = :language, shown_at = :shown, public_token = :token
                         where account_id = :account
                        """)
                .param("description", description).param("language", language)
                .param("shown", shownAt == null ? null : Timestamp.from(shownAt)).param("token", token).param("account", accountId).update();
    }

    void delete(long accountId) {
        jdbc.sql("delete from account_picture where account_id = :account").param("account", accountId).update();
    }

    void issue(String token, Instant now) {
        jdbc.sql("insert into account_picture_token (token, issued_at) values (:token, :now)")
                .param("token", token).param("now", Timestamp.from(now)).update();
    }

    /** Retires a public token: its address answers 404 from the next request and is never issued again. */
    void retire(String token, Instant now) {
        jdbc.sql("update account_picture_token set retired_at = :now where token = :token and retired_at is null")
                .param("now", Timestamp.from(now)).param("token", token).update();
    }

    boolean tokenEverIssued(String token) {
        return jdbc.sql("select exists (select 1 from account_picture_token where token = :token)").param("token", token)
                .query(Boolean.class).single();
    }

    /** Names a stored file that is to go: the sweep removes it if removing it right after the commit failed. */
    void discard(String key, Instant now) {
        jdbc.sql("insert into account_picture_discarded (storage_key, discarded_at) values (:key, :now) on conflict do nothing")
                .param("key", key).param("now", Timestamp.from(now)).update();
    }

    /** The picture a public token names, while it is shown and its account is neither deleted nor disabled (6.3). */
    Optional<Shown> shown(String token) {
        return jdbc.sql("""
                        select p.storage_key, p.format
                          from account_picture p
                          join account a on a.id = p.account_id and a.deleted_at is null and a.enabled
                          join account_picture_token t on t.token = p.public_token and t.retired_at is null
                         where p.public_token = :token
                        """)
                .param("token", token).query((rs, row) -> new Shown(rs.getString("storage_key"), rs.getString("format"))).optional();
    }

    long totalBytes() {
        return jdbc.sql("select coalesce(sum(bytes), 0) from account_picture").query(Long.class).single();
    }
}
