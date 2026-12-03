package org.apvgakasinay.donations.internal;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The three currencies and their rates (contract/currencies.md 1, 3). A currency's current rate
 * is the latest row of its history; a rate is never edited or deleted (migration V15).
 *
 * <p>The row of a currency is the lock its rate changes under: setting a rate takes it
 * exclusively, and a confirmation or a manual entry shares it from the moment it reads the rate
 * until it has written what the gift counted for. So no gift is ever counted at a rate that
 * was replaced before the gift committed. It is taken after the gift's row and before the
 * ledger's locks.
 */
@Repository
class CurrencyRepository {

    /** One currency with its current rate; {@code rate} and {@code setAt} are null for F CFA and for a currency with no rate yet. */
    record Current(String code, int minorUnit, BigDecimal rate, Instant setAt) {
    }

    private static final String CURRENT = """
            select c.code, c.minor_unit, r.xof_per_unit, r.set_at
              from currency c
              left join lateral (select e.xof_per_unit, e.set_at from exchange_rate e
                                  where e.currency = c.code order by e.set_at desc, e.id desc limit 1) r on true
            """;

    private final JdbcClient jdbc;

    CurrencyRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static Current current(ResultSet rs, int row) throws SQLException {
        Timestamp setAt = rs.getTimestamp("set_at");
        return new Current(rs.getString("code"), rs.getInt("minor_unit"), rs.getBigDecimal("xof_per_unit"), setAt == null ? null : setAt.toInstant());
    }

    /** The three, in the order XOF, USD, EUR. */
    List<Current> all() {
        return jdbc.sql(CURRENT + " order by c.position").query(CurrencyRepository::current).list();
    }

    Optional<Current> current(String code) {
        return jdbc.sql(CURRENT + " where c.code = :code").param("code", code).query(CurrencyRepository::current).optional();
    }

    /** Shares the lock of a currency until the transaction ends, and reads its current rate under it. */
    Optional<Current> readLocked(String code) {
        return jdbc.sql("select code from currency where code = :code for share").param("code", code).query(String.class).optional()
                .flatMap(this::current);
    }

    /** Takes the lock of a currency until the transaction ends: one rate change at a time, and none while a gift is being counted. */
    Optional<Current> lockForChange(String code) {
        return jdbc.sql("select code from currency where code = :code for update").param("code", code).query(String.class).optional()
                .flatMap(this::current);
    }

    void insertRate(String code, BigDecimal rate, Instant at, Long accountId, String setBy) {
        jdbc.sql("""
                        insert into exchange_rate (currency, xof_per_unit, set_at, set_by_account_id, set_by)
                        values (:code, :rate, :at, :account, :setBy)
                        """)
                .param("code", code).param("rate", rate).param("at", Timestamp.from(at)).param("account", accountId).param("setBy", setBy)
                .update();
    }
}
