package com.unfurl.dcp.authoredconfig;

import java.util.Objects;
import java.util.Optional;

/**
 * Strategy: the seed decision table every component that declares authored configuration applies at start (unfurl-fabric
 * HLD-authored-configuration-export, section 9.2, step 5). The component owns its stores and its seed record; this
 * decides, from that record and whether the stores already hold authored configuration, what the component does. Keeping
 * the table in one place means every component seeds by the same rules: live configuration always wins, an interrupted
 * seed resumes, and a seed of another bundle that never finished stops the start.
 *
 * <table>
 *   <caption>Decision table</caption>
 *   <tr><th>Seed record</th><th>Stores hold configuration</th><th>Decision</th></tr>
 *   <tr><td>none</td><td>no</td><td>{@link Decision#APPLY}</td></tr>
 *   <tr><td>{@code IN_PROGRESS}, same digest</td><td>any</td><td>{@link Decision#RESUME}</td></tr>
 *   <tr><td>{@code IN_PROGRESS}, other digest</td><td>any</td><td>refused: {@code CONFIGURATION_SEED_INCOMPLETE}</td></tr>
 *   <tr><td>{@code APPLIED}, same digest</td><td>any</td><td>{@link Decision#ALREADY_APPLIED}</td></tr>
 *   <tr><td>{@code APPLIED}, other digest</td><td>any</td><td>{@link Decision#NOT_APPLIED_STORE_NOT_EMPTY}</td></tr>
 *   <tr><td>none</td><td>yes</td><td>{@link Decision#NOT_APPLIED_STORE_NOT_EMPTY}</td></tr>
 * </table>
 */
public final class SeedPolicy {
    /** Where a seed stands, as the component records it in its own stores. */
    public enum Phase {
        /** Items are being created; the seed is not finished. */
        IN_PROGRESS,
        /** Every item was created. */
        APPLIED
    }

    /**
     * Value Object: a component's seed record.
     *
     * @param phase  where the seed stands
     * @param digest the bundle digest it is for
     */
    public record Record(Phase phase, String digest) {
        /** Both members are required. */
        public Record {
            Objects.requireNonNull(phase, "phase");
            Objects.requireNonNull(digest, "digest");
        }
    }

    /** What a component does with a delivered bundle, and the state it reports. */
    public enum Decision {
        /** Validate every item, record {@code IN_PROGRESS}, create every item, record {@code APPLIED}; report {@code APPLIED}. */
        APPLY,
        /** Create every item again (creation is idempotent), record {@code APPLIED}; report {@code APPLIED}. */
        RESUME,
        /** Do nothing; report {@code ALREADY_APPLIED}. */
        ALREADY_APPLIED,
        /** Do nothing, the live configuration wins; report {@code NOT_APPLIED_STORE_NOT_EMPTY}, a degraded check. */
        NOT_APPLIED_STORE_NOT_EMPTY
    }

    /** Utility class: static rule only. */
    private SeedPolicy() { }

    /**
     * Decides what to do with a bundle.
     *
     * @param record              the component's seed record, if it has one
     * @param storesHoldConfiguration whether the stores already hold authored configuration, as the component defines it
     *                            (anything that would make an item impossible to create again counts)
     * @param digest              the delivered bundle's digest
     * @return the decision
     * @throws AuthoredConfigurationException {@code CONFIGURATION_SEED_INCOMPLETE} when a seed of another bundle never
     *                                        finished, naming both digests
     */
    public static Decision decide(Optional<Record> record, boolean storesHoldConfiguration, String digest) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(digest, "digest");
        if (record.isEmpty()) {
            return storesHoldConfiguration ? Decision.NOT_APPLIED_STORE_NOT_EMPTY : Decision.APPLY;
        }
        Record recorded = record.get();
        boolean same = recorded.digest().equals(digest);
        if (recorded.phase() == Phase.IN_PROGRESS) {
            if (same) return Decision.RESUME;
            throw new AuthoredConfigurationException(AuthoredConfigurationException.Code.CONFIGURATION_SEED_INCOMPLETE,
                    "a seed of bundle " + recorded.digest() + " was started and never finished, and bundle " + digest
                            + " was delivered; restore the stores or remove the unfinished seed before starting");
        }
        return same ? Decision.ALREADY_APPLIED : Decision.NOT_APPLIED_STORE_NOT_EMPTY;
    }
}
