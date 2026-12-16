package com.unfurl.dcp.authoredconfig;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Specification: the path rule for authored configuration files (unfurl-fabric HLD-authored-configuration-export, section
 * 5.1). One rule serves the export envelope, the manifest and the delivered folder, so a path accepted at export is
 * accepted everywhere after it.
 *
 * <p>A path is relative and made of {@code /}-separated segments matching {@code [A-Za-z0-9._-]+} (the entry-name rule of
 * a runtime input, which an export becomes), none of them
 * {@code .} or {@code ..}, and none named {@code secrets} in any letter case: that folder name is the platform's
 * secret-mount convention, and no runtime input may hold a file under it (unfurl-deployment D-SEQ). At most 32 segments
 * and 512 characters.
 */
public final class ConfigurationPaths {
    /** Most characters in one path. */
    public static final int MAX_LENGTH = 512;
    /** Most segments in one path. */
    public static final int MAX_SEGMENTS = 32;
    private static final Pattern SEGMENT = Pattern.compile("[A-Za-z0-9._-]+");

    /** Utility class: static rule only. */
    private ConfigurationPaths() { }

    /**
     * The rule a path breaks, if any.
     *
     * @param path the candidate path
     * @return a message naming the rule and the path, or {@code null} when the path is acceptable
     */
    public static String violation(String path) {
        if (path == null || path.isEmpty()) return "a file path is required";
        if (path.length() > MAX_LENGTH) return "path is longer than " + MAX_LENGTH + " characters: " + abbreviate(path);
        String[] segments = path.split("/", -1);
        if (segments.length > MAX_SEGMENTS) return "path has more than " + MAX_SEGMENTS + " segments: " + path;
        for (String segment : segments) {
            if (segment.isEmpty() || !SEGMENT.matcher(segment).matches() || segment.equals(".") || segment.equals("..")) {
                return "path '" + path + "' must be relative, with segments matching " + SEGMENT.pattern()
                        + " and none '.' or '..'";
            }
            if (segment.toLowerCase(Locale.ROOT).equals("secrets")) {
                return "path '" + path + "' is inside a folder named secrets; authored configuration never holds secrets";
            }
        }
        return null;
    }

    /** The first characters of an over-long path, so a report stays bounded. */
    private static String abbreviate(String path) {
        return path.substring(0, 64) + "...";
    }
}
