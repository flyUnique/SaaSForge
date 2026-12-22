package io.saasforge.dataexchange.application.release;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExchangeInstallationQueryReadServiceTest {
    private static final io.saasforge.metadata.installation.NativeExecutionFence TEST_EXECUTION_FENCE = org.mockito.Mockito.mock(io.saasforge.metadata.installation.NativeExecutionFence.class, org.mockito.Mockito.CALLS_REAL_METHODS);
    private final ExchangeInstallationCandidateRepository candidates = mock(ExchangeInstallationCandidateRepository.class);
    private final ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
    private final ExchangeInstallationValidationService validation = mock(ExchangeInstallationValidationService.class);
    private final ExchangeInstallationReuseService reuse = mock(ExchangeInstallationReuseService.class);
    private final MetadataOwnerAuthorizationPort owners = mock(MetadataOwnerAuthorizationPort.class);
    private final ExchangeInstallationQueryReadService service = new ExchangeInstallationQueryReadService(candidates, queries, validation, reuse, owners);
    private final SecurityContext caller = mock(SecurityContext.class);
    private final NativeMetadataOwner owner = new NativeMetadataOwner(MetadataScope.APP, 21L, null);
    private final NativeInstallationReference installation = new NativeInstallationReference(71L, 3, "b".repeat(64));
    private final ExchangeCandidateRef ref = new ExchangeCandidateRef(owner, ExchangeResourceType.QUERY, 31L, 41L,
            new NativeInstallationReference(71L, 3, "c".repeat(64)), 11L, "step");
    private final ExchangeInstallationCandidateRepository.Candidate candidate = mock(ExchangeInstallationCandidateRepository.Candidate.class);
    private final ExchangeQueryVersion version = mock(ExchangeQueryVersion.class);

    @BeforeEach
    void prepare() {
        when(caller.appId()).thenReturn(21L);
        when(caller.tenantId()).thenReturn(11L);
        when(caller.actor()).thenReturn(new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1L, "operator", "INTERNAL"));
        when(caller.hasPermission(any())).thenReturn(true);
        when(caller.isSuperAdmin()).thenReturn(true);
        when(owners.requireAllowed(caller, owner, "data-exchange:query:read")).thenReturn(new MetadataOwnerAuthorizationPort.Authorization(owner, null, true));
        when(candidates.findByVersion(owner, ExchangeResourceType.QUERY, 41L)).thenReturn(Optional.of(candidate));
        when(candidate.ref()).thenReturn(ref);
        when(candidate.subjectDigest()).thenReturn("d".repeat(64));
        when(candidate.contentDigest()).thenReturn("a".repeat(64));
        when(queries.findAppSharedVersion(21L, 41L)).thenReturn(Optional.of(version));
        when(version.versionId()).thenReturn(41L);
        when(version.queryId()).thenReturn(31L);
        when(version.versionNo()).thenReturn(8);
        when(version.contentDigest()).thenReturn("a".repeat(64));
        when(version.status()).thenReturn(ExchangeVersionStatus.SEALED);
        when(version.dataScope()).thenReturn(QueryDataScope.TENANT);
        when(version.dataSourceId()).thenReturn(51L);
        when(version.dataSourceVersionId()).thenReturn(61L);
        when(version.dataSourceVersionDigest()).thenReturn("e".repeat(64));
        when(version.parameterSchemaJson()).thenReturn("{}");
        when(version.outputSchemaJson()).thenReturn("[]");
        when(version.maxRows()).thenReturn(113);
        when(version.queryTimeoutSeconds()).thenReturn(17);
        when(version.securityScopeContract()).thenReturn(new QuerySecurityScopeContract("bi:dataset", 1,
                QueryScopeEnforcementMode.DATABASE_POLICY, Set.of(io.saasforge.security.DataScopeType.ALL), java.util.List.of("reporting.sales"), "e".repeat(64), Set.of("app.tenant_id"), null));
        when(version.securityScopeContractDigest()).thenReturn("f".repeat(64));
        when(queries.findAppShared(21L, 31L)).thenReturn(Optional.of(new io.saasforge.dataexchange.domain.query.ExchangeQuery(
                31L, 21L, "target-query", io.saasforge.metadata.MetadataScope.APP,
                null, null, false, java.time.Instant.EPOCH, java.time.Instant.EPOCH)));
    }

    @Test
    void readsTheOwnedSamePlanCandidateWithOriginalCallerAndFullNativeContract() {
        var result = service.resolve(caller, installation, 41L, TEST_EXECUTION_FENCE);
        assertThat(result.queryVersionId()).isEqualTo(41L);
        assertThat(result.queryRevisionNo()).isEqualTo(8);
        assertThat(result.maxRows()).isEqualTo(113);
        verify(validation).validate(caller, ref, "d".repeat(64), TEST_EXECUTION_FENCE);
        verify(owners).requireAllowed(caller, owner, "data-exchange:query:read");
    }

    @Test
    void refusesAnotherPlanOrOperationTenantBeforeAnyProbe() {
        assertThatThrownBy(() -> service.resolve(caller, new NativeInstallationReference(71L, 4, "b".repeat(64)), 41L, TEST_EXECUTION_FENCE))
                .hasMessage("EXCHANGE_INSTALLATION_QUERY_UNAVAILABLE");
        when(caller.tenantId()).thenReturn(12L);
        assertThatThrownBy(() -> service.resolve(caller, installation, 41L, TEST_EXECUTION_FENCE)).hasMessage("EXCHANGE_INSTALLATION_QUERY_UNAVAILABLE");
        verify(validation, never()).validate(any(), any(), any(), org.mockito.ArgumentMatchers.any(io.saasforge.metadata.installation.NativeExecutionFence.class));
    }
}
