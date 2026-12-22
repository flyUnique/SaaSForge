package io.saasforge.app.context;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.metadatarelease.adapter.ReportFrontendCapabilityCatalog;
import io.saasforge.app.metadatarelease.adapter.ReportRouteResource;
import io.saasforge.app.metadatarelease.adapter.ReportReleaseObservationAdapter;
import io.saasforge.metadatarelease.core.routing.RouteRegistry;
import io.saasforge.metadatarelease.core.routing.RouteService;
import io.saasforge.metadatarelease.core.routing.RouteObservationService;
import io.saasforge.metadatarelease.port.routing.RouteManagementAccess;
import io.saasforge.app.metadatarelease.adapter.ReportVersionMetadataContributor;
import io.saasforge.app.metadatarelease.query.InstalledResourceQueryService;
import io.saasforge.file.port.GetObjectResponse;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.PresignedAccessRequest;
import io.saasforge.file.port.PresignedAccessResponse;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PresignedUploadResponse;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.reporting.adapter.async.ReportExportAsyncJobHandler;
import io.saasforge.reporting.adapter.async.ReportExecutionAsyncJobHandler;
import io.saasforge.reporting.adapter.iam.IamReportExecutionContextAdapter;
import io.saasforge.reporting.adapter.retention.ReportRuntimeRetentionContributor;
import io.saasforge.reporting.application.definition.ReportDefinitionApplicationService;
import io.saasforge.reporting.application.business.ReportBusinessSnapshotApplicationService;
import io.saasforge.reporting.application.port.ReportBusinessSnapshotAccessPort;
import io.saasforge.reporting.application.execution.ReportExecutionApplicationService;
import io.saasforge.reporting.application.export.ReportWorkbookXlsxAssembler;
import io.saasforge.reporting.application.operations.ReportOperationsQueryService;
import io.saasforge.reporting.application.port.ReportFilePort;
import io.saasforge.reporting.application.port.ReportExecutionContextPort;
import io.saasforge.reporting.application.port.ReportDatasetReleasePort;
import io.saasforge.reporting.application.port.ReportShareLinkPort;
import io.saasforge.reporting.application.preview.ReportPreviewApplicationService;
import io.saasforge.reporting.application.release.ReportMetadataReleaseService;
import io.saasforge.reporting.application.renderer.ReportRendererCatalog;
import io.saasforge.reporting.application.share.ReportSnapshotShareApplicationService;
import io.saasforge.sharelink.application.ResourceShareLinkApplicationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import io.saasforge.security.AppContextResolver;
import org.springframework.test.util.ReflectionTestUtils;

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
@Import(ReportingApplicationContextSmokeTest.StorageTestConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
class ReportingApplicationContextSmokeTest {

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
    void enabledApplicationProvidesTheCriticalReportingChain() {
        assertThat(context.getBeansOfType(ReportExecutionContextPort.class)).hasSize(1);
        assertThat(context.getBeansOfType(IamReportExecutionContextAdapter.class)).hasSize(1);
        assertThat(ReflectionTestUtils.getField(context.getBean(IamReportExecutionContextAdapter.class), "appContextResolver"))
                .isSameAs(context.getBean(AppContextResolver.class));
        assertThat(context.getBeansOfType(ReportDefinitionApplicationService.class)).hasSize(1);
        assertThat(context.getBeansOfType(InstalledResourceQueryService.class)).hasSize(1);
        assertThat(context.getBeansOfType(ReportDatasetReleasePort.class)).hasSize(1);
        assertThat(context.getBeansOfType(ReportPreviewApplicationService.class)).hasSize(1);
        assertThat(context.getBeansOfType(ReportExecutionApplicationService.class)).hasSize(1);
        assertThat(context.getBeansOfType(ReportBusinessSnapshotApplicationService.class)).hasSize(1);
        assertThat(context.getBeansOfType(ReportBusinessSnapshotAccessPort.class)).hasSize(1);
        assertThat(context.getBeansOfType(ReportOperationsQueryService.class)).hasSize(1);
        assertThat(context.getBeansOfType(ReportExecutionAsyncJobHandler.class)).hasSize(1);
        assertThat(context.getBeansOfType(ReportFilePort.class)).hasSize(1);
        assertThat(context.getBeansOfType(ReportWorkbookXlsxAssembler.class)).hasSize(1);
        assertThat(context.getBeansOfType(ReportExportAsyncJobHandler.class)).hasSize(1);
        assertThat(context.getBeansOfType(ResourceShareLinkApplicationService.class)).hasSize(1);
        assertThat(context.getBeansOfType(ReportShareLinkPort.class)).hasSize(1);
        assertThat(context.getBeansOfType(ReportSnapshotShareApplicationService.class)).hasSize(1);
        assertThat(context.getBeansOfType(ReportRuntimeRetentionContributor.class)).hasSize(1);
        assertThat(context.getBeansOfType(ReportMetadataReleaseService.class)).hasSize(1);
        assertThat(context.getBeansOfType(ReportVersionMetadataContributor.class)).hasSize(1);
        assertThat(context.getBeansOfType(ReportFrontendCapabilityCatalog.class)).hasSize(1);
        assertThat(context.getBeansOfType(RouteRegistry.class)).hasSize(1);
        assertThat(context.getBeansOfType(RouteService.class)).hasSize(1);
        assertThat(context.getBeansOfType(RouteManagementAccess.class)).hasSize(1);
        assertThat(context.getBeansOfType(RouteObservationService.class)).hasSize(1);
        assertThat(context.getBeansOfType(ReportRouteResource.class)).hasSize(1);
        assertThat(context.getBeansOfType(ReportReleaseObservationAdapter.class)).hasSize(1);
        assertThat(context.getBean(RouteRegistry.class).registered("REPORT_VERSION")).isTrue();
        assertThat(context.getBean(ReportRendererCatalog.class).definitions())
                .extracting(definition -> definition.rendererKey() + ":" + definition.contractVersion())
                .containsExactly("operation_summary:v1", "operation_summary:v2");
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class StorageTestConfiguration {

        @Bean
        ObjectStoragePort objectStoragePort() {
            return new ObjectStoragePort() {
                @Override
                public PresignedUploadResponse createPresignedUpload(PresignedUploadRequest request) {
                    return new PresignedUploadResponse(
                            URI.create("https://storage.test/upload"),
                            "PUT",
                            Map.of(),
                            request.expiresAt());
                }

                @Override
                public void putObject(PutObjectRequest request) {
                    // Application assembly only requires a storage port bean.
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
                public PresignedAccessResponse createPresignedAccess(PresignedAccessRequest request) {
                    return new PresignedAccessResponse(
                            URI.create("https://storage.test/download"),
                            "GET",
                            Map.of(),
                            Instant.parse("2026-08-22T00:00:00Z"));
                }

                @Override
                public void deleteObject(String objectKey) {
                    // No-op test storage.
                }
            };
        }
    }
}
