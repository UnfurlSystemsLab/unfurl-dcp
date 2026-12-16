package com.unfurl.dcp.validation;

/**
 * Error-code enum: stable machine-readable validation and broker reasons
 * emitted by DCP services instead of throwing for expected failures.
 */
public enum ErrorCode {
    VALIDATION_FAILED,
    CLAIM_MALFORMED,
    FAULT_MALFORMED,
    MANIFEST_MISMATCH,
    CONTRACT_PARTIES_INVALID,
    CONTRACT_PROVENANCE_INCONSISTENT,
    CONTRACT_TRUST_INCONSISTENT,
    CONTRACT_CHILD_MISSING,
    CONTRACT_CONTAINMENT_CYCLE,
    SIGNATURE_INVALID,
    BINDING_INLINE_SECRET,
    BINDING_OVERRIDES_OWNERSHIP,
    BINDING_CONTRACT_MISSING,
    BINDING_CHILD_MISSING,
    BINDING_CONTAINMENT_CYCLE,
    RESOLUTION_FAILED,
    MULTIPLE_MATCHES,
    OFFER_VERSION_UNSATISFIED,
    ACCESS_DENIED,
    NO_MATCHING_CONTRACT,
    DCP_VERSION_UNSUPPORTED,
    BROKER_ACCEPT_INVALID,
    CONTRACT_NOT_FOUND,
    CONTRACT_INVALIDATED,
    // Documentation fields of a claim (DCP HLD-C2 A.6, A.12, A.13), checked by ClaimValidator on the claim alone.
    CLAIM_DOCUMENTATION_INCOMPLETE,
    CLAIM_DOCUMENTATION_OPERATION_DUPLICATE,
    CLAIM_DOCUMENTATION_MEDIA_TYPE,
    CLAIM_DOCUMENTATION_HINT_ONLY,
    /** An external_protocol offer without a non-blank details.protocol, or with documentation (HLD-C2 A.6). */
    CLAIM_EXTERNAL_PROTOCOL_INVALID,
    /** A typed integration port outside its HLD-C2 A.9 rules: a missing required member, a non-absolute health endpoint, or a repeated entry. */
    CLAIM_INTEGRATION_PORT_INVALID,
    // An offer named with a capability the DCP HTTP binding reserves (HLD-C2 G.3: "registrations").
    CLAIM_CAPABILITY_RESERVED,
    CLAIM_API_DOCUMENT_INVALID,
    /** An aggregate's {@code child_claims} entry breaks a DCP HLD-C2 A.14 rule. */
    CLAIM_CHILD_CLAIM_INVALID,
    /**
     * A claim's {@code authored_configuration} breaks a DCP HLD-C2 A.16 rule: a malformed format or export path
     * ({@code ClaimValidator}), or an export path that is not a protected {@code GET} operation of the claim's own API
     * documents ({@code ClaimArtifactValidator}).
     */
    CLAIM_AUTHORED_CONFIGURATION_INVALID,
    ARTIFACT_REF_INVALID,
    // Shipped documentation artifacts, checked by ClaimArtifactValidator, which holds the bytes.
    ARTIFACT_UNAVAILABLE,
    ARTIFACT_HASH_MISMATCH,
    SCHEMA_DOCUMENT_INVALID,
    SCHEMA_ROOT_NOT_OBJECT,
    API_DOCUMENT_INVALID,
    API_DOCUMENT_PATH_CONFLICT,
    // Runtime binding endpoint shape for HTTP-served providers (DCP HLD-C2 C, G.3).
    RUNTIME_BINDING_ENDPOINT_SHAPE
}
