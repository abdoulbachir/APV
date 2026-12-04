package org.apvgakasinay.donations.internal;

import java.math.BigDecimal;
import java.util.List;
import org.apvgakasinay.donations.internal.PaymentMethodAdministration.Definition;
import org.apvgakasinay.donations.internal.PaymentMethodRepository.Localized;
import org.apvgakasinay.donations.internal.PaymentMethodRepository.Method;
import org.apvgakasinay.donations.internal.PaymentMethodRepository.RecipientField;
import org.apvgakasinay.identity.DatabasePurpose;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Development only: three fictional payment methods, one in each currency (contract/currencies.md
 * 12), and a USD rate of 600 beside the euro's 655.957, so the giving flow can be built and tried
 * locally in all three. Their recipient details are recognisably fictional and lead nowhere.
 * Nothing here exists outside the dev profile or runs on a database that is not marked
 * disposable. It creates the three when no method exists; a development database seeded before
 * 0.11.0 has its two methods given their currencies (while no gift names them, as the operator
 * command would) and the third added. A USD rate already set is kept. It runs after the fixture
 * loader (order 40), whose import removes the gifts, so that an older development database is
 * brought up to date in one start.
 *
 * <p>Real methods and their real recipient details are never in the repository: they are
 * entered on the server with the operator command (contract/donation-lifecycle.md, 2.5).
 */
@Component
@Profile("dev")
@Order(DevPaymentMethodSeeder.ORDER)
class DevPaymentMethodSeeder implements ApplicationRunner {

    /** After the fixture loader (40). */
    static final int ORDER = 50;

    private static final String OPERATOR = "development-seed";
    /** The development rate of the dollar (contract/currencies.md 12). */
    static final BigDecimal USD_RATE = new BigDecimal("600");

    private final PaymentMethodAdministration administration;
    private final PaymentMethodRepository methods;
    private final CurrencyRepository currencies;
    private final DonationClock clock;
    private final DatabasePurpose purpose;

    DevPaymentMethodSeeder(PaymentMethodAdministration administration, PaymentMethodRepository methods, CurrencyRepository currencies,
                           DonationClock clock, DatabasePurpose purpose) {
        this.administration = administration;
        this.methods = methods;
        this.currencies = currencies;
        this.clock = clock;
        this.purpose = purpose;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!purpose.disposable()) {
            System.out.println("DEVELOPMENT PAYMENT METHODS: not created. This database is not marked disposable.");
            return;
        }
        List<Method> existing = administration.list();
        Definition zelle = new Definition(new Localized(
                "Send your gift with Zelle from your bank's application, then come back to this page to report it.",
                "Envoyez votre don avec Zelle depuis l’application de votre banque, puis revenez sur cette page pour le déclarer."),
                List.of(new RecipientField(new Localized("Send to", "Envoyer à"), "gifts@example.test", "text"),
                        new RecipientField(new Localized("Name shown by your bank", "Nom affiché par votre banque"), "Fictional Recipient", "text")));
        Definition paypal = new Definition(new Localized(
                "Open the link, send your gift, then come back to this page to report it.",
                "Ouvrez le lien, envoyez votre don, puis revenez sur cette page pour le déclarer."),
                List.of(new RecipientField(new Localized("Payment page", "Page de paiement"), "https://paypal.example.test/fictional-recipient", "link")));
        Definition orangeMoney = new Definition(new Localized(
                "Send your gift with Orange Money to the number below, then come back to this page to report it.",
                "Envoyez votre don avec Orange Money au numéro ci-dessous, puis revenez sur cette page pour le déclarer."),
                List.of(new RecipientField(new Localized("Orange Money number", "Numéro Orange Money"), "+227 00 00 00 00 (fictional)", "text")));
        if (existing.isEmpty()) {
            seed("zelle", "Zelle", "Zelle", 1, "USD", zelle);
            seed("paypal", "PayPal", "PayPal", 2, "EUR", paypal);
            seed("orange_money", "Orange Money", "Orange Money", 3, "XOF", orangeMoney);
            System.out.println("DEVELOPMENT PAYMENT METHODS (fictional): zelle (USD), paypal (EUR), orange_money (FCFA)");
        } else if (existing.stream().anyMatch(method -> method.id().equals("zelle") || method.id().equals("paypal"))) {
            // A development database seeded before 0.11.0: its methods became FCFA methods (migration V15).
            currency("zelle", "USD");
            currency("paypal", "EUR");
            if (existing.stream().noneMatch(method -> method.id().equals("orange_money"))) {
                int position = existing.stream().mapToInt(Method::position).max().orElse(0) + 1;
                seed("orange_money", "Orange Money", "Orange Money", position, "XOF", orangeMoney);
            }
        }
        if (currencies.current("USD").map(CurrencyRepository.Current::rate).isEmpty()) {
            currencies.insertRate("USD", USD_RATE, clock.now(), null, OPERATOR);
            System.out.println("DEVELOPMENT EXCHANGE RATE (fictional): 1 USD = 600 FCFA");
        }
    }

    /** Audited under the seed's name, emailed to nobody: setting up the development data is no one's change (M7 joint run, N1). */
    private void seed(String id, String nameEn, String nameFr, int position, String currency, Definition definition) {
        administration.seedMethod(id, nameEn, nameFr, position, currency, definition, OPERATOR);
    }

    /** The development currency of a seeded method, while no gift names it. */
    private void currency(String id, String currency) {
        methods.method(id).filter(method -> !method.currency().equals(currency) && !methods.namedByAGift(id))
                .ifPresent(method -> administration.seedCurrency(id, currency, OPERATOR));
    }
}
