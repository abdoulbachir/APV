package org.apvgakasinay.support;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Which statements the check of the integration tests takes for a write. */
class WritesOutsideTransactionsTest {

    @Test
    void aStatementThatChangesRowsIsAWriteWhateverItsLayout() {
        assertThat(WritesOutsideTransactions.writes("insert into audit_event (event_type) values (?)")).isTrue();
        assertThat(WritesOutsideTransactions.writes("\n   UPDATE donation SET state = ? WHERE id = ?")).isTrue();
        assertThat(WritesOutsideTransactions.writes("delete from spring_session where primary_id in (select 1)")).isTrue();
        assertThat(WritesOutsideTransactions.writes("with gone as (delete from auth_throttle returning 1) select count(*) from gone")).isTrue();
    }

    @Test
    void aStatementThatOnlyReadsIsNot() {
        assertThat(WritesOutsideTransactions.writes("select exists (select 1 from spring_session where session_id = ?)")).isFalse();
        assertThat(WritesOutsideTransactions.writes("select last_update from donation where id = ? for update")).isFalse();
        assertThat(WritesOutsideTransactions.writes("with recent as (select 1) select * from recent")).isFalse();
    }
}
