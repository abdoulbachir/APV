package org.apvgakasinay.identity;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Accounts as the staff screens of contract/site-administration.md name them (the audit log, the
 * contact messages): an account's identifier, its current display name and current address, or
 * "deleted" when it no longer exists (StaffViewOfAccount). Read in the caller's transaction.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class AccountDirectory {

    /** An account named in a staff screen; {@code deleted} with no name or address when it no longer exists. */
    public record View(boolean deleted, String publicId, String displayName, String email) {

        static final View DELETED = new View(true, null, null, null);

        @Override
        public String toString() {
            return "View[not shown]";
        }
    }

    private final JdbcClient jdbc;

    public AccountDirectory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * The account that now has this address (site-administration.md 3.1, the person filter),
     * compared as every sign-in compares addresses: in lower case. A deleted account has none.
     */
    public Optional<Long> withAddress(String email) {
        return jdbc.sql("select id from account where email_normalized = :email and deleted_at is null")
                .param("email", email.toLowerCase(Locale.ROOT)).query(Long.class).optional();
    }

    /**
     * Each account named, as the staff screens show it. An identifier that names no row, or a
     * deleted donor's tombstone, is {@code deleted}.
     */
    public Map<Long, View> views(Collection<Long> ids) {
        Map<Long, View> found = new LinkedHashMap<>();
        if (ids.isEmpty()) {
            return found;
        }
        jdbc.sql("select id, public_id, display_name, email, deleted_at from account where id in (:ids)")
                .param("ids", ids.stream().distinct().toList())
                .query(rs -> {
                    View view = rs.getTimestamp("deleted_at") != null || rs.getString("email") == null ? View.DELETED
                            : new View(false, rs.getString("public_id"), rs.getString("display_name"), rs.getString("email"));
                    found.put(rs.getLong("id"), view);
                });
        for (Long id : ids) {
            found.putIfAbsent(id, View.DELETED);
        }
        return found;
    }

    /** One account, as {@link #views}. */
    public View view(long id) {
        return views(java.util.List.of(id)).get(id);
    }
}
