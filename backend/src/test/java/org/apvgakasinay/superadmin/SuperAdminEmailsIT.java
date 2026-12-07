package org.apvgakasinay.superadmin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.apvgakasinay.identity.Browser;
import org.apvgakasinay.support.MailCatcher;
import org.apvgakasinay.support.SentSubject;
import org.junit.jupiter.api.Test;

/** Section 5 of contract/tests/super-admin-acceptance.md: the emails of SA 5 and 9, read in the local mail catcher. */
class SuperAdminEmailsIT extends SuperAdminIntegration {

    private static final String SECOND = "second.owner@example.org";
    private static final String HELPER = "helper@example.org";

    /** The owner in English, a second owner in French, an administrator and a donor; their arrival emails delivered and cleared. */
    private Staff[] people() {
        Staff owner = owner();
        Staff second = staff(SECOND, "super_admin");
        jdbc.sql("update account set locale = 'fr' where email = :email").param("email", SECOND).update();
        Staff admin = staff("sample.admin@example.org", "admin");
        donor("sample.donor@example.org");
        deliver();
        MailCatcher.clear();
        return new Staff[] {owner, second, admin};
    }

    private static List<String> subjects(List<MailCatcher.Mail> mails) {
        return mails.stream().map(MailCatcher.Mail::subject).toList();
    }

    private static MailCatcher.Mail withSubject(List<MailCatcher.Mail> mails, String subject) {
        return mails.stream().filter(mail -> mail.subject().equals(subject)).findFirst()
                .orElseThrow(() -> new AssertionError("no email \"" + subject + "\" in " + subjects(mails)));
    }

    @Test
    void a5_1_a5_2_a5_3_a5_7_a5_8_everyMethodChangeIsEmailedToEverySuperAdministratorInTheirLanguage() {
        Staff[] people = people();
        Staff owner = people[0];
        List<String> codes = new ArrayList<>();
        codes.add(code(owner.secret()));
        applied(owner, "/api/admin/payment-methods", "id", "wave_money", "labels", map("en", "Wave", "fr", "Wave"), "currency", "XOF");
        codes.add(code(owner.secret()));
        applied(owner, "/api/admin/payment-methods/wave_money", "labels", map("en", "Wave Mobile", "fr", "Wave Mobile"));
        codes.add(code(owner.secret()));
        String revision1 = applied(owner, "/api/admin/payment-methods/wave_money/details", details(null, "+227 90 00 00 01"))
                .json().at("/current/detailsId").asText();
        codes.add(code(owner.secret()));
        applied(owner, "/api/admin/payment-methods/wave_money/details", details(revision1, "+227 90 00 00 02"));
        codes.add(code(owner.secret()));
        applied(owner, "/api/admin/payment-methods/wave_money/currency", "currency", "EUR");
        paymentMethods.create("zelle", "Zelle", "Zelle", 5, "XOF", "test-operator");
        deliver();
        MailCatcher.clear();
        codes.add(code(owner.secret()));
        applied(owner, "/api/admin/payment-method-order", "methodIds", List.of("zelle", "wave_money"));
        codes.add(code(owner.secret()));
        applied(owner, "/api/admin/payment-methods/wave_money/activate", "attestation",
                map("checkedBy", "Sample Checker", "checkedOn", "2026-11-20", "notes", "Read the provider's terms for organizations."));
        codes.add(code(owner.secret()));
        applied(owner, "/api/admin/payment-methods/wave_money/deactivate");
        deliver();

        List<MailCatcher.Mail> english = mailsTo(owner.email());
        List<MailCatcher.Mail> french = mailsTo(SECOND);
        assertThat(subjects(english)).containsExactlyInAnyOrder("Payment methods reordered", "Wave Mobile offered to donors",
                "Wave Mobile no longer offered");
        assertThat(subjects(french)).containsExactlyInAnyOrder("Ordre des moyens de paiement modifié", "Wave Mobile proposé aux donateurs",
                "Wave Mobile n'est plus proposé");
        assertThat(mailsTo("sample.admin@example.org")).isEmpty();
        assertThat(mailsTo("sample.donor@example.org")).isEmpty();

        // 5.3: who checked, when and what.
        MailCatcher.Mail activated = withSubject(english, "Wave Mobile offered to donors");
        assertThat(activated.text()).contains("Sample Checker").contains("November 20, 2026").contains("Read the provider's terms for organizations.")
                .contains("Sample Staff");
        assertThat(withSubject(french, "Wave Mobile proposé aux donateurs").text()).contains("20 novembre 2026");
        assertThat(withSubject(english, "Payment methods reordered").text()).contains("Zelle").contains("Wave Mobile");

        // Every change, read from the outbox: one email per super administrator, in the security class. Two creations
        // (wave_money in the browser, zelle by the operator) and two publications.
        java.util.Map<String, Integer> expected = java.util.Map.of("sa_method_created", 4, "sa_method_renamed", 2, "sa_details_published", 4,
                "sa_method_currency", 2, "sa_methods_reordered", 2, "sa_method_activated", 2, "sa_method_deactivated", 2);
        expected.forEach((kind, n) -> assertThat(count("select count(*) from email_outbox where kind = '" + kind + "' and category = 'notice'"))
                .as(kind).isEqualTo((long) n));
        // 5.7: none holds a code used, a password or a link to set-password.
        for (MailCatcher.Mail mail : MailCatcher.all()) {
            String text = mail.subject() + mail.text() + mail.html();
            assertThat(text).doesNotContain(PASSWORD).doesNotContain("set-password");
            for (String code : codes) {
                assertThat(text).as(mail.subject()).doesNotContain(code);
            }
        }
    }

