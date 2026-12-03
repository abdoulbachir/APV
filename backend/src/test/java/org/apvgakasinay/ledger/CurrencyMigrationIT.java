package org.apvgakasinay.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Migration V15 (contract/currencies.md 9; contract/tests/currency-acceptance.md 8). Each test has
 * a database of its own, in a PostgreSQL of this class's own that was never marked disposable: the
 * migrations run to V14, fictional rows are written as V14 knows them, then V15 runs, or refuses.
 */
class CurrencyMigrationIT {

    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(System.getProperty("apv.postgres.image", "postgres:18.7"));
    private static final AtomicInteger DATABASES = new AtomicInteger();

    static {
        POSTGRES.start();
    }

    @AfterAll
    static void stop() {
        POSTGRES.stop();
    }

    // ------------------------------------------------------------------ fictional rows, as V14 knows them

    private static final String LEDGER_ENTRY = """
            insert into ledger_entry (public_id, case_id, kind, amount_cents, effective_at)
            values ('L01', (select id from aid_case where code = 'FUND'), 'donation', 1000, date_trunc('second', now()));
            """;

    private static final String METHODS = """
            insert into payment_method (id, name_en, name_fr, position) values ('zelle', 'Zelle', 'Zelle', 1), ('paypal', 'PayPal', 'PayPal', 2);
            insert into payment_method_details (public_id, method_id, revision, instructions_en, instructions_fr, recipient)
            values ('pmd_AAAAAAAAAAAAAAAAAAAAAA', 'zelle', 1, 'Send it.', 'Envoyez-le.',
                    '[{"labels": {"en": "Send to", "fr": "Envoyer à"}, "value": "gifts@example.test", "format": "text"}]');
            """;

    private static final String REPORTED_GIFT = METHODS + """
            insert into donation (public_id, reference, secret, origin, state, reported_case_code, reported_amount_cents, paid_on, reported_at,
                                  payer_name, payment_method_id, payment_details_id, display_mode)
            values ('don_AAAAAAAAAAAAAAAAAAAAAA', 'AAAA-AAAA', decode(repeat('00', 32), 'hex'), 'reported', 'reported', 'FUND', 1000, current_date,
                    date_trunc('second', now()), 'Sample Donor', 'zelle', (select id from payment_method_details where method_id = 'zelle'),
                    'anonymous');
            """;

    private static final String DRAFT_WITH_A_GOAL = """
            insert into aid_case (code, kind, status, category_id, goal_cents, created_at, updated_at)
            values ('HELP-910', 'case', 'draft', 'education', 50000, date_trunc('second', now()), date_trunc('second', now()));
            """;

    /** A gift entered by hand, confirmed, and partly refunded. */
    private static final String CONFIRMED_AND_REFUNDED = """
            insert into account (public_id, email, email_normalized, display_name, role, created_at)
            values ('acc_AAAAAAAAAAAAAAAAAAAAAA', 'sample.owner@example.org', 'sample.owner@example.org', 'Sample Owner', 'super_admin',
                    date_trunc('second', now()));
            insert into ledger_entry (public_id, case_id, kind, amount_cents, effective_at)
            values ('L01', (select id from aid_case where code = 'FUND'), 'donation', 1000, date_trunc('second', now()));
            insert into donation (public_id, reference, secret, origin, state, method_description, display_mode, listing, decided_at,
                                  decided_by_account_id, confirmed_case_id, confirmed_case_code, confirmed_amount_cents, received_on,
                                  ledger_entry_id, note)
            values ('don_BBBBBBBBBBBBBBBBBBBBBB', 'BBBB-BBBB', decode(repeat('00', 32), 'hex'), 'staff_entry', 'confirmed', 'Cash, in person',
                    'anonymous', 'anonymous', date_trunc('second', now()), (select id from account), (select id from aid_case where code = 'FUND'),
                    'FUND', 1000, current_date, (select id from ledger_entry where public_id = 'L01'), 'Fictional note.');
            insert into ledger_entry (public_id, case_id, kind, amount_cents, effective_at, corrects_id)
            values ('L02', (select id from aid_case where code = 'FUND'), 'refund', 300, date_trunc('second', now()),
                    (select id from ledger_entry where public_id = 'L01'));
            insert into donation_correction (donation_id, ledger_entry_id, kind, amount_cents, refunded_on, recorded_by_account_id, recorded_at, note)
            values ((select id from donation), (select id from ledger_entry where public_id = 'L02'), 'refund', 300, current_date,
                    (select id from account), date_trunc('second', now()), 'Fictional note.');
            """;

    // ------------------------------------------------------------------ 8.1

    @Test
    void cu8_1_aRealDatabaseWithALedgerEntry_isRefused_namingIt() {
        assertRefused(LEDGER_ENTRY, "1 ledger entry");
    }

    @Test
    void cu8_1_aRealDatabaseWithAReportedGiftAndNoEntry_isRefused_namingIt() {
        assertRefused(REPORTED_GIFT, "1 gift");
    }

    @Test
    void cu8_1_aRealDatabaseWithADraftCaseWithAGoal_isRefused_namingIt() {
        assertRefused(DRAFT_WITH_A_GOAL, "cases with a goal (HELP-910)");
    }

