package com.unfurl.dcp.authoredconfig;

import java.util.Objects;

/**
 * Thrown when authored configuration (DCP HLD-C2 A.16; unfurl-fabric HLD-authored-configuration-export) breaks a rule:
 * an export envelope, a manifest, a component's files, or a seed. It carries a stable {@link Code} and a detail that names
 * the rule and the path or field concerned, never a file's content, so nothing a component authored is echoed into logs
 * or reports.
 */
public final class AuthoredConfigurationException extends RuntimeException {
    /**
     * Stable failure vocabulary. The names are the HLD's codes, so every party reports a failure under the same name.
     */
    public enum Code {
        /** An export envelope breaks a rule of HLD section 5.1. */
        CONFIGURATION_EXPORT_INVALID,
        /** An export envelope is over the response or file-count bound. */
        CONFIGURATION_EXPORT_TOO_LARGE,
        /** A manifest does not parse or breaks a rule, or a component's files do not match it. */
        CONFIGURATION_INVALID,
        /** A manifest's signature does not verify, or a delivered file does not match its pinned hash. */
        CONFIGURATION_UNVERIFIED,
        /** A manifest's {@code contract_hash} is not the root contract it is used with. */
        CONFIGURATION_CONTRACT_MISMATCH,
        /** A seed was started under another bundle digest and never finished (HLD section 9.2). */
        CONFIGURATION_SEED_INCOMPLETE,
        /** An item of a component's configuration fails that component's own create rules (HLD section 9.2). */
        CONFIGURATION_SEED_INVALID,
        /** A component's entry has files, but the stores it would seed are not bound (HLD section 9.2). */
        CONFIGURATION_STORE_UNBOUND,
        /** A component's seed status answer is not DCP HLD-C2 A.16's shape (HLD section 9.3). */
        CONFIGURATION_SEED_STATUS_INVALID
    }

    private final Code code;
    private final String detail;

    /**
     * @param code   the failure code
     * @param detail the broken rule, naming the path or field; never content
     */
    public AuthoredConfigurationException(Code code, String detail) {
        super(Objects.requireNonNull(code, "code") + ": " + Objects.requireNonNull(detail, "detail"));
        this.code = code;
        this.detail = detail;
    }

    /** The failure code. */
    public Code code() {
        return code;
    }

    /** The broken rule, without content. */
    public String detail() {
        return detail;
    }
}
