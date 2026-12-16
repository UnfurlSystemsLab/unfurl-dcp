package com.unfurl.dcp.claim;

import java.util.regex.Pattern;

/**
 * Value Object: a claim's {@code authored_configuration} section (DCP HLD-C2 A.16). A component configured while it
 * runs, through its own UI or API, declares here that it can export that configuration and seed it again at start.
 *
 * <p>Declaring it promises both halves: {@code GET <exportPath>} answers the export envelope
 * ({@code com.unfurl.dcp.authoredconfig.ExportEnvelope}), and at start the component seeds from the
 * {@code configuration/} folder of its composition part ({@code com.unfurl.dcp.authoredconfig}) and answers what the seed
 * did at {@code GET <seedStatusPath>} ({@code com.unfurl.dcp.authoredconfig.SeedStatus}). The section is part of the
 * claim and of its canonical hash; a claim without it serializes no field, so its hash is unchanged.
 *
 * <p>{@code ClaimValidator} checks the values; {@code ClaimArtifactValidator}, which holds the bytes, checks that each
 * route is a protected {@code GET} operation of the claim's own API documents.
 *
 * @param format         the component's format name and major version, for example {@code foundry-authored@1}; opaque
 *                       to a composer, which compares it for equality only
 * @param exportPath     the absolute path of the {@code GET} route that serves the export envelope
 * @param seedStatusPath the absolute path of the {@code GET} route that serves the seed status
 */
public record AuthoredConfiguration(String format, String exportPath, String seedStatusPath) {
    /** The A.16 format pattern: a lower-case name, {@code @}, and a major version from 1. */
    public static final Pattern FORMAT = Pattern.compile("[a-z0-9][a-z0-9.-]*@[1-9][0-9]*");

    /**
     * The problem with the declared values, if any, as a message without the claim path. A blank format, a format off
     * the pattern, a route that is not an absolute product route (a {@code /dcp/} path is a capability invocation, never
     * a product route), and the two routes being the same, are refused.
     *
     * @return the first problem, or {@code null} when the values are well formed
     */
    public String shapeViolation() {
        if (format == null || format.isBlank()) return "format is required";
        if (!FORMAT.matcher(format).matches()) return "format '" + format + "' must match " + FORMAT.pattern();
        String export = routeViolation("export_path", exportPath);
        if (export != null) return export;
        String seed = routeViolation("seed_status_path", seedStatusPath);
        if (seed != null) return seed;
        if (exportPath.equals(seedStatusPath)) return "seed_status_path must differ from export_path";
        return null;
    }

    /** Specification: one declared route is an absolute product route without a query or fragment. */
    private static String routeViolation(String name, String path) {
        if (path == null || path.isBlank()) return name + " is required";
        if (!path.startsWith("/") || path.startsWith("//") || path.contains("?")
                || path.contains("#") || path.chars().anyMatch(c -> c <= 32 || c == 127)) {
            return name + " '" + path + "' must be an absolute route path without a query or fragment";
        }
        if (path.equals("/dcp") || path.startsWith("/dcp/")) {
            return name + " must be a product route, not a /dcp/ capability path";
        }
        return null;
    }
}
