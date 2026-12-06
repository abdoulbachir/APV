package org.apvgakasinay.siteadmin.internal;

import java.time.Duration;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * The configured limits of the contact form (contract/site-administration.md 4.3) and how long a
 * message is kept (5.4). Each is configuration, never below one: a value below is refused at start.
 */
@Component
public class ContactSettings {

    private final int perAddressPerHour;
    private final int perAddressPerDay;
    private final int sitePerHour;
    private final int retentionDays;

    public ContactSettings(Environment environment) {
        this.perAddressPerHour = atLeastOne(environment, "apv.contact.per-address-per-hour", 3);
        this.perAddressPerDay = atLeastOne(environment, "apv.contact.per-address-per-day", 10);
        this.sitePerHour = atLeastOne(environment, "apv.contact.site-per-hour", 20);
        this.retentionDays = atLeastOne(environment, "apv.contact.retention-days", 365);
    }

    private static int atLeastOne(Environment environment, String name, int fallback) {
        int value = environment.getProperty(name, Integer.class, fallback);
        if (value < 1) {
            throw new IllegalStateException(name + " must be at least 1.");
        }
        return value;
    }

    public int perAddressPerHour() {
        return perAddressPerHour;
    }

    public int perAddressPerDay() {
        return perAddressPerDay;
    }

    public int sitePerHour() {
        return sitePerHour;
    }

    public Duration retention() {
        return Duration.ofDays(retentionDays);
    }
}