    @Test
    void cu8_1_everythingFoundIsNamed() {
        assertRefused(LEDGER_ENTRY + REPORTED_GIFT + DRAFT_WITH_A_GOAL, "1 ledger entry; 1 gift; cases with a goal (HELP-910)");
    }

    /** "Real" as in I&S 10.2: marked disposable, but the operator command already used on it. */
    @Test
    void cu8_1_aMarkedDatabaseTheOperatorCommandWasUsedOn_isRealToo() {
        Flyway flyway = migratedTo14(true);
        execute(flyway, "update identity_guard set database_real = true;" + LEDGER_ENTRY);
        assertThatThrownBy(() -> migrate(flyway)).isInstanceOf(FlywayException.class).hasMessageContaining("refuses to run")
                .hasMessageContaining("1 ledger entry");
    }

    // ------------------------------------------------------------------ 8.2

    @Test
    void cu8_2_aRealDatabaseWithMethodsAndNoMoney_runs_withTheEurosRateAndTheMethodsInFCfa() {
        Flyway flyway = migratedTo14(false);
        execute(flyway, METHODS);
        migrate(flyway);
        assertThat(query(flyway, "select currency || ' ' || xof_per_unit || ' ' || set_by from exchange_rate"))
                .containsExactly("EUR 655.9570 migration");
        assertThat(query(flyway, "select id || ' ' || currency from payment_method order by id")).containsExactly("paypal XOF", "zelle XOF");
        assertThat(query(flyway, "select code || ' ' || minor_unit from currency order by position")).containsExactly("XOF 0", "USD 2", "EUR 2");
    }

    // ------------------------------------------------------------------ 8.3

    @Test
    void cu8_3_aDisposableDatabaseWithFictionalData_runs_andItsGiftsWereInFCfa() {
        Flyway flyway = migratedTo14(true);
        execute(flyway, CONFIRMED_AND_REFUNDED + REPORTED_GIFT.replace("'AAAA-AAAA'", "'CCCC-CCCC'") + DRAFT_WITH_A_GOAL);
        migrate(flyway);
        assertThat(query(flyway, "select reference || ' ' || currency || ' ' || coalesce(counted_xof::text, '-') || ' ' || coalesce(rate::text, '-')"
                + " from donation order by reference")).containsExactly("BBBB-BBBB XOF 1000 -", "CCCC-CCCC XOF - -");
        assertThat(query(flyway, "select kind || ' ' || amount_cents || ' ' || counted_xof from donation_correction")).containsExactly("refund 300 300");
        // The correction's guard is back after the backfill: a correction still never changes.
        assertThatThrownBy(() -> execute(flyway, "update donation_correction set counted_xof = 1"))
                .hasMessageContaining("a correction never changes");
    }

    // ------------------------------------------------------------------ helpers

    private void assertRefused(String rows, String found) {
        Flyway flyway = migratedTo14(false);
        execute(flyway, rows);
        assertThatThrownBy(() -> migrate(flyway)).isInstanceOf(FlywayException.class)
                .hasMessageContaining("V15 (currencies) refuses to run: this database is not disposable and holds amounts in US cents: " + found
                        + ". They would be read as F CFA (contract/currencies.md 9). Nothing was changed.");
        // Nothing was changed: still at V14, no currency table.
        assertThat(query(flyway, "select max(version::int)::text from flyway_schema_history where success")).containsExactly("14");
        assertThat(query(flyway, "select count(*)::text from pg_catalog.pg_tables where tablename = 'currency'")).containsExactly("0");
    }

    /** A new database in this class's PostgreSQL, marked disposable or not when it is created, migrated to V14. */
    private static Flyway migratedTo14(boolean disposable) {
        String name = "currencies_" + DATABASES.incrementAndGet();
        try (Connection admin = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = admin.createStatement()) {
            statement.execute("create database " + name);
        } catch (SQLException failure) {
            throw new IllegalStateException(failure);
        }
        String url = POSTGRES.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/" + name + "$1");
        if (disposable) {
            try (Connection connection = DriverManager.getConnection(url, POSTGRES.getUsername(), POSTGRES.getPassword());
                 Statement statement = connection.createStatement()) {
                statement.execute("create schema apv_disposable_database");
            } catch (SQLException failure) {
                throw new IllegalStateException(failure);
            }
        }
        Flyway flyway = Flyway.configure().dataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword()).locations("classpath:db/migration")
                .target("14").load();
        flyway.migrate();
        return flyway;
    }

    private static void migrate(Flyway flyway) {
        Flyway.configure().configuration(flyway.getConfiguration()).target("15").load().migrate();
    }

    private static void execute(Flyway flyway, String sql) {
        try (Connection connection = flyway.getConfiguration().getDataSource().getConnection(); Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException failure) {
            throw new IllegalStateException(failure.getMessage(), failure);
        }
    }

    private static List<String> query(Flyway flyway, String sql) {
        try (Connection connection = flyway.getConfiguration().getDataSource().getConnection(); Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(sql)) {
            List<String> values = new ArrayList<>();
            while (rows.next()) {
                values.add(rows.getString(1));
            }
            return values;
        } catch (SQLException failure) {
            throw new IllegalStateException(failure.getMessage(), failure);
        }
    }
}
