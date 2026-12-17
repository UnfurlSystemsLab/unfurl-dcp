package com.unfurl.dcp.claim;

import com.unfurl.dcp.testing.Fixtures;
import com.unfurl.dcp.validation.ErrorCode;
import com.unfurl.dcp.fault.*;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link ClaimValidator}; verifies structured diagnostics for
 * malformed claim metadata and first-class DCP fault vocabulary.
 */
class ClaimValidatorTest {
    @Test
    void missingDcpVersionReturnsStructuredDiagnostic() {
        Claim valid = Fixtures.validProviderClaim();
        Claim missingDcpVersion = new Claim(
                valid.identity(),
                valid.domain(),
                valid.refusals(),
                valid.dependencies(),
                valid.offers(),
                valid.conflictResolution(),
                valid.negotiationSurface(),
                valid.integrationPorts(),
                valid.faults(),
                new ClaimMetadata(null, "1.0.0", Instant.EPOCH, Map.of()));

        assertThat(new ClaimValidator().validate(missingDcpVersion).diagnostics())
                .anySatisfy(diagnostic -> {
                    assertThat(diagnostic.code()).isEqualTo(ErrorCode.CLAIM_MALFORMED);
                    assertThat(diagnostic.fieldPath()).isEqualTo("metadata.dcp_version");
                });
    }

    @Test
    void missingFaultsReturnsStructuredDiagnostic() {
        Claim valid = Fixtures.validProviderClaim();
        Claim missingFaults = new Claim(
                valid.identity(),
                valid.domain(),
                valid.refusals(),
                valid.dependencies(),
                valid.offers(),
                valid.conflictResolution(),
                valid.negotiationSurface(),
                valid.integrationPorts(),
                null,
                valid.metadata());

        assertThat(new ClaimValidator().validate(missingFaults).diagnostics())
                .anySatisfy(diagnostic -> {
                    assertThat(diagnostic.code()).isEqualTo(ErrorCode.FAULT_MALFORMED);
                    assertThat(diagnostic.fieldPath()).isEqualTo("faults");
                });
    }

    @Test
    void faultDeclarationMustAffectDcpSurface() {
        Claim valid = Fixtures.validProviderClaim();
        Claim malformed = new Claim(
                valid.identity(),
                valid.domain(),
                valid.refusals(),
                valid.dependencies(),
                valid.offers(),
                valid.conflictResolution(),
                valid.negotiationSurface(),
                valid.integrationPorts(),
                new FaultPolicy(java.util.List.of(new FaultDeclaration(
                        "answer.search.timeout",
                        FaultCategory.DEPENDENCY,
                        FaultSeverity.DEGRADED,
                        "Search provider timed out",
                        FaultAffects.empty(),
                        new FaultEvidence(java.util.List.of(EvidenceSignal.INVOCATION_ERROR)),
                        new FaultPropagation(ParentImpact.DEGRADED, "active binding uses answer.search", ""),
                        new FaultRemediation(java.util.List.of("retry_with_backoff"))))),
                valid.metadata());

        assertThat(new ClaimValidator().validate(malformed).diagnostics())
                .anySatisfy(diagnostic -> {
                    assertThat(diagnostic.code()).isEqualTo(ErrorCode.FAULT_MALFORMED);
                    assertThat(diagnostic.fieldPath()).isEqualTo("faults.emitted.affects");
                });
    }

    /** A capability may be required or optional, not both, whatever version or qualifiers each entry carries. */
    @Test
    void dependencyInBothNeedsAndOptionalIsMalformed() {
        Claim valid = Fixtures.validProviderClaim();
        Claim both = withDependencies(valid, new Dependencies(
                java.util.List.of("workflow.execute@v1?owner=unfurl-flow"),
                java.util.List.of("workflow.execute@v2", "audit-sink@v1")));

        assertThat(new ClaimValidator().validate(both).diagnostics())
                .filteredOn(diagnostic -> "dependencies.optional".equals(diagnostic.fieldPath()))
                .singleElement()
                .satisfies(diagnostic -> {
                    assertThat(diagnostic.code()).isEqualTo(ErrorCode.CLAIM_MALFORMED);
                    assertThat(diagnostic.message()).contains("workflow.execute");
                });
    }

