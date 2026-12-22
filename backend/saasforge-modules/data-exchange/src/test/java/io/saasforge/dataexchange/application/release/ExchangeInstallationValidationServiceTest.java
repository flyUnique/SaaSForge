package io.saasforge.dataexchange.application.release;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.datasource.DataSourceConnectionTestResult;
import io.saasforge.dataexchange.application.importing.ImportHandlerRegistry;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevision;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceConnectionTester;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeFilePort;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateDefinitionValidator;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.PreparationDataSourceConnectionFactory;
import io.saasforge.dataexchange.application.port.PreparedSqlOutputSchemaInferer;
import io.saasforge.dataexchange.application.port.QueryVersionBindingRepository;
import io.saasforge.dataexchange.application.port.SqlSafetyValidator;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.common.VersionAudit;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.TransactionDefinition;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExchangeInstallationValidationServiceTest {
    private static final io.saasforge.metadata.installation.NativeExecutionFence TEST_EXECUTION_FENCE = org.mockito.Mockito.mock(io.saasforge.metadata.installation.NativeExecutionFence.class, org.mockito.Mockito.CALLS_REAL_METHODS);
    @Test
    void doesNotIssueAProofWhenConfigurationWasRevokedDuringExternalValidation() {
        var owner = new NativeMetadataOwner(MetadataScope.TENANT, 11L, 7L);
        var ref = new ExchangeCandidateRef(owner, ExchangeResourceType.DATA_SOURCE, 101L, 201L,
                new NativeInstallationReference(301L, 3, "a".repeat(64)), 7L, "source");
        var now = Instant.parse("2026-10-04T12:00:00Z");
        var bindings = new ExchangeCandidateBindings(ref, false,
                new ExchangeCandidateBindings.DataSourceTarget(owner, 101L, 201L, "b".repeat(64), 401L,
                        "c".repeat(64), ExchangeContentDigest.sha256("{}"), false, ref), null, null, null);
        var candidate = new ExchangeInstallationCandidateRepository.Candidate(ref, "b".repeat(64), bindings,
                VersionAudit.created(701L, now), ExchangeVersionStatus.SEALED);
        var original = new SecurityContext(new TenantContext(7L, "tenant", "ORGANIZATION", "Tenant", 1L),
                new AppContext(11L, "app", "App", 1L), new SecurityActor(PrincipalType.SYS_USER, 701L, "Editor", "INTERNAL"),
                Set.of(), Set.of("data-exchange:data-source:update"), List.of(), "validation");
        var access = mock(MetadataOwnerAuthorizationPort.class);
        when(access.requireAllowed(any(), any(), any())).thenReturn(new MetadataOwnerAuthorizationPort.Authorization(owner, "tenant", false));
        var candidates = mock(ExchangeInstallationCandidateRepository.class);
        when(candidates.find(ref)).thenReturn(Optional.of(candidate));
        when(candidates.lock(ref)).thenReturn(Optional.of(candidate));
        when(candidates.validationTime()).thenReturn(now);
        when(candidates.lockOwnedResource(owner, ref.type(), ref.resourceId())).thenReturn(true);
        when(candidates.lockHead(any())).thenReturn(Optional.of(new ExchangeInstallationFinalizer.Head(null, false,
                "d".repeat(64), "e".repeat(64), false)));
        var sources = mock(ExchangeDataSourceRepository.class);
        when(sources.findForAcquisition(11L, 101L)).thenReturn(Optional.of(ExchangeDataSource.create(101L, 11L, "SOURCE", MetadataScope.TENANT, 7L, now)));
        var version = mock(ExchangeDataSourceVersion.class);
        when(version.dataSourceId()).thenReturn(101L);
        when(version.contentDigest()).thenReturn("b".repeat(64));
        when(sources.findVersion(11L, 7L, 201L)).thenReturn(Optional.of(version));
        var configurations = mock(DataSourceConfigurationRevisionService.class);
        var revision = mock(DataSourceConfigurationRevision.class);
        when(revision.dataSourceId()).thenReturn(101L);
        when(revision.dataSourceVersionId()).thenReturn(201L);
        when(revision.dataSourceVersionDigest()).thenReturn("b".repeat(64));
        when(revision.configurationIdentityDigest()).thenReturn("c".repeat(64));
        when(revision.connectionSnapshotJson()).thenReturn("{}");
        when(configurations.verifyCandidateInstallationBinding(original, owner, 401L, 201L, "b".repeat(64))).thenReturn(revision);
        when(configurations.lockCandidateInstallationBinding(original, owner, 401L, 201L, "b".repeat(64)))
                .thenThrow(new IllegalStateException("DATA_SOURCE_CONFIG_REVISION_REVOKED"));
        var connectionTests = mock(ExchangeDataSourceConnectionTester.class);
        when(connectionTests.testBound(org.mockito.ArgumentMatchers.any(
                io.saasforge.dataexchange.application.port.JdbcCredentialExecution.class), any(), eq(version), eq(revision)))
                .thenReturn(DataSourceConnectionTestResult.succeeded(201L, "connected before revocation"));
        var service = new ExchangeInstallationValidationService(candidates, sources, mock(ExchangeQueryRepository.class),
                mock(ExchangeTemplateRepository.class), configurations, connectionTests, mock(PreparationDataSourceConnectionFactory.class),
                mock(PreparedSqlOutputSchemaInferer.class), mock(SqlSafetyValidator.class), mock(ExchangeTemplateDefinitionValidator.class),
                mock(ExchangeFilePort.class), new ImportHandlerRegistry(List.of()), mock(QueryVersionBindingRepository.class), access,
                new TransactionTemplate(new LocalTransactions()));
        assertThatThrownBy(() -> service.validate(original, ref, candidate.subjectDigest(), TEST_EXECUTION_FENCE))
                .hasMessage("DATA_SOURCE_CONFIG_REVISION_REVOKED");
        verify(candidates, never()).recordValidation(any());
    }

    private static final class LocalTransactions extends AbstractPlatformTransactionManager {
        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object transaction, TransactionDefinition definition) { }
        @Override protected void doCommit(DefaultTransactionStatus status) { }
        @Override protected void doRollback(DefaultTransactionStatus status) { }
    }
}
