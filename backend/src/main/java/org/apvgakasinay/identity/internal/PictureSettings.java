package org.apvgakasinay.identity.internal;

import java.nio.file.Path;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Settings of the profile pictures (contract/donor-accounts.md 6), read once at start-up: the
 * directory they are stored in, the bound on all of them together, and the bounds of the sweep of
 * that directory ({@link PictureSweep}).
 */
@Component
public class PictureSettings {

    private final Path root;
    private final long maxTotalBytes;
    private final int sweepSharePercent;
    private final int sweepFloor;
    private final int sweepHoldDays;

    public PictureSettings(Environment environment) {
        String root = environment.getProperty("apv.identity.picture-root", "").trim();
        this.root = root.isEmpty() ? null : Path.of(root).toAbsolutePath().normalize();
        if (this.root != null) {
            for (String other : new String[] {"apv.donations.evidence-root", "apv.team.photo-root"}) {
                String value = environment.getProperty(other, "").trim();
                if (!value.isEmpty()) {
                    apart(this.root, Path.of(value).toAbsolutePath().normalize(), other);
                }
            }
        }
        // 1 GiB of profile pictures in total, then further uploads answer 503 (6.4). Never below one byte.
        this.maxTotalBytes = within(environment, "apv.identity.picture-bytes", 1L << 30, 1, Long.MAX_VALUE);
        this.sweepSharePercent = (int) within(environment, "apv.identity.picture-sweep.share-percent", 10, 0, 100);
        this.sweepFloor = (int) within(environment, "apv.identity.picture-sweep.floor", 2, 0, 1_000_000);
        this.sweepHoldDays = (int) within(environment, "apv.identity.picture-sweep.hold-days", 7, 1, 30);
    }

    /**
     * The profile pictures have a directory of their own, neither inside nor containing the
     * evidence or team photo directory: each directory's sweep holds every file of its shape the
     * database does not know, so on a shared directory each would hold the other's.
     */
    static void apart(Path pictures, Path other, String otherName) {
        for (Path[] pair : new Path[][] {{pictures, other}, {real(pictures), real(other)}}) {
            if (pair[0].equals(pair[1]) || pair[0].startsWith(pair[1]) || pair[1].startsWith(pair[0])) {
                throw new IllegalStateException("APV_PROFILE_PICTURE_ROOT and the directory of " + otherName
                        + " are the same directory or one is inside the other. Give the profile pictures a directory of their own.");
            }
        }
    }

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

    /** The private directory the profile pictures are stored in, or null when none is configured. */
    public Path root() {
        return root;
    }

    public long maxTotalBytes() {
        return maxTotalBytes;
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
