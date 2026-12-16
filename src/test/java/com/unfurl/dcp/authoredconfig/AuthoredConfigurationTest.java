package com.unfurl.dcp.authoredconfig;

import com.unfurl.dcp.testing.CryptoFixtures;
import com.unfurl.dcp.trust.VerificationKeySet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Authored configuration's shared rules (DCP HLD-C2 A.16; unfurl-fabric HLD-authored-configuration-export): the export
 * envelope (5.1), the manifest's canonical bytes and signed file (5.3, 5.4), the verifier a component runs before it
 * seeds (9.2 steps 1-4) and the seed decision table (9.2 step 5).
 */
class AuthoredConfigurationTest {
    private static final String TENANT = "acme";
    private static final String FORMAT = "foundry-authored@1";
    private static final String ROOT = "a".repeat(64);
    private static final KeyPair KEYS = CryptoFixtures.keyPair();

    @TempDir
    Path folder;

    // ------------------------------------------------------------------------------------------------- envelope (5.1)

    @Test
    void parsesAValidEnvelopeAndRoundTripsIt() {
        ExportEnvelope built = ExportEnvelope.of(FORMAT, TENANT, files("agents/a.json", "{\"a\":1}", "compositions/c.json", "{}"));
        ExportEnvelope parsed = ExportEnvelope.parse(built.encode(), FORMAT, TENANT);

        assertThat(parsed.files()).extracting(ExportEnvelope.File::path).containsExactly("agents/a.json", "compositions/c.json");
        assertThat(new String(parsed.files().getFirst().bytes(), StandardCharsets.UTF_8)).isEqualTo("{\"a\":1}");
        assertThat(ExportEnvelope.parse(ExportEnvelope.of(FORMAT, TENANT, Map.of()).encode(), FORMAT, TENANT).files()).isEmpty();
    }

    @Test
    void refusesEveryBrokenEnvelopeRuleNamingItWithoutContent() {
        String sha = ExportEnvelope.sha256("secret-looking".getBytes(StandardCharsets.UTF_8));
        String good = "{\"path\":\"a.json\",\"sha256\":\"" + sha
                + "\",\"content_base64\":\"" + Base64.getEncoder().encodeToString("secret-looking".getBytes(StandardCharsets.UTF_8)) + "\"}";
        Map<String, String> cases = new LinkedHashMap<>();
        cases.put("not json", "not JSON");
        cases.put("{\"format\":\"other@1\",\"tenant\":\"acme\",\"files\":[]}", "is not the claim's format");
        cases.put("{\"format\":\"" + FORMAT + "\",\"tenant\":\"other\",\"files\":[]}", "is not the tenant");
        cases.put("{\"format\":\"" + FORMAT + "\",\"tenant\":\"acme\",\"files\":[],\"x\":1}", "unknown field 'x'");
        cases.put("{\"format\":\"" + FORMAT + "\",\"tenant\":\"acme\",\"files\":[" + good + "," + good + "]}", "a duplicate");
        cases.put("{\"format\":\"" + FORMAT + "\",\"tenant\":\"acme\",\"files\":[" + good.replace("a.json", "secrets/a.json") + "]}", "secrets");
        cases.put("{\"format\":\"" + FORMAT + "\",\"tenant\":\"acme\",\"files\":[" + good.replace("a.json", "../a.json") + "]}", "must be relative");
        cases.put("{\"format\":\"" + FORMAT + "\",\"tenant\":\"acme\",\"files\":[" + good.replace(sha, "0".repeat(64)) + "]}", "does not match its sha256");
        cases.forEach((body, expected) -> assertThatThrownBy(() -> ExportEnvelope.parse(body.getBytes(StandardCharsets.UTF_8), FORMAT, TENANT))
                .as(body)
                .isInstanceOfSatisfying(AuthoredConfigurationException.class, failure -> {
                    assertThat(failure.code()).isEqualTo(AuthoredConfigurationException.Code.CONFIGURATION_EXPORT_INVALID);
                    assertThat(failure.detail()).contains(expected).doesNotContain("secret-looking");
                }));
        assertThatThrownBy(() -> ExportEnvelope.parse(new byte[ExportEnvelope.MAX_BYTES + 1], FORMAT, TENANT))
                .isInstanceOfSatisfying(AuthoredConfigurationException.class, failure ->
                        assertThat(failure.code()).isEqualTo(AuthoredConfigurationException.Code.CONFIGURATION_EXPORT_TOO_LARGE));
    }

