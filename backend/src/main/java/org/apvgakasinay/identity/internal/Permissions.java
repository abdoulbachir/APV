package org.apvgakasinay.identity.internal;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The permission matrix of contract/identity-and-security.md 1.2, in one place.
 *
 * Only the operational permissions are ever returned or enforced in this milestone. The
 * planned ones are names: nothing checks them and no response carries them until the
 * milestone that adds their endpoints also adds them to the API schema.
 */
public final class Permissions {

    /**
     * Permissions that work with the endpoints that exist today. {@code donations.confirm} became
     * operational with the donation review endpoints (contract/donation-lifecycle.md, 6.1), and
     * {@code team.manage} with the operations that manage the team of the About page
     * (contract/team-members.md, 7.1). Contract 0.7.0 made three more operational with the
     * operations of contract/donor-accounts.md: {@code account.delete_own}, {@code account.picture}
     * and {@code donations.read_own}. Contract 0.9.0 made four more operational with case
     * administration (contract/case-administration.md 13): {@code cases.manage} and
     * {@code case_updates.post} for staff, {@code cases.review} and {@code fund.manage} for the super
     * administrator only. Contract 0.10.0 made three more operational with money out
     * (contract/money-out.md 11): {@code disbursements.record} for the super administrator and the
     * administrators with {@code can_disburse}, {@code funds.transfer} and the new
     * {@code disbursements.correct} for the super administrator only. Contract 0.11.0 made one more
     * operational: {@code exchange_rates.manage}, the super administrator's (contract/currencies.md
     * 3.2). Contract 0.12.0 made two more operational, the super administrator's alone:
     * {@code payment_methods.manage} and {@code staff.manage} (contract/super-administration.md 1).
     * Contract 0.13.0 made three more operational, the super administrator's alone: the new
     * {@code categories.manage}, {@code audit.read} and {@code contact_messages.read}
     * (contract/site-administration.md 7). The order is the contract's {@code Permission} list.
     */
    public static final List<String> OPERATIONAL = List.of("account.read_own", "account.change_password", "account.change_email",
            "account.delete_own", "account.picture", "donations.read_own", "donations.confirm", "team.manage", "cases.manage", "case_updates.post",
            "cases.review", "fund.manage", "disbursements.record", "funds.transfer", "exchange_rates.manage", "disbursements.correct",
            "payment_methods.manage", "staff.manage", "categories.manage", "audit.read", "contact_messages.read");

    /** Contract 0.8.0 adds {@code account.change_email} for every role (contract/email.md 7). */
    private static final List<String> EVERY_ACCOUNT = List.of("account.read_own", "account.change_password", "account.change_email",
            "account.picture", "donations.read_own");
    /** Staff cannot delete themselves: their accounts are the operator's (donor-accounts.md 5). */
    private static final List<String> DONOR = List.of("account.delete_own");
    private static final List<String> STAFF = List.of("cases.manage", "case_updates.post", "donation_reports.read");
    private static final List<String> SUPER_ADMIN = List.of("donations.confirm", "funds.transfer", "payment_methods.manage",
            "staff.manage", "contact_messages.read", "audit.read", "team.manage", "cases.review", "fund.manage", "exchange_rates.manage",
            "disbursements.correct", "categories.manage");

    private Permissions() {
    }

    /** The whole planned matrix for a role. A visitor (no account) has none. */
    public static Set<String> planned(String role, boolean canDisburse) {
        Set<String> granted = new LinkedHashSet<>();
        if (role == null) {
            return granted;
        }
        granted.addAll(EVERY_ACCOUNT);
        if (role.equals("donor")) {
            granted.addAll(DONOR);
        }
        boolean admin = role.equals("admin");
        boolean superAdmin = role.equals("super_admin");
        if (admin || superAdmin) {
            granted.addAll(STAFF);
        }
        // A super administrator can always record a disbursement; an administrator only when chosen.
        if (superAdmin || (admin && canDisburse)) {
            granted.add("disbursements.record");
        }
        if (superAdmin) {
            granted.addAll(SUPER_ADMIN);
        }
        return granted;
    }

    /** What an account is told it may do: the planned permissions that are operational, in a fixed order. */
    public static List<String> operational(String role, boolean canDisburse) {
        Set<String> planned = planned(role, canDisburse);
        return OPERATIONAL.stream().filter(planned::contains).toList();
    }
}
