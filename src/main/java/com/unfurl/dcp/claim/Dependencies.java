package com.unfurl.dcp.claim;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Value Object: what a component depends on, as dependency URIs ({@code <capability>@<version>[?<qualifiers>]}),
 * split by whether the component can work without them (HLD-C v0.2 §3.4).
 *
 * <p>{@code needs} are required: a composition that selects the component and leaves one unsatisfied is invalid.
 * {@code optional} dependencies are used when the composition provides them and their absence is accepted; a provided
 * optional dependency is an ordinary dependency edge. {@link ClaimValidator} rejects a capability listed in both.
 *
 * <p>{@code optional} is left out of serialization when empty, so a claim without optional dependencies keeps the
 * canonical bytes, and therefore the claim hash, it had before the field existed. Both lists are copied and never null.
 *
 * @param needs    required dependency URIs.
 * @param optional optional dependency URIs.
 */
public record Dependencies(
        List<String> needs,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> optional
) {
    /** Canonical constructor: defensive, null-safe copies. */
    public Dependencies {
        needs = needs == null ? List.of() : List.copyOf(needs);
        optional = optional == null ? List.of() : List.copyOf(optional);
    }

    /** Convenience constructor: required dependencies only. */
    public Dependencies(List<String> needs) {
        this(needs, List.of());
    }

    /** The qualifier that limits a dependency to some deployment shapes (DCP HLD-C2 A.5.1). */
    public static final String DEPLOYMENT_SHAPE = "deployment_shape";

    /**
     * Parser: the capability name of a dependency URI, the text before any {@code @version} or {@code ?qualifiers}.
     *
     * @param dependency a dependency URI.
     * @return the trimmed capability name, or null when the URI is null or names no capability.
     */
    public static String capabilityOf(String dependency) {
        if (dependency == null) {
            return null;
        }
        String name = dependency;
        int query = name.indexOf('?');
        if (query >= 0) {
            name = name.substring(0, query);
        }
        int version = name.indexOf('@');
        if (version >= 0) {
            name = name.substring(0, version);
        }
        name = name.trim();
        return name.isEmpty() ? null : name;
    }

    /**
     * Parser: the {@code owner=} qualifier of a dependency URI, which says who binds the dependency when it is not a
     * peer component in the composition (HLD-C v0.2 §3.4). The single definition shared by composers (which skip
     * externally owned needs when matching peers) and in-process hosts (which must cover {@code owner=host} needs).
     *
     * <p>The first {@code owner=} parameter in the {@code ?}-separated, {@code &}-delimited qualifiers wins; its value is
     * trimmed. Examples: {@code host.config@v1?owner=host} gives {@code host}; {@code agent.run@^0.1} gives the empty
     * string.
     *
     * @param dependency a dependency URI, possibly null
     * @return the owner, or the empty string when the URI is blank or carries no owner qualifier
     */
    public static String ownerOf(String dependency) {
        return qualifierOf(dependency, "owner").orElse("");
    }

    /**
     * Parser: the value of one qualifier of a dependency URI (DCP HLD-C2 A.5.1), the single reading every qualifier
     * parser here shares. The first {@code key=} parameter in the {@code ?}-separated, {@code &}-delimited qualifiers
     * wins; its value is trimmed. A key present with an empty value gives an empty string, so a caller can tell
     * "written empty" from "absent".
     *
     * @param dependency a dependency URI, possibly null
     * @param key        the qualifier key, without {@code =}
     * @return the trimmed value, or empty when the URI is blank or has no such qualifier
     */
    public static Optional<String> qualifierOf(String dependency, String key) {
        if (dependency == null || dependency.isBlank() || key == null || key.isEmpty()) {
            return Optional.empty();
        }
        int query = dependency.indexOf('?');
        if (query < 0 || query == dependency.length() - 1) {
            return Optional.empty();
        }
        String prefix = key + "=";
        for (String part : dependency.substring(query + 1).split("&")) {
            if (part.startsWith(prefix)) {
                return Optional.of(part.substring(prefix.length()).trim());
            }
        }
        return Optional.empty();
    }

    /**
     * Parser: the deployment shapes a dependency is limited to, from its {@code deployment_shape} qualifier (DCP HLD-C2
     * A.5.1), in written order with each item trimmed. An empty list means the dependency applies in every shape.
     * Items are returned as written, empty ones included, so {@link ClaimValidator} can report malformed values; a
     * validated claim holds only well-formed, distinct names.
     *
     * <p>Example: {@code object-storage@v1?owner=customer-storage&deployment_shape=CONTAINERIZED_SERVICE} gives
     * {@code [CONTAINERIZED_SERVICE]}.
     *
     * @param dependency a dependency URI, possibly null
     * @return the listed shapes, or an empty list when the qualifier is absent
     */
    public static List<String> deploymentShapesOf(String dependency) {
        Optional<String> value = qualifierOf(dependency, DEPLOYMENT_SHAPE);
        if (value.isEmpty()) {
            return List.of();
        }
        List<String> shapes = new ArrayList<>();
        for (String item : value.get().split(",", -1)) {
            shapes.add(item.trim());
        }
        return List.copyOf(shapes);
    }

    /**
     * Rule: whether a dependency applies to a component deployed in {@code shape} (DCP HLD-C2 A.5.1). A dependency
     * without a {@code deployment_shape} qualifier applies in every shape; otherwise only in the listed ones. Callers pass
     * the shape the signed binding plan resolved for the component.
     *
     * @param dependency a dependency URI, possibly null
     * @param shape      the component's resolved deployment shape name, e.g. {@code CONTAINERIZED_SERVICE}
     * @return true when the dependency applies in that shape
     */
    public static boolean appliesInShape(String dependency, String shape) {
        List<String> shapes = deploymentShapesOf(dependency);
        return shapes.isEmpty() || shapes.contains(shape);
    }

    /**
     * Rule: whether a dependency is bound outside the peer-component graph, so a composer must not require a selected
     * component to offer it. Owners {@code host}, {@code fabric}, {@code customer-controlled} and any
     * {@code customer-*} owner are external; no owner, or any other owner, is a peer dependency.
     *
     * @param dependency a dependency URI, possibly null
     * @return true when {@link #ownerOf} names an external owner
     */
    public static boolean isExternallyOwned(String dependency) {
        String owner = ownerOf(dependency);
        return "host".equals(owner)
                || "fabric".equals(owner)
                || "customer-controlled".equals(owner)
                || owner.startsWith("customer-");
    }
}
