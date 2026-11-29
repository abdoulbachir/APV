package org.apvgakasinay.media;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * The one place where pictures are decoded, for the whole site: payment evidence and the
 * photos of the team share its bound (contract/donation-lifecycle.md, 12.3;
 * contract/team-members.md, 6.4 and 8).
 *
 * <p>At most {@code apv.donations.brakes.decodes} pictures are decoded at once. A caller waits
 * {@code apv.donations.brakes.decode-wait-millis} for a place and is then told none is free.
 * Each picture is decoded on a thread of its own within a time limit, never on the request's
 * own thread, and gives its place back only when its work has really ended: a picture that ran
 * past the time limit still counts against the bound until it is done.
 */
@Component
public class PictureDecoder {

    /** How long one picture may take. */
    static final long DECODE_SECONDS = 15;

    /** No place was free within the wait. */
    public static final class Busy extends Exception {
        private static final long serialVersionUID = 1L;

        Busy() {
            super("no decoder free");
        }
    }

    private final Semaphore permits;
    private final long waitMillis;
    private final ExecutorService decoding = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "picture-decoder");
        thread.setDaemon(true);
        return thread;
    });

    public PictureDecoder(Environment environment) {
        this.permits = new Semaphore((int) atLeastOne(environment, "apv.donations.brakes.decodes", 2), true);
        this.waitMillis = atLeastOne(environment, "apv.donations.brakes.decode-wait-millis", 2000);
    }

    private static long atLeastOne(Environment environment, String name, long fallback) {
        long value = environment.getProperty(name, Long.class, fallback);
        if (value < 1) {
            throw new IllegalStateException(name + " must be at least 1.");
        }
        return value;
    }

    /** The places for pictures being decoded at once. Seen by the tests of the decode budget. */
    public Semaphore permits() {
        return permits;
    }

    /**
     * Decodes and writes the picture again ({@link PictureEncoding#reencode}), within the bound.
     *
     * @throws Busy                    when no place came free within the wait
     * @throws PictureEncoding.Invalid when the content is not a picture that can be used, or took too long
     */
    public PictureEncoding.Encoded reencode(byte[] sent, int maxSide, int minShorterSide) throws Busy, PictureEncoding.Invalid {
        boolean free;
        try {
            free = permits.tryAcquire(waitMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            free = false;
        }
        if (!free) {
            throw new Busy();
        }
        Future<PictureEncoding.Encoded> work;
        try {
            work = decoding.submit(() -> {
                try {
                    return PictureEncoding.reencode(sent, maxSide, minShorterSide);
                } finally {
                    permits.release();
                }
            });
        } catch (RuntimeException notStarted) {
            permits.release();
            throw notStarted;
        }
        try {
            return work.get(DECODE_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof PictureEncoding.Invalid invalid) {
                throw invalid;
            }
            throw new IllegalStateException("a picture could not be processed", failed.getCause());
        } catch (TimeoutException tooSlow) {
            throw new PictureEncoding.Invalid("took too long to decode");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new Busy();
        }
    }
}
