package com.unfurl.dcp.runtimebinding;

import com.unfurl.dcp.contract.CompositionContract;
import com.unfurl.dcp.validation.Diagnostic;
import com.unfurl.dcp.validation.ErrorCode;
import com.unfurl.dcp.validation.SchemaValidationReport;

import java.net.URI;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Validator strategy: enforces the runtime-binding firewall between frozen contract semantics and
 * deployment-time knobs. It accepts only reference-style secrets/configuration, checks binding
 * identity pins against the contract, and rejects fields that attempt to alter ownership, trust,
 * conflict, dependency, or invalidation decisions made at design time.
 */
public final class RuntimeBindingValidator {
    private static final Pattern SECRET_KEY = Pattern.compile(".*(secret|password|passwd|token|api[_-]?key|credential|private[_-]?key).*", Pattern.CASE_INSENSITIVE);
    private static final Pattern SECRET_VALUE = Pattern.compile("(?i).*(bearer\\s+[a-z0-9._~+/=-]+|sk-[a-z0-9]{12,}|-----BEGIN .*PRIVATE KEY-----).*");
    private static final List<String> FORBIDDEN_POLICY_KEYS = List.of(
            "ownership",
            "owner",
            "dependency",
            "dependencies",
            "conflict",
            "trust",
            "trust_tier",
            "invalidation",
            "provenance",
            "parties",
            "binding"
    );

    /**
     * Validate a runtime binding against its frozen contract. The binding may tune allowed runtime
     * controls such as endpoint references and bounded timeouts; diagnostics identify any inline
     * credential material, contract drift, or forbidden semantic override.
     */
    public SchemaValidationReport validate(RuntimeBinding binding, CompositionContract contract) {
        List<Diagnostic> diagnostics = new ArrayList<>();
        if (binding == null) {
            diagnostics.add(Diagnostic.error(ErrorCode.VALIDATION_FAILED, "runtime binding is required", "$"));
            return new SchemaValidationReport(diagnostics);
        }
        if (contract != null) {
            if (!Objects.equals(binding.contractId(), contract.contractId())) {
                diagnostics.add(Diagnostic.error(ErrorCode.VALIDATION_FAILED, "contract_id must match contract", "contract_id"));
            }
            if (!Objects.equals(binding.contractVersion(), contract.contractVersion())) {
                diagnostics.add(Diagnostic.error(ErrorCode.VALIDATION_FAILED, "contract_version must match contract", "contract_version"));
            }
            if (binding.providerInstance() != null
                    && !Objects.equals(binding.providerInstance().componentUri(), contract.parties().provider().claimUri())) {
                diagnostics.add(Diagnostic.error(ErrorCode.VALIDATION_FAILED, "provider component_uri must match contract provider claim_uri", "provider_instance.component_uri"));
            }
            if (binding.providerInstance() != null
                    && !Objects.equals(binding.providerInstance().componentVersion(), contract.parties().provider().claimVersion())) {
                diagnostics.add(Diagnostic.error(ErrorCode.VALIDATION_FAILED, "provider component_version must match contract provider claim_version", "provider_instance.component_version"));
            }
            if (binding.consumerInstance() != null
                    && !Objects.equals(binding.consumerInstance().componentUri(), contract.parties().consumer().claimUri())) {
                diagnostics.add(Diagnostic.error(ErrorCode.VALIDATION_FAILED, "consumer component_uri must match contract consumer claim_uri", "consumer_instance.component_uri"));
            }
            if (binding.consumerInstance() != null
                    && !Objects.equals(binding.consumerInstance().componentVersion(), contract.parties().consumer().claimVersion())) {
                diagnostics.add(Diagnostic.error(ErrorCode.VALIDATION_FAILED, "consumer component_version must match contract consumer claim_version", "consumer_instance.component_version"));
            }
            if (binding.runtimePolicy() != null && binding.runtimePolicy().timeoutMs() != null) {
                if (binding.runtimePolicy().timeoutMs() <= 0) {
                    diagnostics.add(Diagnostic.error(ErrorCode.VALIDATION_FAILED, "runtime timeout_ms must be positive", "runtime_policy.timeout_ms"));
                }
                if (contract.expectations() != null
                        && contract.expectations().timeoutMs() != null
                        && binding.runtimePolicy().timeoutMs() > contract.expectations().timeoutMs()) {
                    diagnostics.add(Diagnostic.error(ErrorCode.BINDING_OVERRIDES_OWNERSHIP, "runtime timeout_ms cannot exceed frozen contract expectations", "runtime_policy.timeout_ms"));
                }
            }
            endpointShape(binding, contract).ifPresent(diagnostics::add);
        }
        // HLD-C2 C: a host placement means the provider runs inside that host, so only an in_process provider has one.
        if (binding.providerInstance() != null && binding.providerInstance().host() != null
                && binding.providerInstance().deploymentKind() != DeploymentKind.IN_PROCESS) {
            diagnostics.add(Diagnostic.error(ErrorCode.VALIDATION_FAILED,
                    "provider_instance.host is valid only with deployment_kind in_process", "provider_instance.host"));
        }
        if (binding.providerInstance() != null && binding.providerInstance().baseUrl() != null && binding.providerInstance().baseUrlRef() != null) {
            diagnostics.add(Diagnostic.error(ErrorCode.VALIDATION_FAILED, "base_url and base_url_ref are mutually exclusive", "provider_instance"));
        }
        scanMap("configuration.values", binding.configuration() == null ? Map.of() : binding.configuration().values(), diagnostics);
        // secret_refs carry references only: each must be a secret:// URI, never inline material.
        if (binding.configuration() != null) {
            binding.configuration().secretRefs().forEach((key, ref) -> {
                if (ref == null || ref.uri() == null || !ref.uri().startsWith("secret://") || ref.uri().length() == "secret://".length()) {
                    diagnostics.add(Diagnostic.error(ErrorCode.BINDING_INLINE_SECRET,
                            "configuration.secret_refs entries must be secret:// references", "configuration.secret_refs." + key));
                }
            });
        }
        scanMap("deployment_controls.values", binding.deploymentControls() == null ? Map.of() : binding.deploymentControls().values(), diagnostics);
        return new SchemaValidationReport(diagnostics);
    }

