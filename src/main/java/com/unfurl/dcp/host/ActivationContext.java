package com.unfurl.dcp.host;

import com.unfurl.dcp.componentconfig.EffectiveConfiguration;
import com.unfurl.dcp.contract.CompositionContract;
import com.unfurl.dcp.runtimebinding.RuntimeBinding;

import java.util.List;

/**
 * What a host hands a component's activation for one admitted operation (LLD, <em>In-Process Component Host</em>).
 * Everything in it has passed the host's checks before any component code runs: the contract is verified, the runtime
 * binding is validated against it, and the configuration is the validated merge of packaged defaults and deployment
 * values. All of it is immutable and uses only shared or JDK types.
 */
public interface ActivationContext {
    /** Returns the verified contract for the operation. */
    CompositionContract contract();

    /** Returns the runtime binding, validated against the contract. */
    RuntimeBinding runtimeBinding();

    /** Returns the neutral host services the host has bound. */
    HostPorts host();

    /** Returns the effective configuration for this admission. */
    EffectiveConfiguration configuration();

    /**
     * Returns the ports co-hosted providers give this component for one need (HLD-C §6.1 rule 7 amendment), in
     * contract-id order: one per co-hosted contract whose consumer is this component, so a set need sees every
     * provider. Each instance runs its calls in its provider's scope. Empty when no co-hosted contract serves the need.
     *
     * @param need the need's capability name, as listed in {@link ComponentActivation#componentDependencies()}
     * @param type the port interface listed there for it
     * @return the provided instances; never null
     * @throws IllegalArgumentException when {@code type} is not the type the need was wired with
     */
    default <T> List<T> provided(String need, Class<T> type) {
        return List.of();
    }
}
