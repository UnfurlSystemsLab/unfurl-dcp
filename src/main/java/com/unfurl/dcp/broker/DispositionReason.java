package com.unfurl.dcp.broker;

/**
 * Error-code enum: gives broker accept/refuse/invalidation outcomes stable machine-readable reasons.
 * Hosts use these values for audit and UI explanation without parsing human rationale strings.
 */
public enum DispositionReason {
    MATCH_FOUND,
    CAPABILITY_NOT_REQUESTED,
    CAPABILITY_AMBIGUOUS,
    NO_MATCHING_CONTRACT,
    /** Several consumers' contracts exist for the presented offer, and no consumer was named to choose one. */
    CONTRACT_AMBIGUOUS,
    SIGNATURE_INVALID,
    CLAIM_MALFORMED,
    DCP_VERSION_UNSUPPORTED,
    BROKER_ACCEPT_INVALID,
    CONTRACT_NOT_FOUND,
    CONTRACT_INVALIDATED
}
