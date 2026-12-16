package com.unfurl.dcp.claim;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.unfurl.dcp.documentation.ClaimArtifactValidator;
import com.unfurl.dcp.testing.DocumentationWorld;
import com.unfurl.dcp.testing.Fixtures;
import com.unfurl.dcp.validation.Diagnostic;
import com.unfurl.dcp.validation.ErrorCode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A claim's {@code authored_configuration} (DCP HLD-C2 A.16): a format on the A.16 pattern and an export route that is a
 * protected {@code GET} operation of the claim's own API documents. A claim without it keeps its hash; a claim with it
 * hashes it; and it reads and writes as {@code snake_case}.
 */
class AuthoredConfigurationClaimTest {
    private static final String HEADER = "openapi: 3.1.0\ninfo: {title: t, version: \"1\"}\npaths:\n";
    private static final String EXPORT = "  /management/configuration:\n    get: {x-dcp-surface: ops, x-dcp-access: protected, responses: {\"200\": {description: ok}}}\n";
    private static final String SEED = "  /management/configuration/seed:\n    get: {x-dcp-surface: ops, x-dcp-access: protected, responses: {\"200\": {description: ok}}}\n";
    private static final String PROTECTED = HEADER + EXPORT + SEED;
    private static final String PUBLIC = HEADER + EXPORT.replace("protected", "public") + SEED;
    private static final String POST_ONLY = HEADER + EXPORT.replace("    get:", "    post:") + SEED;
    private static final String SEED_PUBLIC = HEADER + EXPORT + SEED.replace("protected", "public");
    private final ClaimValidator validator = new ClaimValidator();

    @Test
    void acceptsAProtectedGetRouteOfTheClaimsOwnApiDocuments() {
        DocumentationWorld world = DocumentationWorld.standard();
        Claim claim = declaring(world.withApi(host(world), "ops", PROTECTED, List.of("ops")),
                new AuthoredConfiguration("foundry-authored@1", "/management/configuration", "/management/configuration/seed"));

        assertThat(codes(validator.validate(claim).diagnostics())).doesNotContain(ErrorCode.CLAIM_AUTHORED_CONFIGURATION_INVALID);
        assertThat(codes(new ClaimArtifactValidator().validate(claim, world.store()).diagnostics())).isEmpty();
    }

    @Test
    void refusesARouteThatIsPublicMissingOrNotAGet() {
        for (String document : List.of(PUBLIC, POST_ONLY)) {
            DocumentationWorld world = DocumentationWorld.standard();
            Claim claim = declaring(world.withApi(host(world), "ops", document, List.of("ops")),
                    new AuthoredConfiguration("foundry-authored@1", "/management/configuration", "/management/configuration/seed"));
            assertThat(new ClaimArtifactValidator().validate(claim, world.store()).diagnostics())
                    .as(document)
                    .singleElement()
                    .satisfies(diagnostic -> {
                        assertThat(diagnostic.code()).isEqualTo(ErrorCode.CLAIM_AUTHORED_CONFIGURATION_INVALID);
                        assertThat(diagnostic.fieldPath()).isEqualTo("authored_configuration.export_path");
                    });
        }
        DocumentationWorld world = DocumentationWorld.standard();
        Claim missing = declaring(world.withApi(host(world), "ops", PROTECTED, List.of("ops")),
                new AuthoredConfiguration("foundry-authored@1", "/management/other", "/management/configuration/seed"));
        assertThat(new ClaimArtifactValidator().validate(missing, world.store()).diagnostics())
                .extracting(Diagnostic::message)
                .containsExactly("export_path GET /management/other is not an operation of this claim's api_documents");

        DocumentationWorld seedWorld = DocumentationWorld.standard();
        Claim seedPublic = declaring(seedWorld.withApi(host(seedWorld), "ops", SEED_PUBLIC, List.of("ops")),
                new AuthoredConfiguration("foundry-authored@1", "/management/configuration", "/management/configuration/seed"));
        assertThat(new ClaimArtifactValidator().validate(seedPublic, seedWorld.store()).diagnostics())
                .as("the seed status is never public either")
                .singleElement()
                .satisfies(diagnostic -> assertThat(diagnostic.fieldPath()).isEqualTo("authored_configuration.seed_status_path"));
    }

