package io.saasforge.app.sandbox;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.sandbox.web.SandboxManagementController;
import io.saasforge.asynctask.port.AsyncJobExecutionLane;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.file.port.GetObjectResponse;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.PresignedAccessRequest;
import io.saasforge.file.port.PresignedAccessResponse;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PresignedUploadResponse;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.application.SandboxAsyncJobSubmitter;
import io.saasforge.sandbox.autoconfigure.SandboxMaintenance;
import io.saasforge.sandbox.opensandbox.OpenSandboxSandboxProvider;
import io.saasforge.sandbox.port.SandboxArtifactPort;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.URI;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
        classes = SaaSForgeApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "saasforge.redis.enabled=false",
                "saasforge.messaging.enabled=false",
                "saasforge.ocr.enabled=false",
                "saasforge.ai.enabled=false",
                "saasforge.sandbox.enabled=true",
                "saasforge.sandbox.maintenance.enabled=true",
                "saasforge.sandbox.opensandbox.enabled=true",
                "saasforge.sandbox.credentials.active-key-version=v1",
                "saasforge.sandbox.credentials.keys-by-version.v1="
                        + "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="
        }
)
@Import(SandboxApplicationTestConfiguration.class)
@org.springframework.test.annotation.DirtiesContext(
        classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS
)
class SandboxApplicationContextSmokeTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @org.junit.jupiter.api.AfterAll
    static void closeApplicationBeforeDatabase(
            @Autowired org.springframework.context.ConfigurableApplicationContext context
    ) {
        assertThat(POSTGRES.isRunning()).isTrue();
        var pool = context.getBean(com.zaxxer.hikari.HikariDataSource.class);
        new org.springframework.test.context.TestContextManager(SandboxApplicationContextSmokeTest.class)
                .getTestContext()
                .markApplicationContextDirty(org.springframework.test.annotation.DirtiesContext.HierarchyMode.EXHAUSTIVE);
        assertThat(context.isActive()).isFalse();
        assertThat(pool.isClosed()).isTrue();
    }

    @Autowired
    private SandboxGateway gateway;

    @Autowired
    private SandboxMaintenance sandboxMaintenance;

    @Autowired
    private SandboxAsyncJobSubmitter sandboxAsyncJobSubmitter;

    @Autowired
    @Qualifier("sandboxDeliveryExecutor")
    private ThreadPoolTaskExecutor sandboxDeliveryExecutor;

    @Autowired
    @Qualifier("sandboxAsyncJobExecutionLane")
    private AsyncJobExecutionLane sandboxAsyncJobExecutionLane;

    @Autowired
    @Qualifier("sandboxOperationAsyncJobHandler")
    private AsyncJobHandler sandboxOperationAsyncJobHandler;

    @Autowired
    private SandboxArtifactPort sandboxArtifactPort;

    @Autowired
    private SandboxProviderCredentialPort sandboxProviderCredentialPort;

    @Autowired(required = false)
    private SandboxManagementController sandboxManagementController;

    @Autowired(required = false)
    private OpenSandboxSandboxProvider openSandboxSandboxProvider;

    @Autowired
    @Qualifier("asyncJobTrigger")
    private AsyncJobTrigger asyncJobTrigger;

    @Autowired
    private io.saasforge.app.agent.sandbox.AgentSandboxCapabilityPublicationValidator sandboxPublicationValidator;

    @Autowired
    private io.saasforge.agent.application.capability.AgentCapabilityPublicationService capabilityPublicationService;

    @Autowired private io.saasforge.sandbox.port.SandboxNativeExecutionRepository nativeExecutions;
    @Autowired private io.saasforge.sandbox.port.SandboxNativeDispatchGuard nativeGuard;
    @Autowired private io.saasforge.sandbox.application.execution.SandboxNativeExecutionService nativeService;

    @Test
    void contextExposesSandboxCriticalChain() {
        assertThat(asyncJobTrigger.supports(io.saasforge.asynctask.core.AsyncJobTriggerMode.THREAD)).isTrue();
        assertThat(asyncJobTrigger.supports(io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED)).isTrue();
        assertThat(gateway).isNotNull();
        assertThat(nativeExecutions).isNotNull();assertThat(nativeGuard).isNotNull();assertThat(nativeService).isNotNull();
        assertThat(org.springframework.test.util.ReflectionTestUtils.getField(sandboxOperationAsyncJobHandler,"nativeDispatchGuard")).isSameAs(nativeGuard);
        assertThat(sandboxMaintenance).isNotNull();
        assertThat(sandboxAsyncJobSubmitter).isNotNull();
        assertThat(sandboxDeliveryExecutor.getThreadNamePrefix()).isEqualTo("sandbox-delivery-");
        assertThat(sandboxDeliveryExecutor.getThreadPoolExecutor().isShutdown()).isFalse();
        assertThat(sandboxAsyncJobExecutionLane).isNotNull();
        assertThat(sandboxOperationAsyncJobHandler.jobType()).isEqualTo("sandbox.operation.delivery");
        assertThat(sandboxArtifactPort).isNotNull();
        assertThat(sandboxProviderCredentialPort.getClass().getSimpleName()).isEqualTo("ManagedSandboxControlCredentials");
        assertThat(sandboxManagementController).isNotNull();
        assertThat(openSandboxSandboxProvider).isNotNull();
        assertThat(sandboxPublicationValidator).isNotNull();
        assertThat(capabilityPublicationService).isNotNull();
    }
}

@TestConfiguration(proxyBeanMethods = false)
class SandboxApplicationTestConfiguration {

    @Bean
    ObjectStoragePort objectStoragePort() {
        return new ObjectStoragePort() {
            @Override
            public PresignedUploadResponse createPresignedUpload(PresignedUploadRequest request) {
                return new PresignedUploadResponse(
                        URI.create("https://storage.test/upload"),
                        "PUT",
                        Map.of(),
                        request.expiresAt()
                );
            }

            @Override
            public void putObject(PutObjectRequest request) {
                // App context smoke only needs a storage adapter bean.
            }

            @Override
            public GetObjectResponse getObject(String objectKey) {
                return new GetObjectResponse(objectKey, "application/octet-stream", 0L, null, new byte[0]);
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
                        request.expiresAt()
                );
            }

            @Override
            public void deleteObject(String objectKey) {
                // App context smoke only needs a storage adapter bean.
            }
        };
    }
}
