package io.saasforge.app.context;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.metadatachange.adapter.ReportMetadataVersionProvider;
import io.saasforge.app.metadatarelease.adapter.ReportRouteResource;
import io.saasforge.metadatachange.core.MetadataResourceRegistry;
import io.saasforge.metadatachange.port.MetadataRevisionReader;
import io.saasforge.metadatarelease.core.routing.RouteRegistry;
import io.saasforge.metadatarelease.core.routing.RouteService;
import io.saasforge.metadatarelease.port.routing.RouteResource;
import io.saasforge.bi.adapter.cache.caffeine.CaffeineBiQueryCache;
import io.saasforge.bi.adapter.dataexchange.DataExchangeBiDatasetQueryAdapter;
import io.saasforge.document.application.DocumentTemplateFileMutationGuard;
import io.saasforge.bi.adapter.iam.IamBiPermissionCatalogAdapter;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.MybatisBiDashboardRepository;
import io.saasforge.bi.adapter.retention.BiDashboardExportRetentionContributor;
import io.saasforge.bi.application.chart.BiChartApplicationService;
import io.saasforge.bi.application.dashboard.BiDashboardApplicationService;
import io.saasforge.bi.application.dashboard.PublishedDashboardQueryService;
import io.saasforge.bi.application.dataset.BiDatasetApplicationService;
import io.saasforge.bi.application.export.BiCsvExportService;
import io.saasforge.bi.application.export.BiPngAuthorizationService;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.bi.application.semantic.BiSemanticApplicationService;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.port.FileMutationGuard;
import io.saasforge.file.port.GetObjectResponse;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.PresignedAccessRequest;
import io.saasforge.file.port.PresignedAccessResponse;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PresignedUploadResponse;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.reporting.adapter.metrics.MicrometerReportingMetrics;
import io.saasforge.reporting.application.execution.ReportExecutionApplicationService;
import io.saasforge.reporting.application.execution.ReportExecutionWorkerService;
import io.saasforge.reporting.application.execution.ReportSnapshotApplicationService;
import io.saasforge.retention.port.RetentionCleanupContributor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.URI;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        classes = SaaSForgeApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "saasforge.redis.enabled=false",
                "saasforge.messaging.enabled=false"
        }
)
@Import(BiApplicationContextSmokeTest.StorageTestConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
class BiApplicationContextSmokeTest {

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private ApplicationContext context;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Test
    void exchangeSharedJdbcPortsAndDatabaseMigrationArePresentInTheRealApplication() {
        assertThat(context.getBean(io.saasforge.dataexchange.application.port.DataSourceConnectionFactory.class))
                .isInstanceOf(io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcDataSourceConnectionFactory.class);
        assertThat(context.getBean(io.saasforge.dataexchange.application.port.ExchangeDataSourceConnectionTester.class))
                .isInstanceOf(io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcDataSourceConnectionTester.class);
        assertThat(context.getBean(io.saasforge.dataexchange.application.port.PreparationDataSourceConnectionFactory.class))
                .isInstanceOf(io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcPreparationConnectionFactory.class);
        assertThat(context.getBean(io.saasforge.dataexchange.application.port.SqlQueryExecutor.class))
                .isInstanceOf(io.saasforge.dataexchange.adapter.sql.jdbc.JdbcSqlQueryExecutor.class);
        assertThat(context.getBean(io.saasforge.dataexchange.application.port.SqlOutputSchemaInferer.class))
                .isInstanceOf(io.saasforge.dataexchange.application.port.PreparedSqlOutputSchemaInferer.class);
        var jdbc = context.getBean(org.springframework.jdbc.core.JdbcTemplate.class);
        assertThat(jdbc.queryForObject("select pg_get_constraintdef(oid) from pg_constraint "
                + "where conname='exchange_data_source_database_type_check'", String.class))
                .contains("MYSQL", "CLICKHOUSE", "POSTGRESQL");
        assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype='f' "
                + "and connamespace='public'::regnamespace", Long.class)).isZero();
    }

    @Test
    void realApplicationContextAutoDiscoversBiAndReportingRuntimeInfrastructure() {
        assertThat(context.getBean(io.saasforge.bi.application.dashboard.BiDashboardShareAuthorityService.class)).isNotNull();
        assertThat(context.getBean(io.saasforge.bi.application.port.BiShareIssuerContextPort.class))
                .isInstanceOf(io.saasforge.app.bi.share.IamBiShareIssuerContextAdapter.class);
        assertThat(context.getBean(io.saasforge.bi.application.port.BiShareQueryAuthorityPort.class))
                .isInstanceOf(io.saasforge.app.bi.share.ExchangeBiShareQueryAuthorityAdapter.class);
        assertThat(context.getBean(io.saasforge.cache.application.CachePolicyRefreshService.class)).isNotNull();
        assertThat(context.getBean(io.saasforge.expression.port.ExpressionEvaluator.class)).isNotNull();
        assertThat(context.getBean(io.saasforge.managedfunction.application.ManagedFunctionService.class)).isNotNull();
        assertThat(context.getBean(io.saasforge.asynctask.port.AsyncJobLocalExecutionUseCase.class)).isNotNull();
        assertThat(context.getBeansOfType(io.saasforge.asynctask.port.AsyncJobDeletionListener.class).values())
                .anySatisfy(listener -> assertThat(listener)
                        .isInstanceOf(io.saasforge.fileparsing.adapter.retention.FileParseAsyncJobRetentionReferences.class));
        assertThat(context.getBean(io.saasforge.managedfunction.port.ManagedFunctionRouteRepository.class))
                .isInstanceOf(io.saasforge.managedfunction.adapter.persistence.mybatis.MybatisManagedFunctionRouteRepository.class);
        assertThat(context.getBean(io.saasforge.managedfunction.adapter.async.LocalAsyncInvocationSupport.class)).isNotNull();
        assertThat(context.getBean(io.saasforge.fileparsing.application.profile.FileParseProfileManagementApplicationService.class)).isNotNull();
        assertThat(context.getBean(io.saasforge.ledger.core.LedgerService.class)).isNotNull();
        assertThat(context.getBean(io.saasforge.app.im.web.ImApiService.class)).isNotNull();
        assertThat(context.getBean(io.saasforge.app.im.stream.ImEventService.class)).isNotNull();
        assertThat(context.getBean(io.saasforge.agent.application.studio.AgentDraftMaterializationService.class)).isNotNull();
        assertThat(context.getBean(io.saasforge.agent.application.studio.AgentStudioPublishService.class)).isNotNull();
        assertThat(context.getBean(io.saasforge.app.agent.studio.AgentPreviewService.class)).isNotNull();
        var renderers = context.getBean(io.saasforge.bi.application.port.BiDashboardRendererCatalogPort.class);
        assertThat(renderers.find("UNDEPLOYED")).isEmpty();
        assertThat(org.springframework.test.util.ReflectionTestUtils.getField(context.getBean(
                io.saasforge.bi.application.dashboard.BiDashboardValidator.class), "renderers")).isSameAs(renderers);
        assertThat(context.getBean(BiDashboardApplicationService.class))
                .isNotNull();
        assertThat(context.getBean(BiDatasetQueryPort.class))
                .isExactlyInstanceOf(DataExchangeBiDatasetQueryAdapter.class);
        assertThat(context.getBean(PublishedExchangeQueryReadService.class))
                .isNotNull();
        assertThat(context.getBean(BiDatasetApplicationService.class))
                .isNotNull();
        assertThat(context.getBean(BiSemanticApplicationService.class))
                .isNotNull();
        assertThat(context.getBean(BiChartApplicationService.class))
                .isNotNull();
        assertThat(context.getBean(PublishedDashboardQueryService.class))
                .isNotNull();
        assertThat(context.getBean(FileApplicationService.class))
                .isNotNull();
        assertThat(context.getBean(BiCsvExportService.class))
                .isNotNull();
        assertThat(context.getBean(BiPngAuthorizationService.class))
                .isNotNull();
        assertThat(context.getBean(CaffeineBiQueryCache.class))
                .isNotNull();
        assertThat(context.getBean(MybatisBiDashboardRepository.class))
                .isNotNull();
        assertThat(context.getBean(IamBiPermissionCatalogAdapter.class))
                .isNotNull();
        assertThat(context.getBean(ReportExecutionApplicationService.class)).isNotNull();
        assertThat(context.getBean(ReportExecutionWorkerService.class)).isNotNull();
        assertThat(context.getBean(ReportSnapshotApplicationService.class)).isNotNull();
        assertThat(context.getBean(MetadataRevisionReader.class)).isNotNull();
        assertThat(context.getBean(MetadataResourceRegistry.class).nativeProvider("REPORT"))
                .contains(context.getBean(ReportMetadataVersionProvider.class));
        assertThat(context.getBean(RouteService.class)).isNotNull();
        assertThat(context.getBeansOfType(RouteResource.class).values())
                .containsExactly(context.getBean(ReportRouteResource.class));
        assertThat(context.getBean(RouteRegistry.class).registered("REPORT_VERSION")).isTrue();

        assertThat(context.getBeansOfType(MicrometerReportingMetrics.class)).isEmpty();
        assertThat(context.getBeansOfType(FileMutationGuard.class).values())
                .anySatisfy(policy -> {
                    assertThat(policy).isInstanceOf(DocumentTemplateFileMutationGuard.class);
                });
        assertThat(context.getBeansOfType(RetentionCleanupContributor.class).values())
                .anySatisfy(contributor ->
                        assertThat(contributor.targetCode()).isEqualTo("bi-dashboard-export"));
        assertThat(context.getBeansOfType(RetentionCleanupContributor.class).values())
                .anySatisfy(contributor ->
                        assertThat(contributor.targetCode()).isEqualTo("report-runtime"));
    }

    @Test
    void defaultNativeMetadataOwnersHavePublicationProvidersInTheRealApplication() {
        assertThat(context.getBean(io.saasforge.metadatarelease.core.publication.MetadataPublicationService.class)).isNotNull();
        var types = context.getBeansOfType(io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider.class)
                .values().stream().map(io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider::resourceType).toList();
        assertThat(types).doesNotHaveDuplicates().contains(
                "CACHE_POLICY", "REPORT", "BI_DATASET", "BI_DIMENSION", "BI_METRIC", "BI_CHART", "BI_DASHBOARD",
                "EXCHANGE_DATA_SOURCE", "EXCHANGE_QUERY", "EXCHANGE_TEMPLATE", "MESSAGE_TEMPLATE",
                "WORKFLOW_TEMPLATE", "FILE_PARSE_PROFILE", "CONTRACT_TEMPLATE", "DOCUMENT_TEMPLATE",
                "MESSAGE_EVENT_RULE", "IAM_INITIALIZATION_TEMPLATE", "AI_PROMPT", "AGENT_POLICY");
    }

    @Test
    void nativeBindingResolversAndTheirRegistryWorkInTheRealApplicationWithoutSendingMessages() {
        assertThat(context.getBean(io.saasforge.metadatarelease.core.EnvironmentBindingService.class)).isNotNull();
        var resolvers = context.getBeansOfType(io.saasforge.metadatarelease.port.EnvironmentBindingResolver.class).values();
        assertThat(resolvers).extracting(io.saasforge.metadatarelease.port.EnvironmentBindingResolver::kind).doesNotHaveDuplicates().contains(
                io.saasforge.metadatarelease.core.model.BindingValue.Kind.TENANT,
                io.saasforge.metadatarelease.core.model.BindingValue.Kind.EXCHANGE_DATA_SOURCE,
                io.saasforge.metadatarelease.core.model.BindingValue.Kind.CODE_EXECUTOR,
                io.saasforge.metadatarelease.core.model.BindingValue.Kind.MESSAGE_PROVIDER,
                io.saasforge.metadatarelease.core.model.BindingValue.Kind.SIGNING_ENTITY,
                io.saasforge.metadatarelease.core.model.BindingValue.Kind.SIGNING_SIGNER,
                io.saasforge.metadatarelease.core.model.BindingValue.Kind.SIGNING_SEAL,
                io.saasforge.metadatarelease.core.model.BindingValue.Kind.PERMISSION,
                io.saasforge.metadatarelease.core.model.BindingValue.Kind.DATA_SCOPE,
                io.saasforge.metadatarelease.core.model.BindingValue.Kind.BUSINESS_REFERENCE);
        context.getBean(org.springframework.jdbc.core.JdbcTemplate.class)
                .update("update sys_user set status='ACTIVE',updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference='test:BiApplicationContextSmokeTest',updated_at=now(),version_no=version_no+1 where id=1 and status<>'ACTIVE'");
        var security = context.getBean(io.saasforge.iam.application.IamAuthenticationService.class)
                .createSecurityContext(1L, 1L, new io.saasforge.security.AppContext(1L, "platform", "Platform Console", 0));
        var access = new io.saasforge.metadatarelease.core.model.ReleaseAccess(1L, "platform", 1L,
                new io.saasforge.metadatarelease.core.model.ReleaseActor(io.saasforge.security.PrincipalType.SYS_USER, 1L, null), security);
        String contract = "{\"schemaVersion\":1,\"channel\":\"INBOX\",\"contentFormat\":\"PLAIN_TEXT\",\"providerSendMode\":null,\"routingMode\":null}";
        var requirement = new io.saasforge.metadatarelease.core.model.EnvironmentRequirement("inbox", "MESSAGE_PROVIDER", contract,
                new io.saasforge.metadatarelease.core.json.PortableArtifactJson().digest(contract));
        var registry = context.getBean(io.saasforge.metadatarelease.core.EnvironmentBindingRegistry.class);
        var candidate = registry.candidates(new io.saasforge.metadatarelease.core.model.BindingScope(access,new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP,1L,null),"metadata-release:binding:read"), requirement, new io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery(0, 20, ""))
                .items().getFirst();
        var binding = registry.resolve(new io.saasforge.metadatarelease.core.model.BindingScope(access,new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP,1L,null),"metadata-release:binding:write"), requirement, candidate.value());
        assertThat(registry.revalidate(new io.saasforge.metadatarelease.core.model.BindingScope(access,new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP,1L,null),"metadata-release:binding:write"), requirement, binding).valid()).isTrue();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class StorageTestConfiguration {

        @Bean
        ObjectStoragePort objectStoragePort() {
            return new ObjectStoragePort() {
                @Override
                public PresignedUploadResponse createPresignedUpload(
                        PresignedUploadRequest request
                ) {
                    return new PresignedUploadResponse(
                            URI.create("https://storage.test/upload"),
                            "PUT",
                            Map.of(),
                            request.expiresAt()
                    );
                }

                @Override
                public void putObject(PutObjectRequest request) {
                    // In-app BI assembly smoke test only needs a real storage port bean.
                }

                @Override
                public GetObjectResponse getObject(String objectKey) {
                    return new GetObjectResponse(
                            objectKey, "application/octet-stream", 0L, null, new byte[0]);
                }

                @Override
                public ObjectMetadata getObjectMetadata(String objectKey) {
                    return new ObjectMetadata(objectKey, "application/octet-stream", 0L, null);
                }

                @Override
                public PresignedAccessResponse createPresignedAccess(
                        PresignedAccessRequest request
                ) {
                    return new PresignedAccessResponse(
                            URI.create("https://storage.test/download"),
                            "GET",
                            Map.of(),
                            Instant.now()
                    );
                }

                @Override
                public void deleteObject(String objectKey) {
                    // No-op test storage.
                }
            };
        }
    }
}