    @Test
    void refusesAMalformedFormatOrPathAndAClaimWithoutApiDocuments() {
        Claim base = Fixtures.validProviderClaim();
        assertThat(messages(declaring(base, new AuthoredConfiguration("Foundry@1", "/x", "/y"))))
                .anySatisfy(message -> assertThat(message).contains("must match"));
        assertThat(messages(declaring(base, new AuthoredConfiguration("foundry@0", "/x", "/y"))))
                .anySatisfy(message -> assertThat(message).contains("must match"));
        assertThat(messages(declaring(base, new AuthoredConfiguration("foundry@1", "relative", "/y"))))
                .anySatisfy(message -> assertThat(message).contains("absolute route path"));
        assertThat(messages(declaring(base, new AuthoredConfiguration("foundry@1", "/dcp/agent.run", "/y"))))
                .anySatisfy(message -> assertThat(message).contains("not a /dcp/ capability path"));
        assertThat(messages(declaring(base, new AuthoredConfiguration("foundry@1", "/x", null))))
                .anySatisfy(message -> assertThat(message).contains("seed_status_path is required"));
        assertThat(messages(declaring(base, new AuthoredConfiguration("foundry@1", "/x", "/x"))))
                .anySatisfy(message -> assertThat(message).contains("seed_status_path must differ from export_path"));
        assertThat(messages(declaring(base, new AuthoredConfiguration("foundry@1", "/x", "/dcp/seed"))))
                .anySatisfy(message -> assertThat(message).contains("seed_status_path must be a product route"));
        assertThat(messages(declaring(base, new AuthoredConfiguration("foundry@1", "/x", "/y"))))
                .containsExactly("export_path and seed_status_path must be operations of this claim's api_documents, and it declares none");
    }

    @Test
    void keepsTheHashOfAClaimWithoutItAndHashesItWhenDeclared() throws Exception {
        Claim base = Fixtures.validProviderClaim();
        Claim same = new Claim(base.identity(), base.domain(), base.refusals(), base.dependencies(), base.offers(),
                base.conflictResolution(), base.negotiationSurface(), base.integrationPorts(), base.faults(),
                base.metadata(), base.apiDocuments(), base.childClaims(), null);
        Claim declared = declaring(base, new AuthoredConfiguration("foundry-authored@1", "/management/configuration", "/management/configuration/seed"));
        Claim otherFormat = declaring(base, new AuthoredConfiguration("foundry-authored@2", "/management/configuration", "/management/configuration/seed"));

        assertThat(ClaimHash.canonical(same)).isEqualTo(ClaimHash.canonical(base));
        assertThat(ClaimHash.canonical(declared)).isNotEqualTo(ClaimHash.canonical(base))
                .isNotEqualTo(ClaimHash.canonical(otherFormat));

        ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule())
                .setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        String written = json.writeValueAsString(declared);
        assertThat(written).contains("\"authored_configuration\":{\"format\":\"foundry-authored@1\",\"export_path\":\"/management/configuration\",\"seed_status_path\":\"/management/configuration/seed\"}");
        assertThat(json.writeValueAsString(base)).doesNotContain("authored_configuration");
        assertThat(json.readValue(written, Claim.class).authoredConfiguration()).isEqualTo(declared.authoredConfiguration());
    }

    private static Claim host(DocumentationWorld world) {
        return world.claims.get(new ClaimKey(DocumentationWorld.HOST, "1.0.0"));
    }

    private static Claim declaring(Claim claim, AuthoredConfiguration configuration) {
        return new Claim(claim.identity(), claim.domain(), claim.refusals(), claim.dependencies(), claim.offers(),
                claim.conflictResolution(), claim.negotiationSurface(), claim.integrationPorts(), claim.faults(),
                claim.metadata(), claim.apiDocuments(), claim.childClaims(), configuration);
    }

    private List<String> messages(Claim claim) {
        return validator.validate(claim).diagnostics().stream()
                .filter(diagnostic -> diagnostic.code() == ErrorCode.CLAIM_AUTHORED_CONFIGURATION_INVALID)
                .map(Diagnostic::message)
                .toList();
    }

    private static List<ErrorCode> codes(List<Diagnostic> diagnostics) {
        return diagnostics.stream().map(Diagnostic::code).toList();
    }
}