    /**
     * Rule (DCP HLD-C2 C, G.3): a provider reached over the DCP HTTP binding has an endpoint of exactly
     * {@code <service_root>/dcp/<provider_capability>}, so the service root can be derived and is never configured
     * separately. Only a literal {@code base_url} is checked here; a {@code base_url_ref} is checked where it is resolved,
     * because this validator does no I/O.
     */
    private static java.util.Optional<Diagnostic> endpointShape(RuntimeBinding binding, CompositionContract contract) {
        ProviderInstance provider = binding.providerInstance();
        if (provider == null || provider.baseUrl() == null || !isHttpServed(provider.deploymentKind())
                || contract.binding() == null || contract.binding().providerCapability() == null) {
            return java.util.Optional.empty();
        }
        String capability = contract.binding().providerCapability();
        String path = provider.baseUrl().getRawPath();
        if (path == null || !path.endsWith(DCP_PATH_PREFIX + capability)) {
            return java.util.Optional.of(Diagnostic.error(ErrorCode.RUNTIME_BINDING_ENDPOINT_SHAPE,
                    "provider_instance.base_url must be <service_root>" + DCP_PATH_PREFIX + capability + " but is "
                            + provider.baseUrl(), "provider_instance.base_url"));
        }
        return java.util.Optional.empty();
    }

    /** The path segment that separates a service root from a capability name on the DCP HTTP binding. */
    public static final String DCP_PATH_PREFIX = "/dcp/";

    /** Whether a deployment kind is reached over the DCP HTTP binding (HLD-C2 C). */
    public static boolean isHttpServed(DeploymentKind kind) {
        return kind == DeploymentKind.CONTAINER || kind == DeploymentKind.REMOTE_SERVICE || kind == DeploymentKind.SIDECAR;
    }

    /**
     * Specification: whether a runtime binding is enabled, the one reading of {@code runtime_policy.enabled} (HLD-C2 C:
     * "Runtime binding may disable a binding with {@code runtime_policy.enabled: false}"). This is the flag Fabric's
     * {@code --disable-binding} writes. The runtime policy is required, so a binding without one is not enabled: its
     * absence never switches an edge on.
     *
     * <p>Shared by every reader that must agree on it: the in-process host refuses a disabled binding before any component
     * code runs (LLD, <em>In-Process Component Host</em>, step 4), and documentation reports it {@code BINDING_DISABLED}
     * (HLD-C2 G.1).
     *
     * @param binding a runtime binding, possibly null
     * @return true only when the binding has a runtime policy whose {@code enabled} is true
     */
    public static boolean isEnabled(RuntimeBinding binding) {
        return binding != null && binding.runtimePolicy() != null && binding.runtimePolicy().enabled();
    }

    /**
     * Composite validator: walks an aggregate runtime binding tree through metadata child refs,
     * validating every binding against its loaded contract and applying the secret/firewall checks to
     * the full subtree. Missing child refs or cycles are hard errors because deployment packaging
     * must not silently drop governed runtime edges.
     *
     * @param root          the aggregate or leaf runtime binding to validate.
     * @param bindingsById  repository of loaded runtime bindings keyed by {@code bindingId}.
     * @param contractsById repository of loaded contracts keyed by {@code contractId}.
     * @return accumulated validation report for the whole tree.
     */
    public SchemaValidationReport validateTree(
            RuntimeBinding root,
            Map<URI, RuntimeBinding> bindingsById,
            Map<URI, CompositionContract> contractsById
    ) {
        List<Diagnostic> diagnostics = new ArrayList<>();
        if (root == null) {
            diagnostics.add(Diagnostic.error(ErrorCode.VALIDATION_FAILED, "runtime binding is required", "$"));
            return new SchemaValidationReport(diagnostics);
        }
        walk(root, bindingsById == null ? Map.of() : bindingsById,
                contractsById == null ? Map.of() : contractsById,
                new ArrayDeque<>(), new LinkedHashSet<>(), diagnostics);
        return new SchemaValidationReport(diagnostics);
    }

