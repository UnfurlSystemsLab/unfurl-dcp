package com.unfurl.dcp.runtimebinding;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.net.URI;

/**
 * Value Object: the provider side of a runtime binding (HLD-C2 C, {@code provider_instance}): which component instance
 * serves the contract, how it is deployed, and where it is reached.
 *
 * @param componentUri     must equal the contract provider's claim URI when present
 * @param componentVersion must equal the contract provider's claim version when present
 * @param instanceName     the deployment's name for this instance, if any
 * @param deploymentKind   how the provider runs; {@code IN_PROCESS} providers have no endpoint
 * @param baseUrl          the DCP HTTP endpoint, exclusive with {@code baseUrlRef}
 * @param baseUrlRef       a configuration reference resolving to the endpoint
 * @param credentialsRef   a secret reference for the provider's credentials
 * @param host             the host an {@code in_process} provider is placed on; absent means the contract's consumer
 *                         hosts it. Left out of serialization when absent, so existing bindings keep their bytes.
 */
public record ProviderInstance(
        URI componentUri,
        String componentVersion,
        String instanceName,
        DeploymentKind deploymentKind,
        URI baseUrl,
        ConfigRef baseUrlRef,
        SecretRef credentialsRef,
        @JsonInclude(JsonInclude.Include.NON_NULL) ProviderHost host
) {
    /** Canonical constructor, the one the codec binds: every field as written in the document. */
    @JsonCreator
    public ProviderInstance { }

    /** Convenience constructor for a provider with no host placement (rule 7 as first implemented). */
    public ProviderInstance(URI componentUri, String componentVersion, String instanceName, DeploymentKind deploymentKind,
                            URI baseUrl, ConfigRef baseUrlRef, SecretRef credentialsRef) {
        this(componentUri, componentVersion, instanceName, deploymentKind, baseUrl, baseUrlRef, credentialsRef, null);
    }
}
