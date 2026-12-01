package org.apvgakasinay.identity.internal;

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
 * What the database says of the files in the profile picture directory, for {@link PictureSweep}:
 * the key of an account's picture is a stored file; a key of {@code account_picture_discarded} is a
 * file that is to go (a picture replaced, removed, or removed with its account).
 */
@Component
public class PictureRows implements GuardedSweep.Rows {

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;

    PictureRows(JdbcClient jdbc, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
    }

    @Override
    public long count() {
        return jdbc.sql("select (select count(*) from account_picture) + (select count(*) from account_picture_discarded)").query(Long.class).single();
    }

    @Override
    public Map<String, Boolean> known(List<String> keys) {
        Map<String, Boolean> known = new HashMap<>();
        for (int from = 0; from < keys.size(); from += 500) {
            jdbc.sql("""
                            select storage_key, false as gone from account_picture where storage_key in (:keys)
                            union all
                            select storage_key, true as gone from account_picture_discarded where storage_key in (:keys)
                            """)
                    .param("keys", keys.subList(from, Math.min(keys.size(), from + 500)))
                    .query((rs, row) -> known.merge(rs.getString("storage_key"), rs.getBoolean("gone"), (stored, gone) -> stored && gone))
                    .list();
        }
        return known;
    }

    /** Forgets the discarded keys whose file is gone from its place. Returns how many. */
    int forgetGone(StoredFiles store) {
        if (!store.available()) {
            return 0;
        }
        int forgotten = 0;
        for (String key : jdbc.sql("select storage_key from account_picture_discarded order by storage_key").query(String.class).list()) {
            if (!store.exists(key)) {
                transaction.executeWithoutResult(status -> jdbc.sql("delete from account_picture_discarded where storage_key = :key").param("key", key).update());
                forgotten++;
            }
        }
        return forgotten;
    }
}