    @Test
    void a5_2_a5_8_detailsAreShownInFullBesideThePreviousOnesAndCurrenciesAsWritten() {
        Staff[] people = people();
        Staff owner = people[0];
        String revision1 = waveWithDetails(owner);
        deliver();
        MailCatcher.Mail first = withSubject(mailsTo(owner.email()), "New recipient details for Wave");
        assertThat(first.text()).contains("+227 90 00 00 01").contains("Before").contains("none");
        MailCatcher.clear();
        applied(owner, "/api/admin/payment-methods/wave_money/details", details(revision1, "+227 90 00 00 02"));
        applied(owner, "/api/admin/payment-methods/wave_money/currency", "currency", "USD");
        deliver();
        MailCatcher.Mail published = withSubject(mailsTo(owner.email()), "New recipient details for Wave");
        assertThat(published.text()).contains("+227 90 00 00 02").contains("+227 90 00 00 01").contains("Sample Staff")
                .contains("If you did not expect this, deactivate Wave at once");
        assertThat(published.html()).contains("+227 90 00 00 02").contains("+227 90 00 00 01");
        MailCatcher.Mail french = withSubject(mailsTo(SECOND), "Nouvelles coordonnées pour Wave");
        assertThat(french.text()).contains("+227 90 00 00 02").contains("Avant");
        // CU 1: FCFA in one word, after any number (MailCatcher checks it on every email read).
        MailCatcher.Mail currency = withSubject(mailsTo(owner.email()), "Currency of Wave changed");
        assertThat(currency.text()).contains("FCFA").contains("US dollars (USD)");
        assertThat(withSubject(mailsTo(SECOND), "Devise de Wave modifiée").text()).contains("FCFA").contains("dollars américains (USD)");
    }

