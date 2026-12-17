package com.unfurl.dcp.authoredconfig;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.unfurl.dcp.trust.ContractSigner;
import com.unfurl.dcp.trust.SignedContract;
import com.unfurl.dcp.trust.SigningKeyRef;

import java.io.IOException;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Codec: the one definition of a configuration manifest's bytes (unfurl-fabric HLD-authored-configuration-export,
 * sections 5.3 and 5.4). The composer that writes a manifest, the emitter that checks it and the component that verifies
 * it must agree byte for byte, so the rule lives here rather than in any of them.
 *
 * <ul>
 *   <li><b>Canonical bytes</b> ({@link #canonicalBytes}): UTF-8 JSON, {@code snake_case} names, object properties and
 *       map keys sorted by code unit, no insignificant whitespace, no null members, lists in their given order. The
 *       signature covers exactly these bytes.</li>
 *   <li><b>File</b> ({@link #write}, {@link #read}): {@code {"manifest": <manifest>, "signature": {"algorithm",
 *       "signer_key_id", "signature_base64"}}}, in the same canonical form. {@link #read} is strict: unknown fields, a
 *       manifest that breaks a rule of section 5.4, and a manifest whose re-encoding differs from what was read are all
 *       refused, so the signed bytes are always the bytes of the parsed manifest.</li>
 *   <li><b>Digests</b>: {@link #bundleDigest} identifies one component's configuration independently of where it was
 *       read; {@link #rootContractHash} is the hash a manifest pins its contract by.</li>
 * </ul>
 */
public final class ConfigurationManifestCodec {
    private static final ObjectMapper CANONICAL = JsonMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .serializationInclusion(JsonInclude.Include.NON_NULL)
            .build();
    private static final Set<String> FILE_FIELDS = Set.of("manifest", "signature");
    private static final Set<String> SIGNATURE_FIELDS = Set.of("algorithm", "signer_key_id", "signature_base64");

    /** Utility class: static rules only. */
    private ConfigurationManifestCodec() { }

    /**
     * Value Object: a manifest with its signature, as one {@code manifest.json} holds them.
     *
     * @param manifest  the manifest
     * @param signature the signature over {@link #canonicalBytes} of the manifest
     */
    public record Signed(ConfigurationManifest manifest, SignedContract signature) { }

    /**
     * The canonical bytes of a manifest, after checking it against section 5.4.
     *
     * @throws AuthoredConfigurationException {@code CONFIGURATION_INVALID} naming the broken rule
     */
    public static byte[] canonicalBytes(ConfigurationManifest manifest) {
        check(manifest);
        return encode(manifest);
    }

    /**
     * Signs a manifest with the signer that signs the deployment's contracts.
     *
     * @param manifest the manifest
     * @param signer   the contract signer
     * @param key      the signing key
     * @return the signed manifest
     */
    public static Signed sign(ConfigurationManifest manifest, ContractSigner signer, SigningKeyRef key) {
        Objects.requireNonNull(signer, "signer");
        Objects.requireNonNull(key, "key");
        return new Signed(manifest, signer.sign(canonicalBytes(manifest), key));
    }

    /** Writes a signed manifest as {@code manifest.json}'s bytes. */
    public static byte[] write(Signed signed) {
        Objects.requireNonNull(signed, "signed");
        SignedContract signature = Objects.requireNonNull(signed.signature(), "signature");
        ObjectNode root = CANONICAL.createObjectNode();
        try {
            root.set("manifest", CANONICAL.readTree(canonicalBytes(signed.manifest())));
        } catch (IOException impossible) {
            throw new IllegalStateException("a canonical manifest does not parse", impossible);
        }
        ObjectNode node = root.putObject("signature");
        node.put("algorithm", signature.algorithm());
        node.put("signature_base64", Base64.getEncoder().encodeToString(signature.signature()));
        node.put("signer_key_id", signature.signerKeyId());
        // The members were added in code-unit order ("manifest", "signature"; "algorithm", "signature_base64",
        // "signer_key_id"), and the manifest subtree was read from canonical bytes, so the tree is already canonical.
        try {
            return CANONICAL.writeValueAsBytes(root);
        } catch (IOException impossible) {
            throw new IllegalStateException("a manifest file cannot be serialized", impossible);
        }
    }

    /**
     * Reads {@code manifest.json}'s bytes strictly.
     *
     * @return the manifest and its signature; the signature's canonical bytes are the manifest's canonical bytes
     * @throws AuthoredConfigurationException {@code CONFIGURATION_INVALID} naming the first broken rule
     */
    public static Signed read(byte[] bytes) {
        if (bytes == null) throw invalid("manifest.json is empty");
        JsonNode root;
        try {
            root = CANONICAL.readTree(bytes);
        } catch (IOException malformed) {
            throw invalid("manifest.json is not JSON");
        }
        if (root == null || !root.isObject()) throw invalid("manifest.json must be a JSON object");
        onlyFields(root, FILE_FIELDS, "manifest.json");
        JsonNode manifestNode = root.get("manifest");
        JsonNode signatureNode = root.get("signature");
        if (manifestNode == null || !manifestNode.isObject()) throw invalid("manifest.json has no manifest object");
        if (signatureNode == null || !signatureNode.isObject()) {
            throw invalid("manifest.json has no signature; a configuration export is always signed");
        }
        onlyFields(signatureNode, SIGNATURE_FIELDS, "signature");
        ConfigurationManifest manifest;
        try {
            manifest = CANONICAL.treeToValue(manifestNode, ConfigurationManifest.class);
        } catch (IOException malformed) {
            throw invalid("manifest does not match the manifest schema: " + firstLine(malformed.getMessage()));
        }
        byte[] canonical = canonicalBytes(manifest);
        byte[] signatureBytes;
        try {
            signatureBytes = Base64.getDecoder().decode(text(signatureNode, "signature_base64"));
        } catch (IllegalArgumentException malformed) {
            throw invalid("signature.signature_base64 is not base64");
        }
        return new Signed(manifest, new SignedContract(canonical, signatureBytes, text(signatureNode, "algorithm"),
                text(signatureNode, "signer_key_id")));
    }

    /**
     * The digest of one component's configuration: the lower-case hex SHA-256 of the canonical bytes of its manifest
     * entry. It does not depend on the source deployment, so equal configurations have equal digests, and it is what a
     * seed records (HLD section 9.2).
     */
    public static String bundleDigest(ConfigurationManifest.Component component) {
        Objects.requireNonNull(component, "component");
        try {
            return ExportEnvelope.sha256(CANONICAL.writeValueAsBytes(component));
        } catch (IOException impossible) {
            throw new IllegalStateException("a manifest entry cannot be serialized", impossible);
        }
    }

    /**
     * The hash a manifest pins its contract by (Fabric HLD-authored-configuration-export section 5.2): the lower-case hex
     * SHA-256 of a frozen DCP root contract's {@code signed_contract.canonical_bytes}, the bytes its signature covers. It
     * is never the hash of the frozen file, which also holds the signature: an ECDSA signature differs at every signing,
     * so every emit of one compile, and the same contract signed by another Studio, must still have one hash.
     *
     * @param rootFrozenBytes the bytes of {@code contracts/root.frozen.json}
     * @throws IllegalArgumentException when the bytes are not a frozen contract with signed canonical bytes
     */
    public static String rootContractHash(byte[] rootFrozenBytes) {
        Objects.requireNonNull(rootFrozenBytes, "rootFrozenBytes");
        com.unfurl.dcp.contract.FrozenContractEnvelope envelope;
        try {
            envelope = com.unfurl.dcp.contract.ContractCodec.canonicalMapper()
                    .readValue(rootFrozenBytes, com.unfurl.dcp.contract.FrozenContractEnvelope.class);
        } catch (IOException unreadable) {
            throw new IllegalArgumentException("the root contract is not a frozen DCP contract");
        }
        if (envelope == null || envelope.signedContract() == null || envelope.signedContract().canonicalBytes().length == 0) {
            throw new IllegalArgumentException("the root contract carries no signed canonical bytes");
        }
        return ExportEnvelope.sha256(envelope.signedContract().canonicalBytes());
    }

    /** Checks a manifest against every rule of HLD section 5.4. */
    private static void check(ConfigurationManifest manifest) {
        if (manifest == null) throw invalid("a manifest is required");
        if (manifest.manifestVersion() != ConfigurationManifest.VERSION) {
            throw invalid("manifest_version " + manifest.manifestVersion() + " is not supported; expected "
                    + ConfigurationManifest.VERSION);
        }
        if (manifest.contractHash() == null || !manifest.contractHash().matches("[0-9a-f]{64}")) {
            throw invalid("contract_hash must be 64 lower-case hex digits");
        }
        required(manifest.tenant(), "tenant");
        if (manifest.source() == null) throw invalid("source is required");
        required(manifest.source().deploymentId(), "source.deployment_id");
        required(manifest.source().environment(), "source.environment");
        required(manifest.source().environmentHash(), "source.environment_hash");
        String previous = null;
        Set<String> claims = new HashSet<>();
        List<ConfigurationManifest.Component> components = manifest.components();
        for (int index = 0; index < components.size(); index++) {
            ConfigurationManifest.Component component = components.get(index);
            String at = "components[" + index + "]";
            if (component == null) throw invalid(at + " is required");
            if (!("c" + (index + 1)).equals(component.folder())) throw invalid(at + ".folder must be c" + (index + 1));
            required(component.claimUri(), at + ".claim_uri");
            required(component.claimVersion(), at + ".claim_version");
            if (component.format() == null || !com.unfurl.dcp.claim.AuthoredConfiguration.FORMAT.matcher(component.format()).matches()) {
                throw invalid(at + ".format must match " + com.unfurl.dcp.claim.AuthoredConfiguration.FORMAT.pattern());
            }
            String key = component.claimUri() + "\u0000" + component.claimVersion();
            if (previous != null && previous.compareTo(key) >= 0) {
                throw invalid(at + " is out of order or repeated; components are ordered by claim_uri, then claim_version");
            }
            previous = key;
            claims.add(component.claimUri() + "@" + component.claimVersion());
            files(component.files(), at);
        }
        previous = null;
        for (int index = 0; index < manifest.notExportable().size(); index++) {
            ConfigurationManifest.NotExportable entry = manifest.notExportable().get(index);
            String at = "not_exportable[" + index + "]";
            if (entry == null) throw invalid(at + " is required");
            required(entry.claimUri(), at + ".claim_uri");
            required(entry.claimVersion(), at + ".claim_version");
            if (!ConfigurationManifest.NotExportable.NOT_DECLARED.equals(entry.reason())) {
                throw invalid(at + ".reason must be " + ConfigurationManifest.NotExportable.NOT_DECLARED);
            }
            String key = entry.claimUri() + "\u0000" + entry.claimVersion();
            if (previous != null && previous.compareTo(key) >= 0) throw invalid(at + " is out of order or repeated");
            previous = key;
            if (claims.contains(entry.claimUri() + "@" + entry.claimVersion())) {
                throw invalid(at + " names a component the manifest also exports");
            }
        }
    }

    /** Checks one component's file list: valid paths, sorted, unique, hashes and sizes well formed. */
    private static void files(List<ConfigurationManifest.File> files, String at) {
        if (files.size() > ExportEnvelope.MAX_FILES) throw invalid(at + " lists more than " + ExportEnvelope.MAX_FILES + " files");
        String previous = null;
        for (int index = 0; index < files.size(); index++) {
            ConfigurationManifest.File file = files.get(index);
            String where = at + ".files[" + index + "]";
            if (file == null) throw invalid(where + " is required");
            String violation = ConfigurationPaths.violation(file.path());
            if (violation != null) throw invalid(where + ": " + violation);
            if (previous != null && previous.compareTo(file.path()) >= 0) {
                throw invalid(where + " '" + file.path() + "' is out of order or repeated");
            }
            previous = file.path();
            if (file.sha256() == null || !file.sha256().matches("[0-9a-f]{64}")) {
                throw invalid(where + ".sha256 must be 64 lower-case hex digits");
            }
            if (file.size() < 0) throw invalid(where + ".size must not be negative");
        }
    }

    /** Serializes without checking: callers check first. */
    private static byte[] encode(ConfigurationManifest manifest) {
        try {
            return CANONICAL.writeValueAsBytes(manifest);
        } catch (IOException impossible) {
            throw new IllegalStateException("a manifest cannot be serialized", impossible);
        }
    }

    private static void required(String value, String field) {
        if (value == null || value.isBlank()) throw invalid(field + " is required");
    }

    private static void onlyFields(JsonNode node, Set<String> allowed, String where) {
        node.fieldNames().forEachRemaining(name -> {
            if (!allowed.contains(name)) throw invalid(where + " has an unknown field '" + name + "'");
        });
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) throw invalid("signature." + field + " is required text");
        return value.asText();
    }

    private static String firstLine(String message) {
        if (message == null) return "unreadable";
        int newline = message.indexOf('\n');
        return newline < 0 ? message : message.substring(0, newline);
    }

    private static AuthoredConfigurationException invalid(String detail) {
        return new AuthoredConfigurationException(AuthoredConfigurationException.Code.CONFIGURATION_INVALID, detail);
    }
}
