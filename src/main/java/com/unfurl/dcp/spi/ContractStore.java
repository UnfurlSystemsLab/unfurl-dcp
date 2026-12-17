package com.unfurl.dcp.spi;

import com.unfurl.dcp.contract.FrozenContract;

import java.net.URI;
import java.util.List;
import java.util.Optional;

/**
 * Port: lookup boundary for fabric-frozen DCP contracts. Runtime hosts own persistence, while the
 * broker depends only on deterministic reads keyed by provider claim identity, offered capability,
 * and contract id/version.
 */
public interface ContractStore {
    /**
     * Find the frozen child contract for one provider offer. The capability is part of the key so a
     * multi-offer provider such as Foundry cannot accidentally resolve {@code agent.run} to another
     * offer owned by the same claim. An offer that several components need has one contract per consumer
     * (DCP HLD-C §6.1, one contract per edge); a store holding several for this offer throws
     * {@link IllegalStateException} rather than return one of them, and callers use {@link #findAllByProvider}.
     */
    Optional<FrozenContract> findByProvider(
            URI providerClaimUri,
            String providerClaimVersion,
            String providerCapability);

    /**
     * Find every consumer's frozen contract for one provider offer, ordered by contract id (DCP HLD-C §6.1, one contract
     * per edge). The default suits a store that holds at most one contract per offer.
     *
     * @return the contracts; empty when none
     */
    default List<FrozenContract> findAllByProvider(URI providerClaimUri, String providerClaimVersion, String providerCapability) {
        return findByProvider(providerClaimUri, providerClaimVersion, providerCapability).map(List::of).orElse(List.of());
    }

    /**
     * Find a frozen contract by its immutable contract id/version after a disposition has been
     * accepted or when a runtime binding directly pins the contract identity.
     */
    Optional<FrozenContract> findById(URI contractId, String contractVersion);
}
