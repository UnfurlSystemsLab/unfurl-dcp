package com.unfurl.dcp.host;

import com.unfurl.dcp.claim.Claim;
import com.unfurl.dcp.claim.ClaimHash;
import com.unfurl.dcp.claim.Dependencies;
import com.unfurl.dcp.claim.Identity;
import com.unfurl.dcp.contract.CompositionContract;
import com.unfurl.dcp.contract.Parties;
import com.unfurl.dcp.contract.Party;
import com.unfurl.dcp.runtimebinding.Configuration;
import com.unfurl.dcp.runtimebinding.ConsumerInstance;
import com.unfurl.dcp.runtimebinding.DeploymentControls;
import com.unfurl.dcp.runtimebinding.DeploymentKind;
import com.unfurl.dcp.runtimebinding.Lifecycle;
import com.unfurl.dcp.runtimebinding.ProviderHost;
import com.unfurl.dcp.runtimebinding.ProviderInstance;
import com.unfurl.dcp.runtimebinding.RuntimeBinding;
import com.unfurl.dcp.runtimebinding.RuntimePolicy;
import com.unfurl.dcp.runtimebinding.TargetEnvironment;
import com.unfurl.dcp.testing.Fixtures;
import com.unfurl.substrate.composition.ContractInvocation;
import com.unfurl.substrate.composition.ContractInvocationResult;
import com.unfurl.substrate.policy.ExecutionContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests co-hosted providers (HLD-C §6.1 rule 7 amendment; LLD, <em>Co-hosted providers</em>) end to end, with three
 * components compiled and packed at test time: two stores that provide the shared {@link CoHostedPorts.RecordStore}
 * port, and a runtime that consumes both and offers {@code agent.run} to the host. It proves providers activate before
 * their consumers whatever the contract ids, that ports reach the consumer in contract-id order and run in the
 * provider's scope, that they close after the consumer's registrations, and every refusal of the amendment, each before
 * a registration is left behind. The host-consumed path alone is {@link InProcessComponentHostTest}.
 */
class CoHostedProvidersTest {
    private static final Party HOST = new Party(URI.create("urn:consumer"), "1.0.0");
    private static final Party RUNTIME = new Party(URI.create("urn:runtime"), "1.0.0");
    private static final Party SESSION = new Party(URI.create("urn:session"), "1.0.0");
    private static final Party STORE_A = new Party(URI.create("urn:store-a"), "1.0.0");
    private static final Party STORE_B = new Party(URI.create("urn:store-b"), "1.0.0");
    private static final ExecutionContext STARTUP =
            new ExecutionContext("demo", "startup", List.of(), List.of(), "corr", "req", Map.of(), Map.of());

    private static Map<String, byte[]> runtimeClasses;
    private static Map<String, byte[]> sessionClasses;
    private static Map<String, byte[]> storeAClasses;
    private static Map<String, byte[]> storeBClasses;

    @TempDir Path dir;

    /** Compiles the three components once; each jar holds only its own package. */
    @BeforeAll
    static void compileComponents() throws IOException {
        Path scratch = Files.createTempDirectory("dcp-cohosted-fixtures");
        runtimeClasses = ComponentJars.compile(scratch, consumerSources("runtime", "urn:runtime"));
        sessionClasses = ComponentJars.compile(scratch, consumerSources("session", "urn:session"));
        storeAClasses = ComponentJars.compile(scratch, storeSources("storea", "urn:store-a"));
        storeBClasses = ComponentJars.compile(scratch, storeSources("storeb", "urn:store-b"));
    }

