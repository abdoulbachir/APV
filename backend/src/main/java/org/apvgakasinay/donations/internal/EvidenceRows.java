package org.apvgakasinay.donations.internal;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apvgakasinay.media.GuardedSweep;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What the database says of the files in the evidence directory: gift screenshots and
 * disbursement proofs (contract/money-out.md 3.2). Read-only, and only for {@link EvidenceSweep}:
 * the rows are written and marked by the operations.
 */
@Component
public class EvidenceRows implements GuardedSweep.Rows {

    private static final int BATCH = 500;

    private final JdbcClient jdbc;

    EvidenceRows(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** How many rows of stored files the database has, deleted ones included: screenshots and disbursement proofs. */
    @Override
    public long count() {
        return jdbc.sql("select (select count(*) from donation_evidence) + (select count(*) from disbursement_proof)").query(Long.class).single();
    }

    /**
     * Of these storage keys, those a row has: true when the row says the screenshot is deleted,
     * false when it is stored. A key that is not in the answer is one the database does not know.
     */
    @Override
    public Map<String, Boolean> known(List<String> storageKeys) {
        Map<String, Boolean> known = new HashMap<>();
        for (int from = 0; from < storageKeys.size(); from += BATCH) {
            // Disbursement proofs are stored here too (contract/money-out.md 3.2): a proof marked gone is a deleted one.
            jdbc.sql("""
                            select storage_key, deleted_at is not null as deleted from donation_evidence where storage_key in (:keys)
                            union all
                            select storage_key, gone_at is not null from disbursement_proof where storage_key in (:keys)
                            """)
                    .param("keys", storageKeys.subList(from, Math.min(storageKeys.size(), from + BATCH)))
                    .query((rs, row) -> known.put(rs.getString("storage_key"), rs.getBoolean("deleted")))
                    .list();
        }
        return known;
    }
}
