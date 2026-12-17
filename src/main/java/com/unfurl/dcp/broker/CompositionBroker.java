package com.unfurl.dcp.broker;

import com.unfurl.dcp.claim.Claim;
import com.unfurl.dcp.contract.Party;
import com.unfurl.dcp.spi.CapabilityRegistrar;
import com.unfurl.dcp.spi.ContractInvocableFactory;
import com.unfurl.substrate.policy.ExecutionContext;

/**
 * Ports & Adapters port: defines the deterministic runtime broker boundary that hosts use to
 * present provider claims, accept fabric-frozen contracts, and revoke dynamic capability exposure.
 * Inputs are already-authenticated host context plus DCP model records; outputs are structured
 * dispositions/handles so no model reasoning or network lookup leaks into the runtime path.
 */
public interface CompositionBroker {
    /**
     * Strategy entry point: validates a provider claim and maps one requested provider capability
     * to an accepted or refused disposition using only the injected frozen-contract store and
     * offline verifier.
     */
    Disposition present(Claim claim, String providerCapability, ExecutionContext context);

    /**
     * Strategy entry point for one consumer's contract. One offer that several components need has one contract per
     * consumer (DCP HLD-C §6.1, one contract per edge); only this form chooses among them, matching the contract whose
     * consumer party is {@code consumer}. The in-process host presents every contract this way.
     *
     * <p>The default refuses to guess: a broker that cannot match by consumer throws instead of returning another
     * consumer's contract.
     *
     * @throws UnsupportedOperationException when the broker cannot match by consumer
     */
    default Disposition present(Claim claim, String providerCapability, Party consumer, ExecutionContext context) {
        throw new UnsupportedOperationException(getClass().getName() + " cannot match a contract by consumer");
    }

    /**
     * Convenience strategy for single-offer providers. Multi-offer providers must use the
     * capability-specific overload so runtime acceptance remains deterministic.
     */
    default Disposition present(Claim claim, ExecutionContext context) {
        String capability = null;
        if (claim != null && claim.offers() != null && claim.offers().size() == 1 && claim.offers().get(0) != null) {
            capability = claim.offers().get(0).capability();
        }
        return present(claim, capability, context);
    }

    /**
     * Adapter handoff: re-fetches and re-verifies an accepted contract before registering its
     * single binding through the mutable host registrar; invalid or stale dispositions fail before
     * any capability is exposed.
     */
    RegistrationHandle accept(
            Disposition disposition,
            CapabilityRegistrar registrar,
            ContractInvocableFactory invocableFactory,
            ExecutionContext context
    );

    /**
     * Lifecycle reversal: unregisters every capability named by the handle and treats missing
     * handles as idempotent no-ops so hosts can safely clean up dynamic components.
     */
    void revoke(RegistrationHandle handle, CapabilityRegistrar registrar, ExecutionContext context);

    /**
     * Runtime invalidation hook: emits the invalidation event and revokes capabilities without
     * renegotiating, preserving the design-time/runtime firewall.
     */
    void invalidate(RegistrationHandle handle, CapabilityRegistrar registrar, ExecutionContext context);
}
