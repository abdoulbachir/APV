package org.apvgakasinay.siteadmin.internal.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Set;
import org.apvgakasinay.donations.StaffBudget;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiOperation;
import org.apvgakasinay.shared.ApiOperation.Access;
import org.apvgakasinay.shared.ApiOperation.Body;
import org.apvgakasinay.siteadmin.internal.CategoryAdministration;
import org.apvgakasinay.siteadmin.internal.SiteAdminViews.AdminCategory;
import org.apvgakasinay.siteadmin.internal.SiteAdminViews.AdminCategoryList;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * The six operations of the category screen (contract/site-administration.md 2, 8). Every one
 * needs a fully signed-in session holding {@code categories.manage}, both checked at step 6
 * before the path's identifier is looked at. Each method does step 7, the path and the body, then
 * counts the attempt against the account's staff budget (DL 12.2), the first check of step 8,
 * before the operation's transaction starts.
 */
@RestController
@RequestMapping("/api/admin")
class CategoryAdminController {

    private static final String PERMISSION = "categories.manage";

    private final CategoryAdministration categories;
    private final StaffBudget budget;
    private final JsonMapper json;

    CategoryAdminController(CategoryAdministration categories, StaffBudget budget, JsonMapper json) {
        this.categories = categories;
        this.budget = budget;
        this.json = json;
    }

    @GetMapping("/categories")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION)
    AdminCategoryList list(HttpServletRequest request) {
        ApiCaller caller = ApiCaller.of(request);
        budget.read(caller);
        return categories.list(caller);
    }

    @PostMapping("/categories")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, body = Body.JSON)
    ResponseEntity<AdminCategory> create(HttpServletRequest request) {
        SiteAdminRequest body = SiteAdminRequest.read(request, json, Set.of("id", "labels"));
        String id = body.categoryIdProperty("id");
        SiteAdminRequest labels = body.both("labels");
        String en = labels.name("en", 1, 40);
        String fr = labels.name("fr", 1, 40);
        ApiCaller caller = ApiCaller.of(request);
        budget.write(caller);
        return ResponseEntity.status(201).body(categories.create(caller, id, en, fr));
    }

    @PostMapping("/categories/{categoryId}")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, body = Body.JSON)
    AdminCategory rename(@PathVariable String categoryId, HttpServletRequest request) {
        String id = SiteAdminRequest.categoryId(categoryId);
        SiteAdminRequest labels = SiteAdminRequest.read(request, json, Set.of("labels")).both("labels");
        String en = labels.name("en", 1, 40);
        String fr = labels.name("fr", 1, 40);
        ApiCaller caller = ApiCaller.of(request);
        budget.write(caller);
        return categories.rename(caller, id, en, fr);
    }

    /** Not under /categories/: {@code order} is a valid category identifier (2.4). */
    @PostMapping("/category-order")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION, body = Body.JSON)
    AdminCategoryList order(HttpServletRequest request) {
        List<String> ids = SiteAdminRequest.read(request, json, Set.of("categoryIds")).categoryIds("categoryIds");
        ApiCaller caller = ApiCaller.of(request);
        budget.write(caller);
        return categories.order(caller, ids);
    }

    @PostMapping("/categories/{categoryId}/activate")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION)
    AdminCategory activate(@PathVariable String categoryId, HttpServletRequest request) {
        String id = SiteAdminRequest.categoryId(categoryId);
        SiteAdminRequest.requireEmpty(request);
        ApiCaller caller = ApiCaller.of(request);
        budget.write(caller);
        return categories.activate(caller, id);
    }

    @PostMapping("/categories/{categoryId}/deactivate")
    @ApiOperation(access = Access.SIGNED_IN, permission = PERMISSION)
    AdminCategory deactivate(@PathVariable String categoryId, HttpServletRequest request) {
        String id = SiteAdminRequest.categoryId(categoryId);
        SiteAdminRequest.requireEmpty(request);
        ApiCaller caller = ApiCaller.of(request);
        budget.write(caller);
        return categories.deactivate(caller, id);
    }
}