    /**
     * A consumer component's sources: an activation that accepts {@code record.store} ports and offers one operation to
     * the host, which reads a record from each store it was given.
     */
    private static Map<String, String> consumerSources(String pkg, String uri) {
        return Map.of("example." + pkg + ".RuntimeActivation", """
                package example.PKG;
                import com.unfurl.dcp.contract.Party;
                import com.unfurl.dcp.host.ActivationContext;
                import com.unfurl.dcp.host.CoHostedPorts;
                import com.unfurl.dcp.host.ComponentActivation;
                import com.unfurl.dcp.host.RecordingToolRegistrar;
                import com.unfurl.dcp.host.TestToolRegistrar;
                import com.unfurl.dcp.spi.CapabilityRegistrar;
                import com.unfurl.dcp.spi.ContractInvocableFactory;
                import com.unfurl.substrate.composition.ContractInvocable;
                import com.unfurl.substrate.composition.ContractInvocation;
                import com.unfurl.substrate.composition.ContractInvocationResult;
                import com.unfurl.substrate.policy.ExecutionContext;
                import java.net.URI;
                import java.util.List;
                import java.util.Map;
                import java.util.Optional;
                import java.util.Set;
                public class RuntimeActivation implements ComponentActivation {
                    public RuntimeActivation() { CoHostedPorts.constructed.incrementAndGet(); }
                    public URI claimUri() { return URI.create("URI"); }
                    public String claimVersion() { return "1.0.0"; }
                    public Map<String, Set<Class<?>>> hostDependencies() { return Map.of(); }
                    public Map<String, Class<?>> componentDependencies() { return CoHostedPorts.runtimeAccepts; }
                    public ContractInvocableFactory factory(ActivationContext context) {
                        List<CoHostedPorts.RecordStore> stores = context.provided("record.store", CoHostedPorts.RecordStore.class);
                        return (contract, binding, startup) -> new ContractInvocable() {
                            public String contractId() { return contract.contractId().toString(); }
                            public String contractVersion() { return contract.contractVersion(); }
                            public ContractInvocationResult invoke(ContractInvocation invocation, ExecutionContext caller) {
                                String failure;
                                try {
                                    failure = stores.get(0).read("fail");
                                } catch (IllegalArgumentException expected) {
                                    failure = expected.getMessage();
                                }
                                return ContractInvocationResult.success(Map.of(
                                        "records", stores.stream().map(store -> store.read("k")).toList(),
                                        "failure", failure,
                                        "scoped", Thread.currentThread().getContextClassLoader() == RuntimeActivation.class.getClassLoader()));
                            }
                        };
                    }
                    public <R extends CapabilityRegistrar> Optional<R> registrar(Class<R> shape, Party consumer) {
                        if (shape != TestToolRegistrar.class) return Optional.empty();
                        return Optional.of(shape.cast(new RecordingToolRegistrar(consumer)));
                    }
                }
                """.replace("PKG", pkg).replace("URI\")", uri + "\")"));
    }

    /** A store component's sources: an activation that provides one closeable store per co-hosted contract. */
    private static Map<String, String> storeSources(String pkg, String uri) {
        return Map.of("example." + pkg + ".StoreActivation", """
                package example.PKG;
                import com.unfurl.dcp.host.ActivationContext;
                import com.unfurl.dcp.host.CoHostedPorts;
                import com.unfurl.dcp.host.ComponentActivation;
                import java.net.URI;
                import java.util.Map;
                import java.util.Set;
                public class StoreActivation implements ComponentActivation {
                    public StoreActivation() { CoHostedPorts.constructed.incrementAndGet(); }
                    public URI claimUri() { return URI.create("URI"); }
                    public String claimVersion() { return "1.0.0"; }
                    public Map<String, Set<Class<?>>> hostDependencies() { return Map.of(); }
                    public Map<String, Class<?>> providedPorts() { return CoHostedPorts.storeOffers; }
                    public Object provide(String capability, ActivationContext context) {
                        if (CoHostedPorts.provideWrongType) return "not a store";
                        return new FileStore(context.contract().contractId().toString());
                    }
                }
                class FileStore implements CoHostedPorts.RecordStore, AutoCloseable {
                    private final String name;
                    FileStore(String name) { this.name = name; }
                    public String read(String key) {
                        if (key.equals("fail")) throw new IllegalArgumentException("no record " + key + " in " + name);
                        return name + ":" + key + ":" + (Thread.currentThread().getContextClassLoader() == FileStore.class.getClassLoader());
                    }
                    public void close() { CoHostedPorts.closed.add(name); }
                }
                """.replace("PKG", pkg).replace("URI\"", uri + "\""));
    }

