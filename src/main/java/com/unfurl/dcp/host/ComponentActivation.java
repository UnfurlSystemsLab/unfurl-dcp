package com.unfurl.dcp.host;

import com.unfurl.dcp.contract.Party;
import com.unfurl.dcp.spi.CapabilityRegistrar;
import com.unfurl.dcp.spi.ContractInvocableFactory;

import java.net.URI;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * SPI (Abstract Factory): supplied by a component so a host can run it in-process, exactly one per component (HLD-C
 * §6.1 rule 3). It adapts the neutral host ports to the component's own ports; the host never imports component types.
 *
 * <p>A component declares its implementation by a single line naming the class in
 * {@code META-INF/services/com.unfurl.dcp.host.ComponentActivation} inside one of its pinned artifacts. The host reads
 * that file as data and never uses {@code java.util.ServiceLoader}. The class must be public with a public no-argument
 * constructor, and is instantiated only after every data check has passed for every component.
 */
public interface ComponentActivation {
    /** Returns the component's claim URI; must equal the packaged claim's identity. */
    URI claimUri();

    /** Returns the component's claim version; must equal the packaged claim's identity. */
    String claimVersion();

    /**
     * Returns each {@code owner=host} dependency capability this activation covers, with the host port types it needs
     * for it. An empty set means the activation provides the dependency itself from the resolved configuration. The
     * host refuses the component unless every {@code owner=host} need in its claim is listed and every listed type is
     * bound ({@code HOST_DEPENDENCY_UNMET}).
     */
    Map<String, Set<Class<?>>> hostDependencies();

    /**
     * Returns the factory the broker calls when it accepts one operation. The default refuses, for a component that
     * only provides co-hosted ports; the host calls it only for contracts the host itself consumes.
     *
     * @param context the verified contract, validated binding, bound host ports and effective configuration
     */
    default ContractInvocableFactory factory(ActivationContext context) {
        // A component that only provides co-hosted ports has no operations for the host to consume.
        throw new UnsupportedOperationException("this component offers no operations to its host");
    }

    /**
     * Returns this component's registrar of a host's shape, for example a tool registrar for an agent host.
     *
     * @param shape    the registrar interface the host exposes operations through
     * @param consumer the host's own identity, which invocations carry as the consumer
     * @return the registrar, or empty when the component does not support that shape (the default, for a component
     *         that only provides co-hosted ports and so needs no registrar)
     */
    default <R extends CapabilityRegistrar> Optional<R> registrar(Class<R> shape, Party consumer) {
        return Optional.empty();
    }

    /**
     * Returns each capability this component provides as a port to components co-hosted with it (HLD-C §6.1 rule 7
     * amendment), with the port interface it provides it as. The interface must come from the shared API layer, since
     * that is the only {@code Class} two components can both name. The default provides none, so a co-hosted contract
     * for this component is refused ({@code PROVIDED_PORT_UNSUPPORTED}).
     *
     * @return provider capability name to port interface; never null
     */
    default Map<String, Class<?>> providedPorts() {
        return Map.of();
    }

    /**
     * Factory Method: creates the port instance for one provided capability, called once per capability in this
     * component's scope, after its providers' ports exist. Every co-hosted contract of the capability (one per consumer
     * that needs it) shares the instance. The host wraps the result so every call on it runs in this
     * component's scope, and closes it on rollback or close when it is {@link AutoCloseable}.
     *
     * @param capability a capability listed by {@link #providedPorts()}
     * @param context    the context of the capability's first co-hosted contract in contract-id order: this
     *                   component's verified contract, binding, host ports, configuration and its own provided ports
     * @return a non-null instance of the port interface
     */
    default Object provide(String capability, ActivationContext context) {
        throw new UnsupportedOperationException("this component provides no port " + capability);
    }

    /**
     * Returns each need this component accepts as a port from co-hosted components, by the need's capability name
     * (the capability of the contract's {@code consumer_need}), with the port interface it expects. A co-hosted
     * contract whose need is missing here, or names another type, is refused ({@code PROVIDED_PORT_MISMATCH}).
     *
     * @return need capability name to port interface; never null
     */
    default Map<String, Class<?>> componentDependencies() {
        return Map.of();
    }
}
