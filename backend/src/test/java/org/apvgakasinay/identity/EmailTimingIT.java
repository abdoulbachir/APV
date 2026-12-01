package org.apvgakasinay.identity;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * E2 of the email review, measured: can the answer time of sign-up, resend and reset tell an
 * address with an account (or a pending sign-up) from one with nothing?
 *
 * <p>Six kinds of request, one of each per round, in a random order each round, each from a
 * client address of its own; the test clock moves 25 hours between rounds, so no per-recipient
 * limit sends a request down a shorter path. Rounds after a warm-up are measured on the client
 * side, over loopback. For each pair, the median and the 10th and 90th percentiles, and the AUC:
 * the chance that one request of the first group took longer than one of the second (0.5: they
 * cannot be told apart).
 *
 * <p>Not part of the normal build (timing on a shared machine): run with {@code APV_TIMING=1}.
 * It uses only what the tests of main 81dd0d5 have, so the same file measures before and after.
 */
@EnabledIfEnvironmentVariable(named = "APV_TIMING", matches = "1")
class EmailTimingIT extends IdentityIntegration {

    private static final int WARM_UP = 40;
    private static final int ROUNDS = Integer.parseInt(System.getenv().getOrDefault("APV_TIMING_ROUNDS", "300"));
    private static final String DONOR = "timing.donor@example.org";
    private static final String PENDING = "timing.pending@example.org";

    private int client;

    private long timed(String path, String body) {
        Browser browser = browser();
        browser.address = "10." + (client / 65_536 % 256) + "." + (client / 256 % 256) + "." + (client % 256);
        client++;
        browser.csrf();
        long start = System.nanoTime();
        Browser.Answer answer = browser.post(path, body);
        long took = System.nanoTime() - start;
        if (answer.status() != 202) {
            throw new AssertionError(path + " answered " + answer.status());
        }
        return took;
    }

    @Test
    void timing() {
        register(browser(), DONOR, PASSWORD);
        Map<String, List<Long>> samples = new LinkedHashMap<>();
        for (String group : List.of("reset: account", "reset: nothing", "resend: pending sign-up", "resend: nothing", "sign-up: account",
                "sign-up: new address")) {
            samples.put(group, new ArrayList<>());
        }
        Random random = new Random(20261201L);
        for (int round = 0; round < WARM_UP + ROUNDS; round++) {
            advance(Duration.ofHours(25));
            Browser pending = browser();
            pending.address = "192.0.2." + (round % 250 + 1);
            signUpRequest(pending, PENDING);
            String nobody = "nobody." + round + "@example.org";
            List<String> order = new ArrayList<>(samples.keySet());
            Collections.shuffle(order, random);
            for (String group : order) {
                long took = switch (group) {
                    case "reset: account" -> timed("/api/auth/password-reset", json("email", DONOR));
                    case "reset: nothing" -> timed("/api/auth/password-reset", json("email", nobody));
                    case "resend: pending sign-up" -> timed("/api/auth/verify-email/resend", json("email", PENDING));
                    case "resend: nothing" -> timed("/api/auth/verify-email/resend", json("email", nobody));
                    case "sign-up: account" -> timed("/api/auth/register", json("email", DONOR, "locale", "en"));
                    default -> timed("/api/auth/register", json("email", "new." + round + "@example.org", "locale", "en"));
                };
                if (round >= WARM_UP) {
                    samples.get(group).add(took);
                }
            }
        }
        StringBuilder out = new StringBuilder(String.format("%d rounds after %d of warm-up, interleaved at random, one client address per request.%n",
                ROUNDS, WARM_UP));
        out.append(String.format("%-28s %-34s %-34s %s%n", "Request", "Group A: median (p10 to p90)", "Group B: median (p10 to p90)", "AUC"));
        List<String> groups = new ArrayList<>(samples.keySet());
        for (int i = 0; i < groups.size(); i += 2) {
            List<Long> a = samples.get(groups.get(i));
            List<Long> b = samples.get(groups.get(i + 1));
            out.append(String.format("%-28s %-34s %-34s %.2f%n", groups.get(i).substring(0, groups.get(i).indexOf(':')),
                    groups.get(i).substring(groups.get(i).indexOf(':') + 2) + ": " + describe(a),
                    groups.get(i + 1).substring(groups.get(i + 1).indexOf(':') + 2) + ": " + describe(b), auc(a, b)));
        }
        System.out.println(out);
        Evidence.write("email-timing", out.toString());
    }

    private static String describe(List<Long> values) {
        List<Long> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        return String.format("%.2f ms (%.2f to %.2f)", ms(at(sorted, 0.5)), ms(at(sorted, 0.1)), ms(at(sorted, 0.9)));
    }

    private static long at(List<Long> sorted, double quantile) {
        return sorted.get((int) Math.min(sorted.size() - 1, Math.round(quantile * (sorted.size() - 1))));
    }

    private static double ms(long nanos) {
        return nanos / 1_000_000.0;
    }

    /** The chance that a value of a exceeds one of b, ties counted half. */
    private static double auc(List<Long> a, List<Long> b) {
        double wins = 0;
        for (long x : a) {
            for (long y : b) {
                wins += x > y ? 1 : x == y ? 0.5 : 0;
            }
        }
        return wins / ((double) a.size() * b.size());
    }
}