    @BeforeEach
    void resetSwitches() {
        HostedSwitches.reset();
        CoHostedPorts.reset();
    }

    /**
     * Providers activate before their consumer although the host-consumed contract sorts first; the consumer receives
     * both stores in contract-id order, scoped to each store; and close revokes the consumer's operation before closing
     * the stores in reverse order of creation.
     */
    @Test
    void wiresProvidedPortsIntoTheirConsumerAndClosesThemAfterIt() throws Exception {
        Setup setup = new Setup();
        InProcessComponentHost host = setup.host();

        HostReport<TestToolRegistrar> report = host.admit(setup.bindings(), setup.inspect(), TestToolRegistrar.class, HOST, STARTUP);

        assertThat(CoHostedPorts.constructed).hasValue(3);
        assertThat(report.registrars()).containsOnlyKeys("urn:runtime@1.0.0");
        assertThat(report.components()).containsOnlyKeys("urn:runtime@1.0.0", "urn:store-a@1.0.0", "urn:store-b@1.0.0");
        assertThat(report.operations()).extracting(HostReport.AdmittedOperation::capability).containsExactly("agent.run");
        assertThat(report.providedPorts()).containsExactly(
                new HostReport.ProvidedPort("urn:runtime@1.0.0", "record.store", "urn:store-a@1.0.0", "record.store",
                        CoHostedPorts.RecordStore.class.getName(), URI.create("urn:contract:store-a"), "1.0.0"),
                new HostReport.ProvidedPort("urn:runtime@1.0.0", "record.store", "urn:store-b@1.0.0", "record.store",
                        CoHostedPorts.RecordStore.class.getName(), URI.create("urn:contract:store-b"), "1.0.0"));

        RecordingToolRegistrar registrar = (RecordingToolRegistrar) report.registrars().get("urn:runtime@1.0.0");
        ContractInvocationResult result = registrar.tools().get("agent.run").invoke(new ContractInvocation(
                "urn:contract:run", "agent.run", "urn:consumer", "urn:runtime", Map.of(), "corr", Map.of(), null, Map.of()), STARTUP);
        assertThat(result.success()).isTrue();
        // Each store ran under its own loader although the runtime called it, and its exception reached the runtime as thrown.
        assertThat(result.output()).containsEntry("records", List.of("urn:contract:store-a:k:true", "urn:contract:store-b:k:true"))
                .containsEntry("failure", "no record fail in urn:contract:store-a").containsEntry("scoped", true);

        host.close();
        assertThat(registrar.tools()).isEmpty();
        assertThat(CoHostedPorts.closed).containsExactly("urn:contract:store-b", "urn:contract:store-a");
    }

    /**
     * One contract per edge: store A's offer is needed by the runtime and by a session component, one contract each.
     * Both consumers receive the one instance store A provides for the capability, created for its first contract in
     * contract-id order, and close closes it once.
     */
    @Test
    void sharesOneInstanceAmongEveryConsumerOfAnOffer() throws Exception {
        Setup setup = new Setup();
        setup.session = true;
        InProcessComponentHost host = setup.host();

        HostReport<TestToolRegistrar> report = host.admit(setup.bindings(), setup.inspect(), TestToolRegistrar.class, HOST, STARTUP);

        assertThat(report.providedPorts()).extracting(HostReport.ProvidedPort::consumer, HostReport.ProvidedPort::provider)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("urn:runtime@1.0.0", "urn:store-a@1.0.0"),
                        org.assertj.core.groups.Tuple.tuple("urn:session@1.0.0", "urn:store-a@1.0.0"),
                        org.assertj.core.groups.Tuple.tuple("urn:runtime@1.0.0", "urn:store-b@1.0.0"));
        RecordingToolRegistrar session = (RecordingToolRegistrar) report.registrars().get("urn:session@1.0.0");
        ContractInvocationResult result = session.tools().get("session.open").invoke(new ContractInvocation(
                "urn:contract:session", "session.open", "urn:consumer", "urn:session", Map.of(), "corr", Map.of(), null, Map.of()), STARTUP);
        // Named after the contract it was created for: the runtime's, which sorts first, so the session shares it.
        assertThat(result.output()).containsEntry("records", List.of("urn:contract:store-a:k:true"));