    @Test
    void a5_4_a5_4b_theOperatorsChangesAreEmailedNamingTheCommand() {
        Staff[] people = people();
        Staff owner = people[0];
        Browser donor = donor("other.donor@example.org");
        // 5.4b first: no email for these.
        staffAdministration.issuePasswordReset("other.donor@example.org", "test-operator", "asked in person");
        staffAdministration.listStaff();
        paymentMethods.list();
        deliver();
        assertThat(mailsTo(owner.email())).isEmpty();
        assertThat(donor.get("/api/me").status()).isEqualTo(200);

        // 5.4
        paymentMethods.create("cash_box", "Cash", "Espèces", 1, "XOF", "test-operator");
        staffAdministration.createStaff("op.admin@example.org", "Operator Admin", "admin", "test-operator");
        staffAdministration.createStaff("op.owner@example.org", "Operator Owner", "super_admin", "test-operator");
        staffAdministration.setCanDisburse("sample.admin@example.org", true, "test-operator");
        staffAdministration.issuePasswordReset("sample.admin@example.org", "test-operator", "called the number on file");
        staffAdministration.recoverStaffAccess("sample.admin@example.org", "test-operator", "video call, face known");
        staffAdministration.setEnabled("sample.admin@example.org", false, "test-operator");
        staffAdministration.setEnabled("sample.admin@example.org", true, "test-operator");
        deliver();
        List<MailCatcher.Mail> mails = mailsTo(owner.email());
        assertThat(subjects(mails)).containsExactlyInAnyOrder("Payment method Cash created", "Administrator added: Operator Admin",
                "Super administrator added: Operator Owner", "Sample Staff can now record help handed over", "Password reset for Sample Staff",
                "Access recovery for Sample Staff", "Sample Staff's account disabled", "Sample Staff's account enabled");
        for (MailCatcher.Mail mail : mails) {
            assertThat(mail.text()).as(mail.subject()).containsIgnoringCase("operator command");
        }
        assertThat(withSubject(mails, "Administrator added: Operator Admin").text()).contains("printed by the operator command");
        assertThat(withSubject(mails, "Password reset for Sample Staff").text()).contains("called the number on file");
        assertThat(withSubject(mails, "Access recovery for Sample Staff").text()).contains("video call, face known");
        assertThat(mailsTo(SECOND)).hasSize(8);
    }

    @Test
    void a5_4b_a5_5b_theFirstSuperAdministratorIsAnnouncedToNobodyAndTheSecondToTheFirst() {
        Staff owner = owner();
        assertThat(count("select count(*) from email_outbox where kind like 'sa_%'")).isZero();
        staff(SECOND, "super_admin");
        deliver();
        assertThat(subjects(mailsTo(owner.email()))).containsExactlyInAnyOrder("Super administrator added: Sample Staff", "Sample Staff can now sign in");
        assertThat(mailsTo(SECOND)).isEmpty();
    }

    @Test
    void a5_5_theFirstEnrollmentIsAnnouncedWhereASuperAdministratorIsUsableBeforeTheSiteIsMarked() {
        // The state of the development data (J1 of the M7 joint run): a usable super administrator, the site not
        // marked bootstrapped. The first staff enrollment after that marks the site, and is still announced.
        Staff owner = owner();
        // The flags are one-way; the guard row is replaced as the test reset does, beside the usable owner, which is
        // what the development seed leaves (it writes the accounts and never marks the site).
        jdbc.sql("truncate table identity_guard").update();
        jdbc.sql("insert into identity_guard default values").update();
        assertThat(count("select count(*) from usable_super_administrator")).isEqualTo(1);
        staff("sample.admin@example.org", "admin");
        assertThat(jdbc.sql("select bootstrapped from identity_guard").query(Boolean.class).single()).isTrue();
        assertThat(count("select count(*) from email_outbox where kind = 'sa_staff_activated'")).isEqualTo(1);
        deliver();
        assertThat(subjects(mailsTo(owner.email()))).containsExactlyInAnyOrder("Administrator added: Sample Staff", "Sample Staff can now sign in");
        assertThat(mailsTo("sample.admin@example.org")).isEmpty();
    }