    /**
     * Recursive scanner: walks free-form configuration maps and collections because deployment
     * adapters may carry nested control blocks; every discovered secret-like value or forbidden key
     * is reported with a stable field path.
     */
    private void scanMap(String path, Map<String, Object> values, List<Diagnostic> diagnostics) {
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            String keyPath = path + "." + entry.getKey();
            String key = entry.getKey() == null ? "" : entry.getKey();
            if (SECRET_KEY.matcher(key).matches() || looksLikeSecret(entry.getValue())) {
                diagnostics.add(Diagnostic.error(ErrorCode.BINDING_INLINE_SECRET, "runtime binding must use SecretRef/ConfigRef instead of inline credential material", keyPath));
            }
            if (isForbiddenOverrideKey(key)) {
                diagnostics.add(Diagnostic.error(ErrorCode.BINDING_OVERRIDES_OWNERSHIP, "runtime binding cannot override frozen contract ownership/dependency/conflict/trust/invalidation semantics", keyPath));
            }
            if (entry.getValue() instanceof Map<?, ?> nested) {
                scanMap(keyPath, castMap(nested), diagnostics);
            } else if (entry.getValue() instanceof Collection<?> collection) {
                int index = 0;
                for (Object item : collection) {
                    if (item instanceof Map<?, ?> nested) {
                        scanMap(keyPath + "[" + index + "]", castMap(nested), diagnostics);
                    } else if (looksLikeSecret(item)) {
                        diagnostics.add(Diagnostic.error(ErrorCode.BINDING_INLINE_SECRET, "runtime binding must use SecretRef/ConfigRef instead of inline credential material", keyPath + "[" + index + "]"));
                    }
                    index++;
                }
            }
        }
    }

    /**
     * Recursive composite walker: validates one binding, then follows deterministic child refs from
     * {@link RuntimeBindingMetadata}. The path guard reports cycles at the edge where they are found.
     */
    private void walk(
            RuntimeBinding binding,
            Map<URI, RuntimeBinding> bindingsById,
            Map<URI, CompositionContract> contractsById,
            ArrayDeque<URI> path,
            Set<URI> visited,
            List<Diagnostic> diagnostics
    ) {
        URI bindingId = binding.bindingId();
        if (bindingId == null) {
            diagnostics.add(Diagnostic.error(ErrorCode.VALIDATION_FAILED, "binding_id is required", "binding_id"));
            return;
        }
        if (path.contains(bindingId)) {
            diagnostics.add(Diagnostic.error(ErrorCode.BINDING_CONTAINMENT_CYCLE,
                    "runtime binding containment cycle at " + bindingId,
                    "metadata.extensions"));
            return;
        }
        if (!visited.add(bindingId)) {
            return;
        }

        CompositionContract contract = contractsById.get(binding.contractId());
        if (contract == null) {
            diagnostics.add(Diagnostic.error(ErrorCode.BINDING_CONTRACT_MISSING,
                    "runtime binding contract_id is not loaded: " + binding.contractId(),
                    "contract_id"));
        }
        diagnostics.addAll(validate(binding, contract).diagnostics());

        path.addLast(bindingId);
        for (URI childId : childBindingIds(binding)) {
            RuntimeBinding child = bindingsById.get(childId);
            if (child == null) {
                diagnostics.add(Diagnostic.error(ErrorCode.BINDING_CHILD_MISSING,
                        "contained runtime binding is not loaded: " + childId,
                        "metadata.extensions"));
                continue;
            }
            walk(child, bindingsById, contractsById, path, visited, diagnostics);
        }
        path.removeLast();
    }

    /**
     * Child-reference accessor: treats missing metadata as a leaf binding.
     */
    private List<URI> childBindingIds(RuntimeBinding binding) {
        return binding.metadata() == null ? List.of() : binding.metadata().childBindingIds();
    }

    /**
     * Firewall helper: normalizes free-form keys so host-specific naming styles cannot bypass the
     * set of semantic fields that runtime bindings are forbidden to override.
     */
    private boolean isForbiddenOverrideKey(String key) {
        String normalized = key.toLowerCase(Locale.ROOT).replace('-', '_');
        return FORBIDDEN_POLICY_KEYS.stream().anyMatch(normalized::contains);
    }

    /**
     * Secret heuristic: catches common inline credential forms while allowing real deployments to
     * pass opaque references through the typed SecretRef/ConfigRef fields.
     */
    private boolean looksLikeSecret(Object value) {
        return value instanceof String stringValue && SECRET_VALUE.matcher(stringValue).matches();
    }

    /**
     * Map adapter: converts unknown nested map key types into diagnostic path strings without
     * mutating the caller's deployment-control data.
     */
    private Map<String, Object> castMap(Map<?, ?> values) {
        java.util.LinkedHashMap<String, Object> result = new java.util.LinkedHashMap<>();
        values.forEach((key, value) -> result.put(String.valueOf(key), value));
        return result;
    }
}