        host.close();
        assertThat(CoHostedPorts.closed).containsExactly("urn:contract:store-b", "urn:contract:store-a");
    }

    /** Contracts that share one instance must agree on its configuration. */
    @Test
    void refusesSharersWhoseConfigurationDiverges() throws Exception {
        Setup setup = new Setup();
        setup.session = true;
        setup.valuesOf.put("urn:contract:store-a-session", Map.of("maxRows", 5));

        assertRefused(setup, HostFailureCode.PROVIDED_PORT_CONFIGURATION_DIVERGES, "urn:contract:store-a-session@1.0.0");
        assertThat(CoHostedPorts.closed).contains("urn:contract:store-a");
    }

    /** A binding that places the provider on another host is refused before any component code runs. */
    @Test
    void refusesAPlacementOnAnotherHost() throws Exception {
        Setup setup = new Setup();
        setup.placementOf.put("urn:contract:store-a", new ProviderHost(URI.create("urn:other-host"), "1.0.0"));

        assertRefused(setup, HostFailureCode.HOST_MISMATCH, "urn:contract:store-a@1.0.0");
        assertThat(CoHostedPorts.constructed).hasValue(0);
    }

    /**
     * A co-hosted edge disabled the way Fabric's {@code --disable-binding} writes it, {@code runtime_policy.enabled: false}
     * with its lifecycle left enabled, is refused before any component code runs: no port is constructed, so none is
     * wired into the runtime or invoked (DCP HLD-C2 C; LLD, In-Process Component Host, step 4).
     */
    @Test
    void refusesACoHostedEdgeWhoseRuntimePolicyIsDisabled() throws Exception {
        Setup setup = new Setup();
        setup.runtimePolicyDisabled.add("urn:contract:store-a");

        assertRefused(setup, HostFailureCode.RUNTIME_BINDING_DISABLED, "urn:contract:store-a@1.0.0");
        assertThat(CoHostedPorts.constructed).hasValue(0);
    }

    /** A host-consumed contract may name this host as the placement explicitly. */
    @Test
    void acceptsTheHostItselfAsAnExplicitPlacement() throws Exception {
        Setup setup = new Setup();
        setup.placementOf.put("urn:contract:run", new ProviderHost(HOST.claimUri(), HOST.claimVersion()));
        InProcessComponentHost host = setup.host();

        HostReport<TestToolRegistrar> report = host.admit(setup.bindings(), setup.inspect(), TestToolRegistrar.class, HOST, STARTUP);

        assertThat(report.operations()).extracting(HostReport.AdmittedOperation::capability).containsExactly("agent.run");
        host.close();
    }

    /** Without a placement the consumer hosts the provider, and a component is not a host. */
    @Test
    void refusesACoHostedConsumerWithoutAPlacement() throws Exception {
        Setup setup = new Setup();
        setup.placementOf.put("urn:contract:store-b", null);

        assertRefused(setup, HostFailureCode.CONSUMER_MISMATCH, "urn:contract:store-b@1.0.0");
        assertThat(CoHostedPorts.constructed).hasValue(0);
    }

    /** A consumer that is neither this host nor a component it admits is refused. */
    @Test
    void refusesAConsumerTheHostDoesNotAdmit() throws Exception {
        Setup setup = new Setup();
        setup.consumerOf.put("urn:contract:store-a", new Party(URI.create("urn:elsewhere"), "1.0.0"));

        assertRefused(setup, HostFailureCode.CONSUMER_MISMATCH, "urn:contract:store-a@1.0.0");
    }

    /** The binding's consumer instance must be the contract's consumer component, not the host. */
    @Test
    void refusesABindingWhoseConsumerIsNotTheContractsConsumer() throws Exception {
        Setup setup = new Setup();
        setup.bindingConsumerOf.put("urn:contract:store-a", HOST);

        assertRefused(setup, HostFailureCode.CONSUMER_MISMATCH, "urn:contract:store-a@1.0.0");
    }

    /** Components that consume each other through co-hosted contracts are refused before any is constructed. */
    @Test
    void refusesACycleBeforeAnyComponentCode() throws Exception {
        Setup setup = new Setup();
        setup.loop = true;

        assertRefused(setup, HostFailureCode.HOSTED_DEPENDENCY_CYCLE, "urn:runtime@1.0.0, urn:store-a@1.0.0");
        assertThat(CoHostedPorts.constructed).hasValue(0);
    }

    /** A provider that does not provide the capability as a port is refused: operation-shaped co-hosting is not built. */
    @Test
    void refusesAProviderWithoutThePort() throws Exception {
        CoHostedPorts.storeOffers = Map.of();

        assertRefused(new Setup(), HostFailureCode.PROVIDED_PORT_UNSUPPORTED, "urn:contract:store-a@1.0.0");
    }

    /** A port type outside the shared API layer cannot be named by two components and is refused. */
    @Test
    void refusesAPortTypeOutsideTheSharedApi() throws Exception {
        CoHostedPorts.storeOffers = Map.of("record.store", Runnable.class);

        assertRefused(new Setup(), HostFailureCode.PROVIDED_PORT_MISMATCH, "urn:contract:store-a@1.0.0");
    }

    /** A provided instance that is not the port type is refused, and still closed by rollback. */
    @Test
    void refusesAnInstanceOfAnotherType() throws Exception {
        CoHostedPorts.provideWrongType = true;

        assertRefused(new Setup(), HostFailureCode.PROVIDED_PORT_MISMATCH, "urn:contract:store-a@1.0.0");
    }

    /**
     * A consumer that expects another port type is refused at its own activation, after the providers made their ports,
     * so rollback closes them; nothing stays registered.
     */
    @Test
    void refusesAConsumerExpectingAnotherTypeAndClosesTheProvidedPorts() throws Exception {
        CoHostedPorts.runtimeAccepts = Map.of("record.store", CoHostedPorts.OtherStore.class);

        assertRefused(new Setup(), HostFailureCode.PROVIDED_PORT_MISMATCH, "urn:contract:store-a@1.0.0");
        assertThat(CoHostedPorts.closed).containsExactly("urn:contract:store-b", "urn:contract:store-a");
    }

    /** A consumer that accepts no port for the need is refused. */
    @Test
    void refusesAConsumerThatAcceptsNoPortForTheNeed() throws Exception {
        CoHostedPorts.runtimeAccepts = Map.of();

        assertRefused(new Setup(), HostFailureCode.PROVIDED_PORT_MISMATCH, "urn:contract:store-a@1.0.0");
    }

    /** Asserts admission fails with the code and subject and leaves no registration behind. */
    private void assertRefused(Setup setup, HostFailureCode code, String subject) throws IOException {
        InProcessComponentHost host = setup.host();
        PinnedJarArtifacts artifacts = setup.inspect();
        Map<URI, RuntimeBinding> bindings = setup.bindings();
        assertThatThrownBy(() -> host.admit(bindings, artifacts, TestToolRegistrar.class, HOST, STARTUP))
                .isInstanceOfSatisfying(ComponentHostException.class, failure -> {
                    assertThat(failure.code()).isEqualTo(code);
                    assertThat(failure.subject()).isEqualTo(subject);
                });
        assertThat(HostedSwitches.registrars).allSatisfy(registrar -> assertThat(registrar.tools()).isEmpty());
    }

    /**
     * One scenario's components, contracts and bindings: the runtime serves {@code agent.run} to the host, and each store
     * serves {@code record.store} to the runtime on this host. Fields change one fact before {@link #host()}.
     */
    private final class Setup {
        /** Placement per contract id; a key mapped to null removes the default placement. */
        final Map<String, ProviderHost> placementOf = new LinkedHashMap<>();
        /** Contract consumer party per contract id, overriding the default. */
        final Map<String, Party> consumerOf = new LinkedHashMap<>();
        /** Binding consumer instance per contract id, overriding the contract's consumer. */
        final Map<String, Party> bindingConsumerOf = new LinkedHashMap<>();
        /** Whether store A also consumes the runtime's {@code agent.events}, closing a cycle. */
        boolean loop;
        /** Whether a session component also needs store A's {@code record.store}: a second consumer of one offer. */
        boolean session;
        /** Binding configuration values per contract id; none by default. */
        final Map<String, Map<String, Object>> valuesOf = new LinkedHashMap<>();
        /** Contract ids whose binding has {@code runtime_policy.enabled: false}; every lifecycle stays enabled. */
        final Set<String> runtimePolicyDisabled = new java.util.LinkedHashSet<>();
        private final Map<Party, Path> jars = new LinkedHashMap<>();
        private final Map<Party, ProviderArtifactPin> pins = new LinkedHashMap<>();
        private VerifiedContracts contracts;

        /** Builds the jars, pins and verified contracts once. */
        private void build() throws IOException {
            if (contracts != null) return;
            component(RUNTIME, runtimeClasses, "example.runtime.RuntimeActivation",
                    claim(RUNTIME, List.of("record.store@v1"), "agent.run", "agent.events"));
            if (session) {
                component(SESSION, sessionClasses, "example.session.RuntimeActivation",
                        claim(SESSION, List.of("record.store@v1"), "session.open"));
            }
            component(STORE_A, storeAClasses, "example.storea.StoreActivation", claim(STORE_A, List.of(), "record.store"));
            component(STORE_B, storeBClasses, "example.storeb.StoreActivation", claim(STORE_B, List.of(), "record.store"));
            List<ContractSource> sources = new ArrayList<>();
            for (Map.Entry<String, CompositionContract> contract : contracts().entrySet()) {
                sources.add(HostFixtures.source(contract.getKey() + ".json", contract.getValue()));
            }
            contracts = VerifiedContracts.load(sources, HostFixtures.keys());
        }

        /** Packs one component jar and pins it. */
        private void component(Party identity, Map<String, byte[]> classes, String activation, Claim claim) throws IOException {
            Map<String, byte[]> entries = new LinkedHashMap<>(classes);
            entries.put("META-INF/unfurl-catalog.yaml", HostFixtures.manifest(claim));
            entries.put(PinnedJarArtifacts.ACTIVATION_DECLARATION, activation.getBytes(StandardCharsets.UTF_8));
            String name = identity.claimUri().getSchemeSpecificPart();
            Path jar = ComponentJars.jar(dir.resolve(name + ".jar"), entries, Map.of());
            jars.put(identity, jar);
            pins.put(identity, new ProviderArtifactPin(ComponentJars.pin("example:" + name + ":1.0.0", jar),
                    ClaimHash.canonical(claim), List.of()));
        }

        /** The scenario's contracts by id: provider, consumer and capability of each. */
        private Map<String, CompositionContract> contracts() {
            Map<String, CompositionContract> all = new LinkedHashMap<>();
            all.put("urn:contract:run", contract("urn:contract:run", RUNTIME, HOST, "agent.run"));
            all.put("urn:contract:store-a", contract("urn:contract:store-a", STORE_A, RUNTIME, "record.store"));
            all.put("urn:contract:store-b", contract("urn:contract:store-b", STORE_B, RUNTIME, "record.store"));
            if (loop) all.put("urn:contract:loop", contract("urn:contract:loop", RUNTIME, STORE_A, "agent.events"));
            if (session) {
                all.put("urn:contract:session", contract("urn:contract:session", SESSION, HOST, "session.open"));
                all.put("urn:contract:store-a-session", contract("urn:contract:store-a-session", STORE_A, SESSION, "record.store"));
            }
            return all;
        }

        private CompositionContract contract(String id, Party provider, Party consumer, String capability) {
            ProviderArtifactPin pin = pins.get(provider);
            CompositionContract base = HostFixtures.contract(id, capability,
                    HostFixtures.pinExtensions(pin.claimArtifact(), pin.claimHash()));
            return new CompositionContract(base.contractId(), base.contractVersion(),
                    new Parties(consumerOf.getOrDefault(id, consumer), provider), base.binding(), base.dataMapping(),
                    base.transport(), base.expectations(), base.provenance(), base.trust(), base.invalidation(), base.metadata());
        }

        private PinnedJarArtifacts inspect() throws IOException {
            build();
            return PinnedJarArtifacts.inspect(List.copyOf(jars.values()), contracts,
                    SharedApi.of(CoHostedProvidersTest.class.getClassLoader(), Set.of()));
        }

        /** One binding per contract: co-hosted ones are placed on this host unless the scenario says otherwise. */
        private Map<URI, RuntimeBinding> bindings() throws IOException {
            build();
            Map<URI, RuntimeBinding> bindings = new LinkedHashMap<>();
            for (VerifiedContract verified : contracts.all()) {
                CompositionContract contract = verified.contract();
                String id = contract.contractId().toString();
                Party provider = contract.parties().provider();
                Party consumer = bindingConsumerOf.getOrDefault(id, contract.parties().consumer());
                ProviderHost placement = placementOf.containsKey(id) ? placementOf.get(id)
                        : contract.parties().consumer().equals(HOST) ? null : new ProviderHost(HOST.claimUri(), HOST.claimVersion());
                bindings.put(contract.contractId(), new RuntimeBinding(URI.create(id.replace("contract", "binding")),
                        contract.contractId(), contract.contractVersion(), new TargetEnvironment("test"),
                        new ProviderInstance(provider.claimUri(), provider.claimVersion(), "provider", DeploymentKind.IN_PROCESS,
                                null, null, null, placement),
                        new ConsumerInstance(consumer.claimUri(), consumer.claimVersion(), "consumer"),
                        new RuntimePolicy(!runtimePolicyDisabled.contains(id), 1000, "test", true),
                        new Configuration(valuesOf.getOrDefault(id, Map.of())),
                        new DeploymentControls(Map.of()), new Lifecycle(true), null));
            }
            return bindings;
        }

        /** Builds the host over the real broker. */
        private InProcessComponentHost host() throws IOException {
            build();
            return new InProcessComponentHost(contracts, HostFixtures.keys(), null, new HostPorts() {
                @Override public <T> java.util.Optional<T> port(Class<T> type) {
                    return java.util.Optional.empty();
                }

                @Override public Set<Class<?>> boundTypes() {
                    return Set.of();
                }
            });
        }
    }

    /** A valid claim for one component, offering the capabilities and requiring the needs. */
    private static Claim claim(Party identity, List<String> needs, String... capabilities) {
        Claim base = Fixtures.validProviderClaim(capabilities);
        Identity id = base.identity();
        return new Claim(new Identity(identity.claimUri(), id.name(), id.kind(), identity.claimVersion(), id.publisher(),
                id.publisherUri()), base.domain(), base.refusals(), new Dependencies(needs), base.offers(),
                base.conflictResolution(), base.negotiationSurface(), base.integrationPorts(), base.faults(), base.metadata());
    }
}
