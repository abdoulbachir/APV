package org.apvgakasinay.support;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Loses a database connection at a chosen statement, the way the independent reviewer of
 * milestone 2B did: a trigger that ends its own backend. Whatever next inserts into, updates
 * or deletes from the chosen table finds its connection gone before the statement is done, as
 * it would if the database or the network failed at that moment. Nothing of that statement,
 * or of the transaction it was in, is kept by the database.
 *
 * <p>The triggers are the test's own, made by the test container's superuser, and are removed
 * by {@link #nowhere}; the application has no such thing.
 */
public final class ConnectionCut {

    private static final String NAME = "apv_test_connection_cut";

    private ConnectionCut() {
    }

    /** From now on, a statement that does one of the events to the table loses its connection. */
    public static void at(JdbcClient jdbc, String table, String events) {
        at(jdbc, table, events, null);
    }

    /** The same, only for the rows the condition accepts (written as for a trigger's WHEN, on {@code new} or {@code old}). */
    public static void at(JdbcClient jdbc, String table, String events, String condition) {
        jdbc.sql("""
                create or replace function %s() returns trigger language plpgsql as $$
                begin
                    perform pg_terminate_backend(pg_backend_pid());
                    return coalesce(new, old);
                end $$
                """.formatted(NAME)).update();
        jdbc.sql("create trigger " + NAME + " before " + events + " on " + table + " for each row"
                + (condition == null ? "" : " when (" + condition + ")") + " execute function " + NAME + "()").update();
    }

    /** Removes every cut. */
    public static void nowhere(JdbcClient jdbc) {
        for (String table : jdbc.sql("select tgrelid::regclass::text from pg_trigger where tgname = :name").param("name", NAME)
                .query(String.class).list()) {
            jdbc.sql("drop trigger " + NAME + " on " + table).update();
        }
    }
}
