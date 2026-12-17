package com.unfurl.dcp.runtimebinding;

import java.net.URI;
import java.util.Objects;

/**
 * Value Object: the host an {@code in_process} provider is placed on (HLD-C2 C, {@code provider_instance.host}; HLD-C
 * §6.1 rule 7 amendment). The composer writes it from the deployment's placement; an in-process host admits the
 * provider only when this names the host itself ({@code HOST_MISMATCH} otherwise).
 *
 * <p>When a binding has no {@code host}, the contract's consumer party hosts the provider, which is rule 7 as first
 * implemented. With a {@code host}, the consumer may instead be another component admitted on that same host.
 *
 * @param claimUri     the host's claim URI, from its packaged claim
 * @param claimVersion the host's claim version
 */
public record ProviderHost(URI claimUri, String claimVersion) {
    /** Validating constructor: both parts are required, since a partial host names no host. */
    public ProviderHost {
        Objects.requireNonNull(claimUri, "claimUri");
        if (claimVersion == null || claimVersion.isBlank()) {
            throw new IllegalArgumentException("provider_instance.host.claim_version is required");
        }
    }
}
