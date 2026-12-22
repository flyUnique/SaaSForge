package io.saasforge.app.ocr;

import io.saasforge.fileparsing.adapter.capability.DocumentOcrExtractProcessor;
import io.saasforge.fileparsing.adapter.capability.DocumentRoutedExtractProcessor;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.credential.httpprovider.NativeOcrProviderRegistration;
import io.saasforge.app.credential.upgrade.NativeOcrProviderAdoptionFixture;
import io.saasforge.app.credential.httpprovider.ControlledNativeOcrVault;
import io.saasforge.credential.core.model.CredentialMaterial.CloudAccessKey;
import io.saasforge.credential.core.model.CredentialMaterial.CloudVendor;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands;
import io.saasforge.fileparsing.application.debug.FileParseDebugCaseService;
import io.saasforge.fileparsing.application.debug.FileParseDebugPlanFactory.TargetChoice;
import io.saasforge.fileparsing.application.debug.FileParseDebugRunCommands;
import io.saasforge.fileparsing.application.debug.FileParseDebugRunService;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Side;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseState;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode;
import io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions;
import io.saasforge.ocr.port.OcrNativeCredentials.Target;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobScheduler;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.file.adapter.storage.minio.MinioObjectStoragePort;
import io.saasforge.file.application.CreateFileAccessUrlCommand;
import io.saasforge.file.application.DirectFileUploadCommand;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileNotFoundException;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.ocr.adapter.provider.OcrLayoutBuilder;
import io.saasforge.ocr.adapter.provider.customhttp.CustomHttpOcrProvider;
import io.saasforge.ocr.adapter.provider.volcengine.VolcengineOcrProvider;
import io.saasforge.ocr.adapter.provider.huawei.HuaweiOcrProvider;
import io.saasforge.ocr.adapter.provider.local.LocalOcrProvider;
import io.saasforge.ocr.application.OcrApplicationService;
import io.saasforge.ocr.application.OcrCapabilityException;
import io.saasforge.ocr.application.OcrProviderRegistry;
import io.saasforge.ocr.application.OcrExecutionProfileRegistry;
import io.saasforge.ocr.application.OcrProfileSelection;
import io.saasforge.ocr.application.SubmitOcrRecognitionCommand;
import io.saasforge.ocr.application.SynchronousOcrCommand;
import io.saasforge.ocr.application.SynchronousOcrRecognitionService;
import io.saasforge.ocr.domain.OcrField;
import io.saasforge.ocr.domain.OcrLayout;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.domain.OcrTextBlock;
import io.saasforge.ocr.port.OcrRecognitionRepository;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import io.saasforge.testsupport.ControlledHttpsIdentity;
import okhttp3.OkHttpClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestContextManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

import javax.imageio.ImageIO;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.security.KeyStore;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Full application services, current Flyway, MinIO and task runtime; only cloud HTTP is local. */
@SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "spring.autoconfigure.exclude=io.saasforge.scheduledtask.autoconfigure.ScheduledTaskSpringSchedulerAutoConfiguration",
                "saasforge.redis.enabled=false", "saasforge.messaging.enabled=false", "saasforge.ai.enabled=false",
                "saasforge.sandbox.enabled=false", "saasforge.scheduled-task.bootstrap-enabled=false",
                "saasforge.ocr.enabled=true", "saasforge.ocr.provider=custom-http",
                "saasforge.ocr.aliyun.access-key-id=", "saasforge.ocr.aliyun.access-key-secret=",
                "saasforge.ocr.tencent.secret-id=", "saasforge.ocr.tencent.secret-key=",
                "saasforge.ocr.aliyun.managed-enabled=true", "saasforge.ocr.tencent.managed-enabled=true",
                "saasforge.credential.keyring.active-version=controlled-ocr",
                "saasforge.credential.keyring.keys.controlled-ocr=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                "saasforge.ocr.volcengine.access-key-id=synthetic-access-id",
                "saasforge.ocr.volcengine.secret-access-key=synthetic-secret-key",
                "saasforge.ocr.volcengine.session-token=",
                "saasforge.ocr.volcengine.region=cn-north-1", "saasforge.ocr.request-timeout=5s",
                "saasforge.ocr.huawei.access-key-id=synthetic-huawei-ak", "saasforge.ocr.huawei.secret-access-key=synthetic-huawei-sk",
                "saasforge.ocr.huawei.project-id=synthetic-project", "saasforge.ocr.huawei.session-token=",
                "saasforge.ocr.local.protocol=BASE64_FORM", "saasforge.ocr.local.authorization=synthetic-local-native",
                "saasforge.ocr.local.source-allowed-hosts=127.0.0.1", "saasforge.ocr.local.allow-private-sources=true",
                "saasforge.ocr.url-credentials.active-key-version=test-v1",
                "saasforge.ocr.url-credentials.keys-by-version.test-v1=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                "saasforge.async-task.retry-delay=100ms", "saasforge.file.storage.provider=minio",
                "saasforge.file.storage.minio-region=us-east-1", "spring.main.keep-alive=false",
                "logging.file.name=/tmp/saasforge-ocr-runtime-business-flow-app.log"
        })
@Import({OcrFileParsingFlowFixture.FixtureConfiguration.class, OcrRuntimeRoutingBusinessFlowTest.AnonymousCustomOcrConfiguration.class,
        ControlledNativeOcrVault.Configuration.class})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
@org.junit.jupiter.api.TestMethodOrder(org.junit.jupiter.api.MethodOrderer.OrderAnnotation.class)
class OcrRuntimeRoutingBusinessFlowTest {
    private static final long APP_A = 94001L;
    private static final long APP_B = 94002L;
    private static final long TENANT = 95001L;
    private static final long OTHER_TENANT = 95002L;
    private static final long USER = 96001L;
    private static final String BIZ_TYPE = "OCR_RUNTIME_FLOW";
    private static final String BIZ_ROLE = "INPUT";
    private static final String BUCKET = "ocr-flow-" + UUID.randomUUID();
    private static final String STORAGE_USER = "ocr-runtime-fixture";
    private static final String STORAGE_SECRET = UUID.randomUUID().toString();
    private static final JsonMapper JSON = new JsonMapper();
    private static final byte[] IMAGE = image();
    private static final CloudFixture CLOUD = new CloudFixture();
    private static final NativeCloudFixture NATIVE_CLOUD = new NativeCloudFixture();

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(System.getProperty(
            "saasforge.ocrNativeOwners.postgresImage", "postgres:16-alpine"))
            .withDatabaseName("ocr_runtime_business_flow");
    @Container
    private static final GenericContainer<?> MINIO = new GenericContainer<>(
            DockerImageName.parse(System.getProperty("saasforge.test.minio-image",
                    "minio/minio:RELEASE.2025-09-07T16-13-09Z")))
            .withEnv("MINIO_ROOT_USER", STORAGE_USER).withEnv("MINIO_ROOT_PASSWORD", STORAGE_SECRET)
            .withCommand("server", "/data", "--console-address", ":9001")
            .withExposedPorts(9000).waitingFor(Wait.forHttp("/minio/health/ready").forPort(9000));

