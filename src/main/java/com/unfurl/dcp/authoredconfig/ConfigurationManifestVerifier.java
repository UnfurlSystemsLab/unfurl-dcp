package com.unfurl.dcp.authoredconfig;

import com.unfurl.dcp.trust.OfflineContractVerifier;
import com.unfurl.dcp.trust.VerificationKeySet;
import com.unfurl.dcp.trust.VerificationResult;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Verifier: proves a delivered configuration export before anything is seeded from it (DCP HLD-C2 A.16; unfurl-fabric
 * HLD-authored-configuration-export, section 9.2, steps 1 to 4). It is the one implementation for every component that
 * declares authored configuration, and its file check ({@link #componentFiles}) is also the check a composer and the
 * emitter apply before delivery.
 *
 * <ol>
 *   <li>The manifest's signature verifies against the component's trust keys with {@link OfflineContractVerifier}, the
 *       verifier its contracts are checked with.</li>
 *   <li>Its {@code contract_hash} is the hash of the root contract the component verified.</li>
 *   <li>The component's own entry is found by claim URI and version; without one there is nothing to seed.</li>
 *   <li>Its folder holds exactly the listed files, each regular (no links), with the pinned size and SHA-256.</li>
 * </ol>
 */
public final class ConfigurationManifestVerifier {
    private final OfflineContractVerifier signatures = new OfflineContractVerifier();

    /**
     * Value Object: a component's verified configuration.
     *
     * @param manifest the verified manifest
     * @param entry    the component's entry
     * @param digest   the entry's bundle digest ({@link ConfigurationManifestCodec#bundleDigest})
     * @param files    the entry's files, by path, in manifest order, with their verified bytes
     */
    public record Verified(ConfigurationManifest manifest, ConfigurationManifest.Component entry, String digest,
                           Map<String, byte[]> files) {
        /** Defensive copy: the file map is read-only. */
        public Verified {
            files = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(files));
        }
    }

    /**
     * Verifies the {@code configuration/} folder of a component's composition part.
     *
     * @param configurationFolder the folder holding {@code manifest.json} and {@code components/c<n>/}
     * @param keys                the trust keys the component verifies its contracts with
     * @param rootContractHash    {@link ConfigurationManifestCodec#rootContractHash} of the verified root contract
     * @param claimUri            the component's claim URI
     * @param claimVersion        the component's claim version
     * @return the component's verified configuration, or empty when the manifest lists no entry for it
     * @throws AuthoredConfigurationException {@code CONFIGURATION_INVALID} when the manifest does not parse,
     *                                        {@code CONFIGURATION_UNVERIFIED} when the signature or a file does not
     *                                        verify, {@code CONFIGURATION_CONTRACT_MISMATCH} for another contract
     */
    public Optional<Verified> verify(Path configurationFolder, VerificationKeySet keys, String rootContractHash,
                                     String claimUri, String claimVersion) {
        Objects.requireNonNull(configurationFolder, "configurationFolder");
        Objects.requireNonNull(keys, "keys");
        Objects.requireNonNull(rootContractHash, "rootContractHash");
        Path manifestFile = configurationFolder.resolve("manifest.json");
        if (!Files.isRegularFile(manifestFile, LinkOption.NOFOLLOW_LINKS)) {
            throw new AuthoredConfigurationException(AuthoredConfigurationException.Code.CONFIGURATION_INVALID,
                    "configuration/manifest.json is missing");
        }
        ConfigurationManifestCodec.Signed signed;
        try {
            signed = ConfigurationManifestCodec.read(Files.readAllBytes(manifestFile));
        } catch (IOException unreadable) {
            throw new AuthoredConfigurationException(AuthoredConfigurationException.Code.CONFIGURATION_INVALID,
                    "configuration/manifest.json is unreadable");
        }
        VerificationResult result = signatures.verify(signed.signature(), keys);
        if (!result.valid()) {
            throw new AuthoredConfigurationException(AuthoredConfigurationException.Code.CONFIGURATION_UNVERIFIED,
                    "the configuration manifest's signature does not verify against the composition's trust keys: "
                            + result.reason());
        }
        ConfigurationManifest manifest = signed.manifest();
        if (!manifest.contractHash().equals(rootContractHash)) {
            throw new AuthoredConfigurationException(AuthoredConfigurationException.Code.CONFIGURATION_CONTRACT_MISMATCH,
                    "the configuration was exported beside root contract " + manifest.contractHash()
                            + ", but this composition's root contract is " + rootContractHash
                            + "; export it again from a deployment of this contract");
        }
        Optional<ConfigurationManifest.Component> entry = manifest.component(claimUri, claimVersion);
        if (entry.isEmpty()) return Optional.empty();
        Map<String, byte[]> files = componentFiles(entry.get(),
                configurationFolder.resolve("components").resolve(entry.get().folder()),
                AuthoredConfigurationException.Code.CONFIGURATION_UNVERIFIED);
        return Optional.of(new Verified(manifest, entry.get(), ConfigurationManifestCodec.bundleDigest(entry.get()), files));
    }

    /**
     * Reads a component's folder and checks it holds exactly its entry's files, each a regular file with the pinned size
     * and SHA-256. A missing folder is an empty one, so an entry without files needs none.
     *
     * @param entry  the component's manifest entry
     * @param folder its folder, {@code components/c<n>}
     * @param code   the code to fail with: {@code CONFIGURATION_UNVERIFIED} for a component, {@code CONFIGURATION_INVALID}
     *               for a composer or emitter checking an export before delivery
     * @return the files by path, in manifest order
     */
    public static Map<String, byte[]> componentFiles(ConfigurationManifest.Component entry, Path folder,
                                                     AuthoredConfigurationException.Code code) {
        Objects.requireNonNull(entry, "entry");
        Objects.requireNonNull(folder, "folder");
        TreeSet<String> present = new TreeSet<>();
        if (Files.exists(folder, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) {
                throw new AuthoredConfigurationException(code, "components/" + entry.folder() + " is not a folder");
            }
            try (Stream<Path> walk = Files.walk(folder)) {
                for (Path file : walk.toList()) {
                    if (file.equals(folder) || Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) continue;
                    String relative = folder.relativize(file).toString().replace('\\', '/');
                    if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                        throw new AuthoredConfigurationException(code, "components/" + entry.folder() + "/" + relative
                                + " is not a regular file");
                    }
                    present.add(relative);
                }
            } catch (IOException unreadable) {
                throw new AuthoredConfigurationException(code, "components/" + entry.folder() + " is unreadable");
            }
        }
        Map<String, byte[]> files = new LinkedHashMap<>();
        for (ConfigurationManifest.File pinned : entry.files()) {
            if (!present.remove(pinned.path())) {
                throw new AuthoredConfigurationException(code, "components/" + entry.folder() + "/" + pinned.path()
                        + " is listed in the manifest but missing");
            }
            byte[] bytes;
            try {
                bytes = Files.readAllBytes(folder.resolve(pinned.path()));
            } catch (IOException unreadable) {
                throw new AuthoredConfigurationException(code, "components/" + entry.folder() + "/" + pinned.path()
                        + " is unreadable");
            }
            if (bytes.length != pinned.size() || !ExportEnvelope.sha256(bytes).equals(pinned.sha256())) {
                throw new AuthoredConfigurationException(code, "components/" + entry.folder() + "/" + pinned.path()
                        + " does not match its pinned size and sha256");
            }
            files.put(pinned.path(), bytes);
        }
        if (!present.isEmpty()) {
            throw new AuthoredConfigurationException(code, "components/" + entry.folder() + " holds files the manifest "
                    + "does not list: " + String.join(", ", List.copyOf(present)));
        }
        return files;
    }
}