    /**
     * Every staff change of SA 4 by the owner, on the helper (an administrator added on the screen, who
     * activates, gets a password reset and an access recovery, enrolls again, loses the permission to
     * record help handed over, is disabled and enabled) and on an administrator added by the operator
     * command and not activated (a new activation link); every email delivered. Returns the links shown.
     */
    private List<String> everyStaffChange(Staff owner, String helperName, String waitingName) {
        List<String> secrets = new ArrayList<>();
        Browser.Answer added = applied(owner, "/api/admin/staff", "email", HELPER, "displayName", helperName, "canDisburse", true, "locale", "fr");
        secrets.add(added.json().get("link").asText());
        String helperId = accountId(HELPER);
        // 4.3: the helper activates; D12.
        String credential = added.json().get("link").asText().substring(added.json().get("link").asText().indexOf('#') + 1);
        Browser helper = browser();
        helper.csrf();
        assertThat(helper.post("/api/auth/set-password", json("credential", credential, "newPassword", PASSWORD)).status()).isEqualTo(204);
        helper.login(HELPER, PASSWORD);
        byte[] secret = base32(helper.postEmpty("/api/auth/mfa/enroll").json().get("secret").asText());
        assertThat(helper.post("/api/auth/mfa/confirm", json("code", code(secret))).status()).isEqualTo(200);
        nextCode();
        deliver();
        // 4.5 on another administrator, not activated.
        staffAdministration.createStaff("waiting.admin@example.org", waitingName, "admin", "test-operator");
        secrets.add(applied(owner, "/api/admin/staff/" + accountId("waiting.admin@example.org") + "/activation").json().get("link").asText());
        secrets.add(applied(owner, "/api/admin/staff/" + helperId + "/password-reset", "identityCheck", "called the number on file")
                .json().get("link").asText());
        deliver();
        secrets.add(applied(owner, "/api/admin/staff/" + helperId + "/recovery", "identityCheck", "video call, face known").json().get("link").asText());
        deliver();
        // The helper enrolls again after the recovery: announced again (5.5b).
        String recovery = secrets.get(3).substring(secrets.get(3).indexOf('#') + 1);
        Browser back = browser();
        back.csrf();
        assertThat(back.post("/api/auth/set-password", json("credential", recovery, "newPassword", OTHER_PASSWORD)).status()).isEqualTo(204);
        back.login(HELPER, OTHER_PASSWORD);
        byte[] again = base32(back.postEmpty("/api/auth/mfa/enroll").json().get("secret").asText());
        assertThat(back.post("/api/auth/mfa/confirm", json("code", code(again))).status()).isEqualTo(200);
        nextCode();
        applied(owner, "/api/admin/staff/" + helperId + "/can-disburse", "canDisburse", false);
        deliver();
        applied(owner, "/api/admin/staff/" + helperId + "/disable");
        applied(owner, "/api/admin/staff/" + helperId + "/enable");
        deliver();
        return secrets;
    }

    @Test
    void a5_5_a5_5b_a5_6_a5_7_everyStaffChangeIsEmailedAndThePersonIsToldOfWhatConcernsThem() {
        Staff[] people = people();
        Staff owner = people[0];
        List<String> secrets = everyStaffChange(owner, "Sample Helper", "Waiting Admin");

        List<MailCatcher.Mail> mails = mailsTo(owner.email());
        assertThat(subjects(mails)).containsExactlyInAnyOrder("Administrator added: Sample Helper", "Sample Helper can now sign in",
                "New activation link for Waiting Admin", "Administrator added: Waiting Admin", "Password reset for Sample Helper",
                "Access recovery for Sample Helper", "Sample Helper can now sign in", "Sample Helper can no longer record help handed over",
                "Sample Helper's account disabled", "Sample Helper's account enabled");
        assertThat(withSubject(mails, "Password reset for Sample Helper").text()).contains("called the number on file");
        assertThat(withSubject(mails, "Access recovery for Sample Helper").text()).contains("video call, face known");
        assertThat(withSubject(mails, "Administrator added: Sample Helper").text()).contains("An activation link was shown to Sample Staff");
        assertThat(mailsTo(SECOND)).hasSize(10);
        // 5.6: the helper's own notices, in French, none for the disabling.
        assertThat(subjects(mailsTo(HELPER))).containsExactlyInAnyOrder("Un lien de réinitialisation du mot de passe a été émis pour votre compte",
                "Un lien de récupération de l'accès a été émis pour votre compte", "Votre autorisation d'enregistrer l'aide remise a changé",
                "Votre compte a été réactivé");
        // 5.5c: every one in the security class.
        assertThat(count("select count(*) from email_outbox where (kind like 'sa_%' or kind like '%_notice') and category <> 'notice'")).isZero();
        // 5.7: no password, code, credential or link to set-password in any email.
        String everything = everythingRecorded();
        assertThat(everything).doesNotContain("set-password").doesNotContain(PASSWORD).doesNotContain(OTHER_PASSWORD);
        for (String link : secrets) {
            assertThat(everything).doesNotContain(link.substring(link.indexOf('#') + 1));
        }
    }