    // ------------------------------------------------------------------------------------------------ manifest (5.3-5.4)

    @Test
    void writesCanonicalSortedBytesThatTheSignatureCoversAndReadsThemBack() {
        ConfigurationManifest manifest = manifest(component("c1", "urn:unfurl:foundry", Map.of("agents/a.json", "{}")));
        byte[] canonical = ConfigurationManifestCodec.canonicalBytes(manifest);
        String text = new String(canonical, StandardCharsets.UTF_8);

        assertThat(text).startsWith("{\"components\":[").contains("\"contract_hash\":\"" + ROOT + "\"")
                .doesNotContain(" ").doesNotContain("\n");
        assertThat(ConfigurationManifestCodec.canonicalBytes(manifest)).isEqualTo(canonical);

        byte[] file = ConfigurationManifestCodec.write(ConfigurationManifestCodec.sign(manifest,
                CryptoFixtures.signer(KEYS), CryptoFixtures.signingKeyRef()));
        ConfigurationManifestCodec.Signed read = ConfigurationManifestCodec.read(file);
        assertThat(read.manifest()).isEqualTo(manifest);
        assertThat(read.signature().canonicalBytes()).isEqualTo(canonical);
        assertThat(ConfigurationManifestCodec.write(read)).isEqualTo(file);
    }

    @Test
    void refusesAnUnsignedOrUnknownFieldOrOutOfOrderManifest() {
        ConfigurationManifest manifest = manifest(component("c1", "urn:unfurl:foundry", Map.of()));
        String file = new String(ConfigurationManifestCodec.write(ConfigurationManifestCodec.sign(manifest,
                CryptoFixtures.signer(KEYS), CryptoFixtures.signingKeyRef())), StandardCharsets.UTF_8);
        String unsigned = file.substring(0, file.indexOf(",\"signature\"")) + "}";
        String unknown = file.replace("\"tenant\":\"acme\"", "\"tenant\":\"acme\",\"extra\":1");

        assertThatThrownBy(() -> ConfigurationManifestCodec.read(unsigned.getBytes(StandardCharsets.UTF_8)))
                .hasMessageContaining("always signed");
        assertThatThrownBy(() -> ConfigurationManifestCodec.read(unknown.getBytes(StandardCharsets.UTF_8)))
                .hasMessageContaining("manifest schema");
        assertThatThrownBy(() -> ConfigurationManifestCodec.canonicalBytes(manifest(
                component("c1", "urn:unfurl:z", Map.of()), component("c2", "urn:unfurl:a", Map.of()))))
                .hasMessageContaining("out of order");
        assertThatThrownBy(() -> ConfigurationManifestCodec.canonicalBytes(manifest(component("c2", "urn:unfurl:a", Map.of()))))
                .hasMessageContaining("folder must be c1");
    }

    @Test
    void theBundleDigestDependsOnTheEntryNotOnWhereItWasRead() {
        ConfigurationManifest.Component entry = component("c1", "urn:unfurl:foundry", Map.of("agents/a.json", "{}"));
        ConfigurationManifest.Component changed = component("c1", "urn:unfurl:foundry", Map.of("agents/a.json", "{\"x\":1}"));

        assertThat(ConfigurationManifestCodec.bundleDigest(entry)).isEqualTo(ConfigurationManifestCodec.bundleDigest(
                component("c1", "urn:unfurl:foundry", Map.of("agents/a.json", "{}")))).matches("[0-9a-f]{64}");
        assertThat(ConfigurationManifestCodec.bundleDigest(entry)).isNotEqualTo(ConfigurationManifestCodec.bundleDigest(changed));
    }

