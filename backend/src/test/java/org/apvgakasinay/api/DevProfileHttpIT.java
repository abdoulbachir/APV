package org.apvgakasinay.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.apvgakasinay.support.Contract;
import org.apvgakasinay.support.Json;
import org.apvgakasinay.support.Repo;
import org.apvgakasinay.support.SharedPostgres;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The application the way a developer runs it: the dev profile loads the sample fixture at
 * start-up, and the endpoints are called over real HTTP on a real port, not through a mock.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("dev")
class DevProfileHttpIT {

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) {
        SharedPostgres.register(registry);
        registry.add("apv.fixtures.path", () -> Repo.contract("fixtures/example.json").toString());
    }

    @Value("${local.server.port}")
    private int port;

    private final HttpClient client = HttpClient.newHttpClient();

    private HttpResponse<String> call(String method, String path, String... headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .method(method, HttpRequest.BodyPublishers.noBody());
        if (headers.length > 0) {
            request.headers(headers);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.context.ApplicationContext context;

    /**
     * Currencies 2.7 (contract/currencies.md 12): the development data has a USD rate of 600 beside
     * the euro's 655.957, and one active method per currency: zelle in USD, paypal in EUR,
     * orange_money in FCFA. Run again here, from no method and no rate, because other test classes
     * empty the shared database; then a development database seeded before 0.11.0 (two FCFA methods,
     * no USD rate) is brought up to date.
     */
    @Test
    void cu2_7_theDevelopmentDataHasARateAndAnActiveMethodInEachCurrency() throws Exception {
        java.util.Collection<org.springframework.boot.ApplicationRunner> runners = context.getBeansOfType(org.springframework.boot.ApplicationRunner.class).values();
        org.springframework.boot.ApplicationRunner seeder = runners.stream()
                .filter(runner -> runner.getClass().getSimpleName().startsWith("DevPaymentMethodSeeder")).findFirst().orElseThrow();
        java.util.function.Supplier<String> state = () -> String.join(" ", jdbc.sql("""
                        select m.id || '=' || m.currency || (case when m.active then '' else '(inactive)' end) from payment_method m order by m.position
                        """).query(String.class).list()) + " | " + String.join(" ", jdbc.sql("""
                        select distinct on (currency) currency || '=' || xof_per_unit::numeric(11, 3)::text from exchange_rate order by currency, set_at desc, id desc
                        """).query(String.class).list());

        emptyMethodsAndRates();
        java.util.function.Supplier<Long> announced = () -> jdbc.sql("select count(*) from email_outbox where kind like 'sa_method_%'")
                .query(Long.class).single();
        long before = announced.get();
        seeder.run(null);
        assertThat(state.get()).isEqualTo("zelle=USD paypal=EUR orange_money=XOF | EUR=655.957 USD=600.000");
        // M7 joint run, N1: the set-up is audited under the seed's name, and announced to nobody, although email is on
        // and the development owner is a usable super administrator.
        assertThat(context.getBean(org.apvgakasinay.identity.SuperAdminMail.class).sending()).isTrue();
        assertThat(jdbc.sql("select count(*) from usable_super_administrator").query(Long.class).single()).isPositive();
        assertThat(jdbc.sql("""
                        select string_agg(event_type, ' ' order by id) from audit_event
                         where actor_operator = 'development-seed' and event_type like 'payment_method.%' and details ->> 'method' = 'paypal'
                        """).query(String.class).single())
                .endsWith("payment_method.created payment_method.details_published payment_method.activated");
        assertThat(announced.get()).isEqualTo(before);
        HttpResponse<String> methods = call("GET", "/api/giving/methods");
        assertThat(methods.statusCode()).isEqualTo(200);
        assertThat(Contract.get().violations("PaymentMethodList", methods.body())).isEmpty();
        com.fasterxml.jackson.databind.JsonNode listed = org.apvgakasinay.support.Json.parse(methods.body()).get("methods");
        assertThat(listed).hasSize(3);
        assertThat(listed.get(0).get("currency").asText()).isEqualTo("USD");
        assertThat(listed.get(1).get("currency").asText()).isEqualTo("EUR");
        assertThat(listed.get(2).has("currency")).isFalse();
        HttpResponse<String> currencies = call("GET", "/api/currencies");
        assertThat(currencies.statusCode()).isEqualTo(200);
        assertThat(Contract.get().violations("CurrencyList", currencies.body())).isEmpty();
        // Seeded again, nothing changes.
        seeder.run(null);
        assertThat(state.get()).isEqualTo("zelle=USD paypal=EUR orange_money=XOF | EUR=655.957 USD=600.000");
        assertThat(jdbc.sql("select count(*) from exchange_rate").query(Long.class).single()).isEqualTo(2);

        // A development database seeded before 0.11.0: zelle and paypal in FCFA, no USD rate.
        emptyMethodsAndRates();
        jdbc.sql("""
                insert into payment_method (id, name_en, name_fr, position, active) values ('zelle', 'Zelle', 'Zelle', 1, false), ('paypal', 'PayPal', 'PayPal', 2, false)
                """).update();
        seeder.run(null);
        assertThat(state.get()).isEqualTo("zelle=USD(inactive) paypal=EUR(inactive) orange_money=XOF | EUR=655.957 USD=600.000");
        emptyMethodsAndRates();
    }

    /**
     * Review nit N3: the payment-method seeder runs after the fixture loader, whose import empties
     * the gifts, so a development database seeded before 0.11.0 whose gifts name zelle and paypal
     * is brought up to date in one start; before, the seeder ran first, left the methods in FCFA
     * while gifts named them, and needed a second start.
     */
    @Test
    void n3_aDevelopmentDatabaseSeededBefore0110_isUpdatedInOneStart() throws Exception {
        java.util.List<org.springframework.boot.ApplicationRunner> runners =
                new java.util.ArrayList<>(context.getBeansOfType(org.springframework.boot.ApplicationRunner.class).values());
        // The order the application runs them in.
        org.springframework.core.annotation.AnnotationAwareOrderComparator.sort(runners);
        java.util.List<String> names = runners.stream().map(runner -> org.springframework.util.ClassUtils.getUserClass(runner).getSimpleName())
                .filter(name -> name.startsWith("Dev")).toList();
        assertThat(names).containsExactly("DevAccountSeeder", "DevTeamSeeder", "DevFixtureLoader", "DevPaymentMethodSeeder");

        // zelle and paypal in FCFA, a gift reported by zelle and one by paypal, no USD rate.
        emptyMethodsAndRates();
        jdbc.sql("""
                insert into payment_method (id, name_en, name_fr, position, active) values ('zelle', 'Zelle', 'Zelle', 1, false), ('paypal', 'PayPal', 'PayPal', 2, false);
                insert into payment_method_details (public_id, method_id, revision, instructions_en, instructions_fr, recipient)
                values ('pmd_AAAAAAAAAAAAAAAAAAAAAA', 'zelle', 1, 'Send it.', 'Envoyez-le.',
                        '[{"labels": {"en": "Send to", "fr": "Envoyer à"}, "value": "gifts@example.test", "format": "text"}]'),
                       ('pmd_BBBBBBBBBBBBBBBBBBBBBB', 'paypal', 1, 'Send it.', 'Envoyez-le.',
                        '[{"labels": {"en": "Send to", "fr": "Envoyer à"}, "value": "gifts@example.test", "format": "text"}]');
                insert into donation (public_id, reference, secret, origin, state, reported_case_code, reported_amount_cents, paid_on, reported_at,
                                      payer_name, payment_method_id, payment_details_id, display_mode)
                select 'don_' || repeat(letter, 22), repeat(letter, 4) || '-' || repeat(letter, 4), decode(repeat('00', 32), 'hex'), 'reported',
                       'reported', 'FUND', 1000, current_date, date_trunc('second', now()), 'Sample Donor', method,
                       (select id from payment_method_details where method_id = method), 'anonymous'
                  from (values ('A', 'zelle'), ('B', 'paypal')) as gift (letter, method)
                """).update();
        java.util.function.Supplier<String> methods = () -> String.join(" ", jdbc.sql("select id || '=' || currency from payment_method order by position")
                .query(String.class).list());
        assertThat(methods.get()).isEqualTo("zelle=XOF paypal=XOF");
        // Nothing of the set-up below is announced either: the currencies set, the method added (M7 joint run, N1).
        java.util.function.Supplier<Long> announced = () -> jdbc.sql("select count(*) from email_outbox where kind like 'sa_method_%'")
                .query(Long.class).single();
        long before = announced.get();

        // One start: the runners in their order.
        for (org.springframework.boot.ApplicationRunner runner : runners) {
            String name = org.springframework.util.ClassUtils.getUserClass(runner).getSimpleName();
            if (name.equals("DevFixtureLoader") || name.equals("DevPaymentMethodSeeder")) {
                runner.run(null);
            }
        }
        assertThat(methods.get()).isEqualTo("zelle=USD paypal=EUR orange_money=XOF");
        assertThat(jdbc.sql("select count(*) from donation").query(Long.class).single()).isZero();
        assertThat(announced.get()).isEqualTo(before);
        emptyMethodsAndRates();
    }

    private void emptyMethodsAndRates() {
        jdbc.sql("""
                truncate table donation_correction, donation_history, donation_evidence, donation, payment_method_details, payment_method, exchange_rate
                restart identity cascade
                """).update();
        jdbc.sql("insert into exchange_rate (currency, xof_per_unit, set_at, set_by) values ('EUR', 655.957, timestamptz '2026-11-01T00:00:00Z', 'migration')")
                .update();
    }

    /**
     * The development seed of the team (contract/team-members.md, development data): two
     * fictional members, published, one with a generated photo that the public route serves.
     * Run again here because other test classes empty the shared database between contexts.
     */
    @Test
    void theDevelopmentSeedPublishesTwoFictionalMembersOneWithAPhoto() throws Exception {
        jdbc.sql("truncate table team_member_photo, team_member, team_photo_token, team_photo_discarded restart identity cascade").update();
        java.util.Collection<org.springframework.boot.ApplicationRunner> runners = context.getBeansOfType(org.springframework.boot.ApplicationRunner.class).values();
        // The development accounts first: the seeded publications are attested by the development owner.
        runners.stream().filter(runner -> runner.getClass().getSimpleName().startsWith("DevAccountSeeder")).findFirst().orElseThrow().run(null);
        org.springframework.boot.ApplicationRunner seeder = runners.stream()
                .filter(runner -> runner.getClass().getSimpleName().startsWith("DevTeamSeeder")).findFirst().orElseThrow();
        seeder.run(null);

        HttpResponse<String> team = call("GET", "/api/team");
        assertThat(team.statusCode()).isEqualTo(200);
        assertThat(Contract.get().violations("TeamMemberList", team.body())).isEmpty();
        com.fasterxml.jackson.databind.JsonNode members = org.apvgakasinay.support.Json.parse(team.body()).get("members");
        assertThat(members).hasSize(2);
        assertThat(members.get(0).get("name").asText()).isEqualTo("Amina Sample");
        assertThat(members.get(1).get("photo").isNull()).isTrue();
        String url = members.get(0).at("/photo/url").asText();
        HttpResponse<byte[]> photo = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + url)).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(photo.statusCode()).isEqualTo(200);
        assertThat(photo.headers().firstValue("Content-Type")).hasValue("image/png");
        // Seeded again, nothing is added: it creates nothing when a member exists.
        seeder.run(null);
        assertThat(jdbc.sql("select count(*) from team_member").query(Long.class).single()).isEqualTo(2);
    }

    @Test
    void theSevenEndpointsAnswerOverHttpWithTheSampleDataLoadedAtStartup() throws Exception {
        String[][] endpoints = {
                {"/api/site", "Site"},
                {"/api/stats", "Stats"},
                {"/api/cases?status=active&sort=closest", "CasePage"},
                {"/api/cases/HELP-901", "CaseDetail"},
                {"/api/cases/HELP-901/updates", "CaseUpdatePage"},
                {"/api/cases/HELP-901/donors", "PublicDonorPage"},
                {"/api/cases/HELP-901/ledger?pageSize=5", "LedgerEntryPage"},
        };
        for (String[] endpoint : endpoints) {
            HttpResponse<String> response = call("GET", endpoint[0]);
            assertThat(response.statusCode()).as(endpoint[0]).isEqualTo(200);
            assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("application/json");
            assertThat(response.headers().firstValue("Cache-Control").orElse("")).isEqualTo("no-cache");
            assertThat(response.headers().firstValue("ETag")).isPresent();
            assertThat(Contract.get().violations(endpoint[1], response.body())).as(endpoint[0]).isEmpty();
        }
        JsonNode stats = Json.parse(call("GET", "/api/stats").body());
        assertThat(stats.get("received").asLong()).isEqualTo(102500);
        assertThat(stats.get("asOf").asText()).isEqualTo("2026-11-24T12:00:00Z");
    }

    @Test
    void languageHeadersAndFrenchTextOverHttp() throws Exception {
        HttpResponse<String> response = call("GET", "/api/cases/HELP-901", "Accept-Language", "fr-FR,fr;q=0.9,en;q=0.8");
        assertThat(response.headers().firstValue("Content-Language")).contains("fr");
        assertThat(response.headers().allValues("Vary")).anyMatch(value -> value.contains("Accept-Language"));
        assertThat(Json.parse(response.body()).at("/case/title").asText()).isEqualTo("Des fournitures pour la rentrée");
    }

    @Test
    void errorsAndUnknownRoutesOverHttp() throws Exception {
        HttpResponse<String> draft = call("GET", "/api/cases/HELP-902");
        assertThat(draft.statusCode()).isEqualTo(404);
        assertThat(Contract.get().violations("Error", draft.body())).isEmpty();
        assertThat(Json.parse(draft.body()).at("/error/code").asText()).isEqualTo("case_not_found");

        HttpResponse<String> invalid = call("GET", "/api/cases?pageSize=500");
        assertThat(invalid.statusCode()).isEqualTo(400);
        assertThat(Contract.get().violations("Error", invalid.body())).isEmpty();

        for (String method : new String[] {"POST", "PUT", "PATCH", "DELETE"}) {
            HttpResponse<String> refused = call(method, "/api/cases/HELP-901");
            // A known path with an unsupported method: 405 since contract 0.3.0.
            assertThat(refused.statusCode()).as(method).isEqualTo(405);
            assertThat(Json.parse(refused.body()).at("/error/code").asText()).isEqualTo("method_not_allowed");
            assertThat(refused.headers().firstValue("Allow")).contains("GET, HEAD");
        }
        assertThat(call("GET", "/").statusCode()).isEqualTo(404);
        assertThat(call("GET", "/actuator").statusCode()).isEqualTo(404);
        assertThat(call("GET", "/api/cases/..%2F..%2Fsite").statusCode()).isIn(400, 404);
    }

    @Test
    void conditionalRequestsAnswerNotModified() throws Exception {
        String etag = call("GET", "/api/site").headers().firstValue("ETag").orElseThrow();
        assertThat(call("GET", "/api/site", "If-None-Match", etag).statusCode()).isEqualTo(304);
    }

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.jdbc.core.simple.JdbcClient jdbc;

    /** Scenario 13.7: what the development seed creates on a disposable database, and what it never does. */
    @Test
    void a13_7_theDevelopmentSeedCreatesThreeFictionalAccountsWithGeneratedPasswords() throws Exception {
        java.util.List<String> emails = jdbc.sql("select email from account where email like '%@example.test' order by email").query(String.class).list();
        assertThat(emails).containsExactly("dev.admin@example.test", "dev.donor@example.test", "dev.owner@example.test");
        // Each has an Argon2id hash of a password generated at this start; staff have an active authenticator.
        assertThat(jdbc.sql("select count(*) from account_password p join account a on a.id = p.account_id where a.email like '%@example.test' and p.password_hash like '{argon2id}$argon2id$%'")
                .query(Long.class).single()).isEqualTo(3);
        assertThat(jdbc.sql("select count(*) from account_totp t join account a on a.id = t.account_id where a.email like '%@example.test' and t.state = 'active'")
                .query(Long.class).single()).isEqualTo(2);
        // The seed is development data: it never marks the site bootstrapped and never makes the database real.
        assertThat(jdbc.sql("select bootstrapped or database_real from identity_guard").query(Boolean.class).single()).isFalse();
        // No password is committed anywhere: a guessable one does not work.
        HttpResponse<String> csrf = call("GET", "/api/auth/csrf");
        String cookie = csrf.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
        String token = Json.parse(csrf.body()).get("token").asText();
        for (String guess : new String[] {"password", "dev", "dev.donor@example.test", "changeme-changeme"}) {
            HttpResponse<String> login = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/auth/login"))
                    .header("Content-Type", "application/json").header("Cookie", cookie).header("X-CSRF-TOKEN", token)
                    .POST(HttpRequest.BodyPublishers.ofString("{\"email\":\"dev.donor@example.test\",\"password\":\"" + guess + "\"}")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(login.statusCode()).isEqualTo(401);
        }
    }
}
