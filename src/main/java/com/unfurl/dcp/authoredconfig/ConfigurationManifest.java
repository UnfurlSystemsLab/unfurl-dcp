package com.unfurl.dcp.authoredconfig;

import java.util.List;

/**
 * Value Object: the manifest of a configuration export (unfurl-fabric HLD-authored-configuration-export, section 5.4).
 * It pins every exported file by SHA-256, the root contract the configuration was read beside, and the components that
 * could not be exported. {@link ConfigurationManifestCodec} gives its canonical bytes, which a signature covers.
 *
 * @param manifestVersion the manifest format version; 1
 * @param contractHash    the lower-case hex SHA-256 of the canonical bytes of the source deployment's DCP root contract
 * @param tenant          the tenant the configuration belongs to, and is seeded for
 * @param source          where the configuration was read
 * @param components      the exported components, ordered by claim URI then claim version, folders {@code c1}, {@code c2}...
 * @param notExportable   the deployment's components whose claims do not declare authored configuration, same order
 */
public record ConfigurationManifest(int manifestVersion, String contractHash, String tenant, Source source,
                                    List<Component> components, List<NotExportable> notExportable) {
    /** The only manifest version. */
    public static final int VERSION = 1;

    /** Defensive copies of the lists. */
    public ConfigurationManifest {
        components = components == null ? List.of() : List.copyOf(components);
        notExportable = notExportable == null ? List.of() : List.copyOf(notExportable);
    }

    /**
     * Value Object: where a configuration export was read.
     *
     * @param deploymentId    the source deployment's id
     * @param environment     the source environment's name
     * @param environmentHash the source environment's hash at that deployment
     */
    public record Source(String deploymentId, String environment, String environmentHash) { }

    /**
     * Value Object: one exported component and its files.
     *
     * @param folder       the component's folder in the export, {@code c<n>}
     * @param claimUri     the component's claim URI
     * @param claimVersion the component's claim version
     * @param format       the format its claim declares
     * @param files        its files, sorted by path
     */
    public record Component(String folder, String claimUri, String claimVersion, String format, List<File> files) {
        /** Defensive copy of the files. */
        public Component {
            files = files == null ? List.of() : List.copyOf(files);
        }
    }

    /**
     * Value Object: one pinned file.
     *
     * @param path   its path within the component's folder
     * @param sha256 the lower-case hex SHA-256 of its bytes
     * @param size   its size in bytes
     */
    public record File(String path, String sha256, long size) { }

    /**
     * Value Object: a component of the source deployment that was not exported.
     *
     * @param claimUri     its claim URI
     * @param claimVersion its claim version
     * @param reason       why: {@code NOT_DECLARED}, its claim declares no authored configuration
     */
    public record NotExportable(String claimUri, String claimVersion, String reason) {
        /** The only reason: the claim does not declare DCP HLD-C2 A.16. */
        public static final String NOT_DECLARED = "NOT_DECLARED";
    }

    /** The component entry for a claim, if the manifest lists one. */
    public java.util.Optional<Component> component(String claimUri, String claimVersion) {
        return components.stream()
                .filter(component -> component.claimUri().equals(claimUri) && component.claimVersion().equals(claimVersion))
                .findFirst();
    }
}
