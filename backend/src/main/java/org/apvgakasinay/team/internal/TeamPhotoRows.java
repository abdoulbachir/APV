package org.apvgakasinay.team.internal;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apvgakasinay.media.GuardedSweep;
import org.apvgakasinay.media.StoredFiles;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What the database says of the files in the team's photo directory, for {@link TeamPhotoSweep}:
 * the key of a member's photo is a stored file; a key of {@code team_photo_discarded} is a file
 * that is to go (a photo replaced, removed, or deleted with its member).
 */
@Component
public class TeamPhotoRows implements GuardedSweep.Rows {

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;

    TeamPhotoRows(JdbcClient jdbc, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
    }

    @Override
    public long count() {
        return jdbc.sql("select (select count(*) from team_member_photo) + (select count(*) from team_photo_discarded)").query(Long.class).single();
    }

    @Override
    public Map<String, Boolean> known(List<String> keys) {
        Map<String, Boolean> known = new HashMap<>();
        for (int from = 0; from < keys.size(); from += 500) {
            jdbc.sql("""
                            select storage_key, false as gone from team_member_photo where storage_key in (:keys)
                            union all
                            select storage_key, true as gone from team_photo_discarded where storage_key in (:keys)
                            """)
                    .param("keys", keys.subList(from, Math.min(keys.size(), from + 500)))
                    .query((rs, row) -> known.merge(rs.getString("storage_key"), rs.getBoolean("gone"), (stored, gone) -> stored && gone))
                    .list();
        }
        return known;
    }

    /** Forgets the discarded keys whose file is gone from its place: there is nothing left for them to name. Returns how many. */
    int forgetGone(StoredFiles store) {
        if (!store.available()) {
            return 0;
        }
        int forgotten = 0;
        for (String key : jdbc.sql("select storage_key from team_photo_discarded order by storage_key").query(String.class).list()) {
            if (!store.exists(key)) {
                transaction.executeWithoutResult(status -> jdbc.sql("delete from team_photo_discarded where storage_key = :key").param("key", key).update());
                forgotten++;
            }
        }
        return forgotten;
    }
}
