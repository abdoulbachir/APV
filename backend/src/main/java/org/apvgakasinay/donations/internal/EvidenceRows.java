package org.apvgakasinay.donations.internal;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apvgakasinay.media.GuardedSweep;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What the database says of the files in the evidence directory. Read-only, and only for
 * {@link EvidenceSweep}: the row of a screenshot is written and marked by the operations.
 */
@Component
public class EvidenceRows implements GuardedSweep.Rows {

    private static final int BATCH = 500;

    private final JdbcClient jdbc;

    EvidenceRows(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** How many screenshot rows the database has, deleted ones included. */
    @Override
    public long count() {
        return jdbc.sql("select count(*) from donation_evidence").query(Long.class).single();
    }

    /**
     * Of these storage keys, those a row has: true when the row says the screenshot is deleted,
     * false when it is stored. A key that is not in the answer is one the database does not know.
     */
    @Override
    public Map<String, Boolean> known(List<String> storageKeys) {
        Map<String, Boolean> known = new HashMap<>();
        for (int from = 0; from < storageKeys.size(); from += BATCH) {
            jdbc.sql("select storage_key, deleted_at is not null as deleted from donation_evidence where storage_key in (:keys)")
                    .param("keys", storageKeys.subList(from, Math.min(storageKeys.size(), from + BATCH)))
                    .query((rs, row) -> known.put(rs.getString("storage_key"), rs.getBoolean("deleted")))
                    .list();
        }
        return known;
    }
}
