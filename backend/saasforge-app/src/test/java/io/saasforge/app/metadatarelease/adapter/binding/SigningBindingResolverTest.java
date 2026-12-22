package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.contract.application.ContractSigningIdentityApplicationService;
import io.saasforge.contract.application.ContractSigningIdentityCatalog;
import io.saasforge.contract.application.ContractSigningIdentityCatalog.SigningEntitySummary;
import io.saasforge.contract.application.ContractSigningIdentityCatalog.SignerProfileSummary;
import io.saasforge.contract.application.ContractSigningIdentityCatalog.SigningAuthorizationSummary;
import io.saasforge.contract.application.ContractSigningIdentityCatalog.SealProfileSummary;
import io.saasforge.contract.domain.ContractSigningCapacity;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SigningBindingResolverTest {
    private static final Instant NOW = Instant.parse("2026-10-03T02:00:00Z");
    private final ContractSigningIdentityApplicationService identities = mock(ContractSigningIdentityApplicationService.class);
    private final ReleaseAccess access = access();

    @Test
    void entitySignerAndSealBindRealActiveIdsWithoutReturningPersonalInformation() {
        when(identities.listCatalog(access.securityContext(), false)).thenReturn(catalog(1, "ACTIVE", NOW.plusSeconds(60)));
        for (var kind : List.of(BindingValue.Kind.SIGNING_ENTITY, BindingValue.Kind.SIGNING_SIGNER, BindingValue.Kind.SIGNING_SEAL)) {
            var resolver = resolver(kind, NOW); var requirement = requirement(kind);
            var candidate = resolver.candidates(BindingScopes.app(access), requirement, new CandidateQuery(0, 20, "")).items().getFirst();
            var binding = resolver.resolve(BindingScopes.app(access), requirement, candidate.value());
            assertThat(resolver.revalidate(BindingScopes.app(access), requirement, binding).valid()).isTrue();
            assertThat(binding.toString()).doesNotContain("masked", "5555");
            assertThat(binding.value()).isEqualTo(new BindingValue.SigningReference(kind, switch (kind) {
                case SIGNING_ENTITY -> 41L; case SIGNING_SIGNER -> 71L; case SIGNING_SEAL -> 61L; default -> throw new AssertionError(); }));
        }
    }

    @Test
    void disabledEntityBlocksItsSealAndSignerAuthorizationEvenWhenChildrenAppearActive() {
        when(identities.listCatalog(access.securityContext(), false)).thenReturn(catalog(1, "DISABLED", NOW.plusSeconds(60)));
        assertThat(resolver(BindingValue.Kind.SIGNING_SEAL, NOW).candidates(BindingScopes.app(access), requirement(BindingValue.Kind.SIGNING_SEAL), new CandidateQuery(0, 20, "")).items()).isEmpty();
        assertThat(resolver(BindingValue.Kind.SIGNING_SIGNER, NOW).candidates(BindingScopes.app(access), requirement(BindingValue.Kind.SIGNING_SIGNER), new CandidateQuery(0, 20, "")).items()).isEmpty();
    }

    @Test
    void authorizationExpiryAndNativeRevisionChangesInvalidateTheCapturedSigner() {
        when(identities.listCatalog(access.securityContext(), false)).thenReturn(catalog(1, "ACTIVE", NOW.plusSeconds(60)));
        var resolver = resolver(BindingValue.Kind.SIGNING_SIGNER, NOW); var requirement = requirement(BindingValue.Kind.SIGNING_SIGNER);
        var binding = resolver.resolve(BindingScopes.app(access), requirement, new BindingValue.SigningReference(BindingValue.Kind.SIGNING_SIGNER, 71L));
        assertThat(resolver(BindingValue.Kind.SIGNING_SIGNER, NOW.plusSeconds(60)).revalidate(BindingScopes.app(access), requirement, binding).valid()).isFalse();
        when(identities.listCatalog(access.securityContext(), false)).thenReturn(catalog(2, "ACTIVE", NOW.plusSeconds(60)));
        assertThat(resolver.revalidate(BindingScopes.app(access), requirement, binding).valid()).isFalse();
    }

    @Test
    void signerSelectionIdentifiesAnExactNativeAuthorizationInsteadOfAProfile() {
        when(identities.listCatalog(access.securityContext(), false)).thenReturn(catalog(1, "ACTIVE", NOW.plusSeconds(60)));
        var resolver=resolver(BindingValue.Kind.SIGNING_SIGNER,NOW);
        assertThatThrownBy(()->resolver.resolve(BindingScopes.app(access),requirement(BindingValue.Kind.SIGNING_SIGNER),
                new BindingValue.SigningReference(BindingValue.Kind.SIGNING_SIGNER,51L)))
                .hasMessage("RELEASE_TARGET_SIGNING_UNAVAILABLE");
    }

    @Test
    void unregisteredIdsAndIncompatibleJurisdictionNeverResolve() {
        when(identities.listCatalog(access.securityContext(), false)).thenReturn(catalog(1, "ACTIVE", NOW.plusSeconds(60)));
        assertThatThrownBy(() -> resolver(BindingValue.Kind.SIGNING_ENTITY, NOW).resolve(BindingScopes.app(access), requirement(BindingValue.Kind.SIGNING_ENTITY),
                new BindingValue.SigningReference(BindingValue.Kind.SIGNING_ENTITY, 99L))).hasMessage("RELEASE_TARGET_SIGNING_UNAVAILABLE");
    }

    private SigningBindingResolver resolver(BindingValue.Kind kind, Instant at) {
        return new SigningBindingResolver(kind, identities, Clock.fixed(at, ZoneOffset.UTC));
    }
    private static ContractSigningIdentityCatalog catalog(int version, String entityStatus, Instant until) {
        return new ContractSigningIdentityCatalog(List.of(new SigningEntitySummary(41L, "target-entity", "Entity", "masked", "HK", "masked", entityStatus, version)),
                List.of(new SignerProfileSummary(51L, "target-signer", "Signer", "5555", "masked", "ACTIVE", version)),
                List.of(new SigningAuthorizationSummary(71L, 41L, 51L, ContractSigningCapacity.OPERATOR, "ACTIVE", NOW.minusSeconds(1), until, version)),
                List.of(new SealProfileSummary(61L, 41L, "target-seal", "Seal", "contract", "ACTIVE", version)));
    }
    private static EnvironmentRequirement requirement(BindingValue.Kind kind) {
        String contract = switch (kind) {
            case SIGNING_ENTITY -> "{\"schemaVersion\":1,\"jurisdiction\":\"HK\"}";
            case SIGNING_SIGNER -> "{\"schemaVersion\":1,\"capacity\":\"OPERATOR\"}";
            case SIGNING_SEAL -> "{\"schemaVersion\":1,\"purpose\":\"contract\"}";
            default -> throw new AssertionError(); };
        return new EnvironmentRequirement("identity", kind.name(), contract, new PortableArtifactJson().digest(contract));
    }
    private static ReleaseAccess access() {
        var context = new SecurityContext(new TenantContext(11L, "operations", "INTERNAL", "Operations", 1L),
                new AppContext(21L, "saasforge", "SaaSForge", 1L), new SecurityActor(PrincipalType.SYS_USER, 31L, "operator", "INTERNAL"),
                Set.of(), Set.of("contract:signing-identity:read"), List.of(), "trace");
        return new ReleaseAccess(21L, "saasforge", 11L, new ReleaseActor(PrincipalType.SYS_USER, 31L, null), context);
    }
}
