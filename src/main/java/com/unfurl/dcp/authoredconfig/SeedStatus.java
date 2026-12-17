package com.unfurl.dcp.authoredconfig;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.Iterator;
import java.util.Objects;
import java.util.Set;

/**
 * Value Object and Codec: what a component's seed did at its last start, as it answers at its DCP HLD-C2 A.16
 * {@code seed_status_path} (Fabric HLD-authored-configuration-export section 9.3). The component writes it with
 * {@link #encode()}; a deployment reads it with {@link #parse(byte[])}, strictly, so a component cannot report a state
 * outside the standard ones.
 *
 * <p>Wire form: a JSON object of at most {@value #MAX_BYTES} bytes, {@code {state, bundle_digest, recorded_digest}},
 * snake_case, without nulls. {@code bundle_digest} is the delivered entry's digest: required for every state but
 * {@code NONE}, absent when no entry was delivered, and carried by a {@code NONE} for a delivered entry without files;
 * {@code recorded_digest} is present when the component's seed record names one after the start.
 *
 * @param state          what the seed did
 * @param bundleDigest   the delivered entry's digest ({@link ConfigurationManifestCodec#bundleDigest}), or null when no
 *                       entry was delivered (only with {@link State#NONE})
 * @param recordedDigest the digest the seed record names after this start, or null without a record
 */
public record SeedStatus(State state, String bundleDigest, String recordedDigest) {
    /** The largest answer accepted, in bytes. */
    public static final int MAX_BYTES = 4096;
    private static final Set<String> FIELDS = Set.of("state", "bundle_digest", "recorded_digest");
    private static final ObjectMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .build();

    /** The standard seed states (HLD section 9.2). */
    public enum State {
        /** No bundle was delivered for the component, or its entry has no files, or the caller's tenant was not seeded. */
        NONE,
        /** This start created the bundle's items (a fresh or a resumed seed). */
        APPLIED,
        /** The same bundle was applied by an earlier start. */
        ALREADY_APPLIED,
        /** The stores already held authored configuration, so the live configuration won and the bundle was not applied. */
        NOT_APPLIED_STORE_NOT_EMPTY
    }

    /** Checks the invariants of the wire form. */
    public SeedStatus {
        Objects.requireNonNull(state, "state");
        if (state != State.NONE && bundleDigest == null) {
            throw new IllegalArgumentException("bundle_digest is required for " + state);
        }
        digest(bundleDigest, "bundle_digest");
        digest(recordedDigest, "recorded_digest");
    }

    /**
     * Parses a component's answer.
     *
     * @throws AuthoredConfigurationException {@code CONFIGURATION_SEED_STATUS_INVALID} naming the first broken rule
     */
    public static SeedStatus parse(byte[] body) {
        if (body == null || body.length == 0) throw invalid("the seed status is empty");
        if (body.length > MAX_BYTES) throw invalid("the seed status is " + body.length + " bytes; at most " + MAX_BYTES + " are accepted");
        JsonNode root;
        try {
            root = JSON.readTree(body);
        } catch (IOException malformed) {
            throw invalid("the seed status is not JSON");
        }
        if (root == null || !root.isObject()) throw invalid("the seed status must be a JSON object");
        Iterator<String> names = root.fieldNames();
        while (names.hasNext()) {
            String name = names.next();
            if (!FIELDS.contains(name)) throw invalid("the seed status has an unknown field '" + name + "'");
        }
        JsonNode state = root.get("state");
        if (state == null || !state.isTextual()) throw invalid("state is required text");
        State parsed;
        try {
            parsed = State.valueOf(state.asText());
        } catch (IllegalArgumentException unknown) {
            throw invalid("state '" + state.asText() + "' is not a seed state");
        }
        try {
            return new SeedStatus(parsed, optional(root, "bundle_digest"), optional(root, "recorded_digest"));
        } catch (IllegalArgumentException broken) {
            throw invalid(broken.getMessage());
        }
    }

    /** Writes the wire form, for a component that serves it. */
    public byte[] encode() {
        var root = JSON.createObjectNode();
        root.put("state", state.name());
        if (bundleDigest != null) root.put("bundle_digest", bundleDigest);
        if (recordedDigest != null) root.put("recorded_digest", recordedDigest);
        try {
            return JSON.writeValueAsBytes(root);
        } catch (IOException impossible) {
            throw new IllegalStateException("a seed status cannot be serialized", impossible);
        }
    }

    /** An optional text field; present means text. */
    private static String optional(JsonNode root, String field) {
        JsonNode value = root.get(field);
        if (value == null) return null;
        if (!value.isTextual()) throw invalid(field + " must be text");
        return value.asText();
    }

    /** A digest is 64 lower-case hex digits. */
    private static void digest(String value, String field) {
        if (value != null && !value.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException(field + " must be 64 lower-case hex digits");
        }
    }

    private static AuthoredConfigurationException invalid(String detail) {
        return new AuthoredConfigurationException(AuthoredConfigurationException.Code.CONFIGURATION_SEED_STATUS_INVALID, detail);
    }
}
