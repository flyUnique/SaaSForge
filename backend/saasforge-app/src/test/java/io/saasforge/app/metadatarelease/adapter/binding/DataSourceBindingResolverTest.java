package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionException;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevision;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevisionRepository;
import io.saasforge.dataexchange.application.port.DataSourceBindingCandidateRepository;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DataSourceBindingResolverTest {
    private final ExchangeDataSourceRepository sources = mock(ExchangeDataSourceRepository.class);
    private final DataSourceConfigurationRevisionRepository revisions = mock(DataSourceConfigurationRevisionRepository.class);
    private final DataSourceConfigurationRevisionService validation = mock(DataSourceConfigurationRevisionService.class);
    private final DataSourceBindingCandidateRepository candidates = mock(DataSourceBindingCandidateRepository.class);
    private final DataSourceBindingResolver resolver = new DataSourceBindingResolver(sources, revisions, validation, candidates);
    private final ExchangeDataSourceVersion version = mock(ExchangeDataSourceVersion.class);
    private final DataSourceConfigurationRevision revision = mock(DataSourceConfigurationRevision.class);
    private final EnvironmentRequirement requirement = new EnvironmentRequirement("source-warehouse", "EXCHANGE_DATA_SOURCE", "{}",
            new PortableArtifactJson().digest("{}"));
    private final ReleaseAccess access = access(Set.of("data-exchange:data-source:read", "data-exchange:data-source:update"));

    @BeforeEach
    void prepare() {
        when(sources.findAppSharedVersion(21L, 41L)).thenReturn(Optional.of(version));
        when(version.versionId()).thenReturn(41L); when(version.dataSourceId()).thenReturn(31L);
        when(version.isExecutableWhenPinned()).thenReturn(true); when(version.contentDigest()).thenReturn("a".repeat(64));
        when(sources.findForAcquisition(21L, 31L)).thenReturn(Optional.of(new ExchangeDataSource(31L, 21L, "target-warehouse", MetadataScope.APP, null, 41L, true, Instant.EPOCH, Instant.EPOCH)));
        when(revisions.find(21L, 51L)).thenReturn(Optional.of(revision));
        when(revision.id()).thenReturn(51L); when(revision.dataSourceVersionId()).thenReturn(41L);
        when(revision.configurationIdentityDigest()).thenReturn("b".repeat(64));
    }

    @Test
    void databaseTypeIsAnExactTargetContractBeforeNativeValidation() {
        String contract = "{\"databaseType\":\"POSTGRESQL\"}";
        var required = new EnvironmentRequirement("configuration", "EXCHANGE_DATA_SOURCE", contract,
                new PortableArtifactJson().digest(contract));
        when(version.databaseType()).thenReturn("MYSQL");
        assertThatThrownBy(() -> resolver.resolve(BindingScopes.app(access), required, new BindingValue.DataSource(41L, 51L)))
                .hasMessage("RELEASE_TARGET_DATA_SOURCE_DATABASE_TYPE_MISMATCH");
        verify(validation, never()).verifyInstallationBinding(any(), any(), any(), any(), any());
        when(version.databaseType()).thenReturn("POSTGRESQL");
        assertThat(resolver.resolve(BindingScopes.app(access), required, new BindingValue.DataSource(41L, 51L)).value())
                .isEqualTo(new BindingValue.DataSource(41L, 51L));
    }

    @Test
    void aTenantConsumerCanBindAnAppSourceWithoutChangingItsOwnerOrUsingTheOperatorGrant() {
        var scope = new io.saasforge.metadatarelease.core.model.BindingScope(access,
                new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.TENANT, 21L, 17L), "metadata-release:binding:write");
        when(sources.findVersion(21L, 17L, 41L)).thenReturn(Optional.of(version));
        assertThat(resolver.resolve(scope, requirement, new BindingValue.DataSource(41L, 51L)).value())
                .isEqualTo(new BindingValue.DataSource(41L, 51L));
        verify(validation).verifyInstallationBinding(access.securityContext(),
                new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP, 21L, null), 51L, 41L, 17L);
        assertThat(access.operationTenantId()).isEqualTo(11L);
    }

    @Test
    void selectedResourceTenantDrivesLookupAndNativeConfigurationChecksWithoutChangingTheCaller() {
        var scope = new io.saasforge.metadatarelease.core.model.BindingScope(access,
                new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.TENANT,21L,17L),"metadata-release:binding:write");
        when(sources.findVersion(21L,17L,41L)).thenReturn(Optional.of(version));
        when(sources.findForAcquisition(21L,31L)).thenReturn(Optional.of(new ExchangeDataSource(31L, 21L, "target-warehouse", MetadataScope.TENANT, 17L, 41L, true, Instant.EPOCH, Instant.EPOCH)));
        assertThat(resolver.resolve(scope,requirement,new BindingValue.DataSource(41L,51L)).value())
                .isEqualTo(new BindingValue.DataSource(41L,51L));
        verify(validation).verifyInstallationBinding(access.securityContext(),scope.owner(),51L,41L,17L);
        assertThat(access.operationTenantId()).isEqualTo(11L);
    }

    @Test
    void bindsTargetNativeIdsAndValidatesExactConfigurationWithoutExportingSecrets() {
        var binding = resolver.resolve(BindingScopes.app(access), requirement, new BindingValue.DataSource(41L, 51L));
        verify(validation).verifyInstallationBinding(access.securityContext(), new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP,21L,null), 51L, 41L, 11L);
        verify(revision, never()).secret(); verify(revision, never()).connectionSnapshotJson();
        assertThat(binding.targetConfigRevision()).contains("51");
        assertThat(resolver.revalidate(BindingScopes.app(access), requirement, binding).valid()).isTrue();
    }

    @Test
    void unauthorizedOrCrossAppNativeReferencesAreRejectedBeforeExternalProbe() {
        assertThatThrownBy(() -> resolver.resolve(BindingScopes.app(access(Set.of())), requirement, new BindingValue.DataSource(41L, 51L)))
                .hasMessage("RELEASE_TARGET_DATA_SOURCE_DENIED");
        when(sources.findAppSharedVersion(21L, 41L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> resolver.resolve(BindingScopes.app(access), requirement, new BindingValue.DataSource(41L, 51L)))
                .hasMessage("RELEASE_TARGET_DATA_SOURCE_UNAVAILABLE");
        verify(validation, never()).verifyInstallationBinding(any(), any(), eq(51L), eq(41L), any());
    }

    @Test
    void changedOrRevokedConfigurationInvalidatesCapturedEvidence() {
        var binding = resolver.resolve(BindingScopes.app(access), requirement, new BindingValue.DataSource(41L, 51L));
        when(revision.configurationIdentityDigest()).thenReturn("c".repeat(64));
        assertThat(resolver.revalidate(BindingScopes.app(access), requirement, binding).valid()).isFalse();
        doThrow(new DataSourceConfigurationRevisionException("DATA_SOURCE_CONFIG_REVISION_REVOKED"))
                .when(validation).verifyInstallationBinding(access.securityContext(), new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP,21L,null), 51L, 41L, 11L);
        assertThat(resolver.revalidate(BindingScopes.app(access), requirement, binding).valid()).isFalse();
    }

    @Test
    void candidatesUseOnlyAuthorizedNativeReferencesAndRetainExactIds() {
        when(candidates.page(new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP,21L,null), 11L, 0, 20, "warehouse")).thenReturn(List.of(
                new DataSourceBindingCandidateRepository.Candidate(51L, 41L, "target-warehouse")));
        assertThat(resolver.candidates(BindingScopes.app(access), requirement, new CandidateQuery(0, 20, "warehouse")).items())
                .singleElement().satisfies(candidate -> assertThat(candidate.value()).isEqualTo(new BindingValue.DataSource(41L, 51L)));
    }

    @Test
    void aFilteredFullNativePageStillExposesItsNextPosition() {
        when(candidates.page(new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP,21L,null), 11L, 0, 1, "")).thenReturn(List.of(
                new DataSourceBindingCandidateRepository.Candidate(61L, 71L, "stale")));
        var page = resolver.candidates(BindingScopes.app(access), requirement, new CandidateQuery(0, 1, ""));
        assertThat(page.items()).isEmpty();
        assertThat(page.nextOffset()).isEqualTo(1);
        when(candidates.page(new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP,21L,null), 11L, 1, 1, "")).thenReturn(List.of(
                new DataSourceBindingCandidateRepository.Candidate(51L, 41L, "target-warehouse")));
        assertThat(resolver.candidates(BindingScopes.app(access), requirement, new CandidateQuery(page.nextOffset(), 1, "")).items()).hasSize(1);
    }

    @Test
    void superAdminCandidateSelectionStillRequiresNativeRuntimeGrantVisibility() {
        var context = access.securityContext();
        var administrator = new SecurityContext(context.tenantContext(), context.appContext(), context.actor(),
                Set.of(io.saasforge.security.SecurityRoles.SUPER_ADMIN), Set.of(), List.of(), "trace");
        var operator = new ReleaseAccess(21L, "saasforge", 11L, access.actor(), administrator);
        assertThat(operator.securityContext().isSuperAdmin()).isTrue();
        when(candidates.page(new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP,21L,null), 11L, 0, 20, "")).thenReturn(List.of());
        assertThat(resolver.candidates(BindingScopes.app(operator), requirement, new CandidateQuery(0, 20, "")).items()).isEmpty();
        verify(candidates).page(new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP,21L,null), 11L, 0, 20, "");
    }

    private static ReleaseAccess access(Set<String> permissions) {
        var context = new SecurityContext(new TenantContext(11L, "operations", "INTERNAL", "Operations", 1L),
                new AppContext(21L, "saasforge", "SaaSForge", 1L),
                new SecurityActor(PrincipalType.SYS_USER, 1L, "operator", "INTERNAL"), Set.of(), permissions, List.of(), "trace");
        return new ReleaseAccess(21L, "saasforge", 11L, new ReleaseActor(PrincipalType.SYS_USER, 1L, null), context);
    }
}