    /**
     * The root contract hash is the contract's, not the frozen file's: two signings with a randomized signature (as ECDSA
     * is) give two files and one hash, the SHA-256 of the bytes the signature covers; another contract has another hash;
     * bytes that are not a frozen contract are refused.
     */
    @Test
    void theRootContractHashIsTheSignedContractNotTheFile() throws Exception {
        java.security.SecureRandom random = new java.security.SecureRandom();
        com.unfurl.dcp.trust.ContractSigner randomized = (bytes, ref) -> {
            byte[] signature = new byte[64];
            random.nextBytes(signature);
            return new com.unfurl.dcp.trust.SignedContract(bytes, signature, "SHA256withECDSA", ref.keyId());
        };
        var freezer = new com.unfurl.dcp.contract.ContractFreezer(CryptoFixtures.signingKeyRef());
        var contract = com.unfurl.dcp.testing.Fixtures.validContract();
        byte[] first = freezer.freeze(contract, randomized).canonicalBytes();
        byte[] second = freezer.freeze(contract, randomized).canonicalBytes();

        assertThat(first).isNotEqualTo(second);
        assertThat(ConfigurationManifestCodec.rootContractHash(first)).isEqualTo(ConfigurationManifestCodec.rootContractHash(second))
                .isEqualTo(ExportEnvelope.sha256(com.unfurl.dcp.contract.ContractCodec.canonicalMapper().writeValueAsBytes(contract)));
        var changed = new com.unfurl.dcp.contract.CompositionContract(contract.contractId(), "2.0.0", contract.parties(),
                contract.binding(), contract.dataMapping(), contract.transport(), contract.expectations(), contract.provenance(),
                contract.trust(), contract.invalidation(), contract.metadata());
        var other = freezer.freeze(changed, randomized).canonicalBytes();
        assertThat(ConfigurationManifestCodec.rootContractHash(other)).isNotEqualTo(ConfigurationManifestCodec.rootContractHash(first));
        assertThatThrownBy(() -> ConfigurationManifestCodec.rootContractHash("x".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // -------------------------------------------------------------------------------------------------- verifier (9.2)

    @Test
    void verifiesTheComponentsOwnFilesAndFindsNoEntryForAnother() throws Exception {
        Map<String, String> files = Map.of("agents/a.json", "{\"a\":1}");
        deliver(manifest(component("c1", "urn:unfurl:foundry", files)), Map.of("c1", files), KEYS);

        Optional<ConfigurationManifestVerifier.Verified> verified = new ConfigurationManifestVerifier()
                .verify(folder, keys(KEYS), ROOT, "urn:unfurl:foundry", "1.0.0");
        assertThat(verified).isPresent();
        assertThat(verified.get().files()).containsOnlyKeys("agents/a.json");
        assertThat(verified.get().digest()).isEqualTo(ConfigurationManifestCodec.bundleDigest(verified.get().entry()));
        assertThat(new ConfigurationManifestVerifier().verify(folder, keys(KEYS), ROOT, "urn:unfurl:flow", "1.0.0")).isEmpty();
    }

    @Test
    void refusesAnotherSignerAnotherContractAndChangedMissingOrExtraFiles() throws Exception {
        Map<String, String> files = Map.of("agents/a.json", "{\"a\":1}");
        ConfigurationManifest manifest = manifest(component("c1", "urn:unfurl:foundry", files));

        deliver(manifest, Map.of("c1", files), CryptoFixtures.keyPair());
        assertCode(AuthoredConfigurationException.Code.CONFIGURATION_UNVERIFIED, "signature");

        deliver(manifest, Map.of("c1", files), KEYS);
        assertThatThrownBy(() -> new ConfigurationManifestVerifier().verify(folder, keys(KEYS), "b".repeat(64), "urn:unfurl:foundry", "1.0.0"))
                .isInstanceOfSatisfying(AuthoredConfigurationException.class, failure ->
                        assertThat(failure.code()).isEqualTo(AuthoredConfigurationException.Code.CONFIGURATION_CONTRACT_MISMATCH));

        deliver(manifest, Map.of("c1", Map.of("agents/a.json", "{\"a\":2}")), KEYS);
        assertCode(AuthoredConfigurationException.Code.CONFIGURATION_UNVERIFIED, "does not match");

        deliver(manifest, Map.of("c1", Map.of()), KEYS);
        assertCode(AuthoredConfigurationException.Code.CONFIGURATION_UNVERIFIED, "missing");

        deliver(manifest, Map.of("c1", Map.of("agents/a.json", "{\"a\":1}", "agents/b.json", "{}")), KEYS);
        assertCode(AuthoredConfigurationException.Code.CONFIGURATION_UNVERIFIED, "does not list: agents/b.json");
    }

    // ----------------------------------------------------------------------------------------------- seed table (9.2)

    @Test
    void decidesEverySeedCase() {
        String digest = "d".repeat(64);
        String other = "e".repeat(64);
        assertThat(SeedPolicy.decide(Optional.empty(), false, digest)).isEqualTo(SeedPolicy.Decision.APPLY);
        assertThat(SeedPolicy.decide(Optional.empty(), true, digest)).isEqualTo(SeedPolicy.Decision.NOT_APPLIED_STORE_NOT_EMPTY);
        assertThat(SeedPolicy.decide(record(SeedPolicy.Phase.IN_PROGRESS, digest), true, digest)).isEqualTo(SeedPolicy.Decision.RESUME);
        assertThat(SeedPolicy.decide(record(SeedPolicy.Phase.APPLIED, digest), true, digest)).isEqualTo(SeedPolicy.Decision.ALREADY_APPLIED);
        assertThat(SeedPolicy.decide(record(SeedPolicy.Phase.APPLIED, other), false, digest)).isEqualTo(SeedPolicy.Decision.NOT_APPLIED_STORE_NOT_EMPTY);
        assertThatThrownBy(() -> SeedPolicy.decide(record(SeedPolicy.Phase.IN_PROGRESS, other), false, digest))
                .isInstanceOfSatisfying(AuthoredConfigurationException.class, failure -> {
                    assertThat(failure.code()).isEqualTo(AuthoredConfigurationException.Code.CONFIGURATION_SEED_INCOMPLETE);
                    assertThat(failure.detail()).contains(digest).contains(other);
                });
    }

    // ------------------------------------------------------------------------------------------------------- helpers

    private void assertCode(AuthoredConfigurationException.Code code, String detail) {
        assertThatThrownBy(() -> new ConfigurationManifestVerifier().verify(folder, keys(KEYS), ROOT, "urn:unfurl:foundry", "1.0.0"))
                .isInstanceOfSatisfying(AuthoredConfigurationException.class, failure -> {
                    assertThat(failure.code()).isEqualTo(code);
                    assertThat(failure.detail()).contains(detail);
                });
    }

    /** Writes a delivered configuration folder: the signed manifest and each component's files. */
    private void deliver(ConfigurationManifest manifest, Map<String, Map<String, String>> components, KeyPair signer) throws Exception {
        try (var walk = Files.walk(folder)) {
            walk.sorted(java.util.Comparator.reverseOrder()).filter(path -> !path.equals(folder)).forEach(path -> path.toFile().delete());
        }
        Files.write(folder.resolve("manifest.json"), ConfigurationManifestCodec.write(ConfigurationManifestCodec.sign(manifest,
                CryptoFixtures.signer(signer), CryptoFixtures.signingKeyRef())));
        for (var component : components.entrySet()) {
            for (var file : component.getValue().entrySet()) {
                Path target = folder.resolve("components").resolve(component.getKey()).resolve(file.getKey());
                Files.createDirectories(target.getParent());
                Files.writeString(target, file.getValue());
            }
        }
    }

    private static VerificationKeySet keys(KeyPair pair) {
        return CryptoFixtures.keySet(pair);
    }

    private static Optional<SeedPolicy.Record> record(SeedPolicy.Phase phase, String digest) {
        return Optional.of(new SeedPolicy.Record(phase, digest));
    }

    private static ConfigurationManifest manifest(ConfigurationManifest.Component... components) {
        return new ConfigurationManifest(ConfigurationManifest.VERSION, ROOT, TENANT,
                new ConfigurationManifest.Source("deployment-1", "local", "f".repeat(64)), List.of(components),
                List.of(new ConfigurationManifest.NotExportable("urn:unfurl:flow", "1.0.0", ConfigurationManifest.NotExportable.NOT_DECLARED)));
    }

    private static ConfigurationManifest.Component component(String folder, String uri, Map<String, String> files) {
        List<ConfigurationManifest.File> pinned = files.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(file -> {
                    byte[] bytes = file.getValue().getBytes(StandardCharsets.UTF_8);
                    return new ConfigurationManifest.File(file.getKey(), ExportEnvelope.sha256(bytes), bytes.length);
                }).toList();
        return new ConfigurationManifest.Component(folder, uri, "1.0.0", FORMAT, pinned);
    }

    private static Map<String, byte[]> files(String... pathsAndContents) {
        Map<String, byte[]> files = new LinkedHashMap<>();
        for (int index = 0; index < pathsAndContents.length; index += 2) {
            files.put(pathsAndContents[index], pathsAndContents[index + 1].getBytes(StandardCharsets.UTF_8));
        }
        return files;
    }
}
