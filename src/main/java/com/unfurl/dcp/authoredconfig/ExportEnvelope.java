package com.unfurl.dcp.authoredconfig;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Value Object: a component's export envelope (DCP HLD-C2 A.16; unfurl-fabric HLD-authored-configuration-export, section
 * 5.1), parsed and checked. {@link #parse} is a strict Factory that applies every rule of section 5.1, so an instance
 * always holds valid, hash-verified files; the composer never parses a file's content.
 *
 * <p>Wire form: {@code {"format", "tenant", "files": [{"path", "sha256", "content_base64"}]}}. {@link #encode} writes it,
 * for components that serve the envelope.
 *
 * @param format the component's format name, equal to its claim's {@code authored_configuration.format}
 * @param tenant the tenant the configuration belongs to
 * @param files  the files, sorted by path in code-unit order, with their decoded bytes
 */
public record ExportEnvelope(String format, String tenant, List<File> files) {
    /** The largest envelope accepted, in bytes: the bound of a runtime input archive. */
    public static final int MAX_BYTES = 16 * 1024 * 1024;
    /** The most files one envelope may hold. */
    public static final int MAX_FILES = 5000;
    private static final Set<String> FIELDS = Set.of("format", "tenant", "files");
    private static final Set<String> FILE_FIELDS = Set.of("path", "sha256", "content_base64");
    private static final ObjectMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .build();

    /**
     * Value Object: one file of an envelope.
     *
     * @param path   its relative path ({@link ConfigurationPaths})
     * @param sha256 the lower-case hex SHA-256 of {@code bytes}
     * @param bytes  the decoded content
     */
    public record File(String path, String sha256, byte[] bytes) {
        /** Defensive copy: an envelope is immutable. */
        public File {
            bytes = bytes == null ? new byte[0] : bytes.clone();
        }

        @Override
        public byte[] bytes() {
            return bytes.clone();
        }
    }

    /** Defensive copy of the file list. */
    public ExportEnvelope {
        files = files == null ? List.of() : List.copyOf(files);
    }

    /**
     * Parses and checks an envelope a component answered.
     *
     * @param body           the response body
     * @param expectedFormat the declaring claim's format
     * @param expectedTenant the tenant the request was made for
     * @return the checked envelope
     * @throws AuthoredConfigurationException {@code CONFIGURATION_EXPORT_TOO_LARGE} over the bounds, or
     *                                        {@code CONFIGURATION_EXPORT_INVALID} naming the first broken rule
     */
    public static ExportEnvelope parse(byte[] body, String expectedFormat, String expectedTenant) {
        Objects.requireNonNull(expectedFormat, "expectedFormat");
        Objects.requireNonNull(expectedTenant, "expectedTenant");
        if (body == null) throw invalid("the envelope is empty");
        if (body.length > MAX_BYTES) {
            throw new AuthoredConfigurationException(AuthoredConfigurationException.Code.CONFIGURATION_EXPORT_TOO_LARGE,
                    "the envelope is " + body.length + " bytes; at most " + MAX_BYTES + " are accepted");
        }
        JsonNode root;
        try {
            root = JSON.readTree(body);
        } catch (IOException malformed) {
            throw invalid("the envelope is not JSON");
        }
        if (root == null || !root.isObject()) throw invalid("the envelope must be a JSON object");
        onlyFields(root, FIELDS, "the envelope");
        String format = text(root, "format", "the envelope");
        if (!format.equals(expectedFormat)) {
            throw invalid("format '" + format + "' is not the claim's format '" + expectedFormat + "'");
        }
        String tenant = text(root, "tenant", "the envelope");
        if (!tenant.equals(expectedTenant)) {
            throw invalid("tenant '" + tenant + "' is not the tenant the configuration was requested for");
        }
        JsonNode list = root.get("files");
        if (list == null || !list.isArray()) throw invalid("files must be an array");
        if (list.size() > MAX_FILES) {
            throw new AuthoredConfigurationException(AuthoredConfigurationException.Code.CONFIGURATION_EXPORT_TOO_LARGE,
                    "the envelope holds " + list.size() + " files; at most " + MAX_FILES + " are accepted");
        }
        List<File> files = new ArrayList<>(list.size());
        String previous = null;
        for (int index = 0; index < list.size(); index++) {
            JsonNode entry = list.get(index);
            String at = "files[" + index + "]";
            if (!entry.isObject()) throw invalid(at + " must be an object");
            onlyFields(entry, FILE_FIELDS, at);
            String path = text(entry, "path", at);
            String violation = ConfigurationPaths.violation(path);
            if (violation != null) throw invalid(at + ": " + violation);
            if (previous != null && previous.compareTo(path) >= 0) {
                throw invalid(at + " '" + path + "' is " + (previous.equals(path) ? "a duplicate" : "out of order")
                        + "; files are sorted by path in code-unit order");
            }
            previous = path;
            String sha256 = text(entry, "sha256", at);
            if (!sha256.matches("[0-9a-f]{64}")) throw invalid(at + ".sha256 must be 64 lower-case hex digits");
            byte[] bytes;
            try {
                bytes = Base64.getDecoder().decode(text(entry, "content_base64", at));
            } catch (IllegalArgumentException malformed) {
                throw invalid(at + ".content_base64 is not base64");
            }
            if (!sha256(bytes).equals(sha256)) throw invalid(at + " '" + path + "' does not match its sha256");
            files.add(new File(path, sha256, bytes));
        }
        return new ExportEnvelope(format, tenant, files);
    }

    /**
     * Writes an envelope in its wire form, for a component that serves it. Files are written in the order given, which
     * must already be the code-unit order of their paths; this is checked, so a component cannot serve an envelope its
     * composer would refuse.
     *
     * @return the JSON bytes
     */
    public byte[] encode() {
        String previous = null;
        for (File file : files) {
            String violation = ConfigurationPaths.violation(file.path());
            if (violation != null) throw new IllegalArgumentException(violation);
            if (previous != null && previous.compareTo(file.path()) >= 0) {
                throw new IllegalArgumentException("files must be sorted by path, without duplicates: " + file.path());
            }
            previous = file.path();
        }
        var root = JSON.createObjectNode();
        root.put("format", format);
        root.put("tenant", tenant);
        var array = root.putArray("files");
        for (File file : files) {
            array.addObject().put("path", file.path()).put("sha256", sha256(file.bytes()))
                    .put("content_base64", Base64.getEncoder().encodeToString(file.bytes()));
        }
        try {
            return JSON.writeValueAsBytes(root);
        } catch (IOException impossible) {
            throw new IllegalStateException("an envelope cannot be serialized", impossible);
        }
    }

    /**
     * Builds an envelope from files a component holds, computing each hash and sorting by path.
     *
     * @param format the component's format
     * @param tenant the tenant
     * @param files  path to bytes
     * @return the envelope
     */
    public static ExportEnvelope of(String format, String tenant, java.util.Map<String, byte[]> files) {
        List<File> sorted = files.entrySet().stream()
                .sorted(java.util.Map.Entry.comparingByKey())
                .map(entry -> new File(entry.getKey(), sha256(entry.getValue()), entry.getValue()))
                .toList();
        return new ExportEnvelope(format, tenant, sorted);
    }

    /** The lower-case hex SHA-256 of some bytes. */
    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 is unavailable", unavailable);
        }
    }

    /** Refuses any field outside {@code allowed}, so nothing a composer does not understand is carried along. */
    private static void onlyFields(JsonNode node, Set<String> allowed, String where) {
        Iterator<String> names = node.fieldNames();
        while (names.hasNext()) {
            String name = names.next();
            if (!allowed.contains(name)) throw invalid(where + " has an unknown field '" + name + "'");
        }
    }

    /** A required, non-blank text field. */
    private static String text(JsonNode node, String field, String where) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw invalid(where + "." + field + " is required text");
        }
        return value.asText();
    }

    private static AuthoredConfigurationException invalid(String detail) {
        return new AuthoredConfigurationException(AuthoredConfigurationException.Code.CONFIGURATION_EXPORT_INVALID, detail);
    }
}
