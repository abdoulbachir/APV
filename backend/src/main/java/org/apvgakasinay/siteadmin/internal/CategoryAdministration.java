package org.apvgakasinay.siteadmin.internal;

import java.text.Normalizer;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.apvgakasinay.identity.StaffAccess;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.siteadmin.internal.CategoryRepository.Category;
import org.apvgakasinay.siteadmin.internal.SiteAdminViews.AdminCategory;
import org.apvgakasinay.siteadmin.internal.SiteAdminViews.AdminCategoryList;
import org.apvgakasinay.siteadmin.internal.SiteAdminViews.Labels;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The category screen of contract/site-administration.md 2. Every change re-reads the caller's
 * account and permission, then takes every category's row under the locks of 8.1 before it reads
 * anything, then makes the checks of step 8 in the order of section 8. Audited with the change;
 * no re-check and no email (C1).
 */
@Service
@Transactional
public class CategoryAdministration {

    static final String PERMISSION = "categories.manage";

    /** At most 100 categories, active or not (D4). */
    static final int MOST = 100;

    private final CategoryRepository categories;
    private final StaffAccess staff;
    private final SiteAdminAudit audit;

    CategoryAdministration(CategoryRepository categories, StaffAccess staff, SiteAdminAudit audit) {
        this.categories = categories;
        this.staff = staff;
        this.audit = audit;
    }

    /** 2.1: every category by position, then identifier, with its number of cases. */
    public AdminCategoryList list(ApiCaller caller) {
        staff.require(caller, PERMISSION);
        return list(categories.all());
    }

    /** 2.2: created active, last in the order. */
    public AdminCategory create(ApiCaller caller, String id, String labelEn, String labelFr) {
        StaffAccess.Actor actor = staff.require(caller, PERMISSION);
        List<Category> all = categories.lockAll();
        if (find(all, id).isPresent()) {
            throw conflict("category_exists", "A category with this identifier exists; an identifier is never reused");
        }
        checkLabelsFree(all, null, labelEn, labelFr);
        if (all.size() >= MOST) {
            throw conflict("category_limit_reached", "There are already " + MOST + " categories");
        }
        int position = all.stream().mapToInt(Category::position).max().orElse(0) + 1;
        categories.insert(id, labelEn, labelFr, position);
        audit.changed("category.created", caller, actor.id(),
                SiteAdminAudit.details("category", id, "label_en", labelEn, "label_fr", labelFr, "position", String.valueOf(position)));
        return one(id);
    }

    /** 2.3: both names, at once everywhere. */
    public AdminCategory rename(ApiCaller caller, String id, String labelEn, String labelFr) {
        StaffAccess.Actor actor = staff.require(caller, PERMISSION);
        List<Category> all = categories.lockAll();
        Category category = find(all, id).orElseThrow(CategoryAdministration::notFound);
        if (category.labelEn().equals(labelEn) && category.labelFr().equals(labelFr)) {
            throw conflict("category_state_conflict", "These are the category's names already");
        }
        checkLabelsFree(all, id, labelEn, labelFr);
        categories.rename(id, labelEn, labelFr);
        audit.changed("category.renamed", caller, actor.id(), SiteAdminAudit.details("category", id, "from_en", category.labelEn(),
                "from_fr", category.labelFr(), "to_en", labelEn, "to_fr", labelFr));
        return one(id);
    }

    /** 2.4: every category exactly once, in the order wanted; positions become 1, 2, 3… */
    public AdminCategoryList order(ApiCaller caller, List<String> ids) {
        StaffAccess.Actor actor = staff.require(caller, PERMISSION);
        List<Category> all = categories.lockAll();
        List<String> current = all.stream().map(Category::id).toList();
        if (ids.size() != current.size() || !new HashSet<>(ids).equals(new HashSet<>(current))) {
            throw conflict("category_state_conflict", "The order must name exactly the current categories; read the list again");
        }
        if (ids.equals(current)) {
            throw conflict("category_state_conflict", "This is the current order already");
        }
        categories.order(ids);
        audit.changed("category.order_set", caller, actor.id(), SiteAdminAudit.details("from", String.join(",", current), "to", String.join(",", ids)));
        return list(categories.all());
    }

    /** 2.5: offered again for new cases and in the public filter. */
    public AdminCategory activate(ApiCaller caller, String id) {
        StaffAccess.Actor actor = staff.require(caller, PERMISSION);
        List<Category> all = categories.lockAll();
        Category category = find(all, id).orElseThrow(CategoryAdministration::notFound);
        if (category.active()) {
            throw conflict("category_state_conflict", "The category is active already");
        }
        categories.setActive(id, true);
        audit.changed("category.activated", caller, actor.id(), SiteAdminAudit.details("category", id));
        return one(id);
    }

    /** 2.5: cases keep it; never the last active one (D2). */
    public AdminCategory deactivate(ApiCaller caller, String id) {
        StaffAccess.Actor actor = staff.require(caller, PERMISSION);
        List<Category> all = categories.lockAll();
        Category category = find(all, id).orElseThrow(CategoryAdministration::notFound);
        if (!category.active()) {
            throw conflict("category_state_conflict", "The category is inactive already");
        }
        if (all.stream().filter(Category::active).count() == 1) {
            throw conflict("category_last_active", "The last active category cannot be deactivated: a new case must have one to pick");
        }
        categories.setActive(id, false);
        audit.changed("category.deactivated", caller, actor.id(), SiteAdminAudit.details("category", id));
        return one(id);
    }

    // ------------------------------------------------------------------ the rules

    /**
     * D1: a label equal to another category's label in the same language, compared after NFC and
     * ignoring case (Unicode lower case, no locale rules), here under the locks of 8.1.
     */
    private static void checkLabelsFree(List<Category> all, String except, String labelEn, String labelFr) {
        String en = folded(labelEn);
        String fr = folded(labelFr);
        for (Category other : all) {
            if (other.id().equals(except)) {
                continue;
            }
            if (folded(other.labelEn()).equals(en) || folded(other.labelFr()).equals(fr)) {
                throw conflict("category_label_taken", "Another category has this name");
            }
        }
    }

    static String folded(String label) {
        return Normalizer.normalize(label, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }

    private static Optional<Category> find(List<Category> all, String id) {
        return all.stream().filter(category -> category.id().equals(id)).findFirst();
    }

    private AdminCategory one(String id) {
        Map<String, Long> counts = categories.caseCounts();
        return categories.all().stream().filter(category -> category.id().equals(id)).findFirst()
                .map(category -> view(category, counts)).orElseThrow();
    }

    private AdminCategoryList list(List<Category> all) {
        Map<String, Long> counts = categories.caseCounts();
        return new AdminCategoryList(all.stream().map(category -> view(category, counts)).toList());
    }

    private static AdminCategory view(Category category, Map<String, Long> counts) {
        return new AdminCategory(category.id(), new Labels(category.labelEn(), category.labelFr()), category.position(), category.active(),
                counts.getOrDefault(category.id(), 0L));
    }

    private static ApiException notFound() {
        return ApiException.of(HttpStatus.NOT_FOUND, "category_not_found", "Category not found");
    }

    private static ApiException conflict(String code, String message) {
        return ApiException.of(HttpStatus.CONFLICT, code, message);
    }
}