    /** Optional dependencies that don't repeat a need are valid. */
    @Test
    void distinctOptionalDependenciesAreValid() {
        Claim valid = Fixtures.validProviderClaim();
        Claim optional = withDependencies(valid, new Dependencies(
                java.util.List.of("model-provider@v1"), java.util.List.of("workflow.execute@v1")));

        assertThat(new ClaimValidator().validate(optional).valid()).isTrue();
    }

    /** A deployment_shape qualifier on an externally owned dependency, in needs or optional, is valid (HLD-C2 A.5.1). */
    @Test
    void deploymentShapeOnExternalDependencyIsValid() {
        Claim shaped = withDependencies(Fixtures.validProviderClaim(), new Dependencies(
                java.util.List.of("object-storage@v1?owner=customer-storage&deployment_shape=CONTAINERIZED_SERVICE"),
                java.util.List.of("persistent-storage@v1?deployment_shape=CONTAINERIZED_SERVICE,STANDALONE_JAVA_APP&owner=host")));

        assertThat(new ClaimValidator().validate(shaped).valid()).isTrue();
    }

    /** Each malformed deployment_shape value is reported against the dependency's own field path. */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource(delimiter = '|', value = {
            "object-storage@v1?owner=customer-storage&deployment_shape=|upper-snake-case",
            "object-storage@v1?owner=customer-storage&deployment_shape=CONTAINERIZED_SERVICE,|upper-snake-case",
            "object-storage@v1?owner=customer-storage&deployment_shape=containerized_service|upper-snake-case",
            "object-storage@v1?owner=customer-storage&deployment_shape=CONTAINERIZED-SERVICE|upper-snake-case",
            "object-storage@v1?owner=customer-storage&deployment_shape=CONTAINERIZED_SERVICE,CONTAINERIZED_SERVICE|twice",
            "object-storage@v1?deployment_shape=CONTAINERIZED_SERVICE|externally owned",
            "object-storage@v1?owner=peer&deployment_shape=CONTAINERIZED_SERVICE|externally owned"
    })
    void malformedDeploymentShapeIsRejected(String dependency, String problem) {
        Claim shaped = withDependencies(Fixtures.validProviderClaim(), new Dependencies(
                java.util.List.of("model-provider@v1"), java.util.List.of(dependency)));

        assertThat(new ClaimValidator().validate(shaped).diagnostics())
                .filteredOn(diagnostic -> "dependencies.optional[0]".equals(diagnostic.fieldPath()))
                .anySatisfy(diagnostic -> {
                    assertThat(diagnostic.code()).isEqualTo(ErrorCode.CLAIM_MALFORMED);
                    assertThat(diagnostic.message()).contains(problem);
                });
    }

    @Test
    void propagatingFaultRequiresGateCondition() {
        Claim valid = Fixtures.validProviderClaim();
        Claim malformed = new Claim(
                valid.identity(),
                valid.domain(),
                valid.refusals(),
                valid.dependencies(),
                valid.offers(),
                valid.conflictResolution(),
                valid.negotiationSurface(),
                valid.integrationPorts(),
                new FaultPolicy(java.util.List.of(new FaultDeclaration(
                        "answer.search.timeout",
                        FaultCategory.DEPENDENCY,
                        FaultSeverity.DEGRADED,
                        "Search provider timed out",
                        new FaultAffects(java.util.List.of("answer.search"), java.util.List.of(), java.util.List.of()),
                        new FaultEvidence(java.util.List.of(EvidenceSignal.INVOCATION_ERROR)),
                        new FaultPropagation(ParentImpact.DEGRADED, " ", ""),
                        new FaultRemediation(java.util.List.of("retry_with_backoff"))))),
                valid.metadata());

        assertThat(new ClaimValidator().validate(malformed).diagnostics())
                .anySatisfy(diagnostic -> {
                    assertThat(diagnostic.code()).isEqualTo(ErrorCode.FAULT_MALFORMED);
                    assertThat(diagnostic.fieldPath()).isEqualTo("faults.emitted.propagation.propagates_when");
                });
    }

    /** Fixture helper: copies a claim with different dependencies. */
    private static Claim withDependencies(Claim claim, Dependencies dependencies) {
        return new Claim(claim.identity(), claim.domain(), claim.refusals(), dependencies, claim.offers(),
                claim.conflictResolution(), claim.negotiationSurface(), claim.integrationPorts(), claim.faults(),
                claim.metadata());
    }
}
