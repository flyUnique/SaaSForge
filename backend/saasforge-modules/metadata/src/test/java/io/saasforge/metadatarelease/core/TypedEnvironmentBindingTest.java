package io.saasforge.metadatarelease.core;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.BindingValueJson;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.core.model.ResolvedBinding;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TypedEnvironmentBindingTest {
    private final BindingValueJson json = new BindingValueJson();

    @Test
    void candidatePageCanAdvancePastAFilteredNativePageWithoutInventingMoreResults() {
        var page = new EnvironmentBindingResolver.BindingCandidatePage(List.of(), 20);
        assertThat(page.items()).isEmpty();
        assertThat(page.nextOffset()).isEqualTo(20);
        assertThatThrownBy(() -> new EnvironmentBindingResolver.BindingCandidatePage(List.of(), -1))
                .hasMessageContaining("nextOffset");
    }

    @Test
    void mcpResourceIdentityUsesTheNativeUriBoundInsteadOfTheShortCodeBound() {
        var resource = new BindingValue.McpMember(41L, "51", BindingValue.McpMemberType.RESOURCE,
                "docs://" + "a".repeat(300), "a".repeat(64));
        assertThat(json.read(json.write(resource))).isEqualTo(resource);
        var template = new BindingValue.McpMember(41L, "51", BindingValue.McpMemberType.RESOURCE_TEMPLATE,
                "docs://{id}", "a".repeat(64));
        assertThat(json.read(json.write(template))).isEqualTo(template);
    }

    @Test
    void roundTripsConcreteKindsWithoutNumericLongPrecisionLoss() {
        List<BindingValue> values = List.of(new BindingValue.Tenant(9007199254740993L),
                new BindingValue.DataSource(9007199254740994L, 31L),
                new BindingValue.CodeReference(BindingValue.Kind.MODEL_PROFILE,
                        new NativeMetadataOwner(MetadataScope.APP, 21L, null), "analysis", "v2"),
                new BindingValue.CodeReference(BindingValue.Kind.SANDBOX_ROUTE,
                        new NativeMetadataOwner(MetadataScope.APP, 9007199254740993L, null), "deployment", "3"),
                new BindingValue.CodeReference(BindingValue.Kind.AGENT_RELEASE,
                        new NativeMetadataOwner(MetadataScope.TENANT, 9007199254740993L, 9007199254740995L), "agent", "3"),
                new BindingValue.CodeReference(BindingValue.Kind.AGENT_CAPABILITY,
                        new NativeMetadataOwner(MetadataScope.APP, 9007199254740993L, null), "tool", "4"),
                new BindingValue.McpMember(41L, "discovery-3", BindingValue.McpMemberType.TOOL,
                        "lookup", "a".repeat(64)),
                new BindingValue.SigningReference(BindingValue.Kind.SIGNING_SEAL, 51L),
                new BindingValue.PermissionReference(BindingValue.Kind.PERMISSION,
                        new NativeMetadataOwner(MetadataScope.GLOBAL, null, null), "query:read"),
                new BindingValue.BusinessReference("extension", "customer", "b".repeat(64)));
        for (BindingValue value : values) assertThat(json.read(json.write(value))).isEqualTo(value);
        assertThat(json.write(values.getFirst())).contains("\"9007199254740993\"");
    }

    @Test
    void rejectsSecretsUnknownFieldsAndNumericIdsAtBoundary() {
        assertThatThrownBy(() -> json.read("{\"kind\":\"EXCHANGE_DATA_SOURCE\",\"versionId\":\"1\",\"configRevisionId\":\"2\",\"password\":\"secret\"}"))
                .hasMessageContaining("BINDING_VALUE_INVALID");
        assertThatThrownBy(() -> json.read("{\"kind\":\"TENANT\",\"tenantId\":9007199254740993}"))
                .hasMessageContaining("BINDING_VALUE_INVALID");
        assertThatThrownBy(() -> json.read("{\"kind\":\"UNKNOWN\",\"tenantId\":\"1\"}"))
                .hasMessageContaining("BINDING_VALUE_INVALID");
    }

    @Test
    void refusesWrongKindForAReferenceShape() {
        assertThatThrownBy(() -> new BindingValue.CodeReference(BindingValue.Kind.TENANT,
                new NativeMetadataOwner(MetadataScope.APP, 21L, null), "x", "v1"))
                .hasMessageContaining("kind");
        assertThatThrownBy(() -> new BindingValue.SigningReference(BindingValue.Kind.MODEL_PROFILE, 1L))
                .hasMessageContaining("kind");
    }

    @Test
    void unregisteredAndDuplicateResolversAreRejected() {
        assertThatThrownBy(() -> new EnvironmentBindingRegistry(List.of(), org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class)).resolve(FixtureEnvironmentBindings.scope(access()), requirement(),
                new BindingValue.Tenant(17L))).hasMessage("ENVIRONMENT_BINDING_KIND_UNAVAILABLE");
        assertThatThrownBy(() -> new EnvironmentBindingRegistry(List.of(new TenantResolver(), new TenantResolver()), org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class)))
                .hasMessage("DUPLICATE_ENVIRONMENT_BINDING_RESOLVER");
    }

    @Test
    void resolverNeverRunsInsideAnOuterTransaction() {
        var registry = new EnvironmentBindingRegistry(List.of(new TenantResolver()), org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> registry.resolve(FixtureEnvironmentBindings.scope(access()), requirement(), new BindingValue.Tenant(17L)))
                    .hasMessage("ENVIRONMENT_BINDING_EXTERNAL_CHECK_IN_TRANSACTION");
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void preservesCallerContextAndRejectsWrongKindAndChangedReference() {
        var registry = new EnvironmentBindingRegistry(List.of(new TenantResolver()), org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class));
        ResolvedBinding resolved = registry.resolve(FixtureEnvironmentBindings.scope(access()), requirement(), new BindingValue.Tenant(17L));
        assertThat(resolved.value()).isEqualTo(new BindingValue.Tenant(17L));
        assertThatThrownBy(() -> registry.resolve(FixtureEnvironmentBindings.scope(access()), requirement(), new BindingValue.DataSource(1L, 2L)))
                .hasMessage("ENVIRONMENT_BINDING_KIND_MISMATCH");
        assertThat(registry.revalidate(FixtureEnvironmentBindings.scope(access()), requirement(), resolved).valid()).isTrue();
    }

    static EnvironmentRequirement requirement() {
        return new EnvironmentRequirement("tenant:source", "TENANT", "{}", new PortableArtifactJson().digest("{}"));
    }

    static ReleaseAccess access() {
        var context = new SecurityContext(new TenantContext(11L, "operations", "INTERNAL", "Operations", 1L),
                new AppContext(21L, "saasforge", "SaaSForge", 1L),
                new SecurityActor(PrincipalType.SYS_USER, 31L, "operator", "INTERNAL"),
                Set.of(), Set.of("metadata-release:binding:write"), List.of(), "trace");
        return new ReleaseAccess(21L, "saasforge", 11L, new ReleaseActor(PrincipalType.SYS_USER, 31L, null), context);
    }

    static final class TenantResolver implements EnvironmentBindingResolver {
        @Override public BindingValue.Kind kind() { return BindingValue.Kind.TENANT; }
        @Override public BindingCandidatePage candidates(BindingScope scope, EnvironmentRequirement requirement, CandidateQuery query) {
        var access = scope.access();
            return new BindingCandidatePage(List.of(new BindingCandidate(new BindingValue.Tenant(17L), "Target tenant", "revision-1")), null);
        }
        @Override public ResolvedBinding resolve(BindingScope scope, EnvironmentRequirement requirement, BindingValue value) {
        var access = scope.access();
            assertThat(access.operationTenantId()).isEqualTo(11L);
            return new ResolvedBinding(value, "revision-1", "c".repeat(64));
        }
        @Override public ValidationReport revalidate(BindingScope scope, EnvironmentRequirement requirement, ResolvedBinding binding) {
        var access = scope.access();
            return new ValidationReport(List.of(), "c".repeat(64));
        }
    }
}
