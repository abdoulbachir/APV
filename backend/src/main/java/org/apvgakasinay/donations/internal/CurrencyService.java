package org.apvgakasinay.donations.internal;

import java.math.BigDecimal;
import java.time.Instant;
import org.apvgakasinay.donations.internal.CurrencyRepository.Current;
import org.apvgakasinay.identity.StaffAccess;
import org.apvgakasinay.identity.StaffAccess.Actor;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.Rates;
import org.apvgakasinay.shared.Timestamps;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The currencies and their rates (contract/currencies.md 3): the public read, and the super
 * administrator setting a rate. A rate is set from the instant it is recorded; the one it
 * replaces stays in the history, and gifts already confirmed keep the rate they were counted at.
 */
@Service
@Transactional
public class CurrencyService {

    static final String PERMISSION = "exchange_rates.manage";

    private final CurrencyRepository currencies;
    private final StaffAccess staff;
    private final DonationAudit audit;
    private final DonationClock clock;

    CurrencyService(CurrencyRepository currencies, StaffAccess staff, DonationAudit audit, DonationClock clock) {
        this.currencies = currencies;
        this.staff = staff;
        this.audit = audit;
        this.clock = clock;
    }

    /** Always the three, XOF, USD and EUR (3.3). */
    @Transactional(readOnly = true)
    public Views.CurrencyList list() {
        return new Views.CurrencyList(Rates.KEPT, currencies.all().stream().map(CurrencyService::view).toList());
    }

    /**
     * Sets the rate of USD or EUR from now on (3.2). The account was counted before this
     * transaction started; F CFA, which has no rate, and any other code are 404 after that.
     */
    public Views.Currency set(String code, BigDecimal rate, ApiCaller caller) {
        Actor actor = staff.require(caller, PERMISSION);
        Instant now = clock.now();
        if (code.equals(Rates.KEPT)) {
            throw notFound();
        }
        Current before = currencies.lockForChange(code).orElseThrow(CurrencyService::notFound);
        currencies.insertRate(code, rate, now, actor.id(), null);
        audit.changed("exchange_rate.set", caller, actor.id(), DonationAudit.details().put("currency", code)
                .put("previous", before.rate() == null ? "none" : Rates.written(before.rate())).put("new", Rates.written(rate)));
        return view(currencies.current(code).orElseThrow());
    }

    static ApiException notFound() {
        return ApiException.of(HttpStatus.NOT_FOUND, "currency_not_found", "Currency not found");
    }

    private static Views.Currency view(Current current) {
        return new Views.Currency(current.code(), current.minorUnit(), Rates.written(current.rate()), Timestamps.format(current.setAt()));
    }
}