    @Test
    void a5_9_aDisplayNameTypedAsAnEncodedWordReadsAsTypedInEveryStaffEmailsSubject() {
        // The M8 cleanup: every subject in RFC 2047 encoded words, so a display name that looks like one
        // is shown as typed, never what it hides (a direction override, another person's name).
        Staff[] people = people();
        Staff owner = people[0];
        String hidden = "Olive Owner (staff)";
        String helperName = "=?UTF-8?B?" + java.util.Base64.getEncoder().encodeToString(hidden.getBytes(java.nio.charset.StandardCharsets.UTF_8)) + "?=";
        String waitingName = "=?utf-8?q?Waiting_=E2=80=AE_Admin?=";
        String operatorOwner = "=?UTF-8?B?" + java.util.Base64.getEncoder().encodeToString("Sample Owner".getBytes(java.nio.charset.StandardCharsets.UTF_8))
                + "?=";
        everyStaffChange(owner, helperName, waitingName);
        staffAdministration.createStaff("op.owner@example.org", operatorOwner, "super_admin", "test-operator");
        deliver();
        List<String> english = List.of("Administrator added: " + helperName, helperName + " can now sign in", "New activation link for " + waitingName,
                "Administrator added: " + waitingName, "Password reset for " + helperName, "Access recovery for " + helperName,
                helperName + " can now sign in", helperName + " can no longer record help handed over", helperName + "'s account disabled",
                helperName + "'s account enabled", "Super administrator added: " + operatorOwner);
        List<String> french = List.of("Administrateur ajouté : " + helperName, helperName + " peut maintenant se connecter",
                "Nouveau lien d'activation pour " + waitingName, "Administrateur ajouté : " + waitingName,
                "Réinitialisation du mot de passe pour " + helperName, "Récupération de l'accès pour " + helperName,
                helperName + " peut maintenant se connecter", helperName + " ne peut plus enregistrer l'aide remise", "Compte de " + helperName + " désactivé",
                "Compte de " + helperName + " réactivé", "Super administrateur ajouté : " + operatorOwner);
        for (String address : List.of(owner.email(), SECOND)) {
            List<MailCatcher.Mail> mails = mailsTo(address);
            assertThat(subjects(mails)).containsExactlyInAnyOrderElementsOf(address.equals(SECOND) ? french : english);
            for (MailCatcher.Mail mail : mails) {
                // Decoded once, as a mail program does: the name as typed, the =?...?= text included.
                String shown = SentSubject.shown(mail.id());
                assertThat(shown).isEqualTo(mail.subject()).doesNotContain(hidden).doesNotContain("Sample Owner")
                        .doesNotContain(Character.toString(0x202E));
                String headers = SentSubject.headers(mail.id());
                assertThat(headers.contains(helperName) || headers.contains(waitingName) || headers.contains(operatorOwner))
                        .as("a name in a header as it is").isFalse();
            }
        }
    }
}
