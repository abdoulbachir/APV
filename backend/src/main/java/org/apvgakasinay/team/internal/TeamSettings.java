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
        String evidence = environment.getProperty("apv.donations.evidence-root", "").trim();
        if (photoRoot != null && !evidence.isEmpty()) {
            apart(photoRoot, Path.of(evidence).toAbsolutePath().normalize());
        }
        this.sweepSharePercent = (int) within(environment, "apv.team.sweep.share-percent", 10, 0, 100);
        this.sweepFloor = (int) within(environment, "apv.team.sweep.floor", 2, 0, 1_000_000);
        this.sweepHoldDays = (int) within(environment, "apv.team.sweep.hold-days", 7, 1, 30);
    }

    /**
     * The team's photos and the payment screenshots are two directories of their own, neither
     * inside the other: each has a sweep that recognises its own files and holds every file of
     * that shape the database does not know, so on a shared directory each would hold the
     * other's. Compared as written and, when they exist, as the directories they really are, so
     * a link or a trailing slash does not hide that they are one.
     */
    static void apart(Path photos, Path evidence) {
        for (Path[] pair : new Path[][] {{photos, evidence}, {real(photos), real(evidence)}}) {
            if (pair[0].equals(pair[1])) {
                throw new IllegalStateException("APV_TEAM_PHOTO_ROOT and APV_EVIDENCE_ROOT are the same directory. "
                        + "Give the team's photos a directory of their own, outside the evidence directory.");
            }
            if (pair[0].startsWith(pair[1]) || pair[1].startsWith(pair[0])) {
                throw new IllegalStateException("APV_TEAM_PHOTO_ROOT and APV_EVIDENCE_ROOT are one inside the other. "
                        + "Give the team's photos a directory of their own, neither inside the evidence directory nor containing it.");
            }
        }
    }

    /** The directory as it really is, links resolved, or as written while it does not exist. */
    private static Path real(Path directory) {
        try {
            return directory.toRealPath();
        } catch (java.io.IOException notThere) {
            return directory;
        }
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
