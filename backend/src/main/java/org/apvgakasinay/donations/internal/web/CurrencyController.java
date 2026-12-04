package org.apvgakasinay.donations.internal.web;

import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.util.Set;
import java.util.regex.Pattern;
import org.apvgakasinay.donations.internal.CurrencyService;
import org.apvgakasinay.donations.internal.OperationBoundary;
import org.apvgakasinay.donations.internal.Views;
import org.apvgakasinay.shared.ApiCaller;
import org.apvgakasinay.shared.ApiException;
import org.apvgakasinay.shared.ApiOperation;
import org.apvgakasinay.shared.ApiOperation.Access;
import org.apvgakasinay.shared.ApiOperation.Body;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * The currencies and their rates (contract/currencies.md 3). The list is public, with a counter
 * of its own, and never cached; setting a rate is the super administrator's.
 */
@RestController
@RequestMapping("/api")
class CurrencyController {

    private static final Pattern CODE = Pattern.compile("^[A-Z]{3}$");

    private final CurrencyService currencies;
    private final OperationBoundary boundary;
    private final JsonMapper json;

    CurrencyController(CurrencyService currencies, OperationBoundary boundary, JsonMapper json) {
        this.currencies = currencies;
        this.boundary = boundary;
        this.json = json;
    }

    @GetMapping("/currencies")
    @ApiOperation(access = Access.ANY, limit = "currencies.read")
    Views.CurrencyList list() {
        return currencies.list();
    }

    /** Step 7 here: the path's form, then the rate's form and bounds (CU 10). The counter, then the currency, at step 8. */
    @PostMapping("/admin/exchange-rates/{currency}")
    @ApiOperation(access = Access.SIGNED_IN, permission = "exchange_rates.manage", body = Body.JSON)
    Views.Currency set(@PathVariable String currency, HttpServletRequest request) {
        if (!CODE.matcher(currency).matches()) {
            throw ApiException.invalid("currency", "invalid_format", "currency has the wrong format");
        }
        JsonRequest body = JsonRequest.read(request, json, Set.of("xofPerUnit"));
        BigDecimal rate = body.rate("xofPerUnit", true);
        ApiCaller caller = ApiCaller.of(request);
        return boundary.staffWrite(caller, () -> currencies.set(currency, rate, caller));
    }
}
