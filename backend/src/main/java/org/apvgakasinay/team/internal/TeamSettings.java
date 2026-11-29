package org.apvgakasinay.team.internal;

import java.nio.file.Path;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Settings of the team module, read once at start-up: where the photos of the team are stored,
 * and the bounds of the sweep of that directory ({@link TeamPhotoSweep}).
 */
@Component
public class TeamSettings {

    private final Path photoRoot;
    private final int sweepSharePercent;
    private final int sweepFloor;
    private final int sweepHoldDays;

    public TeamSettings(Environment environment) {
        String root = environment.getProperty("apv.team.photo-root", "").trim();
        this.photoRoot = root.isEmpty() ? null : Path.of(root).toAbsolutePath().normalize();
        this.sweepSharePercent = (int) within(environment, "apv.team.sweep.share-percent", 10, 0, 100);
        this.sweepFloor = (int) within(environment, "apv.team.sweep.floor", 2, 0, 1_000_000);
        this.sweepHoldDays = (int) within(environment, "apv.team.sweep.hold-days", 7, 1, 30);
    }

    private static long within(Environment environment, String name, long fallback, long least, long most) {
        long value = environment.getProperty(name, Long.class, fallback);
        if (value < least || value > most) {
            throw new IllegalStateException(name + " must be from " + least + " to " + most + ".");
        }
        return value;
    }

    /** The private directory the photos of the team are stored in, or null when none is configured. */
    public Path photoRoot() {
        return photoRoot;
    }

    public int sweepSharePercent() {
        return sweepSharePercent;
    }

    public int sweepFloor() {
        return sweepFloor;
    }

    public int sweepHoldDays() {
        return sweepHoldDays;
    }
}
