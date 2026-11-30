package org.apvgakasinay.cases;

import java.util.Map;
import org.apvgakasinay.ledger.LedgerReadService;
import org.apvgakasinay.ledger.RecentDonors;
import org.apvgakasinay.shared.Language;
import org.apvgakasinay.shared.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /donors/recent} (contract 0.6.0, media-and-privacy.md 6.1): the most recent
 * listings of every case's donor list, for the home page. A public read like the other seven
 * case reads: GET only, no session, localized.
 */
@RestController
class RecentDonorsController {

    static final int DEFAULT_LIMIT = 12;
    static final int MAX_LIMIT = 20;

    private final LedgerReadService ledger;

    RecentDonorsController(LedgerReadService ledger) {
        this.ledger = ledger;
    }

    @GetMapping("/api/donors/recent")
    ResponseEntity<RecentDonors> recent(
            @RequestParam Map<String, String> query,
            @RequestHeader(value = HttpHeaders.ACCEPT_LANGUAGE, required = false) String acceptLanguage) {
        int limit = PageRequest.integer(query, "limit", DEFAULT_LIMIT, 1, MAX_LIMIT);
        Language language = Language.negotiate(acceptLanguage);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_LANGUAGE, language.tag())
                .header(HttpHeaders.VARY, HttpHeaders.ACCEPT_LANGUAGE)
                .body(ledger.recentDonors(language, limit));
    }
}