    @Autowired private ConfigurableApplicationContext application;
    @Autowired private DataSource dataSource;
    @Autowired private JdbcTemplate jdbc;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    private FileApplicationService files;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    private io.saasforge.fileparsing.port.FileParseArtifactPort artifactPort;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    private FileParseResourceCalls resourceCalls;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    private DocumentOcrExtractProcessor documentOcr;
    @Autowired private DocumentRoutedExtractProcessor routedExtract;
    @Autowired private OcrApplicationService ocr;
    @Autowired private SynchronousOcrRecognitionService sync;
    @Autowired private OcrProviderRegistry providers;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    private OcrExecutionProfileRegistry executionProfiles;
    @Autowired private OcrRecognitionRepository recognitions;
    @Autowired private AsyncJobRepository jobs;
    @Autowired private AsyncJobScheduler scheduler;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private ControlledNativeOcrVault nativeVault;
    @Autowired private CredentialManagementService credentialWrites;
    @Autowired private CredentialBindingService credentialBindings;
    private int fixtureFailuresBefore;

    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    static class AnonymousCustomOcrConfiguration {
        @org.springframework.context.annotation.Bean
        OkHttpClient nativeOcrSdkHttpClient() { return NATIVE_CLOUD.transport; }

        @org.springframework.context.annotation.Bean
        org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy verifiedAnonymousCustomOcr() {
            return flyway -> NativeOcrProviderAdoptionFixture.migrate(flyway,
                    Map.of("OCR_ENABLED", "true", "OCR_CUSTOM_HTTP_AUTH_MODE", "ANONYMOUS",
                            "OCR_CUSTOM_HTTP_BASE_URL", CLOUD.endpoint("/custom")),
                    Map.of("OCR_ENABLED", "true", "OCR_ALIYUN_ENDPOINT", NATIVE_CLOUD.origin.getRawAuthority(),
                            "OCR_ALIYUN_ACCESS_KEY_ID", NativeCloudFixture.KEY_ID, "OCR_ALIYUN_ACCESS_KEY_SECRET", NativeCloudFixture.SECRET,
                            "OCR_ALIYUN_SESSION_TOKEN", NativeCloudFixture.TOKEN,
                            "OCR_ALIYUN_CREDENTIAL_EXPIRES_AT", Instant.now().plusSeconds(600).toString()));
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("saasforge.file.storage.endpoint", () -> "http://127.0.0.1:" + MINIO.getMappedPort(9000));
        registry.add("saasforge.file.storage.bucket", () -> BUCKET);
        registry.add("saasforge.file.storage.access-key", () -> STORAGE_USER);
        registry.add("saasforge.file.storage.secret-key", () -> STORAGE_SECRET);
        registry.add("saasforge.ocr.custom-http.auth-mode", () -> "ANONYMOUS");
        registry.add("saasforge.ocr.custom-http.base-url", () -> CLOUD.endpoint("/custom"));
        registry.add("saasforge.ocr.volcengine.endpoint", () -> CLOUD.endpoint("/"));
        registry.add("saasforge.ocr.huawei.endpoint", () -> CLOUD.endpoint("/"));
        registry.add("saasforge.ocr.aliyun.endpoint", () -> NATIVE_CLOUD.origin.toString());
        registry.add("saasforge.ocr.aliyun.provider-id", () -> NativeOcrProviderRegistration.LEGACY_ALIYUN_ID);
        registry.add("saasforge.ocr.tencent.endpoint", () -> NATIVE_CLOUD.origin.toString());
        registry.add("saasforge.ocr.tencent.provider-id", () -> NativeOcrProviderRegistration.LEGACY_TENCENT_ID);
        registry.add("saasforge.ocr.local.endpoint", () -> CLOUD.endpoint("/native-local"));
        for (int index = 0; index < 2; index++) {
            long appId = index == 0 ? APP_A : APP_B;
            String protocol = index == 0 ? "MULTIPART" : "BASE64_FORM";
            String prefix = "saasforge.ocr.profiles[" + index + "]";
            registry.add(prefix + ".source-app-id", () -> appId);
            registry.add(prefix + ".code", () -> "async-native");
            registry.add(prefix + ".version", () -> "protocol-1");
            registry.add(prefix + ".provider-code", () -> "local");
            registry.add(prefix + ".options.protocol", () -> protocol);
        }
        for (int index = 2; index < 4; index++) {
            String provider = index == 2 ? "aliyun" : "tencent";
            String prefix = "saasforge.ocr.profiles[" + index + "]";
            registry.add(prefix + ".source-app-id", () -> APP_A);
            registry.add(prefix + ".code", () -> "fixture-" + provider);
            registry.add(prefix + ".version", () -> "1");
            registry.add(prefix + ".provider-code", () -> provider);
        }
    }

    @BeforeEach
    void scope() throws Exception {
        PlatformSchemaFixture.seedScope(dataSource, APP_A, TENANT);
        PlatformSchemaFixture.seedScope(dataSource, APP_B, TENANT);
        PlatformSchemaFixture.seedScope(dataSource, APP_A, OTHER_TENANT);
        jdbc.update("""
                insert into ocr_native_provider_app_grant(provider_id,provider_revision,app_id,granted_execution_ref,granted_at)
                select provider_id,revision,?,'test:ocr-runtime-approved-app',clock_timestamp()
                from ocr_native_provider_registration where provider_id=? and state='ACTIVE'
                on conflict do nothing
                """, APP_A, NativeOcrProviderRegistration.LEGACY_ALIYUN_ID);
        for (long user : List.of(USER, USER + 1)) {
            jdbc.update("""
                    insert into sys_user (id,user_type,username,display_name,status,created_at,updated_at,
                        created_by_type,created_by_id,created_execution_reference,
                        updated_by_type,updated_by_id,updated_execution_reference,version_no)
                    values (?,'INTERNAL',?,'Synthetic OCR operator','ACTIVE',now(),now(),
                        'SYSTEM',null,'test:OcrRuntimeRoutingBusinessFlowTest',
                        'SYSTEM',null,'test:OcrRuntimeRoutingBusinessFlowTest',0)
                    on conflict (id) do nothing
                    """, user, "ocr-runtime-user-" + user);
        }
        // The worker restores the persisted requester through the real IAM membership/App gates.
        long tenantAppId = 980001L;
        for (long[] scope : List.of(new long[]{APP_A, TENANT}, new long[]{APP_B, TENANT},
                new long[]{APP_A, OTHER_TENANT})) {
            jdbc.update("""
                    insert into sys_tenant_app(id,tenant_id,app_id,status,config_payload,enabled_at,
                        created_at,updated_at,version_no)
                    values(?,?,?,'ACTIVE','{}'::jsonb,now(),now(),now(),0)
                    on conflict(id) do nothing
                    """, tenantAppId++, scope[1], scope[0]);
        }
        long membershipId = 981001L;
        for (long tenant : List.of(TENANT, OTHER_TENANT)) {
            for (long user : List.of(USER, USER + 1)) {
                jdbc.update("""
                        insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at)
                        values(?,?,?,'ACTIVE',now(),now()) on conflict(id) do nothing
                        """, membershipId++, user, tenant);
            }
        }
        var authentication = application.getBean(io.saasforge.iam.application.IamAuthenticationService.class);
        var appContexts = application.getBean(io.saasforge.security.AppContextResolver.class);
        for (long app : List.of(APP_A, APP_B)) {
            var restored = authentication.createSecurityContext(USER, TENANT, appContexts.requireAppContext(app));
            assertThat(restored.actor().actorId()).isEqualTo(USER);
            assertThat(restored.appId()).isEqualTo(app);
            assertThat(restored.tenantId()).isEqualTo(TENANT);
            var maintainer=new SecurityContext(restored.tenantContext(),restored.appContext(),restored.actor(),Set.of(),
                    Set.of("messaging:connection:write","messaging:connection:activate","messaging:binding:write",
                            "messaging:binding:activate","messaging:binding:default"),List.of(),restored.traceId());
            io.saasforge.app.messaging.PersistentMessagingPublicationFixture.configureKafkaDefault(application,maintainer,"ocr-runtime");
        }
        fixtureFailuresBefore = CLOUD.failures.size();
        assertThat(application.getBean(ObjectStoragePort.class)).isInstanceOf(MinioObjectStoragePort.class);
        assertThat(providers.require("custom-http")).isInstanceOf(CustomHttpOcrProvider.class);
        assertThat(providers.require("volcengine")).isInstanceOf(VolcengineOcrProvider.class);
        assertThat(providers.require("huawei")).isInstanceOf(HuaweiOcrProvider.class);
        assertThat(providers.require("local")).isInstanceOf(LocalOcrProvider.class);
        assertThat(jdbc.queryForObject("""
                select count(*) from flyway_schema_history where success and version <= '20261117102501'
                """, Long.class)).isEqualTo(2);
    }

    @AfterEach
    void fixtureContractHeld() {
        assertThat(CLOUD.failures.subList(fixtureFailuresBefore, CLOUD.failures.size())).isEmpty();
    }

    @Test
    void nativeTencentTransportUsesOneCommonSdkOnTheApplicationClasspath() throws IOException {
        var resources = java.util.Collections.list(getClass().getClassLoader()
                .getResources("com/tencentcloudapi/common/profile/HttpProfile.class"));
        assertThat(resources).singleElement().satisfies(resource ->
                assertThat(resource.toString()).contains("/tencentcloud-sdk-java-common/"));
    }

    @ParameterizedTest
    @CsvSource({"ALIYUN,FILE", "ALIYUN,URL", "TENCENT,FILE", "TENCENT,URL"})
    void nativeSdkUsesVaultMaterialOnlyForTheRealScopedThreadJob(CloudVendor vendor, String sourceType) {
        var context = context(APP_A, TENANT, USER);
        var binding = registerNative(vendor);
        String code = vendor.name().toLowerCase(java.util.Locale.ROOT);
        var key = "native-sdk-" + UUID.randomUUID();
        var input = new io.saasforge.ocr.application.OcrUrlInput(CLOUD.externalImage(true), "external.png", "image/png");
        var file = sourceType.equals("FILE") ? upload(context, UUID.randomUUID().toString()) : null;
        var submitted = file == null
                ? ocr.submit(SubmitOcrRecognitionCommand.fromUrl(context, input, OcrRecognitionType.GENERAL_TEXT, key, code))
                : ocr.submit(new SubmitOcrRecognitionCommand(context, file.fileCode(), OcrRecognitionType.GENERAL_TEXT, key, code));
        await(() -> Set.of(AsyncJobStatus.SUCCEEDED, AsyncJobStatus.FAILED, AsyncJobStatus.TIMEOUT).contains(job(context, submitted.jobId()).status()));

        var completed = recognitions.findById(TENANT, APP_A, submitted.recognitionId()).orElseThrow();
        assertThat(job(context, submitted.jobId()).status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(job(context, submitted.jobId()).attempts()).isEqualTo(1);
        assertThat(completed.asyncJobId()).isEqualTo(submitted.jobId());
        assertThat(completed.providerCode()).isEqualTo(code);
        assertThat(completed.providerRequestId()).isEqualTo("controlled-native-" + code);
        assertThat(completed.fileCode()).isEqualTo(file == null ? null : file.fileCode());
        assertThat(completed.urlSource() != null).isEqualTo(file == null);
        String ref = "ocr_recognition:" + submitted.recognitionId() + ":attempt:1:job:" + submitted.jobId();
        assertThat(jdbc.queryForList("""
                select admission_phase, source_app_id, execution_tenant_id, material_version, actor_type, actor_id
                from credential_use_log where execution_reference=? and binding_id=? order by occurred_at, id
                """, ref, binding.id())).hasSize(2).satisfies(rows -> {
                    assertThat(rows.stream().map(row -> row.get("admission_phase"))).containsExactly("ADMITTED", "DISPATCH_ADMITTED");
                    for (var row : rows) assertThat(row).containsEntry("source_app_id", APP_A).containsEntry("execution_tenant_id", TENANT)
                            .containsEntry("material_version", 1L).containsEntry("actor_type", "SYSTEM").containsEntry("actor_id", null);
                });
        assertThat(NATIVE_CLOUD.calls.stream().filter(call -> call.vendor() == vendor && (file == null
                ? call.imageUrl().equals(input.url()) : call.imageUrl().getPath().endsWith("/" + file.objectKey())))).hasSize(1);
        assertThat(jdbc.queryForObject("select count(*) from http_provider_dispatch where execution_ref=?", Long.class, ref)).isZero();
    }

    @Test
    void scopedNativeBindingCannotBeUsedByAnotherInstalledAppOrAnUnownedSynchronousCall() {
        registerNative(CloudVendor.TENCENT);
        int before = NATIVE_CLOUD.calls.size();
        var other = context(APP_B, TENANT, USER);
        var source = new io.saasforge.ocr.application.OcrUrlInput(CLOUD.externalImage(true), "external.png", "image/png");
        var submitted = ocr.submit(SubmitOcrRecognitionCommand.fromUrl(other, source, OcrRecognitionType.GENERAL_TEXT,
                "native-other-" + UUID.randomUUID(), "tencent"));
        await(() -> Set.of(AsyncJobStatus.SUCCEEDED, AsyncJobStatus.FAILED, AsyncJobStatus.TIMEOUT).contains(job(other, submitted.jobId()).status()));
        assertThat(job(other, submitted.jobId()).status()).isEqualTo(AsyncJobStatus.FAILED);
        assertThat(job(other, submitted.jobId()).lastError()).isEqualTo("OCR_NATIVE_CREDENTIAL_DENIED");
        assertThat(recognitions.findById(TENANT, APP_B, submitted.recognitionId()).orElseThrow().completedAt()).isNull();
        assertThatThrownBy(() -> sync.recognizeUrl(new SynchronousOcrCommand(OcrRecognitionType.GENERAL_TEXT,
                source.url(), source.filename(), source.contentType(), "tencent")))
                .isInstanceOfSatisfying(OcrCapabilityException.class, failure -> assertThat(failure.retryable()).isFalse());
        assertThat(NATIVE_CLOUD.calls).hasSize(before);
    }

    @Test
    void fileRevokedAfterVaultAdmissionCannotReachTheNativeSdkWire() throws Exception {
        var context = context(APP_A, TENANT, USER);
        var binding = registerNative(CloudVendor.TENCENT);
        String bizId = UUID.randomUUID().toString();
        FileAsset file = upload(context, bizId);
        int before = NATIVE_CLOUD.calls.size();
        try (var ignored = nativeVault.beforeNextDispatch(() -> new TransactionTemplate(transactions).executeWithoutResult(status ->
                files.unbindActiveRole(context, BIZ_TYPE, bizId, BIZ_ROLE)))) {
            var submitted = ocr.submit(new SubmitOcrRecognitionCommand(context, file.fileCode(),
                    OcrRecognitionType.GENERAL_TEXT, "native-revoked-file-" + UUID.randomUUID(), "tencent"));
            await(() -> Set.of(AsyncJobStatus.SUCCEEDED, AsyncJobStatus.FAILED).contains(job(context, submitted.jobId()).status()));
            assertThat(job(context, submitted.jobId()).status()).isEqualTo(AsyncJobStatus.FAILED);
            assertThat(job(context, submitted.jobId()).lastError()).isEqualTo("OCR_NATIVE_CREDENTIAL_DENIED");
            String ref = "ocr_recognition:" + submitted.recognitionId() + ":attempt:1:job:" + submitted.jobId();
            assertThat(jdbc.queryForList("""
                    select admission_phase from credential_use_log where execution_reference=? and binding_id=? order by occurred_at,id
                    """, String.class, ref, binding.id())).containsExactly("ADMITTED", "DENIED");
            assertThat(NATIVE_CLOUD.calls).hasSize(before);
        }
    }

    @Test
    void applicationSuppressesAliyunSigningDiagnosticsEvenWithSdkDebugExplicitlyEnabled() {
        registerNative(CloudVendor.ALIYUN);
        var logger = (Logger) LoggerFactory.getLogger("com.aliyun.sdk.gateway.pop.interceptor.httpRequest.HttpReqInterceptor");
        Level previousLevel = logger.getLevel();
        boolean previousAdditivity = logger.isAdditive();
        var captured = new ListAppender<ILoggingEvent>();
        captured.start();
        logger.setAdditive(false);
        logger.setLevel(Level.DEBUG);
        logger.addAppender(captured);
        try {
            var context = context(APP_A, TENANT, USER);
            var input = new io.saasforge.ocr.application.OcrUrlInput(CLOUD.externalImage(true), "external.png", "image/png");
            var submitted = ocr.submit(SubmitOcrRecognitionCommand.fromUrl(context, input, OcrRecognitionType.GENERAL_TEXT,
                    "native-sdk-debug-" + UUID.randomUUID(), "aliyun"));
            await(() -> job(context, submitted.jobId()).status() == AsyncJobStatus.SUCCEEDED);
            boolean exposed = captured.list.stream().map(ILoggingEvent::getFormattedMessage)
                    .anyMatch(line -> line.contains(NativeCloudFixture.TOKEN) || line.contains(NativeCloudFixture.KEY_ID));
            assertThat(exposed).as("Aliyun signing diagnostics must never expose synthetic credential markers").isFalse();
        } finally {
            logger.detachAppender(captured);
            logger.setLevel(previousLevel);
            logger.setAdditive(previousAdditivity);
            captured.list.clear();
            captured.stop();
        }
    }

    @ParameterizedTest
    @CsvSource({"application/octet-stream,png", "image/pjpeg,jpg"})
    void managedFileDispatchAcceptsTheOriginalFileMimePolicy(String mediaType, String format) {
        registerNative(CloudVendor.TENCENT);
        var context = context(APP_A, TENANT, USER);
        byte[] bytes = image(format);
        FileAsset file = files.directUpload(new DirectFileUploadCommand(context, "synthetic." + format, mediaType, (long) bytes.length,
                null, "ocr-runtime-validation", BIZ_TYPE, UUID.randomUUID().toString(), BIZ_ROLE, FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL, UUID.randomUUID().toString(), new ByteArrayInputStream(bytes)));
        if (!mediaType.equals(file.contentType())) {
            // Preserve a predecessor row using the original alias, even though new uploads normalize the declaration.
            assertThat(jdbc.update("update file_asset set content_type=? where id=?", mediaType, file.fileId())).isEqualTo(1);
        }
        assertThat(jdbc.queryForObject("select content_type from file_asset where id=?", String.class, file.fileId())).isEqualTo(mediaType);
        var submitted = ocr.submit(new SubmitOcrRecognitionCommand(context, file.fileCode(), OcrRecognitionType.GENERAL_TEXT,
                "native-file-mime-" + UUID.randomUUID(), "tencent"));
        await(() -> Set.of(AsyncJobStatus.SUCCEEDED, AsyncJobStatus.FAILED).contains(job(context, submitted.jobId()).status()));
        assertThat(job(context, submitted.jobId()).status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(recognitions.findById(TENANT, APP_A, submitted.recognitionId()).orElseThrow().providerRequestId())
                .isEqualTo("controlled-native-tencent");
        assertThat(NATIVE_CLOUD.calls.stream().filter(call -> call.vendor() == CloudVendor.TENCENT
                && call.imageUrl().getPath().endsWith("/" + file.objectKey())).count()).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource({"ALIYUN,FILE,TEXT", "ALIYUN,URL,REQUEST_ID", "TENCENT,FILE,REQUEST_ID", "TENCENT,URL,TEXT"})
    void protectedSourceUrlEchoNeverBecomesRecognitionOrJobEvidence(CloudVendor vendor, String sourceType, NativeEcho echo) throws Exception {
        registerNative(vendor);
        var context = context(APP_A, TENANT, USER);
        String code = vendor.name().toLowerCase(java.util.Locale.ROOT);
        String key = "native-source-echo-" + UUID.randomUUID();
        var input = new io.saasforge.ocr.application.OcrUrlInput(CLOUD.externalImage(true), "external.png", "image/png");
        FileAsset file = sourceType.equals("FILE") ? upload(context, UUID.randomUUID().toString()) : null;
        int before = NATIVE_CLOUD.calls.size();
        try (var ignored = NATIVE_CLOUD.echoNext(echo)) {
            var submitted = file == null
                    ? ocr.submit(SubmitOcrRecognitionCommand.fromUrl(context, input, OcrRecognitionType.GENERAL_TEXT, key, code))
                    : ocr.submit(new SubmitOcrRecognitionCommand(context, file.fileCode(), OcrRecognitionType.GENERAL_TEXT, key, code));
            await(() -> Set.of(AsyncJobStatus.SUCCEEDED, AsyncJobStatus.FAILED).contains(job(context, submitted.jobId()).status()));
            var terminal = job(context, submitted.jobId());
            assertThat(terminal.status()).isEqualTo(AsyncJobStatus.FAILED);
            assertThat(terminal.attempts()).isEqualTo(1);
            assertThat(terminal.lastError()).isEqualTo("OCR_NATIVE_SOURCE_URL_ECHO");
            assertThat(terminal.resultPayload()).isNullOrEmpty();
            var recognition = recognitions.findById(TENANT, APP_A, submitted.recognitionId()).orElseThrow();
            assertThat(recognition.providerRequestId()).isNull();
            assertThat(recognition.resultPayload()).isNull();
            assertThat(recognition.completedAt()).isNull();
            assertThat(NATIVE_CLOUD.calls.size()).isEqualTo(before + 1);
        }
    }

    @Test
    void publicSourceUrlRecognizedAsNormalTextRemainsInTheManagedResult() throws Exception {
        registerNative(CloudVendor.ALIYUN);
        var context = context(APP_A, TENANT, USER);
        var input = new io.saasforge.ocr.application.OcrUrlInput(CLOUD.externalImage(false), "external.png", "image/png");
        try (var ignored = NATIVE_CLOUD.echoNext(NativeEcho.TEXT)) {
            var submitted = ocr.submit(SubmitOcrRecognitionCommand.fromUrl(context, input, OcrRecognitionType.GENERAL_TEXT,
                    "native-public-text-" + UUID.randomUUID(), "aliyun"));
            await(() -> job(context, submitted.jobId()).status() == AsyncJobStatus.SUCCEEDED);
            var recognition = recognitions.findById(TENANT, APP_A, submitted.recognitionId()).orElseThrow();
            assertThat(JSON.readValue(recognition.resultPayload(), OcrProviderResult.class).textBlocks()).singleElement()
                    .satisfies(block -> assertThat(block.text()).isEqualTo("local native text " + input.url()));
        }
    }

    private io.saasforge.credential.core.model.CredentialBinding registerNative(CloudVendor vendor) {
        var context = context(APP_A, TENANT, USER);
        var maintainer = new SecurityContext(context.tenantContext(), context.appContext(), context.tenantIds(), context.actor(), Set.of(),
                Set.of("credential:record:write", "credential:binding:write", "credential:material:use"), List.of(), null,
                Set.of(), Set.of(), context.traceId(), context.authMethod(), context.sessionId());
        return nativeVault.register(maintainer, nativeTarget(vendor), vendor == CloudVendor.ALIYUN ? 982501L : 982502L,
                new CloudAccessKey(vendor, NativeCloudFixture.KEY_ID, NativeCloudFixture.SECRET, NativeCloudFixture.TOKEN, Instant.now().plusSeconds(600)),
                credentialWrites, credentialBindings);
    }

    private Target nativeTarget(CloudVendor vendor) {
        boolean aliyun = vendor == CloudVendor.ALIYUN;
        return new Target(vendor, NATIVE_CLOUD.origin, aliyun ? "cn-hangzhou" : "ap-hongkong",
                new io.saasforge.ocr.port.OcrNativeCredentials.Selection(aliyun
                        ? NativeOcrProviderRegistration.LEGACY_ALIYUN_ID : NativeOcrProviderRegistration.LEGACY_TENCENT_ID, 1));
    }

    @Test
    @org.junit.jupiter.api.Order(1)
    void originalDeploymentImportsAndItsRealNativeJournalBlocksLostResponseReplay() throws Exception {
        var context = context(APP_A, TENANT, USER);
        var target = nativeTarget(CloudVendor.ALIYUN);
        nativeVault.requireProductionTarget(target);
        assertThatThrownBy(() -> nativeVault.requireProductionLegacyTargetAllowed(CloudVendor.ALIYUN))
                .isInstanceOf(io.saasforge.ocr.port.OcrNativeCredentials.Denied.class);
        nativeVault.requireProductionLegacyTargetAllowed(CloudVendor.TENCENT);
        assertThatThrownBy(() -> nativeVault.requireProductionTarget(new Target(CloudVendor.ALIYUN, target.origin(),
                "cn-shanghai", target.selection()))).isInstanceOf(io.saasforge.ocr.port.OcrNativeCredentials.Denied.class);
        try (var managed = nativeVault.useProduction()) {
            var first = ocr.submit(SubmitOcrRecognitionCommand.fromUrl(context,
                    new io.saasforge.ocr.application.OcrUrlInput(CLOUD.externalImage(true), "external.png", "image/png"),
                    OcrRecognitionType.GENERAL_TEXT, "native-production-returned", "aliyun"));
            await(() -> job(context, first.jobId()).status() == AsyncJobStatus.SUCCEEDED);
            assertThat(nativeJournal(first.recognitionId())).singleElement().satisfies(row -> {
                assertThat(row).containsEntry("job_id", first.jobId()).containsEntry("job_attempt", 1)
                        .containsEntry("provider_revision", 1L).containsEntry("material_version", 1L)
                        .containsEntry("outcome", "RETURNED");
            });
            String bizId = UUID.randomUUID().toString();
            Long requestId = OcrFileParsingFlowFixture.verify(application, context, "aliyun", upload(context, bizId).fileCode(), bizId, true);
            assertThat(jdbc.queryForList("""
                    select owner_generation,resource_lease_id,effect_key,outcome from ocr_native_provider_dispatch
                    where tenant_id=? and source_app_id=? and owner_kind='FILE_PARSE_REQUEST' and owner_id=?
                    """, TENANT, APP_A, requestId)).hasSize(2).allSatisfy(row -> {
                        assertThat(row).containsEntry("outcome", "RETURNED");
                        assertThat(row.get("owner_generation")).isNotNull();
                        assertThat(row.get("resource_lease_id")).isNotNull();
                    }).extracting(row -> row.get("effect_key")).doesNotHaveDuplicates();
            try (var failed = NATIVE_CLOUD.rejectNextTemporarily()) {
                var retry = ocr.submit(SubmitOcrRecognitionCommand.fromUrl(context,
                        new io.saasforge.ocr.application.OcrUrlInput(CLOUD.externalImage(true), "external.png", "image/png"),
                        OcrRecognitionType.GENERAL_TEXT, "native-production-known-retry", "aliyun"));
                await(() -> job(context, retry.jobId()).status() == AsyncJobStatus.WAITING_RETRY);
                assertThat(nativeJournal(retry.recognitionId())).singleElement().satisfies(row -> assertThat(row)
                        .containsEntry("outcome", "KNOWN_FAILURE").containsEntry("safe_failure_code", "ALIYUN_OCR_UNAVAILABLE")
                        .containsEntry("retryable", true));
                await(() -> { scheduler.runDueJobs(10); return job(context, retry.jobId()).status() == AsyncJobStatus.SUCCEEDED; });
                var attempts = nativeJournal(retry.recognitionId());
                assertThat(attempts).extracting(row -> row.get("outcome")).containsExactly("KNOWN_FAILURE", "RETURNED");
                assertThat(attempts).extracting(row -> row.get("job_attempt")).containsExactly(1, 2);
                assertThat(attempts.getFirst().get("effect_key")).isEqualTo(attempts.getLast().get("effect_key"));
            }
            assertNativeRecognitionRecoversAfterOwnerWritebackFailure(context);
            assertNativeJobPinPrecedesFirstWire(context);
            assertNativeRetryCannotRepin(context);
            assertNativeFormalOwnerRecovers(context, "PREPROCESS");
            assertNativeFormalOwnerRecovers(context, "EXTRACT");
            int calls = NATIVE_CLOUD.calls.size();
            try (var response = NATIVE_CLOUD.dropNextResponse()) {
                var lost = ocr.submit(SubmitOcrRecognitionCommand.fromUrl(context,
                        new io.saasforge.ocr.application.OcrUrlInput(CLOUD.externalImage(true), "external.png", "image/png"),
                        OcrRecognitionType.GENERAL_TEXT, "native-production-lost", "aliyun"));
                await(() -> job(context, lost.jobId()).status() == AsyncJobStatus.WAITING_RETRY);
                var unknown = nativeJournal(lost.recognitionId());
                assertThat(unknown).singleElement().satisfies(row -> assertThat(row)
                        .containsEntry("job_id", lost.jobId()).containsEntry("job_attempt", 1)
                        .containsEntry("outcome", "UNKNOWN").containsEntry("confirmed_at", null));
                await(() -> { scheduler.runDueJobs(10); return job(context, lost.jobId()).status() == AsyncJobStatus.FAILED; });
                assertThat(job(context, lost.jobId()).attempts()).isEqualTo(2);
                assertThat(nativeJournal(lost.recognitionId())).isEqualTo(unknown);
                assertThat(NATIVE_CLOUD.calls.size()).isEqualTo(calls + 1);
                assertThat(jdbc.queryForObject("select count(*) from http_provider_dispatch where job_id=?", Long.class, lost.jobId())).isZero();
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"false,false,false","true,false,false","true,true,false","false,false,true"})
    void confirmedNativeReplySurvivesAnInterruptedOriginalWorker(boolean historicalNullDeadline, boolean expired, boolean exhausted) throws Exception {
        var context = context(APP_A, TENANT, USER);
        try (var managed = nativeVault.useProduction()) {
            jdbc.execute("""
                    create function test_ocr_interrupted_worker() returns trigger language plpgsql as $$
                    begin
                        if new.idempotency_key like 'native-ocr-interrupted-%' and new.completed_at is not null then
                            raise exception 'controlled worker exit before recognition publication';
                        end if;
                        return new;
                    end; $$
                    """);
            jdbc.execute("""
                    create trigger test_ocr_interrupted_worker before update on ocr_recognition
                    for each row execute function test_ocr_interrupted_worker()
                    """);
            int calls = NATIVE_CLOUD.calls.size();
            io.saasforge.ocr.application.OcrRecognitionSubmitResult submitted;
            try {
                submitted = ocr.submit(SubmitOcrRecognitionCommand.fromUrl(context,
                        new io.saasforge.ocr.application.OcrUrlInput(CLOUD.externalImage(true), "external.png", "image/png"),
                        OcrRecognitionType.GENERAL_TEXT, "native-ocr-interrupted-" + historicalNullDeadline + "-" + expired + "-" + exhausted, "aliyun"));
                await(() -> job(context, submitted.jobId()).status() == AsyncJobStatus.WAITING_RETRY);
                assertThat(stagedNativeResults(submitted.jobId())).isOne();
                simulateLostOcrWorker(submitted.jobId());
                if (historicalNullDeadline) jdbc.update("update async_job set timeout_at=null where tenant_id=? and source_app_id=? and job_id=?",
                        TENANT,APP_A,submitted.jobId());
                if (expired) jdbc.update("""
                        update async_job set created_at=clock_timestamp()-interval '10 minutes'
                        where tenant_id=? and source_app_id=? and job_id=?
                        """,TENANT,APP_A,submitted.jobId());
                if (exhausted) jdbc.update("""
                        update async_job set max_attempts=1 where tenant_id=? and source_app_id=? and job_id=?
                        """,TENANT,APP_A,submitted.jobId());
            } finally {
                jdbc.execute("drop trigger test_ocr_interrupted_worker on ocr_recognition");
                jdbc.execute("drop function test_ocr_interrupted_worker()");
            }
            if (expired || exhausted) {
                scheduler.runDueJobs(10);
                var terminal = job(context,submitted.jobId());
                assertThat(terminal.status()).isEqualTo(expired?AsyncJobStatus.TIMEOUT:AsyncJobStatus.FAILED);
                assertThat(terminal.attempts()).isOne();
                assertThat(stagedNativeResults(submitted.jobId())).isZero();
                assertThat(NATIVE_CLOUD.calls.size()).isEqualTo(calls+1);
                return;
            }
            var original = job(context, submitted.jobId());
            var originalDeadline = historicalNullDeadline ? original.createdAt().plus(java.time.Duration.ofMinutes(5)) : original.timeoutAt();
            if (!historicalNullDeadline) {
                try (var live = dataSource.getConnection();
                     var acquire = live.prepareStatement("select pg_advisory_lock(hashtextextended(?,0))");
                     var release = live.prepareStatement("select pg_advisory_unlock(hashtextextended(?,0))")) {
                    String key = "async-job-execution|APP|" + TENANT + "|" + APP_A + "|" + submitted.jobId() + "|1";
                    acquire.setString(1,key);
                    release.setString(1,key);
                    acquire.execute();
                    try {
                        scheduler.runDueJobs(10);
                        assertThat(job(context,submitted.jobId()).status()).isEqualTo(AsyncJobStatus.RUNNING);
                        assertThat(job(context,submitted.jobId()).attempts()).isOne();
                        assertThat(stagedNativeResults(submitted.jobId())).isOne();
                    } finally { release.execute(); }
                }
            }
            assertThat(scheduler.runDueJobs(10)).isPositive();
            await(() -> job(context, submitted.jobId()).status() == AsyncJobStatus.SUCCEEDED);
            assertThat(job(context, submitted.jobId()).attempts()).isEqualTo(2);
            assertThat(job(context, submitted.jobId()).timeoutAt()).isEqualTo(originalDeadline).isNotNull();
            assertThat(NATIVE_CLOUD.calls.size()).isEqualTo(calls + 1);
            assertThat(stagedNativeResults(submitted.jobId())).isZero();
        }
    }

    private void simulateLostOcrWorker(Long jobId) {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            assertThat(jdbc.update("""
                    update async_job set status='RUNNING',started_at=clock_timestamp()-interval '2 minutes',
                        updated_at=clock_timestamp()-interval '2 minutes',finished_at=null,last_error=null
                    where tenant_id=? and source_app_id=? and job_id=? and attempts=1 and status in ('WAITING_RETRY','PENDING')
                    """, TENANT, APP_A, jobId)).isOne();
            assertThat(jdbc.update("""
                    update ocr_native_provider_result s set staged_at=clock_timestamp()-interval '2 minutes'
                    from ocr_native_provider_dispatch d
                    where d.id=s.dispatch_id and d.tenant_id=s.tenant_id and d.source_app_id=s.source_app_id
                        and d.tenant_id=? and d.source_app_id=? and d.job_id=?
                    """, TENANT, APP_A, jobId)).isOne();
        });
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void sameNativePageAndRouteReuseTheSettledRawAcrossLayoutStrategies(boolean lostResponse) throws Exception {
        var context = context(APP_A, TENANT, USER);
        String bizId = UUID.randomUUID().toString();
        var file = upload(context, bizId);
        var first = layoutStrategy("first", "Absent required label", true);
        var fallback = layoutStrategy("fallback", "Different optional label", false);
        org.mockito.Mockito.doAnswer(call -> {
            FileParseProcessorContext execution = call.getArgument(0);
            var workspace = execution.requireWorkspace();
            if (!bizId.equals(workspace.request().bizId())) return call.callRealMethod();
            var page = workspace.artifacts().stream().filter(artifact -> artifact.artifactRole() == FileParseArtifactRole.PREPROCESS_PAGE)
                    .findFirst().orElseThrow();
            var plan = new FileParseUnitPlan("native-layout-root", workspace.groups().getFirst().groupId(),
                    List.of(page.artifactId()), workspace.request().profileVersionId(), "ocr-runtime-flow.business",
                    "document.strategy-extract", "1", Map.of("strategies", List.of(first, fallback)),
                    page.checksumSha256(), null, FileParseUnitKind.ROOT, null);
            return routedExtract.execute(execution, List.of(plan));
        }).when(documentOcr).execute(org.mockito.ArgumentMatchers.any());

        try (var managed = nativeVault.useProduction();
             AutoCloseable response = lostResponse ? NATIVE_CLOUD.dropNextResponse() : () -> { }) {
            int calls = NATIVE_CLOUD.calls.size();
            Long requestId = OcrFileParsingFlowFixture.submit(application, context, "aliyun", file.fileCode(), bizId, false);
            Long jobId = jdbc.queryForObject("select async_job_id from file_parse_request where tenant_id=? and source_app_id=? and id=?",
                    Long.class, TENANT, APP_A, requestId);
            await(() -> Set.of(AsyncJobStatus.WAITING_RETRY, AsyncJobStatus.FAILED, AsyncJobStatus.SUCCEEDED).contains(job(context, jobId).status()));
            assertThat(NATIVE_CLOUD.calls.size()).isEqualTo(calls + 1);
            String dispatchHistory = """
                    select job_attempt, outcome, effect_key, profile_digest, resource_lease_id, confirmed_at
                    from ocr_native_provider_dispatch where tenant_id=? and source_app_id=? and job_id=?
                    order by job_attempt
                    """;
            var originalDispatch = jdbc.queryForList(dispatchHistory, TENANT, APP_A, jobId);
            assertThat(originalDispatch).extracting(row -> row.get("outcome"))
                    .containsExactly(lostResponse ? "UNKNOWN" : "RETURNED");
            var strategies = jdbc.queryForList("""
                    select state, created_artifact_ids::text as outputs from file_parse_execution_unit
                    where tenant_id=? and source_app_id=? and request_id=? and attempt_kind='STRATEGY'
                    """, TENANT, APP_A, requestId);
            var rawIds = jdbc.queryForList("""
                    select artifact_id from file_parse_artifact where tenant_id=? and source_app_id=? and request_id=?
                        and artifact_role='OCR_RAW'
                    """, Long.class, TENANT, APP_A, requestId);
            assertThat(stagedNativeResults(jobId)).isZero();
            if (lostResponse) {
                assertThat(strategies).singleElement().satisfies(unit -> assertThat(unit).containsEntry("state", "FAILED"));
                assertThat(rawIds).isEmpty();
                assertThat(job(context, jobId).status()).isEqualTo(AsyncJobStatus.WAITING_RETRY);
                assertThat(originalDispatch.getFirst()).containsEntry("job_attempt", 1)
                        .containsEntry("confirmed_at", null);
                assertThat(originalDispatch.getFirst().get("profile_digest")).isNotNull();

                // Advance only this job's two quota leases past their grace periods without clearing uncertainty.
                assertThat(jdbc.update("""
                        update file_parse_resource_lease set deadline=admitted_at + interval '1 millisecond',
                            lease_until=clock_timestamp()
                        where tenant_id=? and source_app_id=? and async_job_id=? and owner_type='REQUEST'
                            and owner_id=? and state='ACTIVE'
                            and (id=? or call_identity like 'owner-budget:%')
                        """, TENANT, APP_A, jobId, requestId, originalDispatch.getFirst().get("resource_lease_id")))
                        .isEqualTo(2);
                var worker = application.getBean(AsyncJobWorker.class);
                await(() -> {
                    worker.runById(jobId);
                    return job(context, jobId).status() == AsyncJobStatus.FAILED;
                });
                assertThat(job(context, jobId).attempts()).isEqualTo(2);
                assertThat(jdbc.queryForList(dispatchHistory, TENANT, APP_A, jobId)).isEqualTo(originalDispatch);
                assertThat(NATIVE_CLOUD.calls.size()).isEqualTo(calls + 1);
                return;
            }
            assertThat(jdbc.queryForList("""
                    select status from file_parse_stage_receipt where tenant_id=? and source_app_id=? and request_id=?
                        and stage_code='EXTRACT'
                    """, String.class, TENANT, APP_A, requestId)).as(job(context, jobId).lastError()).containsExactly("SUCCEEDED");
            assertThat(strategies).extracting(unit -> unit.get("state")).containsExactlyInAnyOrder("FAILED", "SUCCEEDED");
            assertThat(rawIds).hasSize(1);
            assertThat(strategies).filteredOn(unit -> "SUCCEEDED".equals(unit.get("state"))).singleElement().satisfies(unit ->
                    assertThat(JSON.readTree((String) unit.get("outputs")).valueStream().map(value -> value.asString()).toList())
                            .contains(rawIds.getFirst().toString()));
            org.mockito.Mockito.verify(files, org.mockito.Mockito.times(1)).createInternalProcessingUrl(
                    org.mockito.ArgumentMatchers.argThat(command -> "file-parse-ocr-extract".equals(command.purpose())
                            && requestId.toString().equals(command.expectedBinding().bizId())), org.mockito.ArgumentMatchers.any());
        }
    }

    private static Map<String, Object> layoutStrategy(String code, String anchor, boolean required) {
        var configuration = new java.util.LinkedHashMap<String, Object>(Map.of(
                "code", code, "processorCode", "document.layout-extract", "processorVersion", "2",
                "parameters", Map.of("ocrRecognitionType", "GENERAL_TEXT", "ocrProviderCode", "aliyun",
                        "executionProfile", Map.of("code", "fixture-aliyun", "version", "1"), "layoutRules", Map.of("version", "v2", "fields", List.of(Map.of("target", "/value",
                                "anchor", Map.of("text", anchor), "direction", "RIGHT", "required", required)))),
                "quality", Map.of("minimumTextChars", 1)));
        if (required) configuration.put("onContentFailure", List.of("FIELD_MISSING"));
        return Map.copyOf(configuration);
    }

    @Test
    void recoverableFileStoreFailureReusesTheOriginalReturnedResult() throws Exception {
        // Earlier timeout cases keep their original Aliyun permits in TENANT through the release grace.
        var context = context(APP_A, OTHER_TENANT, USER);
        String bizId = UUID.randomUUID().toString();
        var file = upload(context, bizId);
        var failedOnce = new java.util.concurrent.atomic.AtomicBoolean();
        org.mockito.Mockito.doAnswer(call -> {
            io.saasforge.fileparsing.port.StoreFileParseArtifactCommand command = call.getArgument(0);
            if (command.artifactRole() == io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.OCR_RAW
                    && Boolean.TRUE.equals(jdbc.queryForObject("""
                            select exists(select 1 from file_parse_request where tenant_id=? and source_app_id=? and id=? and biz_id=?)
                            """, Boolean.class, context.tenantId(), context.appId(), command.requestId(), bizId))
                    && failedOnce.compareAndSet(false, true)) {
                throw new io.saasforge.file.application.FileStorageException("controlled pre-storage unavailable", null);
            }
            return call.callRealMethod();
        }).when(artifactPort).storeArtifact(org.mockito.ArgumentMatchers.any());
        try (var managed = nativeVault.useProduction()) {
            int calls = NATIVE_CLOUD.calls.size();
            Long requestId = OcrFileParsingFlowFixture.submit(application, context, "aliyun", file.fileCode(), bizId, true);
            Long jobId = jdbc.queryForObject("select async_job_id from file_parse_request where tenant_id=? and source_app_id=? and id=?",
                    Long.class, context.tenantId(), context.appId(), requestId);
            await(() -> Set.of(AsyncJobStatus.WAITING_RETRY, AsyncJobStatus.FAILED).contains(job(context, jobId).status()));
            assertThat(failedOnce).isTrue();
            assertThat(job(context, jobId).status()).isEqualTo(AsyncJobStatus.WAITING_RETRY);
            assertThat(stagedNativeResults(context.tenantId(), context.appId(), jobId)).isOne();
            await(() -> {
                scheduler.runDueJobs(10);
                return job(context, jobId).status() == AsyncJobStatus.SUCCEEDED;
            });
            assertThat(NATIVE_CLOUD.calls.size()).isEqualTo(calls + 2);
            assertThat(stagedNativeResults(context.tenantId(), context.appId(), jobId)).isZero();
        }
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"PREPROCESS","EXTRACT"})
    void publishedFormalEvidenceSettlesAfterInterruptedCleanup(String stage) throws Exception {
        var context = context(APP_A,TENANT,USER);
        String bizId = UUID.randomUUID().toString();
        var file = upload(context,bizId);
        jdbc.execute("""
                create function test_ocr_result_settlement() returns trigger language plpgsql as $$
                begin
                    if exists(select 1 from ocr_native_provider_dispatch d join file_parse_request r
                        on r.tenant_id=d.tenant_id and r.source_app_id=d.source_app_id and r.id=d.owner_id
                        where d.id=old.dispatch_id and d.owner_kind='FILE_PARSE_REQUEST' and r.biz_id=TG_ARGV[0]
                            and r.current_stage_code=TG_ARGV[1]) then
                        raise exception 'controlled result settlement interruption';
                    end if;
                    return old;
                end; $$
                """);
        jdbc.execute("""
                create trigger test_ocr_result_settlement before delete on ocr_native_provider_result
                for each row execute function test_ocr_result_settlement('%s','%s')
                """.formatted(bizId,stage));
        try (var managed = nativeVault.useProduction()) {
            int calls = NATIVE_CLOUD.calls.size();
            Long requestId;
            Long jobId;
            try {
                requestId = OcrFileParsingFlowFixture.submit(application,context,"aliyun",file.fileCode(),bizId,true);
                jobId = jdbc.queryForObject("select async_job_id from file_parse_request where tenant_id=? and source_app_id=? and id=?",
                        Long.class,TENANT,APP_A,requestId);
                await(() -> Set.of(AsyncJobStatus.WAITING_RETRY,AsyncJobStatus.FAILED).contains(job(context,jobId).status()));
                assertThat(job(context,jobId).status()).isEqualTo(AsyncJobStatus.WAITING_RETRY);
                assertThat(stagedNativeResults(jobId)).isOne();
                assertThat(jdbc.queryForObject("""
                        select count(*) from file_parse_artifact a join file_parse_artifact_relation r
                            on r.tenant_id=a.tenant_id and r.source_app_id=a.source_app_id and r.request_id=a.request_id
                            and r.child_artifact_id=a.artifact_id and r.relation_type='OCR_EXTRACTED_TO'
                        where a.tenant_id=? and a.source_app_id=? and a.request_id=? and a.artifact_role='OCR_RAW'
                        """,Long.class,TENANT,APP_A,requestId)).isEqualTo(stage.equals("PREPROCESS")?1:2);
            } finally {
                jdbc.execute("drop trigger test_ocr_result_settlement on ocr_native_provider_result");
                jdbc.execute("drop function test_ocr_result_settlement()");
            }
            if (stage.equals("EXTRACT")) {
                assertLiveSuccessorKeepsItsNativeWriteback(jobId,requestId,context,() -> { });
            } else {
                org.mockito.Mockito.doThrow(new OcrCapabilityException("OCR_PROFILE_UNAVAILABLE", "Controlled retired profile", false))
                        .when(executionProfiles).freeze(APP_A, new OcrProfileSelection("fixture-aliyun", "1"));
            }
            await(() -> {
                scheduler.runDueJobs(10);
                return Set.of(AsyncJobStatus.SUCCEEDED,AsyncJobStatus.FAILED).contains(job(context,jobId).status());
            });
            assertThat(job(context,jobId).status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
            if (stage.equals("PREPROCESS")) {
                org.mockito.Mockito.verify(files, org.mockito.Mockito.times(1)).createInternalProcessingUrl(
                        org.mockito.ArgumentMatchers.argThat(command -> "file-parse-region-detect".equals(command.purpose())
                                && command.expectedBinding() != null && requestId.toString().equals(command.expectedBinding().bizId())),
                        org.mockito.ArgumentMatchers.any());
            }
            assertThat(NATIVE_CLOUD.calls.size()).isEqualTo(calls+2);
            assertThat(stagedNativeResults(jobId)).isZero();
            assertThat(jdbc.queryForObject("""
                    select count(distinct file_id) from file_binding where tenant_id=? and source_app_id=?
                        and biz_type='FILE_PARSE_REQUEST' and biz_id=? and biz_role='OCR_RAW'
                    """,Long.class,TENANT,APP_A,requestId.toString())).isEqualTo(2);
        }
    }

    @Test
    void healthySuccessorRetainsExecutionWhenPriorNativeReplyIsStagedLate() throws Exception {
        var context = context(APP_A,TENANT,USER);
        String bizId = UUID.randomUUID().toString();
        var file = upload(context,bizId);
        var supplierReturned = new java.util.concurrent.CountDownLatch(1);
        var publishResult = new java.util.concurrent.Semaphore(0);
        org.mockito.Mockito.doAnswer(call -> resourceCalls.executeOwned(call.getArgument(0),call.getArgument(1),
                call.getArgument(2),call.getArgument(3),call.getArgument(4),call.getArgument(5),call.getArgument(6),
                call.getArgument(7),call.getArgument(8),Duration.ofSeconds(4),call.getArgument(10),call.getArgument(11)))
                .when(resourceCalls).executeOwned(org.mockito.ArgumentMatchers.eq(TENANT),org.mockito.ArgumentMatchers.eq(APP_A),
                        org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.startsWith("ocr:"),
                        org.mockito.ArgumentMatchers.eq("ocr"),org.mockito.ArgumentMatchers.eq("aliyun"),
                        org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.eq(Duration.ofSeconds(60)),org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any());
        try (var managed = nativeVault.useProduction();
             var holdReply = nativeVault.beforeNextReturned(() -> {
                 supplierReturned.countDown();
                 // The supplier returned before the outer wait expired. Let this child finish its durable confirmation.
                 publishResult.acquireUninterruptibly();
                 Thread.interrupted();
             })) {
            int calls = NATIVE_CLOUD.calls.size();
            Long requestId = OcrFileParsingFlowFixture.submit(application,context,"aliyun",file.fileCode(),bizId,false);
            Long jobId = jdbc.queryForObject("""
                    select async_job_id from file_parse_request where tenant_id=? and source_app_id=? and id=?
                    """,Long.class,TENANT,APP_A,requestId);
            assertThat(supplierReturned.await(15,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            await(() -> job(context,jobId).status() == AsyncJobStatus.WAITING_RETRY);
            assertThat(job(context,jobId).lastError()).contains("FILE_PARSE_RESOURCE_CALL_TIMEOUT");
            assertLiveSuccessorKeepsItsNativeWriteback(jobId,requestId,context,() -> {
                assertThat(stagedNativeResults(jobId)).isZero();
                assertThat(jdbc.queryForObject("""
                        select outcome from ocr_native_provider_dispatch
                        where tenant_id=? and source_app_id=? and job_id=? and job_attempt=1
                        """,String.class,TENANT,APP_A,jobId)).isEqualTo("UNKNOWN");
                publishResult.release();
                await(() -> stagedNativeResults(jobId) == 1);
            });
            await(() -> job(context,jobId).status() == AsyncJobStatus.SUCCEEDED);
            assertThat(job(context,jobId).attempts()).isEqualTo(2);
            assertThat(NATIVE_CLOUD.calls.size()).isEqualTo(calls + 1);
            assertThat(stagedNativeResults(jobId)).isZero();
        } finally {
            publishResult.release();
        }
    }

    private void assertLiveSuccessorKeepsItsNativeWriteback(Long jobId, Long requestId, SecurityContext context,
            Runnable afterWorkerStarts) throws Exception {
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var armed = new java.util.concurrent.atomic.AtomicBoolean(true);
        org.mockito.Mockito.doAnswer(invocation -> {
            io.saasforge.file.application.CreateInternalFileProcessingUrlCommand command = invocation.getArgument(0);
            if ("file-parse-input".equals(command.purpose()) && command.expectedBinding() != null
                    && requestId.toString().equals(command.expectedBinding().bizId()) && armed.compareAndSet(true,false)) {
                entered.countDown();
                if (!release.await(25,java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("Controlled Worker gate expired");
            }
            return invocation.callRealMethod();
        }).when(files).createInternalProcessingUrl(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        try {
            await(() -> { scheduler.runDueJobs(10); return entered.getCount()==0; });
            assertThat(job(context,jobId).attempts()).isEqualTo(2);
            afterWorkerStarts.run();
            assertThat(stagedNativeResults(jobId)).isOne();
            assertThat(jdbc.update("""
                    update async_job set updated_at=clock_timestamp()-interval '2 minutes'
                    where tenant_id=? and source_app_id=? and job_id=? and status='RUNNING' and attempts=2
                    """,TENANT,APP_A,jobId)).isOne();
            assertThat(jdbc.update("""
                    update ocr_native_provider_result s set staged_at=clock_timestamp()-interval '2 minutes'
                    from ocr_native_provider_dispatch d where d.id=s.dispatch_id and d.tenant_id=s.tenant_id
                        and d.source_app_id=s.source_app_id and d.tenant_id=? and d.source_app_id=? and d.job_id=?
                        and d.job_attempt=1 and d.outcome='RETURNED'
                    """,TENANT,APP_A,jobId)).isOne();
            scheduler.runDueJobs(10);
            assertThat(job(context,jobId).status()).isEqualTo(AsyncJobStatus.RUNNING);
            assertThat(job(context,jobId).attempts()).isEqualTo(2);
            assertThat(jdbc.queryForObject("select pg_try_advisory_xact_lock(hashtextextended(?,0))", Boolean.class,
                    "async-job-execution|APP|" + TENANT + "|" + APP_A + "|" + jobId + "|2")).isFalse();
            assertThat(stagedNativeResults(jobId)).isOne();
        } finally { release.countDown(); }
    }

    @Test
    void terminalStagedResultCleanupKeepsAnotherAppsPendingResult() throws Exception {
        var first = context(APP_A,TENANT,USER);
        var second = context(APP_B,TENANT,USER);
        jdbc.execute("""
                create function test_ocr_pending_retention() returns trigger language plpgsql as $$
                begin
                    if new.idempotency_key like 'native-cleanup-%' and new.completed_at is not null then
                        raise exception 'controlled pending result';
                    end if;
                    return new;
                end; $$
                """);
        jdbc.execute("""
                create trigger test_ocr_pending_retention before update on ocr_recognition
                for each row execute function test_ocr_pending_retention()
                """);
        String grantRef = "test:ocr-terminal-staged-result-cleanup";
        try (var managed = nativeVault.useProduction()) {
            assertThat(jdbc.update("""
                    insert into ocr_native_provider_app_grant(provider_id,provider_revision,app_id,granted_execution_ref,granted_at)
                    select provider_id,revision,?,?,clock_timestamp()
                    from ocr_native_provider_registration where provider_id=? and state='ACTIVE'
                    """, APP_B, grantRef, NativeOcrProviderRegistration.LEGACY_ALIYUN_ID)).isOne();
            var a = ocr.submit(SubmitOcrRecognitionCommand.fromUrl(first,
                    new io.saasforge.ocr.application.OcrUrlInput(CLOUD.externalImage(true),"external.png","image/png"),
                    OcrRecognitionType.GENERAL_TEXT,"native-cleanup-a","aliyun"));
            var b = ocr.submit(SubmitOcrRecognitionCommand.fromUrl(second,
                    new io.saasforge.ocr.application.OcrUrlInput(CLOUD.externalImage(true),"external.png","image/png"),
                    OcrRecognitionType.GENERAL_TEXT,"native-cleanup-b","aliyun"));
            await(() -> job(first,a.jobId()).status()==AsyncJobStatus.WAITING_RETRY && job(second,b.jobId()).status()==AsyncJobStatus.WAITING_RETRY);
            assertThat(stagedNativeResults(TENANT, APP_A, a.jobId())).isOne();
            assertThat(stagedNativeResults(TENANT, APP_B, b.jobId())).isOne();
            jdbc.update("update async_job set next_run_at=clock_timestamp()+interval '1 minute' where tenant_id=? and source_app_id=? and job_id=?",
                    TENANT,APP_B,b.jobId());
            var control = application.getBean(io.saasforge.asynctask.core.AsyncJobControlService.class);
            control.cancel(TENANT,APP_A,a.jobId());
            scheduler.runDueJobs(10);
            assertThat(stagedNativeResults(TENANT, APP_A, a.jobId())).isZero();
            assertThat(stagedNativeResults(TENANT, APP_B, b.jobId())).isOne();
            control.cancel(TENANT,APP_B,b.jobId());
            scheduler.runDueJobs(10);
            assertThat(stagedNativeResults(TENANT, APP_A, a.jobId())).isZero();
            assertThat(stagedNativeResults(TENANT, APP_B, b.jobId())).isZero();
        } finally {
            jdbc.update("""
                    delete from ocr_native_provider_app_grant where provider_id=? and app_id=? and granted_execution_ref=?
                    """, NativeOcrProviderRegistration.LEGACY_ALIYUN_ID, APP_B, grantRef);
            jdbc.execute("drop trigger test_ocr_pending_retention on ocr_recognition");
            jdbc.execute("drop function test_ocr_pending_retention()");
        }
    }

    private void assertNativeRecognitionRecoversAfterOwnerWritebackFailure(SecurityContext context) {
        jdbc.execute("""
                create function test_native_ocr_fail_recognition_result() returns trigger language plpgsql as $$
                begin
                    if new.idempotency_key='native-production-recover' and new.completed_at is not null then
                        raise exception 'controlled recognition writeback failure';
                    end if;
                    return new;
                end; $$
                """);
        jdbc.execute("""
                create trigger test_native_ocr_fail_recognition_result before update on ocr_recognition
                for each row execute function test_native_ocr_fail_recognition_result()
                """);
        int calls = NATIVE_CLOUD.calls.size();
        io.saasforge.ocr.application.OcrRecognitionSubmitResult submitted;
        try {
            submitted = ocr.submit(SubmitOcrRecognitionCommand.fromUrl(context,
                    new io.saasforge.ocr.application.OcrUrlInput(CLOUD.externalImage(true), "external.png", "image/png"),
                    OcrRecognitionType.GENERAL_TEXT, "native-production-recover", "aliyun"));
            await(() -> job(context, submitted.jobId()).status() == AsyncJobStatus.WAITING_RETRY);
            assertThat(job(context, submitted.jobId()).lastError()).isEqualTo("OCR_FAILED");
            assertThat(NATIVE_CLOUD.calls.size()).isEqualTo(calls + 1);
            assertThat(nativeJournal(submitted.recognitionId())).singleElement().satisfies(row -> assertThat(row)
                    .containsEntry("job_id", submitted.jobId()).containsEntry("job_attempt", 1).containsEntry("outcome", "RETURNED"));
            assertThat(recognitions.findById(TENANT, APP_A, submitted.recognitionId()).orElseThrow().completedAt()).isNull();
            assertThat(stagedNativeResults(submitted.jobId())).isOne();
            byte[] staged = jdbc.queryForObject("""
                    select s.result_payload from ocr_native_provider_result s join ocr_native_provider_dispatch d on d.id=s.dispatch_id
                        and d.tenant_id=s.tenant_id and d.source_app_id=s.source_app_id
                    where d.tenant_id=? and d.source_app_id=? and d.job_id=?
                    """, byte[].class, TENANT, APP_A, submitted.jobId());
            var normalized = JSON.readTree(staged);
            assertThat(normalized.path("textBlocks").toString()).contains("local native text");
            var addressEvidence = JSON.readTree(normalized.path("nativeEvidence").path("payload").asText());
            assertThat(addressEvidence.at("/Data/SubImages/0/BlockInfo/BlockDetails/0").isObject()).isTrue();
            assertThat(addressEvidence.at("/Data/SubImages/0/BlockInfo/BlockDetails").isArray()).isTrue();
            assertThat(addressEvidence.at("/Data/SubImages/0/BlockInfo/BlockDetails/0/BlockContent").asText()).isEqualTo("local native text");
            assertThat(addressEvidence.at("/Data/SubImages/0/BlockInfo/BlockDetails/0/BlockConfidence").isNumber()).isTrue();
        } finally {
            jdbc.execute("drop trigger test_native_ocr_fail_recognition_result on ocr_recognition");
            jdbc.execute("drop function test_native_ocr_fail_recognition_result()");
        }
        Long originalBindingId = (Long) nativeJournal(submitted.recognitionId()).getFirst().get("binding_id");
        assertThat(jdbc.update("update credential_binding set binding_generation=binding_generation+1 where id=? and owner_scope='GLOBAL'",
                originalBindingId)).isOne();
        try {
            await(() -> {
                scheduler.runDueJobs(10);
                return Set.of(AsyncJobStatus.SUCCEEDED, AsyncJobStatus.FAILED).contains(job(context, submitted.jobId()).status());
            });
        } finally {
            jdbc.update("update credential_binding set binding_generation=binding_generation-1 where id=? and owner_scope='GLOBAL'", originalBindingId);
        }
        assertThat(NATIVE_CLOUD.calls.size()).isEqualTo(calls + 1);
        assertThat(job(context, submitted.jobId()).attempts()).isEqualTo(2);
        assertThat(job(context, submitted.jobId()).status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        var result = recognitions.findById(TENANT, APP_A, submitted.recognitionId()).orElseThrow();
        assertThat(result.completedAt()).isNotNull();
        assertThat(result.providerRequestId()).isEqualTo("controlled-native-aliyun");
        assertThat(nativeJournal(submitted.recognitionId())).hasSize(1);
        assertThat(stagedNativeResults(submitted.jobId())).isZero();
    }

    private void assertNativeJobPinPrecedesFirstWire(SecurityContext context) {
        Long bindingId = jdbc.queryForObject("""
                select binding_id from ocr_native_provider_registration where provider_id=? and revision=1 and owner_scope='GLOBAL'
                """, Long.class, NativeOcrProviderRegistration.LEGACY_ALIYUN_ID);
        int calls = NATIVE_CLOUD.calls.size();
        var submitted = new TransactionTemplate(transactions).execute(status -> {
            var accepted = ocr.submit(SubmitOcrRecognitionCommand.fromUrl(context,
                    new io.saasforge.ocr.application.OcrUrlInput(CLOUD.externalImage(true), "external.png", "image/png"),
                    OcrRecognitionType.GENERAL_TEXT, "native-original-job-pin", "aliyun"));
            assertThat(jdbc.queryForObject("""
                    select binding_id from ocr_native_provider_effect_pin where tenant_id=? and source_app_id=? and owner_kind='OCR_RECOGNITION'
                        and owner_id=? and job_id=?
                    """, Long.class, TENANT, APP_A, accepted.recognitionId(), accepted.jobId())).isEqualTo(bindingId);
            assertThat(jdbc.update("update credential_binding set binding_generation=binding_generation+1 where id=? and owner_scope='GLOBAL'",
                    bindingId)).isOne();
            return accepted;
        });
        try {
            await(() -> job(context, submitted.jobId()).status() == AsyncJobStatus.FAILED);
            assertThat(nativeJournal(submitted.recognitionId())).isEmpty();
            assertThat(NATIVE_CLOUD.calls.size()).isEqualTo(calls);
        } finally {
            jdbc.update("update credential_binding set binding_generation=binding_generation-1 where id=? and owner_scope='GLOBAL'", bindingId);
        }
    }

    private void assertNativeRetryCannotRepin(SecurityContext context) throws Exception {
        int calls = NATIVE_CLOUD.calls.size();
        try (var failed = NATIVE_CLOUD.rejectNextTemporarily()) {
            var submitted = ocr.submit(SubmitOcrRecognitionCommand.fromUrl(context,
                    new io.saasforge.ocr.application.OcrUrlInput(CLOUD.externalImage(true), "external.png", "image/png"),
                    OcrRecognitionType.GENERAL_TEXT, "native-original-retry-pin", "aliyun"));
            await(() -> job(context, submitted.jobId()).status() == AsyncJobStatus.WAITING_RETRY);
            var original = nativeJournal(submitted.recognitionId());
            assertThat(original).singleElement().satisfies(row -> assertThat(row).containsEntry("outcome", "KNOWN_FAILURE"));
            Long bindingId = (Long) original.getFirst().get("binding_id");
            assertThat(jdbc.update("update credential_binding set binding_generation=binding_generation+1 where id=? and owner_scope='GLOBAL'",
                    bindingId)).isOne();
            try {
                await(() -> {
                    scheduler.runDueJobs(10);
                    return job(context, submitted.jobId()).status() == AsyncJobStatus.FAILED;
                });
                assertThat(job(context, submitted.jobId()).attempts()).isEqualTo(2);
                assertThat(nativeJournal(submitted.recognitionId())).isEqualTo(original);
                assertThat(NATIVE_CLOUD.calls.size()).isEqualTo(calls + 1);
            } finally {
                jdbc.update("update credential_binding set binding_generation=binding_generation-1 where id=? and owner_scope='GLOBAL'", bindingId);
            }
        }
    }

    private long stagedNativeResults(Long jobId) {
        return stagedNativeResults(TENANT, APP_A, jobId);
    }

    private long stagedNativeResults(long tenantId, long appId, Long jobId) {
        return jdbc.queryForObject("""
                select count(*) from ocr_native_provider_result s join ocr_native_provider_dispatch d on d.id=s.dispatch_id
                    and d.tenant_id=s.tenant_id and d.source_app_id=s.source_app_id
                where d.tenant_id=? and d.source_app_id=? and d.job_id=?
                """, Long.class, tenantId, appId, jobId);
    }

    private void assertNativeFormalOwnerRecovers(SecurityContext context, String stage) {
        String bizId = UUID.randomUUID().toString();
        FileAsset file = upload(context, bizId);
        boolean relationFailure = stage.equals("EXTRACT");
        String table = relationFailure ? "file_parse_artifact_relation" : "file_parse_artifact";
        String exactArtifact = relationFailure ? "a.artifact_id=new.child_artifact_id" : "a.artifact_id=new.artifact_id";
        String checkedArtifact = relationFailure ? """
                select a.stage_receipt_id from file_parse_artifact a where a.tenant_id=new.tenant_id
                    and a.source_app_id=new.source_app_id and a.request_id=new.request_id and %s and a.artifact_role='OCR_RAW'
                """.formatted(exactArtifact) : "select new.stage_receipt_id where new.artifact_role='OCR_RAW'";
        jdbc.execute("""
                create function test_native_ocr_fail_formal_result() returns trigger language plpgsql as $$
                begin
                    if exists(select 1 from file_parse_request r
                        join file_parse_stage_receipt s on s.tenant_id=r.tenant_id and s.source_app_id=r.source_app_id and s.request_id=r.id
                        where r.id=new.request_id and r.tenant_id=new.tenant_id and r.source_app_id=new.source_app_id
                            and s.id=(%s) and r.biz_id=TG_ARGV[0] and s.stage_code=TG_ARGV[1]) then
                        raise exception 'controlled formal OCR writeback failure';
                    end if;
                    return new;
                end; $$
                """.formatted(checkedArtifact));
        jdbc.execute("""
                create trigger test_native_ocr_fail_formal_result before insert on %s
                for each row execute function test_native_ocr_fail_formal_result('%s','%s')
                """.formatted(table, bizId, stage));
        int calls = NATIVE_CLOUD.calls.size();
        Long requestId;
        Long jobId;
        try {
            requestId = OcrFileParsingFlowFixture.submit(application, context, "aliyun", file.fileCode(), bizId, true);
            jobId = jdbc.queryForObject("select async_job_id from file_parse_request where id=? and tenant_id=? and source_app_id=?",
                    Long.class, requestId, TENANT, APP_A);
            await(() -> Set.of(AsyncJobStatus.WAITING_RETRY, AsyncJobStatus.FAILED).contains(job(context, jobId).status()));
            assertThat(job(context, jobId).status()).isEqualTo(AsyncJobStatus.WAITING_RETRY);
            assertThat(job(context, jobId).lastError()).endsWith("OCR_NATIVE_RESULT_WRITEBACK_FAILED");
            assertThat(stagedNativeResults(jobId)).isOne();
            simulateLostOcrWorker(jobId);
            assertThat(jdbc.update("""
                    update file_parse_stage_receipt set status='PREPARED',completed_at=null,error_code=null,retryable=false
                    where tenant_id=? and source_app_id=? and request_id=? and async_job_id=? and status='FAILED' and stage_code=?
                    """,TENANT,APP_A,requestId,jobId,stage)).isOne();
            assertThat(jdbc.queryForObject("""
                    select count(*) from file_parse_artifact a left join file_parse_artifact_relation r
                        on r.tenant_id=a.tenant_id and r.source_app_id=a.source_app_id and r.request_id=a.request_id
                            and r.child_artifact_id=a.artifact_id and r.relation_type='OCR_EXTRACTED_TO'
                    where a.tenant_id=? and a.source_app_id=? and a.request_id=? and a.artifact_role='OCR_RAW' and r.relation_id is null
                    """, Long.class, TENANT, APP_A, requestId)).isZero();
        } finally {
            jdbc.execute("drop trigger test_native_ocr_fail_formal_result on " + table);
            jdbc.execute("drop function test_native_ocr_fail_formal_result()");
        }
        await(() -> {
            scheduler.runDueJobs(10);
            return Set.of(AsyncJobStatus.SUCCEEDED, AsyncJobStatus.FAILED).contains(job(context, jobId).status());
        });
        assertThat(job(context, jobId).status()).as("Job result %s",job(context,jobId).lastError()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(NATIVE_CLOUD.calls.size()).isEqualTo(calls + 2);
        assertThat(stagedNativeResults(jobId)).isZero();
        assertThat(jdbc.queryForObject("""
                select count(distinct b.file_id) from file_binding b
                where b.tenant_id=? and b.source_app_id=? and b.biz_type='FILE_PARSE_REQUEST'
                    and b.biz_id=? and b.biz_role='OCR_RAW'
                """, Long.class, TENANT, APP_A, requestId.toString())).isEqualTo(2);
        assertThat(jdbc.queryForList("""
                select outcome from ocr_native_provider_dispatch where tenant_id=? and source_app_id=? and owner_id=?
                  and owner_kind='FILE_PARSE_REQUEST' and job_id=?
                """, String.class, TENANT, APP_A, requestId, jobId)).containsExactly("RETURNED", "RETURNED");
        assertThat(jdbc.queryForObject("""
                select count(*) from file_parse_artifact where tenant_id=? and source_app_id=? and request_id=? and artifact_role='OCR_RAW'
                """, Long.class, TENANT, APP_A, requestId)).isEqualTo(2);
    }

    private List<Map<String, Object>> nativeJournal(Long recognitionId) {
        return jdbc.queryForList("""
                select id,job_id,job_attempt,effect_key,provider_revision,binding_id,material_version,outcome,confirmed_at,
                    safe_failure_code,retryable
                from ocr_native_provider_dispatch where tenant_id=? and source_app_id=? and owner_kind='OCR_RECOGNITION' and owner_id=?
                order by job_attempt
                """, TENANT, APP_A, recognitionId);
    }

    @ParameterizedTest
    @CsvSource({"94001,custom-http", "94002,volcengine"})
    void synchronousCallsUseAuthorizedObjectBytesAndKeepProviderLayout(long appId, String provider) {
        var context = context(appId, TENANT, USER);
        String bizId = UUID.randomUUID().toString();
        FileAsset file = upload(context, bizId);
        URI url = files.createAccessUrl(new CreateFileAccessUrlCommand(context, file.fileCode(),
                FileAccessAction.DOWNLOAD, BIZ_TYPE, bizId)).url();
        var result = sync.recognize(new SynchronousOcrCommand(OcrRecognitionType.GENERAL_TEXT, url,
                file.originalFilename(), file.contentType(), 100, 100, provider));
        assertThat(result.layout().providerCode()).isEqualTo(provider);
        var page = result.layout().pages().getFirst();
        assertThat(page.width()).isEqualTo(100);
        assertThat(page.blocks().getFirst().region().pixelPolygon()).hasSize(4);
        assertThat(page.blocks().getFirst().region().normalizedPolygon().getFirst().x()).isEqualTo(0.1);
        assertThat(CLOUD.callsFor(file, provider)).isEqualTo(1);
        assertThat(CLOUD.callsFor(file, otherProvider(provider))).isZero();
        if (provider.equals("custom-http")) {
            assertThat(page.fields().getFirst().sourceBlockIds()).containsExactly(page.blocks().getFirst().id());
            assertThat(page.fields().getFirst().providerPath()).isEqualTo("/fields/0/value");
        } else {
            assertThat(page.blocks().getFirst().providerPath()).isEqualTo("/data/line_texts/0");
        }
    }

    @Test
    void defaultAndUnknownSelectionNeverFallBackToAnotherProvider() {
        var context = context(APP_A, TENANT, USER);
        String bizId = UUID.randomUUID().toString();
        FileAsset file = upload(context, bizId);
        URI url = files.createAccessUrl(new CreateFileAccessUrlCommand(context, file.fileCode(),
                FileAccessAction.DOWNLOAD, BIZ_TYPE, bizId)).url();
        assertThat(sync.recognize(new SynchronousOcrCommand(OcrRecognitionType.GENERAL_TEXT, url,
                file.originalFilename(), file.contentType())).layout().providerCode()).isEqualTo("custom-http");
        long calls = CLOUD.calls.size();
        assertThatThrownBy(() -> sync.recognize(new SynchronousOcrCommand(OcrRecognitionType.GENERAL_TEXT,
                url, file.originalFilename(), file.contentType(), "unregistered")))
                .isInstanceOfSatisfying(OcrCapabilityException.class, error -> {
                    assertThat(error.errorCode()).isEqualTo("OCR_PROVIDER_NOT_FOUND");
                    assertThat(error.retryable()).isFalse();
                });
        assertThatThrownBy(() -> ocr.submit(new SubmitOcrRecognitionCommand(context, file.fileCode(),
                OcrRecognitionType.GENERAL_TEXT, "unknown-" + bizId, "unregistered")))
                .isInstanceOfSatisfying(OcrCapabilityException.class, error -> {
                    assertThat(error.errorCode()).isEqualTo("OCR_PROVIDER_NOT_FOUND");
                    assertThat(error.retryable()).isFalse();
                });
        assertThat(CLOUD.calls).hasSize((int) calls);
        assertThat(CLOUD.callsFor(file, "volcengine")).isZero();
    }

    @ParameterizedTest
    @CsvSource({"94001,custom-http", "94002,volcengine"})
    void publicUrlCallsDoNotRequireAnUploadedOrBoundFile(long appId, String provider) {
        long filesBefore = jdbc.queryForObject("select count(*) from file_asset", Long.class);
        URI url = CLOUD.externalImage(false);
        var result = sync.recognizeUrl(new SynchronousOcrCommand(OcrRecognitionType.GENERAL_TEXT,
                url, "external.png", "image/png", 100, 100, provider));
        assertThat(result.layout().providerCode()).isEqualTo(provider);
        assertThat(CLOUD.directUrls).contains(url);
        assertThat(jdbc.queryForObject("select count(*) from file_asset", Long.class)).isEqualTo(filesBefore);
    }

    @ParameterizedTest
    @CsvSource({"94001,custom-http", "94002,volcengine"})
    void signedUrlRunsThroughRealWorkerAndSchedulerWithoutFileReferences(long appId, String provider) {
        var context = context(appId, TENANT, USER);
        long filesBefore = jdbc.queryForObject("select count(*) from file_asset", Long.class);
        URI url = CLOUD.externalImage(true);
        CLOUD.failOnce.add(url.getPath());
        var input = new io.saasforge.ocr.application.OcrUrlInput(url, "external.png", "image/png", 100, 100);
        var command = SubmitOcrRecognitionCommand.fromUrl(context, input, OcrRecognitionType.GENERAL_TEXT,
                "url-retry-" + UUID.randomUUID(), provider);
        var submitted = ocr.submit(command);
        await(() -> job(context, submitted.jobId()).status() == AsyncJobStatus.WAITING_RETRY);
        var accepted = recognitions.findById(TENANT, appId, submitted.recognitionId()).orElseThrow();
        assertThat(accepted.fileCode()).isNull();
        assertThat(accepted.urlSource().credential()).isNotNull();
        assertThat(accepted.urlSource().url()).isNull();
        assertThat(job(context, submitted.jobId()).payload()).containsEntry("sourceType", "URL")
                .containsEntry("sourceDigest", input.digest()).doesNotContainKeys("fileCode", "sourceBindingId", "url", "fileUrl");
        assertThat(jdbc.queryForObject("select source_payload::text from ocr_recognition where id=?", String.class,
                submitted.recognitionId())).doesNotContain("synthetic-token", url.getHost());
        assertThatThrownBy(() -> ocr.submit(SubmitOcrRecognitionCommand.fromUrl(context(appId, TENANT, USER + 1), input,
                OcrRecognitionType.GENERAL_TEXT, command.idempotencyKey(), provider)))
                .isInstanceOfSatisfying(OcrCapabilityException.class, error -> assertThat(error.errorCode()).isEqualTo("OCR_URL_ACCESS_DENIED"));
        assertThat(recognitions.findById(TENANT, otherApp(appId), submitted.recognitionId())).isEmpty();
        await(() -> { scheduler.runDueJobs(10); return job(context, submitted.jobId()).status() == AsyncJobStatus.SUCCEEDED; });
        var completed = recognitions.findById(TENANT, appId, submitted.recognitionId()).orElseThrow();
        assertThat(completed.completedAt()).isNotNull();
        assertThat(completed.providerCode()).isEqualTo(provider);
        assertThat(JSON.readValue(completed.resultPayload(), OcrProviderResult.class).layout().providerCode()).isEqualTo(provider);
        assertThat(CLOUD.directUrls.stream().filter(url::equals).count()).isEqualTo(2);
        assertThat(ocr.submit(command).reusedExisting()).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from file_asset", Long.class)).isEqualTo(filesBefore);
    }

    @Test
    void expiredSignedUrlFailsPermanentlyWithoutSwitchingToAFileOrProvider() {
        var context = context(APP_A, TENANT, USER);
        URI url = CLOUD.externalImage(true);
        CLOUD.expired.add(url.getPath());
        var submitted = ocr.submit(SubmitOcrRecognitionCommand.fromUrl(context,
                new io.saasforge.ocr.application.OcrUrlInput(url, "external.png", "image/png"),
                OcrRecognitionType.GENERAL_TEXT, "expired-" + UUID.randomUUID(), "custom-http"));
        await(() -> job(context, submitted.jobId()).status() == AsyncJobStatus.FAILED);
        assertThat(job(context, submitted.jobId()).attempts()).isEqualTo(1);
        var record = recognitions.findById(TENANT, APP_A, submitted.recognitionId()).orElseThrow();
        assertThat(record.completedAt()).isNull();
        assertThat(record.providerCode()).isEqualTo("custom-http");
        assertThat(record.fileCode()).isNull();
    }

    @ParameterizedTest
    @CsvSource({"94001,volcengine", "94002,custom-http"})
    void actualThreadWorkerPersistsAcceptedRouteAndSchedulerRetriesTheSameProvider(long appId, String provider) {
        var context = context(appId, TENANT, USER);
        FileAsset file = upload(context, UUID.randomUUID().toString());
        CLOUD.failOnce.add(file.objectKey());
        String key = "retry-" + UUID.randomUUID();
        var submitted = ocr.submit(new SubmitOcrRecognitionCommand(context, file.fileCode(),
                OcrRecognitionType.GENERAL_TEXT, key, provider));
        await(() -> job(context, submitted.jobId()).status() == AsyncJobStatus.WAITING_RETRY);
        AsyncJob waiting = job(context, submitted.jobId());
        assertThat(waiting.attempts()).isEqualTo(1);
        assertThat(waiting.payload()).containsEntry("providerCode", provider);
        assertThat(recognitions.findById(TENANT, appId, submitted.recognitionId()).orElseThrow().providerCode()).isEqualTo(provider);
        await(() -> { scheduler.runDueJobs(10); return job(context, submitted.jobId()).status() == AsyncJobStatus.SUCCEEDED; });
        var saved = recognitions.findById(TENANT, appId, submitted.recognitionId()).orElseThrow();
        assertThat(saved.asyncJobId()).isEqualTo(submitted.jobId());
        assertThat(saved.completedAt()).isNotNull();
        assertThat(JSON.readValue(saved.resultPayload(), OcrProviderResult.class).layout().providerCode()).isEqualTo(provider);
        assertThat(job(context, submitted.jobId()).attempts()).isEqualTo(2);
        assertThat(CLOUD.callsFor(file, provider)).isEqualTo(2);
        assertThat(CLOUD.callsFor(file, otherProvider(provider))).isZero();
        assertThat(recognitions.findById(TENANT, otherApp(appId), submitted.recognitionId())).isEmpty();
        assertThat(recognitions.findById(OTHER_TENANT, appId, submitted.recognitionId())).isEmpty();
        assertThat(ocr.submit(new SubmitOcrRecognitionCommand(context, file.fileCode(),
                OcrRecognitionType.GENERAL_TEXT, key, provider)).recognitionId()).isEqualTo(submitted.recognitionId());
        assertThatThrownBy(() -> ocr.submit(new SubmitOcrRecognitionCommand(context, file.fileCode(),
                OcrRecognitionType.GENERAL_TEXT, key, otherProvider(provider)))).isInstanceOf(IllegalArgumentException.class);
        assertThat(CLOUD.callsFor(file, provider)).isEqualTo(2);
    }

    @ParameterizedTest
    @CsvSource({"rollback,false", "close,false", "close,true", "acquire,false"})
    void legacyOcrLeaseCleanupFailurePreservesSupplierOutcomeWithoutRedispatch(String operation, boolean malformed) {
        var context = context(APP_A, TENANT, USER);
        var provider = providers.require("huawei");
        var gate = application.getBean("legacyOcrDispatchAuthority");
        Object originalEndpoint = ReflectionTestUtils.getField(provider, "endpoint");
        Object originalClient = ReflectionTestUtils.getField(provider, "client");
        Object originalSource = ReflectionTestUtils.getField(gate, "source");
        var fault = new LegacyLeaseReleaseFault(dataSource, operation);
        int wireCount = NATIVE_CLOUD.rawHuaweiCalls.get();
        try (var client = HttpClient.newBuilder().sslContext(NATIVE_CLOUD.identity.sslContext())
                .followRedirects(HttpClient.Redirect.NEVER).build()) {
            ReflectionTestUtils.setField(provider, "endpoint", URI.create("https://127.0.0.1:" + NATIVE_CLOUD.origin.getPort()));
            ReflectionTestUtils.setField(provider, "client", client);
            ReflectionTestUtils.setField(gate, "source", fault);
            NATIVE_CLOUD.malformedRawHuawei.set(malformed);
            try {
                var submitted = ocr.submit(SubmitOcrRecognitionCommand.fromUrl(context,
                        new io.saasforge.ocr.application.OcrUrlInput(CLOUD.externalImage(false), "release.png", "image/png"),
                        OcrRecognitionType.GENERAL_TEXT, "legacy-release-" + UUID.randomUUID(), "huawei"));
                await(() -> {
                    scheduler.runDueJobs(10);
                    return Set.of(AsyncJobStatus.SUCCEEDED, AsyncJobStatus.FAILED).contains(job(context, submitted.jobId()).status());
                });
                var actual = job(context, submitted.jobId());
                assertThat(fault.failures).hasValue(1);
                assertThat(NATIVE_CLOUD.rawHuaweiCalls).hasValue(wireCount + 1);
                assertThat(actual.attempts()).isEqualTo("acquire".equals(operation) ? 2 : 1);
                var recognition = recognitions.findById(TENANT, APP_A, submitted.recognitionId()).orElseThrow();
                if (malformed) {
                    assertThat(actual.status()).isEqualTo(AsyncJobStatus.FAILED);
                    assertThat(actual.lastError()).isEqualTo("HUAWEI_INVALID_RESPONSE");
                    assertThat(recognition.completedAt()).isNull();
                } else {
                    assertThat(actual.status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
                    assertThat(recognition.completedAt()).isNotNull();
                    assertThat(JSON.readValue(recognition.resultPayload(), OcrProviderResult.class).textBlocks())
                            .extracting(OcrTextBlock::text).containsExactly("controlled legacy response");
                }
            } finally {
                NATIVE_CLOUD.malformedRawHuawei.set(false);
                ReflectionTestUtils.setField(gate, "source", originalSource);
                ReflectionTestUtils.setField(provider, "client", originalClient);
                ReflectionTestUtils.setField(provider, "endpoint", originalEndpoint);
            }
        }
    }

    private static final class LegacyLeaseReleaseFault extends DelegatingDataSource {
        private final String operation;
        private final java.util.concurrent.atomic.AtomicInteger failures = new java.util.concurrent.atomic.AtomicInteger();

        private LegacyLeaseReleaseFault(DataSource dataSource, String operation) {
            super(dataSource);
            this.operation = operation;
        }

        @Override public Connection getConnection() throws SQLException {
            if ("acquire".equals(operation) && failures.compareAndSet(0, 1)) {
                throw new SQLException("controlled legacy lease acquisition failure", "08006");
            }
            Connection actual = super.getConnection();
            return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[]{Connection.class},
                    (proxy, method, args) -> {
                        try {
                            Object result = method.invoke(actual, args);
                            if (operation.equals(method.getName()) && failures.compareAndSet(0, 1)) {
                                throw new SQLException("controlled legacy lease release failure", "08006");
                            }
                            return result;
                        } catch (InvocationTargetException failure) {
                            throw failure.getCause();
                        }
                    });
        }
    }

    @Test
    void applicationRejectsWrongAppAndTenantBeforeAnyCloudCall() {
        var context = context(APP_A, TENANT, USER);
        FileAsset file = upload(context, UUID.randomUUID().toString());
        assertThatThrownBy(() -> ocr.submit(new SubmitOcrRecognitionCommand(context(APP_B, TENANT, USER), file.fileCode(),
                OcrRecognitionType.GENERAL_TEXT, "denied-app-" + UUID.randomUUID(), "custom-http")))
                .isInstanceOf(FileAccessDeniedException.class);
        assertThatThrownBy(() -> ocr.submit(new SubmitOcrRecognitionCommand(context(APP_A, OTHER_TENANT, USER), file.fileCode(),
                OcrRecognitionType.GENERAL_TEXT, "denied-tenant-" + UUID.randomUUID(), "custom-http")))
                .isInstanceOf(FileNotFoundException.class);
        assertThat(CLOUD.callsFor(file, "custom-http")).isZero();
        assertThat(CLOUD.callsFor(file, "volcengine")).isZero();
        assertThat(jdbc.queryForObject("select count(*) from ocr_recognition where file_code = ?", Long.class,
                file.fileCode())).isZero();
    }

    @Test
    void anotherAuthenticatedActorCanProcessTheSameScopedFileWithoutFilePermissions() {
        FileAsset file = upload(context(APP_A, TENANT, USER), UUID.randomUUID().toString());
        var caller = context(APP_A, TENANT, USER + 1);
        var submitted = ocr.submit(new SubmitOcrRecognitionCommand(caller, file.fileCode(),
                OcrRecognitionType.GENERAL_TEXT, "other-actor-" + UUID.randomUUID(), "custom-http"));
        await(() -> job(caller, submitted.jobId()).status() == AsyncJobStatus.SUCCEEDED);
        assertThat(recognitions.findById(TENANT, APP_A, submitted.recognitionId()).orElseThrow().completedAt()).isNotNull();
        assertThat(CLOUD.callsFor(file, "custom-http")).isEqualTo(1);
    }

    @Test
    void unbindingAcceptedSourceStopsRetryBeforeTheProviderIsCalledAgain() {
        var context = context(APP_A, TENANT, USER);
        String bizId = UUID.randomUUID().toString();
        FileAsset file = upload(context, bizId);
        CLOUD.failOnce.add(file.objectKey());
        var submitted = ocr.submit(new SubmitOcrRecognitionCommand(context, file.fileCode(),
                OcrRecognitionType.GENERAL_TEXT, UUID.randomUUID().toString(), "custom-http"));
        await(() -> job(context, submitted.jobId()).status() == AsyncJobStatus.WAITING_RETRY);
        new TransactionTemplate(transactions).executeWithoutResult(status ->
                files.unbindActiveRole(context, BIZ_TYPE, bizId, BIZ_ROLE));
        await(() -> { scheduler.runDueJobs(10); return job(context, submitted.jobId()).status() == AsyncJobStatus.FAILED; });
        assertThat(job(context, submitted.jobId()).lastError()).isEqualTo("OCR_FILE_ACCESS_DENIED");
        assertThat(CLOUD.callsFor(file, "custom-http")).isEqualTo(1);
        assertThat(recognitions.findById(TENANT, APP_A, submitted.recognitionId()).orElseThrow().completedAt()).isNull();
    }

    @ParameterizedTest
    @CsvSource({"94001,custom-http", "94002,volcengine"})
    void publishedProfileRunsRealFilePipelineAndReviewsItsCandidate(long appId, String provider) {
        var context = context(appId, TENANT, USER);
        String bizId = UUID.randomUUID().toString();
        FileAsset file = upload(context, bizId);
        int callsBefore = CLOUD.calls.size();
        OcrFileParsingFlowFixture.verify(application, context, provider, file.fileCode(), bizId);
        assertThat(CLOUD.calls.subList(callsBefore, CLOUD.calls.size())).extracting(CloudCall::provider)
                .containsExactly(provider);
        assertThat(CLOUD.callsFor(file, provider)).isZero(); // OCR consumes its exact derived page reference.
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = CloudVendor.class, names = {"ALIYUN", "TENCENT"})
    void nativeSdkDocumentAndRegionUseTheActualPreparedStageAndPublishExactArtifacts(CloudVendor vendor) {
        var context = context(APP_A, TENANT, USER);
        var binding = registerNative(vendor);
        String bizId = UUID.randomUUID().toString();
        FileAsset file = upload(context, bizId);
        int callsBefore = NATIVE_CLOUD.calls.size();
        int auditBefore = nativeDispatches(binding.id());
        Long requestId = OcrFileParsingFlowFixture.verify(application, context, vendor.name().toLowerCase(java.util.Locale.ROOT),
                file.fileCode(), bizId, true);
        var calls = NATIVE_CLOUD.calls.subList(callsBefore, NATIVE_CLOUD.calls.size());
        assertThat(calls).extracting(NativeCloudCall::vendor).containsExactly(vendor, vendor);
        assertThat(calls).extracting(call -> call.imageUrl().getPath()).allMatch(path -> !path.endsWith("/" + file.objectKey()));
        assertThat(nativeDispatches(binding.id()) - auditBefore).isEqualTo(2);
        var stages = jdbc.queryForList("""
                select s.stage_code,s.async_job_id,s.job_attempt,f.object_key,r.parent_artifact_id,a.safe_summary->>'sourceArtifactId' source_artifact
                from file_parse_artifact_relation r join file_parse_artifact a on a.artifact_id=r.child_artifact_id
                    and a.tenant_id=r.tenant_id and a.source_app_id=r.source_app_id and a.request_id=r.request_id
                  join file_parse_artifact p on p.artifact_id=r.parent_artifact_id and p.tenant_id=r.tenant_id
                    and p.source_app_id=r.source_app_id and p.request_id=r.request_id
                  join file_asset f on f.tenant_id=p.tenant_id and f.file_code=p.file_code
                  join file_parse_stage_receipt s on s.id=a.stage_receipt_id and s.request_id=a.request_id
                    and s.tenant_id=a.tenant_id and s.source_app_id=a.source_app_id
                where r.tenant_id=? and r.source_app_id=? and r.request_id=? and r.relation_type='OCR_EXTRACTED_TO'
                  and a.artifact_role='OCR_RAW' and p.artifact_role='PREPROCESS_PAGE'
                order by s.stage_order
                """, TENANT, APP_A, requestId);
        assertThat(stages).extracting(row -> row.get("stage_code")).containsExactly("PREPROCESS", "EXTRACT");
        for (int i = 0; i < stages.size(); i++) {
            var stage = stages.get(i);
            assertThat(stage.get("source_artifact")).isEqualTo(stage.get("parent_artifact_id").toString());
            assertThat(calls.get(i).imageUrl().getPath()).endsWith("/" + stage.get("object_key"));
        }
        var admitted = nativeVault.admissions().stream().filter(value -> value.ownerId().equals(requestId)).toList();
        assertThat(admitted).hasSize(4).allSatisfy(value -> {
            assertThat(value.kind()).isEqualTo("FILE_PARSE_REQUEST");
            assertThat(value.tenantId()).isEqualTo(TENANT);
            assertThat(value.appId()).isEqualTo(APP_A);
            assertThat(value.jobId()).isEqualTo(stages.getFirst().get("async_job_id"));
            assertThat(value.jobAttempt()).isEqualTo(1);
        });
        assertThat(admitted.get(0).effectKey()).isEqualTo(admitted.get(1).effectKey());
        assertThat(admitted.get(2).effectKey()).isEqualTo(admitted.get(3).effectKey());
        assertThat(admitted.get(0).effectKey()).isNotEqualTo(admitted.get(2).effectKey());
    }

    @ParameterizedTest
    @CsvSource({"ALIYUN,RETURNED", "TENCENT,RETURNED", "ALIYUN,LOST", "TENCENT,LOST", "TENCENT,JOB_DEADLINE", "ALIYUN,WRITEBACK", "ALIYUN,SETTLE", "ALIYUN,ACK", "ALIYUN,ACK_UNKNOWN"})
    void nativeSdkParseCompareUsesExactSelectedSourceAndCommitsBothTechnicalResults(CloudVendor vendor, String outcome) throws Exception {
        try (AutoCloseable production = Set.of("WRITEBACK","SETTLE","ACK","ACK_UNKNOWN").contains(outcome) ? nativeVault.useProduction() : () -> { }) {
            assertNativeCompare(vendor, outcome);
        }
    }

    private void assertNativeCompare(CloudVendor vendor, String outcome) throws Exception {
        boolean settle = outcome.equals("SETTLE");
        boolean unknownUpload = outcome.equals("ACK_UNKNOWN");
        boolean interruptedUploadAck = unknownUpload || outcome.equals("ACK");
        boolean writeback = settle || interruptedUploadAck || outcome.equals("WRITEBACK");
        var context = context(APP_A, TENANT, USER);
        Long bindingId = writeback ? jdbc.queryForObject("""
                select binding_id from ocr_native_provider_registration where provider_id=? and revision=1 and owner_scope='GLOBAL'
                """, Long.class, NativeOcrProviderRegistration.LEGACY_ALIYUN_ID) : registerNative(vendor).id();
        String bizId = UUID.randomUUID().toString();
        FileAsset file = upload(context, bizId);
        Long requestId = OcrFileParsingFlowFixture.verify(application, context,
                vendor.name().toLowerCase(java.util.Locale.ROOT), file.fileCode(), bizId, false);
        var request = application.getBean(io.saasforge.fileparsing.application.query.FileParseQueryApplicationService.class)
                .get(context, requestId);
        var input = request.artifacts().stream().filter(artifact -> artifact.artifactRole().equals("INPUT")).findFirst().orElseThrow();
        var source = new FileParseDebugSourceSelection(requestId, List.of(new FileParseDebugSourceSelection.Root(
                null, null, List.of(input.artifactId()), List.of())));
        var cases = application.getBean(FileParseDebugCaseService.class);
        var testCase = cases.create(context, new FileParseDebugCaseCommands.Create("native-ocr-" + bizId, "Native compare", List.of()));
        var assertions = new FileParseGoldenAssertions(List.of("/providerRequestId", "/documentType", "/fields", "/tables",
                "/warnings", "/layout", "/ocrSource"), Map.of(), Map.of(), List.of("/textBlocks/0"),
                List.of(), List.of(), null, 100).withCounts(1, 1);
        var revision = cases.append(context, testCase.caseId(), new FileParseDebugCaseCommands.Append(testCase.versionNo(),
                source, Mode.PARSE_COMPARE, JSON.valueToTree(Map.of("textBlocks", List.of("local native text"))), assertions));
        Long profileVersion = jdbc.queryForObject("select profile_version_id from file_parse_request where id=?", Long.class, requestId);
        var version = jdbc.queryForMap("select row_version_no,content_hash from file_parse_profile_version where id=?", profileVersion);
        var targets = List.of(Side.BASELINE, Side.CANDIDATE).stream().map(side -> new TargetChoice(side,
                FileParseDebugTarget.Kind.PUBLISHED, profileVersion, ((Number) version.get("row_version_no")).longValue(),
                (String) version.get("content_hash"), List.of())).toList();
        int callsBefore = NATIVE_CLOUD.calls.size();
        int auditBefore = nativeDispatches(bindingId);
        var runs = application.getBean(FileParseDebugRunService.class);
        var lockWait = new java.util.concurrent.atomic.AtomicBoolean();
        int denialsBefore = nativeDenials(bindingId);
        io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Run run;
        String interruptedFileCode = null;
        try (AutoCloseable response = outcome.equals("LOST") ? NATIVE_CLOUD.dropNextResponse() : () -> { }) {
            run = runs.submit(context, new FileParseDebugRunCommands.Submit("compare-" + bizId, Mode.PARSE_COMPARE,
                    List.of(new FileParseDebugRunCommands.CaseSelection(revision.revisionId(), targets))));
            if (writeback) {
                try (var fault = settle ? failGoldenSettlement(run.runId()) : interruptedUploadAck
                        ? failGoldenUploadAcknowledgment(run.runId()) : failGoldenWriteback(run.runId())) {
                    scheduler.runDueJobs(10);
                    await(() -> Boolean.TRUE.equals(jdbc.queryForObject("""
                            select exists(select 1 from file_parse_debug_run_case where tenant_id=? and source_app_id=? and run_id=?
                                and state in ('WAITING_RESOURCE','ERROR'))
                            """, Boolean.class, TENANT, APP_A, run.runId())));
                    assertThat(jdbc.queryForObject("""
                            select state from file_parse_debug_run_case where tenant_id=? and source_app_id=? and run_id=?
                            """, String.class, TENANT, APP_A, run.runId())).isEqualTo("WAITING_RESOURCE");
                    assertThat(jdbc.queryForObject("""
                            select exists(select 1 from file_parse_debug_technical_file
                                where tenant_id=? and source_app_id=? and run_id=? and side='BASELINE' and role='OCR_RAW')
                            """, Boolean.class, TENANT, APP_A, run.runId())).isEqualTo(settle);
                    assertThat(stagedNativeResults(run.asyncJobId())).isOne();
                    if (interruptedUploadAck) {
                        interruptedFileCode = jdbc.queryForObject("""
                                select file_code from file_parse_debug_staging
                                where tenant_id=? and source_app_id=? and run_id=? and role='OCR_RAW' and state='UPLOADING'
                                """,String.class,TENANT,APP_A,run.runId());
                        if (unknownUpload) org.mockito.Mockito.doReturn(FileApplicationService.ReservedInternalUploadState.UNCONFIRMED)
                                .when(files).inspectReservedInternalUpload(org.mockito.ArgumentMatchers.any(),
                                        org.mockito.ArgumentMatchers.eq(interruptedFileCode),org.mockito.ArgumentMatchers.any());
                    }
                    await(() -> job(context,run.asyncJobId()).status()==AsyncJobStatus.PENDING);
                    simulateLostOcrWorker(run.asyncJobId());
                    assertThat(jdbc.update("""
                            update file_parse_debug_run_case c set state='RUNNING',next_run_at=null,
                                lease_token=s.lease_token,lease_until=s.lease_until
                            from file_parse_debug_staging s where s.tenant_id=c.tenant_id and s.source_app_id=c.source_app_id
                                and s.run_id=c.run_id and s.run_case_id=c.id and s.role='OCR_RAW' and s.state in ('UPLOADING','UPLOADED','PUBLISHED')
                                and c.tenant_id=? and c.source_app_id=? and c.run_id=? and c.state='WAITING_RESOURCE'
                            """,TENANT,APP_A,run.runId())).isOne();
                    jdbc.update("update file_parse_debug_run set state='RUNNING' where tenant_id=? and source_app_id=? and id=?",
                            TENANT,APP_A,run.runId());
                }
                await(() -> {
                    scheduler.runDueJobs(10);
                    return Set.of(AsyncJobStatus.SUCCEEDED, AsyncJobStatus.FAILED, AsyncJobStatus.TIMEOUT).contains(job(context, run.asyncJobId()).status());
                });
            } else try (AutoCloseable deadline = outcome.equals("JOB_DEADLINE")
                    ? holdDebugFileBeyondEarlierJobDeadline(run.asyncJobId(), input.fileCode(), lockWait) : () -> { }) {
                scheduler.runDueJobs(10);
                if (outcome.equals("JOB_DEADLINE")) {
                    await(() -> lockWait.get() && (nativeDenials(bindingId) > denialsBefore || NATIVE_CLOUD.calls.size() > callsBefore));
                    assertThat(NATIVE_CLOUD.calls.size()).isEqualTo(callsBefore);
                    assertThat(nativeDispatches(bindingId)).isEqualTo(auditBefore);
                    assertThat(nativeDenials(bindingId)).isEqualTo(denialsBefore + 1);
                    return;
                }
                await(() -> Set.of(AsyncJobStatus.SUCCEEDED, AsyncJobStatus.FAILED, AsyncJobStatus.TIMEOUT).contains(job(context, run.asyncJobId()).status()));
            }
        }
        var item = runs.metadataCases(context, run.runId()).getFirst();
        if (interruptedUploadAck) {
            org.mockito.Mockito.verify(files,org.mockito.Mockito.times(1)).writeReservedInternalUpload(
                    org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.eq(interruptedFileCode),
                    org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        }
        if (unknownUpload) {
            assertThat(item.state()).isEqualTo(CaseState.ERROR);
            assertThat(NATIVE_CLOUD.calls.size()-callsBefore).isEqualTo(2);
            assertThat(jdbc.queryForObject("""
                    select state from file_parse_debug_staging where tenant_id=? and source_app_id=? and run_id=? and file_code=?
                    """,String.class,TENANT,APP_A,run.runId(),interruptedFileCode)).isEqualTo("UPLOADING");
            return;
        }
        if (outcome.equals("LOST")) {
            var attempts = jdbc.queryForList("""
                    select id,logical_key,state,native_job_attempt,async_job_id from file_parse_debug_ocr_call
                    where tenant_id=? and source_app_id=? and run_id=? and run_case_id=? order by id
                    """, TENANT, APP_A, run.runId(), item.runCaseId());
            assertThat(attempts).filteredOn(row -> "UNKNOWN".equals(row.get("state"))).singleElement().satisfies(row ->
                    assertThat(row).containsEntry("native_job_attempt", 1).containsEntry("async_job_id", run.asyncJobId()));
            int dispatches = NATIVE_CLOUD.calls.size();
            assertThat(dispatches - callsBefore).isEqualTo(2);
            assertThatThrownBy(() -> runs.resume(context, run.runId(), new FileParseDebugRunCommands.Resume("resume-" + bizId)))
                    .isInstanceOf(IllegalStateException.class).hasMessage("DEBUG_REUSE_NATIVE_OUTCOME_UNCONFIRMED");
            assertThat(NATIVE_CLOUD.calls.size()).isEqualTo(dispatches);
            assertThat(jdbc.queryForList("""
                    select id,logical_key,state,native_job_attempt,async_job_id from file_parse_debug_ocr_call
                    where tenant_id=? and source_app_id=? and run_id=? and run_case_id=? order by id
                    """, TENANT, APP_A, run.runId(), item.runCaseId())).isEqualTo(attempts);
            return;
        }
        assertThat(job(context, run.asyncJobId()).status()).as("Job result %s",job(context,run.asyncJobId()).lastError())
                .isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(item.state()).as("actual compare case error %s", item.errorCode()).isEqualTo(CaseState.PASS);
        var output = JSON.readTree(runs.read(context, run.runId(), item.runCaseId(), false));
        assertThat(output.path("candidateValue").toString()).contains("local native text");
        assertThat(output.path("baselineValue").toString()).contains("local native text");
        assertThat(jdbc.queryForList("""
                select t.side,t.source_request_id,t.source_artifact_id,t.source_digest,c.state,c.native_job_attempt
                from file_parse_debug_technical_file t join file_parse_debug_ocr_call c
                  on c.tenant_id=t.tenant_id and c.source_app_id=t.source_app_id and c.run_id=t.run_id
                    and c.run_case_id=t.run_case_id and c.logical_key=t.logical_key
                where t.tenant_id=? and t.source_app_id=? and t.run_id=? and t.run_case_id=? and t.role='OCR_RAW' and c.async_job_id=?
                """, TENANT, APP_A, run.runId(), item.runCaseId(), run.asyncJobId())).hasSize(2).allSatisfy(row -> {
                    assertThat(row).containsEntry("source_request_id", requestId)
                            .containsEntry("source_artifact_id", input.artifactId())
                            .containsEntry("source_digest", input.checksumSha256())
                            .containsEntry("state", "SUCCEEDED").containsEntry("native_job_attempt", 1);
                });
        assertThat(NATIVE_CLOUD.calls.subList(callsBefore, NATIVE_CLOUD.calls.size())).extracting(NativeCloudCall::vendor)
                .containsExactly(vendor, vendor);
        assertThat(nativeDispatches(bindingId) - auditBefore).isEqualTo(2);
        if (writeback) {
            assertThat(stagedNativeResults(run.asyncJobId())).isZero();
            assertThat(jdbc.queryForObject("""
                    select count(distinct file_id) from file_binding where tenant_id=? and source_app_id=?
                        and biz_type='FILE_PARSE_DEBUG_RUN' and biz_id=? and biz_role=?
                    """, Long.class, TENANT, APP_A, run.runId().toString(), "CASE_" + item.runCaseId() + "_OCR_RAW")).isEqualTo(2);
            assertThat(jdbc.queryForList("""
                    select outcome,job_attempt from ocr_native_provider_dispatch
                    where tenant_id=? and source_app_id=? and job_id=? and owner_kind='FILE_PARSE_DEBUG_CASE' and owner_id=?
                    """, TENANT, APP_A, run.asyncJobId(), item.runCaseId())).hasSize(2)
                    .allSatisfy(row -> assertThat(row).containsEntry("outcome", "RETURNED").containsEntry("job_attempt", 1));
            return;
        }
        var admitted = nativeVault.admissions().stream().filter(value -> value.ownerId().equals(item.runCaseId())).toList();
        assertThat(admitted).hasSize(4).allSatisfy(value -> {
            assertThat(value.kind()).isEqualTo("FILE_PARSE_DEBUG_CASE");
            assertThat(value.tenantId()).isEqualTo(TENANT);
            assertThat(value.appId()).isEqualTo(APP_A);
            assertThat(value.jobId()).isEqualTo(run.asyncJobId());
            assertThat(value.jobAttempt()).isEqualTo(1);
        });
        assertThat(admitted.stream().map(ControlledNativeOcrVault.OwnerAdmission::effectKey).distinct()).hasSize(2);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void changedFormalStageGenerationStopsNativeDispatchBeforeSignedBytes(boolean changeStage) throws Exception {
        var context = context(APP_A, TENANT, USER);
        var binding = registerNative(CloudVendor.TENCENT);
        String bizId = UUID.randomUUID().toString();
        FileAsset file = upload(context, bizId);
        int callsBefore = NATIVE_CLOUD.calls.size();
        int auditBefore = nativeDispatches(binding.id());
        var changed = new java.util.concurrent.atomic.AtomicBoolean();
        try (var hook = nativeVault.beforeNextDispatch(() -> {
            int updated = jdbc.update(changeStage ? """
                    update file_parse_request set current_stage_code='PREPROCESS'
                    where tenant_id=? and source_app_id=? and biz_id=? and current_stage_code='EXTRACT'
                    """ : """
                    update file_parse_stage_receipt s set request_generation=request_generation+1
                    from file_parse_request r
                    where r.id=s.request_id and r.tenant_id=s.tenant_id and r.source_app_id=s.source_app_id
                        and r.tenant_id=? and r.source_app_id=? and r.biz_id=? and s.stage_code='EXTRACT' and s.status='PREPARED'
                    """, TENANT, APP_A, bizId);
            changed.set(updated == 1);
        })) {
            Long requestId = OcrFileParsingFlowFixture.submit(application, context, "tencent", file.fileCode(), bizId, false);
            await(() -> changed.get() && !"RUNNING".equals(jdbc.queryForObject("""
                    select j.status from async_job j join file_parse_request r on r.async_job_id=j.job_id
                    where r.tenant_id=? and r.source_app_id=? and r.id=?
                    """, String.class, TENANT, APP_A, requestId)));
        }
        assertThat(NATIVE_CLOUD.calls.size()).isEqualTo(callsBefore);
        assertThat(nativeDispatches(binding.id())).isEqualTo(auditBefore);
        Long jobId = jdbc.queryForObject("select async_job_id from file_parse_request where tenant_id=? and source_app_id=? and biz_id=?",
                Long.class, TENANT, APP_A, bizId);
        if (job(context, jobId).status() == AsyncJobStatus.WAITING_RETRY)
            application.getBean(io.saasforge.asynctask.core.AsyncJobControlService.class).cancel(TENANT, APP_A, jobId);
    }

    @Test
    void expiredActualFormalJobDeniesNativeWireAfterMaterialAdmission() throws Exception {
        var context = context(APP_A, TENANT, USER);
        var binding = registerNative(CloudVendor.TENCENT);
        String bizId = UUID.randomUUID().toString();
        FileAsset file = upload(context, bizId);
        int wires = NATIVE_CLOUD.calls.size();
        int denied = jdbc.queryForObject("select count(*) from credential_use_log where binding_id=? and admission_phase='DENIED'",
                Integer.class, binding.id());
        int dispatched = nativeDispatches(binding.id());
        var changed = new java.util.concurrent.atomic.AtomicBoolean();
        try (var hook = nativeVault.beforeNextDispatch(() -> {
            changed.set(jdbc.update("""
                    update async_job j set timeout_at=clock_timestamp()
                    from file_parse_request r where j.job_id=r.async_job_id and j.tenant_id=r.tenant_id and j.source_app_id=r.source_app_id
                        and r.tenant_id=? and r.source_app_id=? and r.biz_id=? and j.status='RUNNING'
                    """, TENANT, APP_A, bizId) == 1);
        })) {
            OcrFileParsingFlowFixture.submit(application, context, "tencent", file.fileCode(), bizId, false);
            await(() -> changed.get() && jdbc.queryForObject(
                    "select count(*) from credential_use_log where binding_id=? and admission_phase='DENIED'",
                    Integer.class, binding.id()) == denied + 1);
        }
        assertThat(NATIVE_CLOUD.calls.size()).isEqualTo(wires);
        assertThat(nativeDispatches(binding.id())).isEqualTo(dispatched);
    }

    @Test
    void realFormalJobInAnotherAppCannotUseTheInstalledNativeBinding() {
        var context = context(APP_B, TENANT, USER);
        var binding = registerNative(CloudVendor.ALIYUN);
        String bizId = UUID.randomUUID().toString();
        FileAsset file = upload(context, bizId);
        int wires = NATIVE_CLOUD.calls.size();
        int dispatched = nativeDispatches(binding.id());
        Long requestId = OcrFileParsingFlowFixture.submit(application, context, "aliyun", file.fileCode(), bizId, false);
        Long jobId = jdbc.queryForObject("select async_job_id from file_parse_request where tenant_id=? and source_app_id=? and id=?",
                Long.class, TENANT, APP_B, requestId);
        await(() -> job(context, jobId).status() == AsyncJobStatus.FAILED);
        assertThat(NATIVE_CLOUD.calls.size()).isEqualTo(wires);
        assertThat(nativeDispatches(binding.id())).isEqualTo(dispatched);
        assertThat(jdbc.queryForObject("""
                select count(*) from file_parse_artifact where tenant_id=? and source_app_id=? and request_id=? and artifact_role='OCR_RAW'
                """, Long.class, TENANT, APP_B, requestId)).isZero();
    }

    private AutoCloseable failGoldenUploadAcknowledgment(Long runId) {
        jdbc.execute("""
                create function test_golden_ocr_upload_ack() returns trigger language plpgsql as $$
                begin
                    if old.state='UPLOADING' and new.state='UPLOADED' and old.run_id=TG_ARGV[0]::bigint
                        and old.role='OCR_RAW' and not exists(select 1 from file_parse_debug_staging t
                            where t.tenant_id=old.tenant_id and t.source_app_id=old.source_app_id
                                and t.run_id=old.run_id and t.run_case_id=old.run_case_id and t.role='OCR_RAW' and t.id<old.id) then
                        raise exception 'controlled Golden interruption before upload acknowledgment';
                    end if;
                    return new;
                end; $$
                """);
        jdbc.execute("""
                create trigger test_golden_ocr_upload_ack before update on file_parse_debug_staging
                for each row execute function test_golden_ocr_upload_ack('%s')
                """.formatted(runId));
        return () -> {
            jdbc.execute("drop trigger test_golden_ocr_upload_ack on file_parse_debug_staging");
            jdbc.execute("drop function test_golden_ocr_upload_ack()");
        };
    }

    private AutoCloseable failGoldenSettlement(Long runId) {
        jdbc.execute("""
                create function test_golden_ocr_settlement() returns trigger language plpgsql as $$
                begin
                    if exists(select 1 from ocr_native_provider_dispatch d join file_parse_debug_technical_file t
                        on t.tenant_id=d.tenant_id and t.source_app_id=d.source_app_id
                            and t.run_case_id=d.owner_id and t.logical_key=d.effect_key
                        where d.id=old.dispatch_id and d.owner_kind='FILE_PARSE_DEBUG_CASE'
                            and t.run_id=TG_ARGV[0]::bigint and t.side='BASELINE' and t.role='OCR_RAW') then
                        raise exception 'controlled Golden OCR settlement interruption';
                    end if;
                    return old;
                end; $$
                """);
        jdbc.execute("""
                create trigger test_golden_ocr_settlement before delete on ocr_native_provider_result
                for each row execute function test_golden_ocr_settlement('%s')
                """.formatted(runId));
        return () -> {
            jdbc.execute("drop trigger test_golden_ocr_settlement on ocr_native_provider_result");
            jdbc.execute("drop function test_golden_ocr_settlement()");
        };
    }

    private AutoCloseable failGoldenWriteback(Long runId) {
        jdbc.execute("""
                create function test_native_ocr_fail_golden_result() returns trigger language plpgsql as $$
                begin
                    if new.role='OCR_RAW' and new.side='BASELINE' and new.run_id=TG_ARGV[0]::bigint then
                        raise exception 'controlled Golden OCR technical file writeback failure';
                    end if;
                    return new;
                end; $$
                """);
        jdbc.execute("""
                create trigger test_native_ocr_fail_golden_result before insert on file_parse_debug_technical_file
                for each row execute function test_native_ocr_fail_golden_result('%s')
                """.formatted(runId));
        return () -> {
            jdbc.execute("drop trigger test_native_ocr_fail_golden_result on file_parse_debug_technical_file");
            jdbc.execute("drop function test_native_ocr_fail_golden_result()");
        };
    }

    private AutoCloseable holdDebugFileBeyondEarlierJobDeadline(Long jobId, String fileCode,
            java.util.concurrent.atomic.AtomicBoolean observedWait) {
        return nativeVault.beforeNextDispatch(() -> {
            var locked = new java.util.concurrent.CountDownLatch(1);
            var release = new java.util.concurrent.CountDownLatch(1);
            Thread.ofVirtual().start(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                jdbc.queryForObject("""
                        select b.id from file_asset f join file_binding b on b.file_id=f.id and b.tenant_id=f.tenant_id
                        where f.tenant_id=? and f.file_code=? and b.source_app_id=? and b.biz_type='FILE_PARSE_REQUEST'
                          and b.biz_role='INPUT' and b.unbound_at is null for update of b
                        """, Long.class, TENANT, fileCode, APP_A);
                locked.countDown();
                awaitLatch(release);
            }));
            awaitLatch(locked);
            Instant cutoff = jdbc.queryForObject("""
                    update async_job set timeout_at=clock_timestamp()+interval '2 seconds'
                    where tenant_id=? and source_app_id=? and job_id=? and status='RUNNING' and job_type='file-parsing.debug'
                    returning timeout_at
                    """, java.sql.Timestamp.class, TENANT, APP_A, jobId).toInstant();
            Thread.ofVirtual().start(() -> {
                try {
                    await(() -> Boolean.TRUE.equals(jdbc.queryForObject("""
                            select exists(select 1 from pg_stat_activity where wait_event_type='Lock'
                                and query like 'select b.id from file_asset f join file_binding b%')
                            """, Boolean.class)));
                    observedWait.set(true);
                    Duration hold = Duration.between(Instant.now(), cutoff.plusMillis(150));
                    if (!hold.isNegative()) Thread.sleep(hold);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } finally {
                    release.countDown();
                }
            });
        });
    }

    private static void awaitLatch(java.util.concurrent.CountDownLatch latch) {
        try {
            if (!latch.await(6, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("Controlled File lock timed out");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Controlled File lock interrupted");
        }
    }

    private int nativeDenials(Long bindingId) {
        return jdbc.queryForObject("select count(*) from credential_use_log where binding_id=? and admission_phase='DENIED'",
                Integer.class, bindingId);
    }

    private int nativeDispatches(Long bindingId) {
        return jdbc.queryForObject("select count(*) from credential_use_log where binding_id=? and admission_phase='DISPATCH_ADMITTED'",
                Integer.class, bindingId);
    }

    @ParameterizedTest
    @CsvSource({"94001,huawei", "94002,huawei", "94001,local", "94002,local"})
    void nativeProvidersRunFileUrlAsyncRetryAndReviewedFileParsingWithoutCrossAppReads(long appId, String provider) {
        var context = context(appId, TENANT, USER);
        String bizId = UUID.randomUUID().toString();
        FileAsset file = upload(context, bizId);
        URI fileUrl = files.createAccessUrl(new CreateFileAccessUrlCommand(context, file.fileCode(),
                FileAccessAction.DOWNLOAD, BIZ_TYPE, bizId)).url();
        long otherCalls = CLOUD.calls.stream().filter(call -> !call.provider().equals(provider)).count();
        var direct = sync.recognize(new SynchronousOcrCommand(OcrRecognitionType.GENERAL_TEXT, fileUrl,
                "synthetic.png", "image/png", 100, 100, provider));
        assertThat(direct.layout().providerCode()).isEqualTo(provider);
        assertThat(direct.layout().pages().getFirst().blocks().getFirst().region().normalizedPolygon().getFirst().x()).isEqualTo(0.1);

        CLOUD.nativeFailOnce.add(provider);
        var submitted = ocr.submit(new SubmitOcrRecognitionCommand(context, file.fileCode(),
                OcrRecognitionType.GENERAL_TEXT, "native-retry-" + UUID.randomUUID(), provider));
        await(() -> job(context, submitted.jobId()).status() == AsyncJobStatus.WAITING_RETRY);
        assertThat(job(context, submitted.jobId()).payload()).containsEntry("providerCode", provider);
        await(() -> { scheduler.runDueJobs(10); return job(context, submitted.jobId()).status() == AsyncJobStatus.SUCCEEDED; });
        assertThat(job(context, submitted.jobId()).attempts()).isEqualTo(2);
        assertThat(recognitions.findById(TENANT, otherApp(appId), submitted.recognitionId())).isEmpty();
        var result = recognitions.findById(TENANT, appId, submitted.recognitionId()).orElseThrow();
        assertThat(JSON.readValue(result.resultPayload(), OcrProviderResult.class).layout().providerCode()).isEqualTo(provider);

        URI signed = CLOUD.externalImage(true);
        assertThat(sync.recognizeUrl(new SynchronousOcrCommand(OcrRecognitionType.GENERAL_TEXT, signed,
                "external.png", "image/png", 100, 100, provider)).layout().providerCode()).isEqualTo(provider);
        var urlSubmission = ocr.submit(SubmitOcrRecognitionCommand.fromUrl(context,
                new io.saasforge.ocr.application.OcrUrlInput(signed, "external.png", "image/png", 100, 100),
                OcrRecognitionType.GENERAL_TEXT, "native-url-" + UUID.randomUUID(), provider));
        await(() -> job(context, urlSubmission.jobId()).status() == AsyncJobStatus.SUCCEEDED);
        var urlResult = recognitions.findById(TENANT, appId, urlSubmission.recognitionId()).orElseThrow();
        assertThat(urlResult.fileCode()).isNull();
        assertThat(JSON.readValue(urlResult.resultPayload(), OcrProviderResult.class).layout().providerCode()).isEqualTo(provider);
        assertThat(jdbc.queryForObject("select source_payload::text from ocr_recognition where id=?", String.class,
                urlSubmission.recognitionId())).doesNotContain("synthetic-token");

        OcrFileParsingFlowFixture.verify(application, context, provider, file.fileCode(), bizId);
        assertThat(CLOUD.calls.stream().filter(call -> !call.provider().equals(provider)).count()).isEqualTo(otherCalls);
    }

    @ParameterizedTest
    @CsvSource({"94001,huawei,false", "94002,huawei,false", "94001,huawei,true", "94002,huawei,true",
            "94001,local,false", "94002,local,false", "94001,local,true", "94002,local,true"})
    void nativeUrlRetryPreservesExactSourceProviderAndScope(long appId, String provider, boolean signed) {
        var context = context(appId, TENANT, USER);
        URI source = CLOUD.externalImage(signed);
        long fileCount = jdbc.queryForObject("select count(*) from file_asset", Long.class);
        int callsBefore = CLOUD.calls.size();
        assertThat(sync.recognizeUrl(new SynchronousOcrCommand(OcrRecognitionType.GENERAL_TEXT, source,
                "external.png", "image/png", 100, 100, provider)).layout().providerCode()).isEqualTo(provider);
        CLOUD.nativeFailOnce.add(provider);
        var command = SubmitOcrRecognitionCommand.fromUrl(context,
                new io.saasforge.ocr.application.OcrUrlInput(source, "external.png", "image/png", 100, 100),
                OcrRecognitionType.GENERAL_TEXT, "native-url-retry-" + UUID.randomUUID(), provider);
        var submitted = ocr.submit(command);
        await(() -> job(context, submitted.jobId()).status() == AsyncJobStatus.WAITING_RETRY);
        assertThat(job(context, submitted.jobId()).attempts()).isEqualTo(1);
        assertThat(job(context, submitted.jobId()).payload()).containsEntry("providerCode", provider)
                .containsEntry("sourceType", "URL").doesNotContainKeys("url", "fileUrl", "fileCode");
        assertThat(recognitions.findById(TENANT, otherApp(appId), submitted.recognitionId())).isEmpty();
        assertThat(recognitions.findById(OTHER_TENANT, appId, submitted.recognitionId())).isEmpty();
        await(() -> { scheduler.runDueJobs(10); return job(context, submitted.jobId()).status() == AsyncJobStatus.SUCCEEDED; });
        assertThat(job(context, submitted.jobId()).attempts()).isEqualTo(2);
        var saved = recognitions.findById(TENANT, appId, submitted.recognitionId()).orElseThrow();
        assertThat(saved.fileCode()).isNull();
        assertThat(saved.providerCode()).isEqualTo(provider);
        assertThat(saved.completedAt()).isNotNull();
        assertThat(JSON.readValue(saved.resultPayload(), OcrProviderResult.class).layout().providerCode()).isEqualTo(provider);
        assertThat(CLOUD.calls.subList(callsBefore, CLOUD.calls.size())).extracting(CloudCall::provider)
                .containsExactly(provider, provider, provider);
        assertThat(CLOUD.sourceGets.get(source.getPath()).get()).isEqualTo(3);
        assertThat(ocr.submit(command).recognitionId()).isEqualTo(submitted.recognitionId());
        assertThat(CLOUD.sourceGets.get(source.getPath()).get()).isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from file_asset", Long.class)).isEqualTo(fileCount);
        if (signed) {
            assertThat(saved.urlSource().credential()).isNotNull();
            assertThat(saved.urlSource().url()).isNull();
            assertThat(jdbc.queryForObject("select source_payload::text from ocr_recognition where id=?", String.class,
                    submitted.recognitionId())).doesNotContain("synthetic-token", source.getHost());
        } else {
            assertThat(saved.urlSource().url()).isEqualTo(source.toString());
            assertThat(saved.urlSource().credential()).isNull();
        }
    }

    @ParameterizedTest
    @CsvSource({"94001,MULTIPART", "94002,BASE64_FORM"})
    void acceptedNativeProfilesRoundTripJsonbAndRestoreTheExactProtocolDuringWorkerRetry(long appId, String protocol) {
        var context = context(appId, TENANT, USER);
        URI source = CLOUD.externalImage(true);
        int callsBefore = CLOUD.calls.size();
        long filesBefore = jdbc.queryForObject("select count(*) from file_asset", Long.class);
        var profileRegistry = application.getBean(io.saasforge.ocr.application.OcrExecutionProfileRegistry.class);
        var selection = new io.saasforge.ocr.application.OcrProfileSelection("async-native", "protocol-1");
        var frozen = profileRegistry.freeze(appId, selection);
        assertThat(frozen.options()).containsEntry("protocol", protocol);
        assertThat(profileRegistry.freeze(otherApp(appId), selection).digest()).isNotEqualTo(frozen.digest());
        CLOUD.expectedLocalProtocol = protocol;
        try {
            CLOUD.nativeFailOnce.add("local");
            var command = SubmitOcrRecognitionCommand.fromUrl(context,
                    new io.saasforge.ocr.application.OcrUrlInput(source, "synthetic-profile.png", "image/png", 100, 100),
                    OcrRecognitionType.GENERAL_TEXT, "profile-native-retry-" + UUID.randomUUID(), null, selection);
            var submitted = ocr.submit(command);
            await(() -> job(context, submitted.jobId()).status() == AsyncJobStatus.WAITING_RETRY);
            assertThat(job(context, submitted.jobId()).attempts()).isEqualTo(1);
            var accepted = recognitions.findById(TENANT, appId, submitted.recognitionId()).orElseThrow();
            assertThat(accepted.executionProfilePayload()).isNotNull();
            assertThat(JSON.readValue(accepted.executionProfilePayload(), io.saasforge.ocr.domain.OcrExecutionProfile.class)).isEqualTo(frozen);
            assertThat(jdbc.queryForObject("select pg_typeof(execution_profile_payload)::text from ocr_recognition where id=?", String.class, submitted.recognitionId())).isEqualTo("jsonb");
            assertThat(jdbc.queryForObject("select jsonb_typeof(execution_profile_payload) from ocr_recognition where id=?", String.class, submitted.recognitionId())).isEqualTo("object");
            String persistedSnapshot = jdbc.queryForObject("select execution_profile_payload::text from ocr_recognition where id=?", String.class, submitted.recognitionId());
            assertThat(JSON.readTree(persistedSnapshot).path("sourceAppId").asText()).isEqualTo(Long.toString(appId));
            assertThat(JSON.readTree(persistedSnapshot).at("/options/protocol").asText()).isEqualTo(protocol);
            assertThat(JSON.readTree(persistedSnapshot).path("providerCode").asText()).isEqualTo("local");
            assertThat(JSON.readTree(persistedSnapshot).path("digest").asText()).isEqualTo(frozen.digest());
            var payload = job(context, submitted.jobId()).payload();
            assertThat(payload.keySet()).containsExactlyInAnyOrder("recognitionId", "recognitionType", "providerCode", "sourceType", "sourceDigest", "executionProfileDigest");
            assertThat(payload).containsEntry("providerCode", "local").containsEntry("executionProfileDigest", frozen.digest());
            assertThat(JSON.writeValueAsString(payload)).doesNotContain("options", "protocol", "authorization", "synthetic-token", "synthetic-local-native");
            assertThat(CLOUD.calls.subList(callsBefore, CLOUD.calls.size())).extracting(CloudCall::operationOrProtocol).containsExactly(protocol);
            assertThat(recognitions.findById(TENANT, otherApp(appId), submitted.recognitionId())).isEmpty();
            assertThat(recognitions.findById(OTHER_TENANT, appId, submitted.recognitionId())).isEmpty();
            await(() -> { scheduler.runDueJobs(10); return job(context, submitted.jobId()).status() == AsyncJobStatus.SUCCEEDED; });
            assertThat(job(context, submitted.jobId()).attempts()).isEqualTo(2);
            assertThat(jdbc.queryForObject("select execution_profile_payload::text from ocr_recognition where id=?", String.class, submitted.recognitionId())).isEqualTo(persistedSnapshot);
            var completed = recognitions.findById(TENANT, appId, submitted.recognitionId()).orElseThrow();
            assertThat(completed.providerCode()).isEqualTo("local");
            assertThat(completed.executionProfilePayload()).isEqualTo(accepted.executionProfilePayload());
            var result = JSON.readValue(completed.resultPayload(), OcrProviderResult.class);
            assertThat(result.nativeEvidence().operation()).isEqualTo(protocol);
            assertThat(result.nativeEvidence().digest()).hasSize(64);
            for (var page : result.layout().pages()) for (var block : page.blocks()) {
                assertThat(result.nativeEvidence().resolve(block.providerPath()).asText()).isEqualTo(block.text());
            }
            assertThat(CLOUD.calls.subList(callsBefore, CLOUD.calls.size())).extracting(CloudCall::provider).containsExactly("local", "local");
            assertThat(CLOUD.calls.subList(callsBefore, CLOUD.calls.size())).extracting(CloudCall::operationOrProtocol).containsExactly(protocol, protocol);
            assertThat(CLOUD.sourceGets.get(source.getPath())).hasValue(2);
            assertThat(ocr.submit(command).recognitionId()).isEqualTo(submitted.recognitionId());
            assertThat(CLOUD.calls.subList(callsBefore, CLOUD.calls.size())).hasSize(2);
            assertThat(jdbc.queryForObject("select count(*) from file_asset", Long.class)).isEqualTo(filesBefore);
        } finally {
            CLOUD.expectedLocalProtocol = "BASE64_FORM";
        }
    }

    @ParameterizedTest
    @CsvSource({"429,true", "503,true", "403,false"})
    void localSourceHttpStatusControlsRetryBeforeUploadingToOcr(int status, boolean retryable) {
        var context = context(APP_B, TENANT, USER);
        URI source = CLOUD.externalImage(true);
        CLOUD.sourceFailures.put(source.getPath(), status);
        int callsBefore = CLOUD.calls.size();
        var submitted = ocr.submit(SubmitOcrRecognitionCommand.fromUrl(context,
                new io.saasforge.ocr.application.OcrUrlInput(source, "external.png", "image/png", 100, 100),
                OcrRecognitionType.GENERAL_TEXT, "local-source-" + UUID.randomUUID(), "local"));
        await(() -> job(context, submitted.jobId()).status() ==
                (retryable ? AsyncJobStatus.WAITING_RETRY : AsyncJobStatus.FAILED));
        assertThat(job(context, submitted.jobId()).attempts()).isEqualTo(1);
        assertThat(CLOUD.calls).hasSize(callsBefore);
        assertThat(CLOUD.sourceGets.get(source.getPath()).get()).isEqualTo(1);
        if (retryable) {
            await(() -> { scheduler.runDueJobs(10); return job(context, submitted.jobId()).status() == AsyncJobStatus.SUCCEEDED; });
            assertThat(job(context, submitted.jobId()).attempts()).isEqualTo(2);
            assertThat(CLOUD.calls.subList(callsBefore, CLOUD.calls.size())).extracting(CloudCall::provider).containsExactly("local");
            assertThat(CLOUD.sourceGets.get(source.getPath()).get()).isEqualTo(2);
        } else {
            scheduler.runDueJobs(10);
            assertThat(job(context, submitted.jobId()).status()).isEqualTo(AsyncJobStatus.FAILED);
            assertThat(job(context, submitted.jobId()).lastError()).isEqualTo("LOCAL_SOURCE_DOWNLOAD_FAILED");
            assertThat(recognitions.findById(TENANT, APP_B, submitted.recognitionId()).orElseThrow().completedAt()).isNull();
            assertThat(CLOUD.calls).hasSize(callsBefore);
        }
    }

    @ParameterizedTest
    @CsvSource({"huawei,ID_CARD", "huawei,PASSPORT", "local,TABLE", "local,ID_CARD"})
    void unsupportedNativeTypesFailOnceWithoutCallingAnyVendor(String provider, OcrRecognitionType type) {
        var context = context(APP_A, TENANT, USER);
        FileAsset file = upload(context, UUID.randomUUID().toString());
        int callsBefore = CLOUD.calls.size();
        var submitted = ocr.submit(new SubmitOcrRecognitionCommand(context, file.fileCode(), type,
                "unsupported-native-" + UUID.randomUUID(), provider));
        await(() -> job(context, submitted.jobId()).status() == AsyncJobStatus.FAILED);
        scheduler.runDueJobs(10);
        assertThat(job(context, submitted.jobId()).attempts()).isEqualTo(1);
        assertThat(job(context, submitted.jobId()).lastError()).isEqualTo(
                provider.equals("huawei") ? "HUAWEI_UNSUPPORTED_TYPE" : "LOCAL_UNSUPPORTED_TYPE");
        assertThat(recognitions.findById(TENANT, APP_A, submitted.recognitionId()).orElseThrow().providerCode()).isEqualTo(provider);
        assertThat(CLOUD.calls).hasSize(callsBefore);
    }

    private FileAsset upload(SecurityContext context, String bizId) {
        return files.directUpload(new DirectFileUploadCommand(context, "synthetic.png", "image/png", (long) IMAGE.length,
                null, "ocr-runtime-validation", BIZ_TYPE, bizId, BIZ_ROLE, FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL, UUID.randomUUID().toString(), new ByteArrayInputStream(IMAGE)));
    }

    private AsyncJob job(SecurityContext context, Long id) {
        return jobs.findById(context.tenantId(), context.appId(), id).orElseThrow();
    }

    private static SecurityContext context(long app, long tenant, long user) {
        return new SecurityContext(new TenantContext(tenant, "tenant-" + tenant, "ORGANIZATION", "Fixture", 1L),
                new AppContext(app, "app-" + app, "Fixture", 1L), Set.of(tenant),
                new SecurityActor(PrincipalType.SYS_USER, user, "Synthetic operator", "INTERNAL"), Set.of(),
                Set.of(),
                List.of(), null, Set.of(), Set.of(), "ocr-runtime-" + UUID.randomUUID(), AuthenticationMethod.BEARER, 97001L);
    }

    private static long otherApp(long app) { return app == APP_A ? APP_B : APP_A; }
    private static String otherProvider(String provider) { return provider.equals("custom-http") ? "volcengine" : "custom-http"; }

    private static void await(BooleanSupplier condition) {
        long deadline = System.nanoTime() + Duration.ofSeconds(25).toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) return;
            try { Thread.sleep(25); } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt(); throw new AssertionError(interrupted);
            }
        }
        throw new AssertionError("Controlled OCR business flow did not reach its expected durable state");
    }

    private static byte[] image() { return image("png"); }

    private static byte[] image(String format) {
        try (var output = new ByteArrayOutputStream()) {
            ImageIO.write(new BufferedImage(100, 100, BufferedImage.TYPE_INT_RGB), format, output);
            return output.toByteArray();
        } catch (IOException error) { throw new ExceptionInInitializerError(error); }
    }

    @AfterAll
    static void closeBeforeContainers(@Autowired ConfigurableApplicationContext context) {
        new TestContextManager(OcrRuntimeRoutingBusinessFlowTest.class).getTestContext()
                .markApplicationContextDirty(DirtiesContext.HierarchyMode.EXHAUSTIVE);
        assertThat(context.isActive()).isFalse();
        CLOUD.close();
        NATIVE_CLOUD.close();
    }

    private enum NativeEcho { REQUEST_ID, TEXT }

    private record NativeCloudCall(CloudVendor vendor, URI imageUrl) {
        @Override public String toString() { return "NativeCloudCall[vendor=" + vendor + ", sourceHost=" + imageUrl.getHost() + "]"; }
    }

    private static final class NativeCloudFixture implements AutoCloseable {
        private static final String KEY_ID = "fixture-ocr-access";
        private static final String SECRET = "fixture-ocr-secret";
        private static final String TOKEN = "fixture-ocr-token";
        private final ControlledHttpsIdentity identity = ControlledHttpsIdentity.create(List.of("ocr.localhost"));
        private final List<NativeCloudCall> calls = new CopyOnWriteArrayList<>();
        private final AtomicReference<NativeEcho> nextEcho = new AtomicReference<>();
        private final java.util.concurrent.atomic.AtomicBoolean dropResponse = new java.util.concurrent.atomic.AtomicBoolean();
        private final java.util.concurrent.atomic.AtomicBoolean temporaryFailure = new java.util.concurrent.atomic.AtomicBoolean();
        private final java.util.concurrent.atomic.AtomicBoolean malformedRawHuawei = new java.util.concurrent.atomic.AtomicBoolean();
        private final java.util.concurrent.atomic.AtomicInteger rawHuaweiCalls = new java.util.concurrent.atomic.AtomicInteger();
        private final HttpsServer server;
        private final OkHttpClient transport;
        private final URI origin;

        private NativeCloudFixture() {
            try {
                var keys = KeyStore.getInstance("PKCS12");
                try (var input = Files.newInputStream(identity.keyStorePath())) {
                    keys.load(input, ControlledHttpsIdentity.PASSWORD.toCharArray());
                }
                var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
                trust.init(keys);
                transport = new OkHttpClient.Builder().sslSocketFactory(identity.sslContext().getSocketFactory(),
                        (X509TrustManager) trust.getTrustManagers()[0]).dns(host -> {
                            if (!"ocr.localhost".equals(host)) throw new UnknownHostException("Unregistered native OCR fixture host");
                            return List.of(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}));
                        }).build();
                server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                server.setHttpsConfigurator(new HttpsConfigurator(identity.sslContext()));
                origin = URI.create("https://ocr.localhost:" + server.getAddress().getPort());
                server.createContext("/", this::respond);
                server.start();
            } catch (Exception failure) { throw new ExceptionInInitializerError(failure); }
        }

        private AutoCloseable echoNext(NativeEcho echo) {
            if (!nextEcho.compareAndSet(null, echo)) throw new IllegalStateException("Native OCR echo already configured");
            return () -> nextEcho.compareAndSet(echo, null);
        }

        private AutoCloseable dropNextResponse() {
            if (!dropResponse.compareAndSet(false, true)) throw new IllegalStateException("Native OCR response loss already configured");
            return () -> dropResponse.set(false);
        }

        private AutoCloseable rejectNextTemporarily() {
            if (!temporaryFailure.compareAndSet(false, true)) throw new IllegalStateException("Native OCR fixture failure already configured");
            return () -> temporaryFailure.set(false);
        }

        private void sendRecognition(HttpExchange exchange, CloudVendor vendor, URI imageUrl) throws IOException {
            calls.add(new NativeCloudCall(vendor, imageUrl));
            if (dropResponse.compareAndSet(true, false)) return;
            if (temporaryFailure.compareAndSet(true, false)) {
                CloudFixture.send(exchange, 503, "{\"Code\":\"InternalError\",\"Message\":\"Controlled provider response\"}");
                return;
            }
            NativeEcho echo = nextEcho.getAndSet(null);
            String id = echo == NativeEcho.REQUEST_ID ? imageUrl.toString() : "controlled-native-" + vendor.name().toLowerCase(java.util.Locale.ROOT);
            String text = echo == NativeEcho.TEXT ? "local native text " + imageUrl : "local native text";
            var points = List.of(Map.of("X", 10, "Y", 10), Map.of("X", 30, "Y", 10),
                    Map.of("X", 30, "Y", 30), Map.of("X", 10, "Y", 30));
            var block = Map.of("BlockContent", text, "BlockConfidence", 99, "BlockPoints", points);
            Object response = vendor == CloudVendor.ALIYUN
                    ? Map.of("RequestId", id, "Data", Map.of("Content", text, "Width", 100, "Height", 100,
                            "SubImages", List.of(Map.of("Angle", 0, "BlockInfo", Map.of("BlockDetails", List.of(block))))))
                    : Map.of("Response", Map.of("RequestId", id, "Angle", 0, "TextDetections",
                            List.of(Map.of("DetectedText", text, "Confidence", 99, "Polygon", points))));
            CloudFixture.send(exchange, 200, JSON.writeValueAsString(response));
        }

        private void respond(HttpExchange exchange) throws IOException {
            try (exchange) {
                var headers = exchange.getRequestHeaders();
                byte[] bodyBytes = exchange.getRequestBody().readAllBytes();
                String body = new String(bodyBytes, StandardCharsets.UTF_8);
                if ("RecognizeAllText".equals(headers.getFirst("x-acs-action")) && TOKEN.equals(headers.getFirst("x-acs-security-token"))
                        && NativeOcrFixtureSignature.verifies(CloudVendor.ALIYUN, exchange, bodyBytes, KEY_ID, SECRET)) {
                    var parameters = Objects.toString(exchange.getRequestURI().getRawQuery(), "") + "&" + body;
                    var url = List.of(parameters.split("&")).stream().filter(value -> value.startsWith("Url=")).findFirst().orElseThrow();
                    sendRecognition(exchange, CloudVendor.ALIYUN, URI.create(URLDecoder.decode(url.substring(4), StandardCharsets.UTF_8)));
                } else if ("GeneralAccurateOCR".equals(headers.getFirst("x-tc-action")) && TOKEN.equals(headers.getFirst("x-tc-token"))
                        && NativeOcrFixtureSignature.verifies(CloudVendor.TENCENT, exchange, bodyBytes, KEY_ID, SECRET)) {
                    sendRecognition(exchange, CloudVendor.TENCENT, URI.create(JSON.readTree(body).path("ImageUrl").asText()));
                } else if ("/v2/synthetic-project/ocr/general-text".equals(exchange.getRequestURI().getPath())
                        && Objects.toString(headers.getFirst("Authorization"), "").startsWith("SDK-HMAC-SHA256 Access=synthetic-huawei-ak,")) {
                    rawHuaweiCalls.incrementAndGet();
                    CloudFixture.send(exchange, 200, malformedRawHuawei.get() ? "{" : """
                            {"result":{"words_block_list":[{"words":"controlled legacy response","confidence":0.98,
                                "location":[[10,10],[40,10],[40,30],[10,30]]}]}}
                            """);
                } else CloudFixture.send(exchange, 403, "{}");
            }
        }

        @Override public void close() {
            server.stop(0);
            transport.dispatcher().executorService().shutdown();
            transport.connectionPool().evictAll();
            identity.close();
        }
    }

    private record CloudCall(String provider, String objectPath, String operationOrProtocol) {
        private CloudCall(String provider, String objectPath) { this(provider, objectPath, null); }
    }

    private static final class CloudFixture implements AutoCloseable {
        private final HttpServer server;
        private final java.util.concurrent.ExecutorService executor = Executors.newCachedThreadPool();
        private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        private final List<CloudCall> calls = new CopyOnWriteArrayList<>();
        private final List<Throwable> failures = new CopyOnWriteArrayList<>();
        private final Set<String> failOnce = ConcurrentHashMap.newKeySet();
        private final Set<String> nativeFailOnce = ConcurrentHashMap.newKeySet();
        private final Set<String> expired = ConcurrentHashMap.newKeySet();
        private final Map<String, URI> externalImages = new ConcurrentHashMap<>();
        private final List<URI> directUrls = new CopyOnWriteArrayList<>();
        private final Map<String, java.util.concurrent.atomic.AtomicInteger> sourceGets = new ConcurrentHashMap<>();
        private final Map<String, Integer> sourceFailures = new ConcurrentHashMap<>();
        private volatile String expectedLocalProtocol = "BASE64_FORM";

        private CloudFixture() {
            try {
                server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                server.setExecutor(executor);
                server.createContext("/", this::respond);
                server.start();
            } catch (IOException error) { throw new ExceptionInInitializerError(error); }
        }

        private String endpoint(String path) { return "http://127.0.0.1:" + server.getAddress().getPort() + path; }
        private URI externalImage(boolean signed) {
            String path = "/external-image/" + UUID.randomUUID() + ".png";
            URI url = URI.create(endpoint(path) + (signed ? "?token=synthetic-token%2Bvalue&tag=2&tag=1&path=%2F" : ""));
            externalImages.put(path, url);
            return url;
        }
        private long callsFor(FileAsset file, String provider) {
            return calls.stream().filter(call -> call.provider().equals(provider)
                    && call.objectPath().endsWith("/" + file.objectKey())).count();
        }

        private void respond(HttpExchange exchange) throws IOException {
            try {
                if ("GET".equals(exchange.getRequestMethod()) && externalImages.containsKey(exchange.getRequestURI().getPath())) {
                    URI expected = externalImages.get(exchange.getRequestURI().getPath());
                    assertThat(exchange.getRequestURI().toString()).isEqualTo(expected.getRawPath()
                            + (expected.getRawQuery() == null ? "" : "?" + expected.getRawQuery()));
                    sourceGets.computeIfAbsent(expected.getPath(), ignored -> new java.util.concurrent.atomic.AtomicInteger()).incrementAndGet();
                    Integer failure = sourceFailures.remove(expected.getPath());
                    if (failure != null) { send(exchange, failure, "{}"); return; }
                    exchange.getResponseHeaders().set("Content-Type", "image/png");
                    exchange.sendResponseHeaders(200, IMAGE.length);
                    exchange.getResponseBody().write(IMAGE);
                    return;
                }
                byte[] requestBytes = exchange.getRequestBody().readAllBytes();
                String body = new String(requestBytes, StandardCharsets.UTF_8);
                if (exchange.getRequestURI().getPath().startsWith("/v2/") || exchange.getRequestURI().getPath().equals("/native-local")) {
                    nativeRespond(exchange, requestBytes); return;
                }
                boolean custom = exchange.getRequestURI().getPath().equals("/custom");
                URI fileUrl;
                if (custom) {
                    fileUrl = URI.create(JSON.readTree(body).path("file").path("url").asText());
                    assertThat(exchange.getRequestHeaders().getFirst("Content-Type")).isEqualTo("application/json");
                    assertThat(exchange.getRequestHeaders().getFirst("Authorization")).isNull();
                } else {
                    assertThat(exchange.getRequestURI().getRawQuery()).isEqualTo("Action=OCRNormal&Version=2020-08-26");
                    assertThat(exchange.getRequestHeaders().getFirst("Authorization")).contains("/cn-north-1/cv/request");
                    String encodedUrl = body.substring("image_url=".length());
                    fileUrl = URI.create(URLDecoder.decode(encodedUrl, StandardCharsets.UTF_8));
                }
                assertThat(fileUrl.getHost()).isEqualTo("127.0.0.1");
                boolean external = externalImages.containsKey(fileUrl.getPath());
                if (external) {
                    assertThat(fileUrl).isEqualTo(externalImages.get(fileUrl.getPath()));
                    if (expired.contains(fileUrl.getPath())) { send(exchange, 400, "{\"error\":\"source URL expired\"}"); return; }
                    directUrls.add(fileUrl);
                } else {
                    assertThat(fileUrl.getPort()).isEqualTo(MINIO.getMappedPort(9000));
                    assertThat(fileUrl.getPath()).startsWith("/" + BUCKET + "/");
                }
                var downloaded = client.send(HttpRequest.newBuilder(fileUrl).timeout(Duration.ofSeconds(5)).GET().build(),
                        HttpResponse.BodyHandlers.ofByteArray());
                assertThat(downloaded.statusCode()).isEqualTo(200);
                assertThat(ImageIO.read(new ByteArrayInputStream(downloaded.body())).getWidth()).isEqualTo(100);
                calls.add(new CloudCall(custom ? "custom-http" : "volcengine", fileUrl.getPath()));
                String objectKey = external ? fileUrl.getPath() : fileUrl.getPath().substring(BUCKET.length() + 2);
                if (failOnce.remove(objectKey)) {
                    send(exchange, 503, "{\"error\":\"controlled transient unavailable\"}"); return;
                }
                if (custom) {
                    var layout = new OcrLayoutBuilder("custom-http", 100, 100, null);
                    layout.field("label", "synthetic-value", 98, layout.region(List.of(new OcrLayout.Point(10, 10),
                            new OcrLayout.Point(40, 10), new OcrLayout.Point(40, 30), new OcrLayout.Point(10, 30))), "/fields/0/value");
                    send(exchange, 200, JSON.writeValueAsString(new OcrProviderResult("local-custom-request", "GENERAL_TEXT",
                            List.of(new OcrField("label", "synthetic-value", 98.0)),
                            List.of(new OcrTextBlock("synthetic-value", 98.0)), List.of(), List.of(),
                            layout.build(OcrRecognitionType.GENERAL_TEXT))));
                } else {
                    send(exchange, 200, "{\"code\":10000,\"request_id\":\"local-volc-request\",\"data\":{\"line_texts\":[\"synthetic-value\"],"
                            + "\"line_probs\":[0.98],\"polygons\":[[[10,10],[40,10],[40,30],[10,30]]]}}");
                }
            } catch (Throwable error) {
                failures.add(error);
                send(exchange, 500, "{\"error\":\"controlled fixture rejected invalid request\"}");
            } finally { exchange.close(); }
        }

        private void nativeRespond(HttpExchange exchange, byte[] requestBytes) throws Exception {
            String body = new String(requestBytes, StandardCharsets.UTF_8);
            boolean huawei = exchange.getRequestURI().getPath().startsWith("/v2/");
            String provider = huawei ? "huawei" : "local";
            byte[] source;
            String sourcePath;
            String operationOrProtocol;
            if (huawei) {
                assertThat(exchange.getRequestURI().getPath()).isEqualTo("/v2/synthetic-project/ocr/general-text");
                assertThat(exchange.getRequestHeaders().getFirst("Authorization")).startsWith("SDK-HMAC-SHA256 Access=synthetic-huawei-ak,");
                URI url = URI.create(JSON.readTree(body).path("url").asText());
                assertThat(url.getHost()).isEqualTo("127.0.0.1");
                var downloaded = client.send(HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(5)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
                assertThat(downloaded.statusCode()).isEqualTo(200);
                source = downloaded.body(); sourcePath = url.getPath(); operationOrProtocol = "general-text";
            } else {
                assertThat(exchange.getRequestHeaders().getFirst("Authorization")).isEqualTo("synthetic-local-native");
                String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
                assertThat(contentType.startsWith("multipart/form-data; boundary=") ? "MULTIPART" : "BASE64_FORM")
                        .isEqualTo(expectedLocalProtocol);
                if (contentType.startsWith("multipart/form-data; boundary=")) {
                    operationOrProtocol = "MULTIPART";
                    String boundary = contentType.substring(contentType.indexOf("boundary=") + 9);
                    String multipart = new String(requestBytes, StandardCharsets.ISO_8859_1);
                    String header = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"compress\"\r\n\r\n0\r\n--" + boundary
                            + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"input.png\"\r\nContent-Type: image/png\r\n\r\n";
                    String tail = "\r\n--" + boundary + "--\r\n";
                    assertThat(multipart).startsWith(header).endsWith(tail).doesNotContain("synthetic-token", "file_name", "dz_gs_id");
                    source = multipart.substring(header.length(), multipart.length() - tail.length()).getBytes(StandardCharsets.ISO_8859_1);
                } else {
                    operationOrProtocol = "BASE64_FORM";
                    assertThat(contentType).isEqualTo("application/x-www-form-urlencoded");
                    assertThat(body).startsWith("img=").endsWith("&compress=0").doesNotContain("token", "file_name", "dz_gs_id");
                    String encoded = body.substring(4, body.indexOf('&'));
                    source = java.util.Base64.getDecoder().decode(URLDecoder.decode(encoded, StandardCharsets.UTF_8));
                }
                sourcePath = "native-upload";
            }
            assertThat(ImageIO.read(new ByteArrayInputStream(source)).getWidth()).isEqualTo(100);
            calls.add(new CloudCall(provider, sourcePath, operationOrProtocol));
            if (nativeFailOnce.remove(provider)) { send(exchange, 503, "{}"); return; }
            if (huawei) {
                send(exchange, 200, "{\"result\":{\"words_block_list\":[{\"words\":\"synthetic-value\",\"confidence\":0.98,"
                        + "\"location\":[[10,10],[40,10],[40,30],[10,30]]}]}}");
            } else {
                send(exchange, 200, "{\"code\":200,\"data\":{\"raw_out\":[[[25,20,30,20,0],\"synthetic-value\",0.98]]}}");
            }
        }

        private static void send(HttpExchange exchange, int status, String body) throws IOException {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (var stream = exchange.getResponseBody()) { stream.write(bytes); }
        }

        @Override public void close() { server.stop(0); executor.shutdownNow(); }
    }
}
