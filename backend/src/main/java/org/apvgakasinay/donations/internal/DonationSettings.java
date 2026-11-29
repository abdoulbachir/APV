package org.apvgakasinay.donations.internal;

import java.nio.file.Path;
import java.util.Set;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Settings of the donations module, read once at start-up: where screenshots are kept, the
 * four brakes of contract/donation-lifecycle.md 12.3, which are configuration and never below
 * one, and the three bounds of the sweep of the evidence directory ({@link EvidenceSweep}).
 */
@Component
public class DonationSettings {

    private final boolean development;
    private final Path evidenceRoot;
    private final int reportsPerHour;
    private final int queueLimit;
    private final long evidenceBytesLimit;
    private final int decodeConcurrency;
    private final long decodeWaitMillis;
    private final int sweepSharePercent;
    private final int sweepFloor;
    private final int sweepHoldDays;

    public DonationSettings(Environment environment) {
        Set<String> profiles = Set.of(environment.getActiveProfiles());
        this.development = profiles.contains("dev") || profiles.contains("test");
        String root = environment.getProperty("apv.donations.evidence-root", "").trim();
        this.evidenceRoot = root.isEmpty() ? null : Path.of(root).toAbsolutePath().normalize();
        this.reportsPerHour = atLeastOne(environment, "apv.donations.brakes.reports-per-hour", 60).intValue();
        this.queueLimit = atLeastOne(environment, "apv.donations.brakes.queue", 300).intValue();
        this.evidenceBytesLimit = atLeastOne(environment, "apv.donations.brakes.evidence-bytes", 2L * 1024 * 1024 * 1024);
        this.decodeConcurrency = atLeastOne(environment, "apv.donations.brakes.decodes", 2).intValue();
        this.decodeWaitMillis = atLeastOne(environment, "apv.donations.brakes.decode-wait-millis", 2000);
        this.sweepSharePercent = (int) within(environment, "apv.donations.sweep.share-percent", 10, 0, 100);
        this.sweepFloor = (int) within(environment, "apv.donations.sweep.floor", 2, 0, 1_000_000);
        // Never longer than a screenshot is kept after its gift was decided: a held file is never kept longer than a stored one.
        this.sweepHoldDays = (int) within(environment, "apv.donations.sweep.hold-days", 7, 1, 30);
    }

    private static long within(Environment environment, String name, long fallback, long least, long most) {
        long value = environment.getProperty(name, Long.class, fallback);
        if (value < least || value > most) {
            throw new IllegalStateException(name + " must be from " + least + " to " + most + ".");
        }
        return value;
    }

    private static Long atLeastOne(Environment environment, String name, long fallback) {
        long value = environment.getProperty(name, Long.class, fallback);
        if (value < 1) {
            throw new IllegalStateException(name + " must be at least 1.");
        }
        return value;
    }

    /** True in the dev and test profiles, where a payment method may be activated without an eligibility attestation. */
    public boolean development() {
        return development;
    }

    /** The private directory screenshots are stored under, or null when none is configured. */
    public Path evidenceRoot() {
        return evidenceRoot;
    }

    public int reportsPerHour() {
        return reportsPerHour;
    }

    public int queueLimit() {
        return queueLimit;
    }

    public long evidenceBytesLimit() {
        return evidenceBytesLimit;
    }

    public int decodeConcurrency() {
        return decodeConcurrency;
    }

    public long decodeWaitMillis() {
        return decodeWaitMillis;
    }

    /** The share of the stored files, in percent, that one run of the sweep may hold as unknown to the database. */
    public int sweepSharePercent() {
        return sweepSharePercent;
    }

    /** The number of unknown files one run may always hold, however few files are stored. */
    public int sweepFloor() {
        return sweepFloor;
    }

    /** How many days a file stays in the holding area before it is deleted. */
    public int sweepHoldDays() {
        return sweepHoldDays;
    }
}
