package org.apvgakasinay.donations.internal;

import java.time.LocalDate;
import java.time.ZoneId;
import org.apvgakasinay.site.SiteService;
import org.springframework.stereotype.Component;

/** Today in the organization timezone: the day against which the dates a person types are judged. */
@Component
class OrganizationCalendar {

    private final SiteService site;
    private final DonationClock clock;

    OrganizationCalendar(SiteService site, DonationClock clock) {
        this.site = site;
        this.clock = clock;
    }

    LocalDate today() {
        return LocalDate.ofInstant(clock.now(), zone());
    }

    ZoneId zone() {
        return ZoneId.of(site.site().timezone());
    }

    /**
     * The instant a day the person typed becomes on the ledger: the start of that day in the
     * organisation's zone (contract/money-out.md 3.1, 5), so a correction recorded the same day
     * is never dated before it (FT 2.4).
     */
    java.time.Instant startOf(LocalDate day) {
        return day.atStartOfDay(zone()).toInstant();
    }

    /** The day of an instant in the organisation's zone: the date of an entry from before 0.10.0 (MO 4). */
    LocalDate dayOf(java.time.Instant instant) {
        return LocalDate.ofInstant(instant, zone());
    }
}
