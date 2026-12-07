package org.apvgakasinay.shared;

/** The groups of API paths, which differ in caching and in what may be stored about them. */
public final class ApiPaths {

    private ApiPaths() {
    }

    /**
     * Sign-in, account and second-factor operations, the signed-in person's own data under /api/me
     * (contract 0.7.0), and a guest's gift-email opt-out under /api/email (contract 0.8.0).
     */
    public static boolean isIdentity(String path) {
        return path.equals("/api/me") || path.startsWith("/api/me/") || path.startsWith("/api/auth/") || path.startsWith("/api/email/");
    }

    /**
     * Giving and donation review (contract/donation-lifecycle.md): payment methods, reports,
     * evidence, status, staff review. Every path under /api/admin is here, whichever module
     * serves it: the team's administration too (contract/team-members.md, 7.3). And the currencies
     * (contract/currencies.md 3.3): never cached, since a stale rate would show wrong amounts.
     */
    public static boolean isDonations(String path) {
        return path.equals("/api/donations") || path.startsWith("/api/donations/") || path.startsWith("/api/giving/")
                || path.equals("/api/currencies")
                || path.equals("/api/admin") || path.startsWith("/api/admin/");
    }

    /**
     * Paths whose every answer, errors included, is {@code Cache-Control: no-store} with no
     * {@code ETag}. Everything else under /api is public read.
     */
    public static boolean isNeverStored(String path) {
        return isIdentity(path) || isDonations(path) || isContact(path);
    }

    /** The contact form (contract/site-administration.md 4.1): its answer is never stored. */
    public static boolean isContact(String path) {
        return path.equals("/api/contact");
    }
}
