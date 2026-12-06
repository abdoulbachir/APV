package org.apvgakasinay.siteadmin.internal;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The category table of the first migration, written by the screen of contract/site-administration.md 2. */
@Repository
class CategoryRepository {

    record Category(String id, String labelEn, String labelFr, int position, boolean active) {
    }

    private final JdbcClient jdbc;

    CategoryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Every category's row {@code FOR NO KEY UPDATE}, in identifier order, before anything is read
     * (8.1): two category changes run one after the other, and a case write's foreign-key lock
     * ({@code KEY SHARE}) never waits for them. Returns them by position, then identifier.
     */
    List<Category> lockAll() {
        jdbc.sql("select id from category order by id for no key update").query(String.class).list();
        return all();
    }

    List<Category> all() {
        return jdbc.sql("select id, label_en, label_fr, position, active from category order by position, id")
                .query((rs, row) -> new Category(rs.getString("id"), rs.getString("label_en"), rs.getString("label_fr"), rs.getInt("position"),
                        rs.getBoolean("active")))
                .list();
    }

    /** How many cases have each category, whatever their status, drafts included (D5). */
    Map<String, Long> caseCounts() {
        Map<String, Long> counts = new HashMap<>();
        jdbc.sql("select category_id, count(*) as cases from aid_case group by category_id")
                .query(rs -> {
                    counts.put(rs.getString("category_id"), rs.getLong("cases"));
                });
        return counts;
    }

    void insert(String id, String labelEn, String labelFr, int position) {
        jdbc.sql("insert into category (id, label_en, label_fr, position, active) values (:id, :en, :fr, :position, true)")
                .param("id", id).param("en", labelEn).param("fr", labelFr).param("position", position).update();
    }

    void rename(String id, String labelEn, String labelFr) {
        jdbc.sql("update category set label_en = :en, label_fr = :fr where id = :id").param("en", labelEn).param("fr", labelFr).param("id", id).update();
    }

    /** Positions become 1, 2, 3… The unique position is checked when the transaction commits (deferred). */
    void order(List<String> ids) {
        for (int i = 0; i < ids.size(); i++) {
            jdbc.sql("update category set position = :position where id = :id").param("position", i + 1).param("id", ids.get(i)).update();
        }
    }

    void setActive(String id, boolean active) {
        jdbc.sql("update category set active = :active where id = :id").param("active", active).param("id", id).update();
    }
}
