package io.saasforge.app.ocr;

import com.sun.net.httpserver.HttpServer;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.fileparsing.adapter.capability.NativeDocumentExtractProcessor;
import io.saasforge.fileparsing.adapter.source.HttpFileParseUrlDownloader;
import io.saasforge.fileparsing.application.profile.FileParseProfileManagementApplicationService;
import io.saasforge.fileparsing.application.request.FileParseBusinessSubmissionService;
import io.saasforge.fileparsing.application.request.SubmitBusinessFileParseCommand;
import io.saasforge.fileparsing.application.request.SubmitFileParseInputItemCommand;
import io.saasforge.fileparsing.core.business.BusinessAdoptionResult;
import io.saasforge.fileparsing.core.business.BusinessMatchResult;
import io.saasforge.fileparsing.core.business.BusinessValidationResult;
import io.saasforge.fileparsing.core.business.FileParseBusinessAction;
import io.saasforge.fileparsing.core.business.FileParseBusinessContext;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadCriteria;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadScope;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.business.FileParseCandidateView;
import io.saasforge.fileparsing.core.business.FileParseReviewedCandidate;
import io.saasforge.fileparsing.core.business.FileParseSourceBinding;
import io.saasforge.fileparsing.core.business.FileParseSubmissionAuthorization;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionFact;
import io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFactory;
import io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture;
import io.saasforge.app.credential.upgrade.HttpProviderAdoptionFixture;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind;
import io.saasforge.fileparsing.port.FileParseCandidateItemRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.port.FileParseUrlDownloader;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.app.auth.client.AppClientResolver;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Real HTTP/security, persistence, storage, MQ and workers; business/classification extensions and vendor HTTP are fixtures. */
@SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.autoconfigure.exclude=io.saasforge.messaging.kafka.autoconfigure.KafkaMessagingAutoConfiguration,"
                        + "io.saasforge.messaging.rocketmq.autoconfigure.RocketMqMessagingAutoConfiguration,"
                        + "org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration",
                "saasforge.managed-function.allow-insecure-http=true", "saasforge.managed-function.trusted-internal-hosts=127.0.0.1",
                "saasforge.redis.enabled=false", "saasforge.ai.enabled=true", "saasforge.ai.provider=controlled-ai", "saasforge.ai.protocol=openai-compatible",
                "saasforge.ai.openai-compatible.provider-id=" + HttpProviderAdoptionFixture.AI_ID,
                "saasforge.file-parsing.ai.image-transfer-mode=INLINE", "saasforge.ocr.enabled=true",
                "saasforge.ocr.provider=huawei", "saasforge.ocr.request-timeout=5s",
                "saasforge.ocr.aliyun.access-key-id=", "saasforge.ocr.aliyun.access-key-secret=",
                "saasforge.ocr.tencent.secret-id=", "saasforge.ocr.tencent.secret-key=",
                "saasforge.ocr.volcengine.access-key-id=", "saasforge.ocr.volcengine.secret-access-key=",
                "saasforge.ocr.huawei.access-key-id=synthetic-ak", "saasforge.ocr.huawei.secret-access-key=synthetic-sk",
                "saasforge.ocr.huawei.project-id=synthetic-project", "saasforge.ocr.huawei.session-token=",
                "saasforge.ocr.huawei.text-operation=BANK_RECEIPT", "saasforge.ocr.local.protocol=MULTIPART",
                "saasforge.ocr.local.authorization=synthetic-native-local", "saasforge.ocr.local.source-allowed-hosts=127.0.0.1",
                "saasforge.ocr.local.allow-private-sources=true",
                "saasforge.sandbox.enabled=false", "saasforge.messaging.enabled=true",
                "saasforge.scheduled-task.bootstrap-enabled=true", "saasforge.scheduled-task.async-job-scanner.fixed-delay=1s",
                "saasforge.messaging.outbox.enabled=true", "saasforge.messaging.outbox.scan-interval=200ms",
                "saasforge.messaging.outbox.retry-delay=200ms", "saasforge.messaging.consumer.enabled=true",
                "saasforge.async-task.retry-delay=200ms",
                "saasforge.file.storage.provider=minio", "saasforge.file.storage.minio-region=us-east-1",
                "spring.main.keep-alive=false", "logging.file.name=/tmp/saasforge-general-http-live-app.log"
        })
@Import({GeneralFileParsingHttpLiveTest.FixtureConfiguration.class, GeneralFileParsingHttpLiveTest.BusinessController.class})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
class GeneralFileParsingHttpLiveTest {
    private static final String BIZ = "GENERAL_HTTP_LIVE";
    private static final String CLIENT = "platform-admin-web";
    private static final String ORIGIN = "http://127.0.0.1:15173";
    private static final String PASSWORD = "Synthetic-" + UUID.randomUUID();
    private static final String STORAGE_USER = "general-live";
    private static final String STORAGE_SECRET = UUID.randomUUID().toString();
    private static final String BUCKET = "general-live-" + UUID.randomUUID();
    private static final byte[] SIGNING_KEY = UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8);
    private static final String AI_FIXTURE_KEY = "synthetic-native-ai";
    private static final String URL_TOKEN = UUID.randomUUID().toString();
    private static final AtomicBoolean URL_EXPIRED = new AtomicBoolean();
    private static final AtomicInteger DOWNLOADS = new AtomicInteger();
    private static final Map<String, AtomicInteger> DELIVERIES = new ConcurrentHashMap<>();
    private static final Map<String, JsonNode> CALLBACKS = new ConcurrentHashMap<>();
    private static final AtomicReference<Throwable> CALLBACK_FAILURE = new AtomicReference<>();
    private static final JsonMapper JSON = new JsonMapper();
    private static final byte[] IMAGE = image();
    private static final List<Integer> AI_IMAGE_WIDTHS = new java.util.concurrent.CopyOnWriteArrayList<>();
    private static final Map<String, AtomicInteger> NATIVE_CALLS = new ConcurrentHashMap<>();
    private static final Set<String> NATIVE_FAIL_ONCE = ConcurrentHashMap.newKeySet();
    private static final byte[] QUALITY_IMAGE = qualityImage();
    private static final AtomicBoolean QUALITY_ACTIVE = new AtomicBoolean();
    private static final AtomicReference<String> QUALITY_SCENARIO = new AtomicReference<>();
    private static final AtomicReference<CountDownLatch> QUALITY_REPAIR_STARTED = new AtomicReference<>(new CountDownLatch(1));
    private static final AtomicReference<CountDownLatch> QUALITY_REPAIR_RELEASE = new AtomicReference<>(new CountDownLatch(1));
    private static final Map<String, AtomicInteger> QUALITY_CALLS = new ConcurrentHashMap<>();
    private static final Map<Long, AtomicInteger> QUALITY_ASSESSMENTS = new ConcurrentHashMap<>();
    private static final AtomicInteger QUALITY_DOWNLOADS = new AtomicInteger();
    private static final AtomicBoolean QUALITY_URL_EXPIRED = new AtomicBoolean();
    private static final AtomicReference<String> CONTENT_SCENARIO = new AtomicReference<>();
    private static final Map<String, AtomicInteger> CONTENT_CALLS = new ConcurrentHashMap<>();
    private static final HttpServer REMOTE = remote();
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    @Container static final GenericContainer<?> MINIO = new GenericContainer<>(DockerImageName.parse(
            System.getProperty("saasforge.test.minio-image", "minio/minio:RELEASE.2025-09-07T16-13-09Z")))
            .withEnv("MINIO_ROOT_USER", STORAGE_USER).withEnv("MINIO_ROOT_PASSWORD", STORAGE_SECRET)
            .withCommand("server", "/data").withExposedPorts(9000)
            .waitingFor(Wait.forHttp("/minio/health/ready").forPort(9000));
    @Container static final GenericContainer<?> RABBIT = new GenericContainer<>("rabbitmq:3.13-management-alpine")
            .withEnv("RABBITMQ_DEFAULT_USER", "live").withEnv("RABBITMQ_DEFAULT_PASS", STORAGE_SECRET)
            .withExposedPorts(5672,15672).waitingFor(Wait.forLogMessage(".*Server startup complete.*", 1));
    @LocalServerPort int port;
    @Autowired org.springframework.context.ApplicationContext messagingContext;
    @Autowired JdbcTemplate jdbc;
    @Autowired IamAuthenticationService authentication;
    @Autowired AppClientResolver clients;
    @Autowired FileParseProfileManagementApplicationService profiles;
    @Autowired FileParseCandidateItemRepository candidates;
    @Autowired FileParseExecutionUnitRepository units;
    @Autowired RetryExtractor extractor;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    io.saasforge.fileparsing.adapter.capability.DocumentStrategyExtractProcessor observedStrategies;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    io.saasforge.fileparsing.adapter.capability.BusinessHandlerMatchProcessor observedMatch;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    io.saasforge.fileparsing.application.quality.FileParseStrategyProofVerifier observedProofs;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowAdmission observedUnitAdmission;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    io.saasforge.fileparsing.application.quality.FileParseQualityProofVerifier observedQualityProofs;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    io.saasforge.fileparsing.adapter.toolflow.preprocess.FileParsePreprocessInvocation.BindingResolver observedPreprocessBindings;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort observedToolInvocations;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier observedFlowProofs;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    io.saasforge.fileparsing.port.toolflow.FileParseProjectionStageFlowPort observedProjectionFlows;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean(name="fileParseAggregateProcessor")
    io.saasforge.fileparsing.adapter.capability.FileParseTransformationProcessor observedAggregate;
    private final Map<Long, RuntimeException> strategyFailures = new ConcurrentHashMap<>();
    @Autowired io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository nativePreprocessResults;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteToolFiles observedRemoteFiles;
    @Autowired io.saasforge.fileparsing.port.FileParseArtifactRepository nativeArtifacts;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactions;
    @Autowired io.saasforge.ai.port.AiModelProfileCatalogRepository aiModels;
    @Autowired io.saasforge.ai.port.AiUseCaseRepository aiUseCases;
    @Autowired io.saasforge.ai.port.AiPromptTemplateRepository aiTemplates;
    @Autowired io.saasforge.ocr.application.OcrExecutionProfileRegistry ocrProfiles;
    @Autowired io.saasforge.fileparsing.port.FileParseArtifactRepository artifacts;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    io.saasforge.fileparsing.port.FileParseArtifactPort artifactContents;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private String token;

    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("saasforge.credential.keyring.active-version", () -> FileParseDeliveryAdoptionFixture.KEYRING_VERSION);
        registry.add("saasforge.credential.keyring.keys." + FileParseDeliveryAdoptionFixture.KEYRING_VERSION,
                () -> FileParseDeliveryAdoptionFixture.KEYRING_KEY);
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("saasforge.messaging.consumer.worker-group", () -> io.saasforge.app.messaging.RabbitPersistentMessagingFixture.WORKERS);
        registry.add("saasforge.file.storage.endpoint", () -> "http://127.0.0.1:" + MINIO.getMappedPort(9000));
        registry.add("saasforge.file.storage.bucket", () -> BUCKET);
        registry.add("saasforge.file.storage.access-key", () -> STORAGE_USER);
        registry.add("saasforge.file.storage.secret-key", () -> STORAGE_SECRET);
        registry.add("saasforge.ocr.huawei.endpoint", () -> remoteUrl("/").toString());
        registry.add("saasforge.ocr.local.endpoint", () -> remoteUrl("/native-local").toString());
        registry.add("saasforge.ai.openai-compatible.base-url", () -> remoteUrl("/ai/v1").toString());
        registry.add("saasforge.bootstrap.admin.enabled", () -> true);
        registry.add("saasforge.bootstrap.admin.username", () -> "admin");
        registry.add("saasforge.bootstrap.admin.password", () -> PASSWORD);
        registry.add("saasforge.bootstrap.admin.execution-id", () -> "general-http-live");

    }

    @AfterAll static void closeRemote() { REMOTE.stop(0); }

    @Test void filesAndUrlsReachReviewedBusinessFactsAndRetriedSignedCallbacksThroughRealBroker() throws Exception {
        org.mockito.Mockito.doAnswer(call -> {
            FileParseProcessorContext context = call.getArgument(0);
            try { return call.callRealMethod(); }
            catch (RuntimeException failure) {
                rememberStrategyFailure(context.requestId(), failure);
                throw failure;
            }
        }).when(observedStrategies).execute(org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.doAnswer(call -> {
            FileParseProcessorContext context = call.getArgument(0);
            try { return call.callRealMethod(); }
            catch (RuntimeException failure) { rememberStrategyFailure(context.requestId(), failure); throw failure; }
        }).when(observedMatch).execute(org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.doAnswer(call -> {
            FileParseExecutionScope scope = call.getArgument(0);
            try { return call.callRealMethod(); }
            catch (RuntimeException failure) { rememberStrategyFailure(scope.requestId(), failure); throw failure; }
        }).when(observedProofs).verifyGroup(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong());
        org.mockito.Mockito.doAnswer(call -> {
            FileParseProcessorContext context=call.getArgument(0);
            try {return call.callRealMethod();}
            catch(RuntimeException failure) {rememberStrategyFailure(context.requestId(),failure);throw failure;}
        }).when(observedUnitAdmission).prepare(org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.doAnswer(call->{
            io.saasforge.fileparsing.port.ResolveFileParseInputArtifactCommand command=call.getArgument(0);
            try {return call.callRealMethod();}
            catch(RuntimeException failure) {rememberStrategyFailure(command.requestId(),failure);throw failure;}
        }).when(artifactContents).resolveInput(org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.doAnswer(call -> {
            FileParseProcessorContext current = call.getArgument(0);
            try { return call.callRealMethod(); }
            catch (RuntimeException failure) { rememberStrategyFailure(current.requestId(), failure); throw failure; }
        }).when(observedQualityProofs).verifyForBuild(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        jdbc.update("update sys_app_client set allowed_origins=cast(? as jsonb) where client_code=?", JSON.writeValueAsString(List.of(ORIGIN)), CLIENT);
        JsonNode login = request("POST", "/api/v1/auth/login", Map.of("clientCode", CLIENT, "account", "admin", "password", PASSWORD), 200);
        token = login.path("accessToken").asText();
        assertThat(token).isNotBlank();
        SecurityContext context = authentication.createSecurityContext(1L, 1L,
                clients.resolve(CLIENT, Set.of(RefreshClientType.ADMIN_WEB), ORIGIN).appContext())
                .withSessionId(Long.parseLong(login.path("sessionId").asText()));
        io.saasforge.app.messaging.RabbitPersistentMessagingFixture.configure(messagingContext,context,
                RABBIT.getHost(),RABBIT.getMappedPort(5672),RABBIT.getMappedPort(15672),"live",STORAGE_SECRET,"live");
        // Immutable business adoption actions, with explicit trusted actor and scope. Test-only table; no production DDL.
        jdbc.execute("""
                create table live_business_adoption (
                  tenant_id bigint not null, source_app_id bigint not null, candidate_id bigint not null,
                  request_id bigint not null, adopted_by_type text not null, adopted_by_id bigint not null,
                  adopted_at timestamptz not null, snapshot jsonb not null,
                  primary key(tenant_id,source_app_id,candidate_id))
                """);
        org.mockito.Mockito.doAnswer(call->{
            var run=call.getArgument(0,io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.FlowRunSnapshot.class);
            try {return call.callRealMethod();}
            catch(RuntimeException failure) {
                if(run.owner() instanceof io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.StageOwner stage)rememberStrategyFailure(stage.requestId(),failure);
                else if(run.owner() instanceof io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.UnitOwner unit)rememberStrategyFailure(unit.requestId(),failure);
                throw failure;
            }
        }).when(observedPreprocessBindings).resolve(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.doAnswer(call->{
            var run=call.getArgument(0,io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.FlowRunSnapshot.class);
            var prepared=(io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort.Prepared)call.callRealMethod();
            return new io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort.Prepared() {
                public io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput input() {return prepared.input();}
                public io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult execute(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease lease) {
                    try {return prepared.execute(lease);}
                    catch(RuntimeException failure) {
                        if(run.owner() instanceof io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.StageOwner stage)rememberStrategyFailure(stage.requestId(),failure);
                else if(run.owner() instanceof io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.UnitOwner unit)rememberStrategyFailure(unit.requestId(),failure);
                        throw failure;
                    }
                }
                public boolean completedForAdmission() {return prepared.completedForAdmission();}
                public void close() {prepared.close();}
            };
        }).when(observedToolInvocations).prepare(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.doAnswer(call->{
            var owner=call.getArgument(0,io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.class);
            try {return call.callRealMethod();}
            catch(RuntimeException failure) {
                if(owner instanceof io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.StageOwner stage)rememberStrategyFailure(stage.requestId(),failure);
                throw failure;
            }
        }).when(observedFlowProofs).verify(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.doAnswer(call->{
            var owner=call.getArgument(0,io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.class);
            try {return call.callRealMethod();}
            catch(RuntimeException failure) {
                if(owner instanceof io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.StageOwner stage)rememberStrategyFailure(stage.requestId(),new IllegalStateException("safe native publication predicates="+nativePublicationPredicates(stage.requestId()),failure));
                throw failure;
            }
        }).when(observedFlowProofs).prove(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.doAnswer(call->{
            var current=call.getArgument(0,FileParseProcessorContext.class);
            try{return call.callRealMethod();}catch(RuntimeException failure){rememberStrategyFailure(current.requestId(),failure);throw failure;}
        }).when(observedProjectionFlows).execute(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.doAnswer(call->{
            var current=call.getArgument(0,FileParseProcessorContext.class);
            try{return call.callRealMethod();}catch(RuntimeException failure){rememberStrategyFailure(current.requestId(),failure);throw failure;}
        }).when(observedAggregate).execute(org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.doAnswer(call->{
            var lease=call.getArgument(0,io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease.class);
            try{return call.callRealMethod();}catch(RuntimeException failure) {
                var id=jdbc.queryForObject("select production_request_id from file_parse_flow_run where tenant_id=? and source_app_id=? and id=?",Long.class,lease.node().run().scope().tenantId(),lease.node().run().scope().sourceAppId(),lease.node().run().runId());
                rememberStrategyFailure(id,failure);throw failure;
            }
        }).when(observedRemoteFiles).uploads(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        configureNotification(context);
        if(Boolean.getBoolean("saasforge.test.remoteToolFlowOnly") || Boolean.getBoolean("saasforge.test.remoteToolReuseOnly")) {verifyRemoteToolFlowHttp(context);return;}
        if(Boolean.getBoolean("saasforge.test.qualityToolFlowOnly")) {verifyPostQualityHttpFlows(context,true);return;}
        if(Boolean.getBoolean("saasforge.test.aiToolFlowOnly") || Boolean.getBoolean("saasforge.test.extractCropToolFlowOnly")) {verifyAiToolFlowHttp(context);return;}

        if(Boolean.getBoolean("saasforge.test.nativeToolFlowOnly")) {
            verifyNativeToolFlowHttp(context);
            verifyStandaloneNormalizeFlowHttp(context);
            verifyOcrToolFlowHttp(context);
            verifyAiToolFlowHttp(context);
            return;
        }
        Long alpha = publish(context, "native-alpha", "live.alpha", leaf("items", "name", "amount"), schema("items", "name", "amount"));
        Long beta = publish(context, "native-beta", "live.beta", leaf("entries", "label", "total"), schema("entries", "label", "total"));
        publish(context, "native-entry", "live.entry", entry(), JSON.createObjectNode().put("type", "object"));

        List<JsonNode> uploaded = List.of(upload("alpha-1", "alpha", " A ", "1.25"), upload("alpha-2", "alpha", " B ", "2.50"));
        List<Map<String, Object>> inputs = new ArrayList<>();
        for (JsonNode asset : uploaded) inputs.add(Map.of("fileCode", asset.path("fileCode").asText(),
                "filename", asset.path("originalFilename").asText(), "sizeBytes", asset.path("sizeBytes").asLong(),
                "checksumSha256", asset.path("checksumSha256").asText()));
        long batch = request("POST", "/api/v1/live-general/submit", Map.of("inputs", inputs, "key", "batch"), 200).path("requestId").asLong();
        awaitStatus(batch, "CANDIDATE_READY");
        var batchCandidates = candidates.findByRequestId(1L, 1L, batch);
        assertThat(batchCandidates).singleElement().satisfies(candidate -> {
            assertThat(candidate.profileVersionId()).isEqualTo(alpha);
            assertThat(candidate.candidatePayload().at("/items")).hasSize(2);
            assertThat(candidate.candidatePayload().at("/items/0/name").asText()).isEqualTo("A");
            assertThat(candidate.candidatePayload().at("/items/0/amount").decimalValue()).isEqualByComparingTo("125");
            assertThat(candidate.candidatePayload().at("/items/1/name").asText()).isEqualTo("B");
            assertThat(candidate.candidatePayload().at("/items/1/amount").decimalValue()).isEqualByComparingTo("250");
        });
        assertThat(units.findByRequest(new FileParseExecutionScope(1L, 1L, batch))).hasSize(2)
                .allSatisfy(unit -> assertThat(unit.state()).isEqualTo(FileParseUnitSnapshot.State.SUCCEEDED));
        assertThat(extractor.attempts.values()).extracting(AtomicInteger::get).containsExactlyInAnyOrder(1, 2);
        acceptAll(batch);

        long plain = submitUrl("plain", "/plain.json", "beta.json");
        awaitStatus(plain, "CANDIDATE_READY");
        assertThat(candidates.findByRequestId(1L, 1L, plain)).singleElement().satisfies(candidate -> {
            assertThat(candidate.profileVersionId()).isEqualTo(beta);
            assertThat(candidate.candidatePayload().at("/entries/0/label").asText()).isEqualTo("URL beta");
            assertThat(candidate.candidatePayload().at("/entries/0/total").decimalValue()).isEqualByComparingTo("375");
        });
        acceptAll(plain);
        String signedPath = "/signed.json?name=a%2Bb&token=" + URL_TOKEN;
        long signed = submitUrl("signed", signedPath, "alpha.json");
        awaitStatus(signed, "CANDIDATE_READY");
        int downloaded = DOWNLOADS.get();
        URL_EXPIRED.set(true);
        assertThat(submitUrl("signed", signedPath, "alpha.json")).isEqualTo(signed);
        assertThat(DOWNLOADS.get()).isEqualTo(downloaded);
        acceptAll(signed);
        long failed = submitUrl("unknown", "/unknown.json", "unknown.json");
        awaitStatus(failed, "FAILED");
        assertThat(candidates.findByRequestId(1L, 1L, failed)).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from live_business_adoption", Long.class)).isEqualTo(3);

        await().atMost(Duration.ofSeconds(90)).pollInterval(Duration.ofSeconds(1)).untilAsserted(() -> {
            assertThat(CALLBACK_FAILURE.get()).isNull();
            assertThat(CALLBACKS).hasSize(7); // three ready, three adopted, one failed; review replay produces no new fact.
            assertThat(DELIVERIES.values()).allSatisfy(count -> assertThat(count.get()).isEqualTo(2));
            assertThat(jdbc.queryForObject("select count(*) from message_request where biz_type='file-parse-request'", Long.class)).isEqualTo(7);
            assertThat(jdbc.queryForObject("select count(*) from inbox_message where biz_type='file-parse-request' and recipient_type='SYS_USER' and recipient_id='1'", Long.class)).isEqualTo(7);
            assertThat(jdbc.queryForObject("select count(*) from async_job where job_type='FILE_PARSE_COMPLETION_DELIVERY' and status='SUCCEEDED' and attempts=2", Long.class)).isEqualTo(7);
        });
        assertThat(CALLBACKS.values()).extracting(node -> node.path("eventType").asText())
                .contains("file-parsing.candidate-ready", "file-parsing.adopted", "file-parsing.parsing-failed");
        assertThat(jdbc.queryForObject("select count(*) from live_business_adoption where adopted_by_type='SYS_USER' and adopted_by_id=1 and tenant_id=1 and source_app_id=1", Long.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("select string_agg(payload::text,'') from async_job", String.class))
                .doesNotContain(URL_TOKEN, "name=a%2Bb");
        verifyNativeOcrHttpFlows(context);
        verifyGenericP1RegionStrategyFlows(context);
        verifyPostQualityHttpFlows(context);
        verifyPostQualityHttpFlows(context,true);
        verifyContentFallbackAndLayoutScopes(context);
        verifyNativeToolFlowHttp(context);
        verifyRemoteToolFlowHttp(context);
        verifyStandaloneNormalizeFlowHttp(context);
        verifyOcrToolFlowHttp(context);
        verifyAiToolFlowHttp(context);
        request("POST", "/api/v1/auth/logout", Map.of("clientCode", CLIENT, "refreshToken", login.path("refreshToken").asText()), 200);
        request("GET", "/api/v1/auth/me", null, 401);
    }

    private void verifyNativeToolFlowHttp(SecurityContext context) throws Exception {
        var flow=JSON.readTree("""
                {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"SEQUENCE","id":"extract","steps":[
                {"type":"FOREACH","id":"pages","parallelism":2,"maximumItems":3,"failurePolicy":"REQUIRE_ALL",
                 "items":{"type":"REFERENCE","from":"STAGE_INPUT","pointer":"/pages"},"body":{"type":"TOOL","id":"native","tool":{"code":"document.native-extract","version":"1"},
                 "inputs":{"page":{"type":"REFERENCE","from":"ITEM","pointer":""}},"parameters":{},"retry":{"maxAttempts":1}}},
                {"type":"TOOL","id":"collect","tool":{"code":"candidate.collect-pages","version":"1"},"inputs":{"pages":{"type":"REFERENCE","from":"NODE_OUTPUT","node":"pages","pointer":""}},"parameters":{},"retry":{"maxAttempts":1}}],
                "yield":{"type":"REFERENCE","from":"NODE_OUTPUT","node":"collect","pointer":""}}}
                """);
        var stages=new ArrayList<FileParseProfileDefinition.StageDefinition>();
        for(var stage:leaf("items","name","amount")) {
            if(stage.stageCode()==FileParseStageCode.EXTRACT)stages.add(stage(FileParseStageCode.EXTRACT,"flow.extract",Map.of("flow",flow)));
            else if(stage.stageCode()==FileParseStageCode.CLEAN) {stages.add(projectionStage(FileParseStageCode.CLEAN, stage.safeParameters()));stages.add(normalizationStage());}
            else if(stage.stageCode()==FileParseStageCode.PREPROCESS) {
                stages.add(stage(FileParseStageCode.PREPROCESS,"builtin.document-preprocess",Map.of("groupingMode","PER_INPUT")));
                stages.add(preparseFeaturesStage());
            }
            else if(stage.stageCode()==FileParseStageCode.BUSINESS_VALIDATE)stages.add(auxiliaryStage(FileParseStageCode.BUSINESS_VALIDATE));
            else stages.add(stage);
        }
        Long profile=publish(context,"native-tool-flow","live.alpha",stages,schema("items","name","amount"));
        var files=List.of(upload("flow-first","a","FLOW-A","1.25"),upload("flow-second","a","FLOW-B","2.50"));
        var inputs=new ArrayList<Map<String,Object>>();
        for(var file:files)inputs.add(Map.of("fileCode",file.path("fileCode").asText(),"filename",file.path("originalFilename").asText(),"sizeBytes",file.path("sizeBytes").asText(),"checksumSha256",file.path("checksumSha256").asText()));
        long requestId=request("POST","/api/v1/live-general/submit",Map.of("inputs",inputs,"key","native-tool-flow","profileCode","native-tool-flow"),200).path("requestId").asLong();
        awaitStatus(requestId,"CANDIDATE_READY");
        var roots=units.findByRequest(new FileParseExecutionScope(1L,1L,requestId));
        assertThat(roots).hasSize(2).allSatisfy(root->{
            assertThat(root.state()).isEqualTo(FileParseUnitSnapshot.State.SUCCEEDED);assertThat(root.attempt()).isEqualTo(1);
            assertThat(root.plan().profileVersionId()).isEqualTo(profile);
            assertThat(root.result().path(io.saasforge.fileparsing.application.pipeline.FileParseStageProofPayloads.FLOW_PROOF).isObject()).isTrue();
        });
        assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_run where tenant_id=1 and source_app_id=1 and production_request_id=? and owner_kind='PRODUCTION_UNIT' and state='SUCCEEDED'",Integer.class,requestId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_run where tenant_id=1 and source_app_id=1 and production_request_id=? and owner_kind='PRODUCTION_STAGE' and owning_stage_code='CLEAN' and state='SUCCEEDED'",Integer.class,requestId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_run where tenant_id=1 and source_app_id=1 and production_request_id=? and owner_kind='PRODUCTION_STAGE' and owning_stage_code='NORMALIZE' and state='SUCCEEDED'",Integer.class,requestId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(distinct projection_group_id) from file_parse_flow_run where tenant_id=1 and source_app_id=1 and production_request_id=? and owner_kind='PRODUCTION_STAGE'",Integer.class,requestId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_run where tenant_id=1 and source_app_id=1 and production_request_id=? and owner_kind='PRODUCTION_STAGE' and owning_stage_code='BUSINESS_VALIDATE' and projection_group_id is null and state='SUCCEEDED'",Integer.class,requestId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_run where tenant_id=1 and source_app_id=1 and production_request_id=? and owner_kind='PRODUCTION_STAGE' and owning_stage_code='PREPARSE' and projection_group_id is null and state='SUCCEEDED'",Integer.class,requestId)).isEqualTo(1);
        assertThat(candidates.findByRequestId(1L,1L,requestId)).hasSize(2);
        acceptAll(requestId);
        assertThat(jdbc.queryForObject("select count(*) from live_business_adoption where tenant_id=1 and source_app_id=1 and request_id=?",Integer.class,requestId)).isEqualTo(2);
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(200)).untilAsserted(()->{
            var events=CALLBACKS.values().stream().filter(value->value.path("requestId").asText().equals(Long.toString(requestId))).toList();
            assertThat(events).hasSize(4);
            assertThat(events).extracting(value->value.path("eventType").asText()).containsExactlyInAnyOrder(
                    "file-parsing.candidate-ready","file-parsing.candidate-ready","file-parsing.adopted","file-parsing.adopted");
            assertThat(events).allSatisfy(value->assertThat(DELIVERIES.get(value.path("eventId").asText())).hasValue(2));
            assertThat(jdbc.queryForObject("select count(*) from async_job where tenant_id=1 and source_app_id=1 and job_type='FILE_PARSE_COMPLETION_DELIVERY' and biz_id=? and status='SUCCEEDED' and attempts=2",Integer.class,Long.toString(requestId))).isEqualTo(4);
        });
    }

    private void verifyRemoteToolFlowHttp(SecurityContext context) throws Exception {
        boolean retained=Boolean.getBoolean("saasforge.test.remoteToolReuseOnly");
        var failedOriginal=new java.util.concurrent.atomic.AtomicReference<io.saasforge.fileparsing.core.toolflow.remote.FileParseToolInvocation.Identity>();
        var entered=new java.util.concurrent.CountDownLatch(1);var release=new java.util.concurrent.CountDownLatch(1);
        if(retained)org.mockito.Mockito.doAnswer(call->{
            var identity=call.getArgument(1,io.saasforge.fileparsing.core.toolflow.remote.FileParseToolInvocation.Identity.class);
            if(failedOriginal.compareAndSet(null,identity)) {
                entered.countDown();
                if(!release.await(20,java.util.concurrent.TimeUnit.SECONDS))throw new IllegalStateException("CONTROLLED_REMOTE_ACCEPTANCE_GATE_TIMEOUT");
                throw new IllegalStateException("CONTROLLED_LOST_REMOTE_ACCEPTANCE");
            }
            return call.callRealMethod();
        }).when(observedRemoteFiles).complete(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        var graph=JSON.readTree("""
            {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"FOREACH","id":"groups","parallelism":2,"maximumItems":3,"failurePolicy":"REQUIRE_ALL",
             "items":{"type":"REFERENCE","from":"STAGE_INPUT","pointer":"/groups"},"body":{"type":"SEQUENCE","id":"features","steps":[
              {"type":"TOOL","id":"remote","tool":{"code":"fixture.remote-artifact","version":"1"},"inputs":{"group":{"type":"REFERENCE","from":"ITEM","pointer":""}},
               "parameters":{"executionProfile":{"code":"tool.native-fixture","version":"remote-1","targetCode":"native-http"}},"retry":{"maxAttempts":2}}],
              "yield":{"type":"CONSTANT","value":{"documentType":"synthetic","confidence":1}}}}}
            """);
        var stages=new ArrayList<FileParseProfileDefinition.StageDefinition>();
        for(var stage:leaf("items","name","amount")) {
            if(stage.stageCode()==FileParseStageCode.PREPROCESS) {
                stages.add(stage(FileParseStageCode.PREPROCESS,"builtin.document-preprocess",Map.of("groupingMode","PER_INPUT")));
                var featureSchema=JSON.readTree("{\"type\":\"object\",\"additionalProperties\":false,\"required\":[\"documentType\",\"confidence\"],\"properties\":{\"documentType\":{\"type\":\"string\"},\"confidence\":{\"type\":\"number\",\"minimum\":0,\"maximum\":1}}}");
                stages.add(stage(FileParseStageCode.PREPARSE,"flow.preparse",Map.of("flow",graph,"contract",Map.of("featureSchema",featureSchema))));
            } else stages.add(stage);
        }
        publish(context,"remote-native-flow","live.alpha",stages,schema("items","name","amount"));
        var first=upload("remote-first","a","REMOTE-A","1.25");var second=upload("remote-second","a","REMOTE-B","2.50");
        var inputs=List.of(first,second).stream().map(file->Map.<String,Object>of("fileCode",file.path("fileCode").asText(),"filename",file.path("originalFilename").asText(),"sizeBytes",file.path("sizeBytes").asText(),"checksumSha256",file.path("checksumSha256").asText())).toList();
        long id=request("POST","/api/v1/live-general/submit",Map.of("inputs",inputs,"key","remote-native-flow","profileCode","remote-native-flow"),200).path("requestId").asLong();
        if(retained) {
            try {
                assertThat(entered.await(20,java.util.concurrent.TimeUnit.SECONDS)).as("actual native return reached pre-File-acceptance frontier").isTrue();
                contextClock.advance(Duration.ofSeconds(120));
            } finally {release.countDown();}
        }
        awaitStatus(id,"CANDIDATE_READY");
        if(retained) {
            var original=failedOriginal.get();
            assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_attempt where tenant_id=1 and source_app_id=1 and flow_run_id=? and node_id=? and attempt_no>1 and outcome='SUCCEEDED'",Integer.class,original.flowRunId(),original.nodeId())).isEqualTo(1);
            assertThat(jdbc.queryForObject("select error_code from file_parse_flow_attempt where tenant_id=1 and source_app_id=1 and id=?",String.class,original.attemptId())).isEqualTo("FLOW_ACCEPTANCE_LOST");
            assertThat(jdbc.queryForObject("select count(*) from file_asset where tenant_id=1 and idempotency_key like 'flow-tool:%'",Integer.class)).isEqualTo(2);
        }
        assertThat(jdbc.queryForObject("select count(*) from managed_function_invocation where tenant_id=1 and source_app_id=1 and function_code='tool.native-fixture' and state='RETURNED'",Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_artifact where tenant_id=1 and source_app_id=1 and request_id=? and artifact_role='EVIDENCE'",Integer.class,id)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_run where tenant_id=1 and source_app_id=1 and production_request_id=? and owning_stage_code='PREPARSE' and state='SUCCEEDED'",Integer.class,id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select string_agg((call_snapshot->'sourceSnapshot')::text,'') from managed_function_invocation where function_code='tool.native-fixture'",String.class)).doesNotContain("http:","Authorization","uploadUrl","downloadUrl");
        assertThat(candidates.findByRequestId(1L,1L,id)).hasSize(2);acceptAll(id);
        assertThat(jdbc.queryForObject("select count(*) from live_business_adoption where tenant_id=1 and source_app_id=1 and request_id=?",Integer.class,id)).isEqualTo(2);
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(200)).untilAsserted(()->{
            var events=CALLBACKS.values().stream().filter(value->value.path("requestId").asText().equals(Long.toString(id))).toList();
            assertThat(events).hasSize(4);
            assertThat(events).extracting(value->value.path("eventType").asText()).containsExactlyInAnyOrder("file-parsing.candidate-ready","file-parsing.candidate-ready","file-parsing.adopted","file-parsing.adopted");
            assertThat(events).allSatisfy(value->assertThat(DELIVERIES.get(value.path("eventId").asText())).hasValue(2));
        });
    }

    private void verifyStandaloneNormalizeFlowHttp(SecurityContext context) throws Exception {
        var stages=new ArrayList<FileParseProfileDefinition.StageDefinition>();
        for(var stage:leaf("items","name","amount")) {
            if(stage.stageCode()==FileParseStageCode.CLEAN)continue;
            stages.add(stage);if(stage.stageCode()==FileParseStageCode.EXTRACT)stages.add(normalizationStage());
        }
        publish(context,"standalone-normalize-flow","live.alpha",stages,schema("items","name","amount"));
        var file=upload("standalone-norm","alpha"," SOLO ","1.25");
        long requestId=request("POST","/api/v1/live-general/submit",Map.of("inputs",List.of(Map.of("fileCode",file.path("fileCode").asText(),"filename",file.path("originalFilename").asText(),"sizeBytes",file.path("sizeBytes").asText(),"checksumSha256",file.path("checksumSha256").asText())),
                "key","standalone-normalize-flow","profileCode","standalone-normalize-flow"),200).path("requestId").asLong();
        awaitStatus(requestId,"CANDIDATE_READY");assertThat(units.findByRequest(new FileParseExecutionScope(1L,1L,requestId))).isEmpty();
        assertThat(candidates.findByRequestId(1L,1L,requestId)).singleElement().satisfies(candidate->{
            assertThat(candidate.candidatePayload().at("/items/0/name").asText()).isEqualTo("SOLO");
            assertThat(candidate.candidatePayload().at("/items/0/amount").decimalValue()).isEqualByComparingTo("125");
        });
        assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_run where tenant_id=1 and source_app_id=1 and production_request_id=? and owner_kind='PRODUCTION_STAGE' and owning_stage_code='NORMALIZE' and projection_group_id is not null and state='SUCCEEDED'",Integer.class,requestId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_run where tenant_id=1 and source_app_id=1 and production_request_id=? and owner_kind='PRODUCTION_UNIT'",Integer.class,requestId)).isZero();
        acceptAll(requestId);
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(200)).untilAsserted(()->{
            assertThat(CALLBACKS.values().stream().filter(value->value.path("requestId").asText().equals(Long.toString(requestId))).toList()).hasSize(2)
                    .allSatisfy(value->assertThat(DELIVERIES.get(value.path("eventId").asText())).hasValue(2));
        });
    }

    private void verifyOcrToolFlowHttp(SecurityContext context) throws Exception {
        String local="""
            {"type":"TOOL","id":"local","tool":{"code":"document.ocr-extract","version":"1"},"inputs":{"page":{"type":"REFERENCE","from":"ITEM","pointer":""}},"parameters":{"executionProfile":{"code":"p1-text","version":"local-1"}},"retry":{"maxAttempts":2}}
            """;
        String backup="""
            {"type":"TOOL","id":"layout","tool":{"code":"document.layout-extract","version":"1"},"inputs":{"page":{"type":"REFERENCE","from":"ITEM","pointer":""}},"parameters":{"executionProfile":{"code":"p1-text","version":"huawei-1"},"layoutRules":{"version":"v2","fields":[{"target":"/value","anchor":{"text":"Label","match":"EXACT"},"direction":"RIGHT","maxDistance":0.75,"required":true,"scope":{"anchor":{"text":"SectionB"},"offset":{"x":0,"y":0.1,"width":0.96,"height":0.2}}}]}},"retry":{"maxAttempts":2}}
            """;
        var flow=JSON.readTree("""
            {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"SEQUENCE","id":"extract","steps":[
            {"type":"FOREACH","id":"pages","parallelism":2,"maximumItems":3,"failurePolicy":"REQUIRE_ALL","items":{"type":"REFERENCE","from":"STAGE_INPUT","pointer":"/pages"},"body":{
              "type":"SWITCH","id":"choose","cases":[{"code":"image","when":{"type":"EVAL","definition":{"providerCode":"AVIATOR","providerContractVersion":"1","dialectVersion":"SAFE_V1","source":"input.order >= 0"},"resultType":"BOOLEAN","inputs":{"order":{"type":"REFERENCE","from":"ITEM","pointer":"/order"}}},"body":{
                "type":"FALLBACK","id":"fallback","attempts":[{"code":"primary","body":%s,"acceptance":{"minimumConfidence":1}},{"code":"backup","body":%s}],"continueOn":{"qualityRejected":true,"contentReasons":[]}}}],
              "default":{"code":"unused","body":%s}}},
            {"type":"TOOL","id":"collect","tool":{"code":"candidate.collect-pages","version":"1"},"inputs":{"pages":{"type":"REFERENCE","from":"NODE_OUTPUT","node":"pages","pointer":""}},"parameters":{},"retry":{"maxAttempts":1}}],"yield":{"type":"REFERENCE","from":"NODE_OUTPUT","node":"collect","pointer":""}}}
            """.formatted(local,backup,local.replace("\"local\"","\"unused-ocr\"")));
        var stages=List.of(stage(FileParseStageCode.INPUT_VALIDATE,"builtin.input-validate",Map.of()),
            stage(FileParseStageCode.PREPROCESS,"builtin.document-preprocess",Map.of("groupingMode","PER_REQUEST")),
            stage(FileParseStageCode.EXTRACT,"flow.extract",Map.of("flow",flow)),
            projectionStage(FileParseStageCode.CLEAN,Map.of()),projectionStage(FileParseStageCode.MAP,Map.of()),
            projectionStage(FileParseStageCode.AGGREGATE,Map.of()),stage(FileParseStageCode.BUSINESS_MATCH,"business-handler.match",Map.of()),
            stage(FileParseStageCode.BUSINESS_VALIDATE,"business-handler.validate",Map.of()),stage(FileParseStageCode.BUILD_CANDIDATE,"builtin.build-candidate",Map.of()));
        publish(context,"native-ocr-flow","live.p1",stages,JSON.readTree("{\"type\":\"object\",\"required\":[\"pages\"]}"),Set.of("image/png"));
        CONTENT_SCENARIO.set("flow-quality");
        try {
            var inputs=new ArrayList<Map<String,Object>>();
            for(int index=0;index<2;index++) {
                var image=new BufferedImage(50,100,BufferedImage.TYPE_INT_RGB);image.setRGB(0,0,index+1);
                byte[] bytes;try(var stream=new java.io.ByteArrayOutputStream()) {ImageIO.write(image,"png",stream);bytes=stream.toByteArray();}
                var file=uploadImage("flow-ocr-"+index,bytes);
                inputs.add(Map.of("fileCode",file.path("fileCode").asText(),"filename",file.path("originalFilename").asText(),"sizeBytes",file.path("sizeBytes").asText(),"checksumSha256",file.path("checksumSha256").asText()));
            }
            long requestId=request("POST","/api/v1/live-general/submit",Map.of("inputs",inputs,"key","native-ocr-flow","profileCode","native-ocr-flow"),200).path("requestId").asLong();
            awaitStatus(requestId,"CANDIDATE_READY");
            var roots=units.findByRequest(new FileParseExecutionScope(1L,1L,requestId));assertThat(roots).hasSize(1);
            assertThat(roots.getFirst().state()).isEqualTo(FileParseUnitSnapshot.State.SUCCEEDED);
            var values=candidates.findByRequestId(1L,1L,requestId);assertThat(values).hasSize(1);
            assertThat(values.getFirst().candidatePayload().path("pages")).hasSize(2).allSatisfy(page->assertThat(page.at("/fields/value").asText()).isEqualTo("Synthetic value"));
            assertThat(CONTENT_CALLS.get("flow-quality:local")).hasValue(2);assertThat(CONTENT_CALLS.get("flow-quality:huawei")).hasValue(2);
            assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_run where tenant_id=1 and source_app_id=1 and production_request_id=? and owner_kind='PRODUCTION_UNIT' and state='SUCCEEDED'",Integer.class,requestId)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_run where tenant_id=1 and source_app_id=1 and production_request_id=? and owner_kind='PRODUCTION_STAGE' and projection_group_id is not null and state='SUCCEEDED'",Integer.class,requestId)).isEqualTo(3);
            Long flowId=jdbc.queryForObject("select id from file_parse_flow_run where tenant_id=1 and source_app_id=1 and production_request_id=? and owner_kind='PRODUCTION_UNIT'",Long.class,requestId);
            assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_decision where tenant_id=1 and source_app_id=1 and flow_run_id=? and decision_type='QUALITY_REJECTED'",Integer.class,flowId)).isEqualTo(2);
            assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_decision where tenant_id=1 and source_app_id=1 and flow_run_id=? and decision_type='SWITCH' and selected_code='image'",Integer.class,flowId)).isEqualTo(2);
            assertThat(jdbc.queryForObject("select count(distinct reference_id) from file_parse_flow_dependency where tenant_id=1 and source_app_id=1 and flow_run_id=? and reference_kind='OCR_RECOGNITION' and reference_role='NATIVE_CALL'",Integer.class,flowId)).isEqualTo(4);
            acceptAll(requestId);
            assertThat(jdbc.queryForObject("select count(*) from live_business_adoption where tenant_id=1 and source_app_id=1 and request_id=?",Integer.class,requestId)).isEqualTo(1);
            await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(200)).untilAsserted(()->{
                var events=CALLBACKS.values().stream().filter(value->value.path("requestId").asText().equals(Long.toString(requestId))).toList();
                assertThat(events).hasSize(2).allSatisfy(value->assertThat(DELIVERIES.get(value.path("eventId").asText())).hasValue(2));
                assertThat(jdbc.queryForObject("select count(*) from async_job where tenant_id=1 and source_app_id=1 and job_type='FILE_PARSE_COMPLETION_DELIVERY' and biz_id=? and status='SUCCEEDED' and attempts=2",Integer.class,Long.toString(requestId))).isEqualTo(2);
            });
        } finally {CONTENT_SCENARIO.set(null);}
    }

    private void verifyAiToolFlowHttp(SecurityContext context) throws Exception {
        var now=java.time.Instant.now(); var actor=context.actor().actorId();
        var model=new io.saasforge.ai.core.AiManagedModelProfile(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(),1L,"native-vision",
                new io.saasforge.ai.core.AiModelProfileSettings("controlled-vision",8192,512,Set.of(io.saasforge.ai.core.AiInputModality.TEXT,io.saasforge.ai.core.AiInputModality.IMAGE),64,64),true,0L,actor,actor,now,now,
                io.saasforge.metadata.MetadataScope.APP, null);
        new org.springframework.transaction.support.TransactionTemplate(transactions).executeWithoutResult(status -> {
        aiModels.insert(model,new io.saasforge.ai.core.AiModelProfileRevision(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(),model,io.saasforge.ai.core.AiModelProfileRevision.Action.CREATE,actor,now));
        aiUseCases.insert(new io.saasforge.ai.core.AiUseCase(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(),1L,null,"native-vision-policy",
                io.saasforge.ai.core.AiExecutionMode.SYNC,false,null,model.code(),1,true,actor,actor,now,now,0L));
        aiTemplates.insert(new io.saasforge.ai.core.AiPromptTemplate(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(),1L,null,"native-vision-policy",1,
                "Extract this page", "Page: {{page}}. Schema: {{outputSchema}}", "{\"type\":\"object\",\"required\":[\"page\",\"outputSchema\"]}",
                "{\"type\":\"object\"}",java.math.BigDecimal.ZERO,128,io.saasforge.ai.core.AiPromptTemplate.Status.ACTIVE,actor,actor,now,now,0L));
        });
        var flow=JSON.readTree("""
            {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"SEQUENCE","id":"extract","steps":[
            {"type":"FOREACH","id":"pages","parallelism":2,"maximumItems":3,"failurePolicy":"REQUIRE_ALL","items":{"type":"REFERENCE","from":"STAGE_INPUT","pointer":"/pages"},"body":
             {"type":"TOOL","id":"vision","tool":{"code":"document.ai-extract","version":"1"},"inputs":{"page":{"type":"REFERENCE","from":"ITEM","pointer":""}},"parameters":{"executionProfile":{"code":"native-vision-policy","version":"0"}},"retry":{"maxAttempts":1}}},
            {"type":"TOOL","id":"collect","tool":{"code":"candidate.collect-pages","version":"1"},"inputs":{"pages":{"type":"REFERENCE","from":"NODE_OUTPUT","node":"pages","pointer":""}},"parameters":{},"retry":{"maxAttempts":1}}],"yield":{"type":"REFERENCE","from":"NODE_OUTPUT","node":"collect","pointer":""}}}
            """);
        if(Boolean.getBoolean("saasforge.test.extractCropToolFlowOnly")) {
            var foreach=(tools.jackson.databind.node.ObjectNode)flow.path("body").path("steps").get(0);
            var vision=(tools.jackson.databind.node.ObjectNode)foreach.path("body").deepCopy();
            ((tools.jackson.databind.node.ObjectNode)vision.path("inputs")).set("source",JSON.valueToTree(Map.of("type","REFERENCE","from","NODE_OUTPUT","node","extract-crop","pointer","/artifact")));
            var crop=JSON.readTree("""
                {"type":"TOOL","id":"extract-crop","tool":{"code":"region.crop","version":"1"},"inputs":{"source":{"type":"REFERENCE","from":"ITEM","pointer":"/source"}},
                 "parameters":{"rectangle":{"x":0,"y":0,"width":0.5,"height":1},"regionCode":"extract-left"},"retry":{"maxAttempts":1}}
                """);
            var body=JSON.createObjectNode().put("type","SEQUENCE").put("id","cropped-page");body.putArray("steps").add(crop).add(vision);
            body.set("yield",JSON.valueToTree(Map.of("type","REFERENCE","from","NODE_OUTPUT","node","vision","pointer","")));foreach.set("body",body);
        }
        var preprocess=JSON.readTree("""
            {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"FOREACH","id":"sources","parallelism":2,"maximumItems":3,"failurePolicy":"REQUIRE_ALL",
             "items":{"type":"REFERENCE","from":"STAGE_INPUT","pointer":"/sources"},"body":{"type":"SEQUENCE","id":"page","steps":[
              {"type":"TOOL","id":"normalize","tool":{"code":"image.normalize","version":"1"},"inputs":{"source":{"type":"REFERENCE","from":"ITEM","pointer":"/source"}},"parameters":{},"retry":{"maxAttempts":1}},
              {"type":"TOOL","id":"crop","tool":{"code":"region.crop","version":"1"},"inputs":{"source":{"type":"REFERENCE","from":"NODE_OUTPUT","node":"normalize","pointer":"/artifact"}},
               "parameters":{"rectangle":{"x":0,"y":0,"width":0.5,"height":1},"regionCode":"left"},"retry":{"maxAttempts":1}}],
              "yield":{"type":"REFERENCE","from":"NODE_OUTPUT","node":"crop","pointer":""}}}}
            """);
        if(Boolean.getBoolean("saasforge.test.extractCropToolFlowOnly")) {
            var body=(tools.jackson.databind.node.ObjectNode)preprocess.path("body").path("body");
            ((tools.jackson.databind.node.ArrayNode)body.path("steps")).remove(1);
            body.set("yield",JSON.valueToTree(Map.of("type","REFERENCE","from","NODE_OUTPUT","node","normalize","pointer","")));
        }
        var stages=List.of(stage(FileParseStageCode.INPUT_VALIDATE,"builtin.input-validate",Map.of()),
                stage(FileParseStageCode.PREPROCESS,"flow.preprocess",Map.of("flow",preprocess,"contract",Map.of("groupingMode","PER_REQUEST"))),stage(FileParseStageCode.EXTRACT,"flow.extract",Map.of("flow",flow)),
                normalizationStage(),projectionStage(FileParseStageCode.MAP,Map.of()),projectionStage(FileParseStageCode.AGGREGATE,Map.of()),
                stage(FileParseStageCode.BUSINESS_MATCH,"business-handler.match",Map.of()),stage(FileParseStageCode.BUSINESS_VALIDATE,"business-handler.validate",Map.of()),
                stage(FileParseStageCode.BUILD_CANDIDATE,"builtin.build-candidate",Map.of()));
        publish(context,"native-ai-flow","live.p1",stages,JSON.readTree("{\"type\":\"object\"}"),Set.of("image/png"));
        var file=uploadImage("flow-ai",IMAGE);
        long requestId=request("POST","/api/v1/live-general/submit",Map.of("inputs",List.of(Map.of("fileCode",file.path("fileCode").asText(),"filename",file.path("originalFilename").asText(),
                "sizeBytes",file.path("sizeBytes").asText(),"checksumSha256",file.path("checksumSha256").asText())),"key","native-ai-flow","profileCode","native-ai-flow"),200).path("requestId").asLong();
        awaitStatus(requestId,"CANDIDATE_READY");
        assertThat(candidates.findByRequestId(1L,1L,requestId)).singleElement().satisfies(candidate->assertThat(candidate.candidatePayload().toString()).contains("Synthetic AI").doesNotContain(" Synthetic AI "));
        assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_dependency d join file_parse_flow_run r on r.id=d.flow_run_id and r.tenant_id=d.tenant_id and r.source_app_id=d.source_app_id where r.production_request_id=? and r.tenant_id=1 and r.source_app_id=1 and d.reference_kind='AI_INVOCATION' and d.reference_role='NATIVE_CALL'",Integer.class,requestId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_run where tenant_id=1 and source_app_id=1 and production_request_id=? and owning_stage_code='NORMALIZE' and projection_group_id is not null and state='SUCCEEDED'",Integer.class,requestId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_artifact where tenant_id=1 and source_app_id=1 and request_id=? and jsonb_exists(safe_summary,'geometry')",Integer.class,requestId)).isEqualTo(1);
        if(Boolean.getBoolean("saasforge.test.extractCropToolFlowOnly")) {
            assertThat(AI_IMAGE_WIDTHS).containsExactly(50);
            assertThat(jdbc.queryForObject("select count(*) from file_parse_preprocess_unit u join file_parse_flow_run r on r.id=u.flow_run_id and r.tenant_id=u.tenant_id and r.source_app_id=u.source_app_id where u.request_id=? and u.tenant_id=1 and u.source_app_id=1 and r.owning_stage_code='EXTRACT' and u.state='SUCCEEDED'",Integer.class,requestId)).isEqualTo(3);
        }
        assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_run where tenant_id=1 and source_app_id=1 and production_request_id=? and owning_stage_code='PREPROCESS' and state='SUCCEEDED'",Integer.class,requestId)).isEqualTo(1);
        acceptAll(requestId);
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(200)).untilAsserted(()->{
            assertThat(CALLBACKS.values().stream().filter(value->value.path("requestId").asText().equals(Long.toString(requestId))).toList())
                    .hasSize(2).allSatisfy(value->assertThat(DELIVERIES.get(value.path("eventId").asText())).hasValue(2));
            assertThat(jdbc.queryForObject("select count(*) from async_job where tenant_id=1 and source_app_id=1 and job_type='FILE_PARSE_COMPLETION_DELIVERY' and biz_id=? and status='SUCCEEDED' and attempts=2",Integer.class,Long.toString(requestId))).isEqualTo(2);
        });
    }

    private void verifyPostQualityHttpFlows(SecurityContext context) throws Exception {verifyPostQualityHttpFlows(context,false);}

    private void verifyPostQualityHttpFlows(SecurityContext context,boolean toolFlow) throws Exception {
        int callbacksBefore=CALLBACKS.size();
        String targetCode=toolFlow?"post-quality-tool-target":"post-quality-target";
        String entryCode=toolFlow?"post-quality-tool-entry":"post-quality-entry";
        Long targetProfile = publish(context, targetCode, "live.quality", List.of(
                stage(FileParseStageCode.INPUT_VALIDATE, "builtin.input-validate", Map.of()),
                stage(FileParseStageCode.PREPROCESS, "builtin.document-preprocess", Map.of("groupingMode", "PER_REQUEST")),
                stage(FileParseStageCode.EXTRACT, "document.ocr-extract", Map.of("ocrRecognitionType", "GENERAL_TEXT", "ocrProviderCode", "local",
                        "executionProfile", Map.of("code", "p1-text", "version", "local-1"))),
                stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", Map.of()),
                stage(FileParseStageCode.BUSINESS_VALIDATE, "business-handler.validate", Map.of()),
                stage(FileParseStageCode.BUILD_CANDIDATE, "builtin.build-candidate", Map.of())),
                JSON.readTree("{\"type\":\"object\",\"required\":[\"items\"],\"properties\":{\"items\":{\"type\":\"array\",\"minItems\":2,\"maxItems\":2,\"items\":{\"type\":\"object\",\"required\":[\"amount\"],\"properties\":{\"amount\":{\"type\":\"number\"}}}}}}"), Set.of("image/png"));
        publish(context, entryCode, "live.entry", postQualityEntry(targetCode,toolFlow), JSON.createObjectNode().put("type", "object"), Set.of("image/png"));
        for (String scenario : List.of("file", "signed-url")) {
            QUALITY_SCENARIO.set(scenario);
            QUALITY_REPAIR_STARTED.set(new CountDownLatch(1)); QUALITY_REPAIR_RELEASE.set(new CountDownLatch(1));
            QUALITY_URL_EXPIRED.set(false); QUALITY_ACTIVE.set(true);
            try {
                long requestId;
                Map<String, Object> submission;
                String submissionPath;
                if (scenario.equals("file")) {
                    JsonNode asset = uploadImage("post-quality-file", QUALITY_IMAGE);
                    submissionPath = "/api/v1/live-general/submit";
                    submission = Map.of("profileCode", entryCode, "inputs", List.of(Map.of(
                            "fileCode", asset.path("fileCode").asText(), "filename", asset.path("originalFilename").asText(),
                            "contentType", "image/png", "sizeBytes", asset.path("sizeBytes").asLong(),
                            "checksumSha256", asset.path("checksumSha256").asText())), "key", "post-quality-file-" + UUID.randomUUID());
                } else {
                    submissionPath = "/api/v1/file-parsing/requests/from-url";
                    submission = Map.of("profileCode", entryCode, "bizType", BIZ, "bizId", "batch-1",
                            "idempotencyKey", "post-quality-signed-url-" + UUID.randomUUID(), "safeFilename", "quality.png",
                            "sourceUrl", remoteUrl("/quality-source.png?name=quality%2Bpage&token=" + URL_TOKEN).toString());
                }
                requestId = request("POST", submissionPath, submission, 200).path("requestId").asLong();
                await().atMost(Duration.ofSeconds(90)).pollInterval(Duration.ofMillis(100)).until(() -> {
                    String status = request("GET", "/api/v1/file-parsing/requests/" + requestId, null, 200).path("status").asText();
                    if (Set.of("FAILED", "CANCELLED", "REJECTED").contains(status))
                        throw new IllegalStateException("Synthetic post-quality request failed before repair transport; safe stages="+jdbc.queryForList("select stage_code,status,error_code from file_parse_stage_receipt where request_id=? order by stage_order,stage_attempt",requestId), strategyFailures.get(requestId));
                    return QUALITY_REPAIR_STARTED.get().getCount() == 0;
                });
                var scope = new FileParseExecutionScope(1L, 1L, requestId);
                var original = units.findByRequest(scope);
                assertThat(original).hasSize(2).allSatisfy(root -> {
                    assertThat(root.state()).isEqualTo(FileParseUnitSnapshot.State.SUCCEEDED);
                    assertThat(root.attempt()).isEqualTo(1);
                    assertThat(root.plan().profileVersionId()).isEqualTo(targetProfile);
                });
                var frozenDigests = original.stream().collect(java.util.stream.Collectors.toMap(root -> root.plan().unitCode(), FileParseUnitSnapshot::resultDigest));
                var bad = original.stream().filter(root -> root.result().at("/extractedCandidateGroups/0/candidate/textBlocks/0").asText().contains("invalid")).findFirst().orElseThrow();
                var childBeforeRetry = units.findAttempts(scope, bad.plan().unitCode());
                assertThat(childBeforeRetry).hasSize(1);
                var frozenChild = childBeforeRetry.getFirst();
                assertThat(frozenChild.plan().kind()).isEqualTo(io.saasforge.fileparsing.core.flow.FileParseUnitKind.REPAIR);
                assertThat(frozenChild.state()).isEqualTo(FileParseUnitSnapshot.State.RUNNING);
                assertThat(frozenChild.attempt()).isEqualTo(1);
                assertThat(frozenChild.plan().artifactIds()).isEqualTo(bad.plan().artifactIds());
                assertThat(frozenChild.plan().repairSource().parentResultDigest()).isEqualTo(bad.resultDigest());
                assertThat(candidates.findByRequestId(1L, 1L, requestId)).isEmpty();
                assertThat(jdbc.queryForObject("select count(*) from file_parse_stage_receipt where request_id=? and stage_code='BUSINESS_MATCH' and status='SUCCEEDED'", Long.class, requestId)).isZero();
                assertThat(QUALITY_CALLS.get(scenario + ":local:bad")).hasValue(1);
                assertThat(QUALITY_CALLS.get(scenario + ":local:good")).hasValue(1);
                var pendingMap = JSON.readTree(jdbc.queryForObject("select output_payload::text from file_parse_stage_receipt where request_id=? and stage_code='MAP' and status='SUCCEEDED' order by stage_attempt desc limit 1", String.class, requestId)).path("payload");
                assertThat(pendingMap.path("_fileParsePendingQuality")).hasSize(1);
                assertThat(pendingMap.at("/_fileParsePendingQuality/0/problem/repair/value").asText()).isEqualTo("invalid");
                QUALITY_REPAIR_RELEASE.get().countDown();
                awaitStatus(requestId, "CANDIDATE_READY");
                var repaired = units.findAttempts(scope, bad.plan().unitCode());
                assertThat(repaired).hasSize(1);
                assertThat(repaired.getFirst().unitId()).isEqualTo(frozenChild.unitId());
                assertThat(repaired.getFirst().plan()).isEqualTo(frozenChild.plan());
                assertThat(repaired.getFirst().attempt()).isEqualTo(2);
                assertThat(repaired.getFirst().state()).isEqualTo(FileParseUnitSnapshot.State.SUCCEEDED);
                assertThat(QUALITY_CALLS.get(scenario + ":huawei:bad")).hasValue(2);
                assertThat(QUALITY_CALLS).doesNotContainKey(scenario + ":huawei:good");
                assertThat(QUALITY_CALLS.get(scenario + ":local:bad")).hasValue(1);
                assertThat(QUALITY_CALLS.get(scenario + ":local:good")).hasValue(1);
                assertThat(units.findByRequest(scope)).allSatisfy(root -> {
                    assertThat(root.attempt()).isEqualTo(1);
                    assertThat(root.resultDigest()).isEqualTo(frozenDigests.get(root.plan().unitCode()));
                });
                var candidate = candidates.findByRequestId(1L, 1L, requestId).getFirst();
                assertThat(candidate.profileVersionId()).isEqualTo(targetProfile);
                assertThat(candidate.candidatePayload().path("items")).hasSize(2);
                assertThat(candidate.candidatePayload().path("items")).extracting(item -> item.path("amount").decimalValue())
                        .usingElementComparator(java.math.BigDecimal::compareTo).containsExactlyInAnyOrder(new java.math.BigDecimal("1000"), new java.math.BigDecimal("2000"));
                JsonNode matchPayload = JSON.readTree(jdbc.queryForObject("select output_payload::text from file_parse_stage_receipt where request_id=? and stage_code='BUSINESS_MATCH' and status='SUCCEEDED' order by stage_attempt desc limit 1", String.class, requestId)).path("payload");
                assertThat(matchPayload.at("/_fileParseQualityProof/decision").asText()).isEqualTo("ACCEPT");
                assertThat(matchPayload.at("/_fileParseQualityProof/groups/0/profileVersionId").asText()).isEqualTo(targetProfile.toString());
                assertThat(matchPayload.at("/_fileParseQualityProof/groups/0/selected")).hasSize(2).anySatisfy(selection -> {
                    assertThat(selection.path("unitCode").asText()).isEqualTo(frozenChild.plan().unitCode());
                    assertThat(selection.path("resultDigest").asText()).isEqualTo(repaired.getFirst().resultDigest());
                });
                assertThat(matchPayload.path("_fileParsePendingQuality")).isEmpty();
                if(toolFlow) {
                    var receipts=jdbc.queryForList("select id from file_parse_stage_receipt where request_id=? and stage_code='BUSINESS_MATCH' and status='SUCCEEDED' order by stage_attempt desc limit 1",Long.class,requestId);
                    assertThat(receipts).hasSize(1);
                    var base="/api/v1/file-parsing/requests/"+requestId+"/stages/"+receipts.getFirst()+"/projections";
                    var replay=request("GET",base+"?pageNo=1&pageSize=20",null,200);
                    assertThat(replay.path("items")).hasSize(3).allSatisfy(row->{
                        assertThat(row.path("purpose").asText()).isEqualTo("PURE_REPLAY");
                        assertThat(row.path("owner").path("receiptId").asText()).isEqualTo(receipts.getFirst().toString());
                        assertThat(row.has("flowRunId")).isFalse();
                        var owned=base+"/"+row.path("owner").path("groupId").asText()+"/"+row.path("owner").path("stage").asText();
                        assertThat(request("GET",owned+"/structure",null,200).path("planDigest").asText()).isEqualTo(row.path("planDigest").asText());
                        assertThat(request("GET",owned+"/output",null,200).path("digest").asText()).isEqualTo(row.path("outputDigest").asText());
                        var evidence=request("GET",owned+"/evidence/INVOCATION?pageNo=1&pageSize=20",null,200);
                        assertThat(evidence.path("items")).hasSize(1);
                        var fact=evidence.path("items").get(0);
                        assertThat(request("GET",owned+"/evidence/INVOCATION/0/body",null,200).path("digest").asText()).isEqualTo(fact.path("digest").asText());
                    });
                    assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_run where production_request_id=?",Long.class,requestId)).isEqualTo(3);
                    assertThat(matchPayload.path("_fileParseProjectionFlowProofs")).hasSize(3);
                }

                assertThat(matchPayload.path("transformationTraces")).extracting(trace -> trace.path("stageCode").asText())
                        .contains("CLEAN", "MAP", "AGGREGATE");
                assertThat(matchPayload.path("transformationTraces")).anySatisfy(trace -> {
                    assertThat(trace.path("selectedUnitCode").asText()).isEqualTo(frozenChild.plan().unitCode());
                    assertThat(repaired.getFirst().createdArtifactIds()).isNotEmpty();
                    assertThat(trace.path("sourceRefs").toString()).contains("artifact:" + repaired.getFirst().createdArtifactIds().getFirst());
                });
                assertThat(QUALITY_ASSESSMENTS.get(requestId).get()).isGreaterThanOrEqualTo(2);
                var callsBeforeReview = QUALITY_CALLS.entrySet().stream().collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().get()));
                var reviewed = candidate.candidatePayload().deepCopy();
                ((tools.jackson.databind.node.ObjectNode) reviewed.at("/items/0")).put("amount", 1001);
                var body = Map.of("candidateItemVersionNo", Long.toString(candidate.versionNo()), "candidateDigest", candidate.candidateDigest(), "reviewedCandidate", reviewed);
                String reviewPath = "/api/v1/file-parsing/requests/" + requestId + "/candidate-items/" + candidate.candidateItemId() + "/reviews/accept";
                var accepted = request("POST", reviewPath, body, 200);
                assertThat(request("POST", reviewPath, body, 200).path("reviewId").asText()).isEqualTo(accepted.path("reviewId").asText());
                awaitStatus(requestId, "ACCEPTED");
                assertThat(JSON.readTree(jdbc.queryForObject("select snapshot::text from live_business_adoption where request_id=?", String.class, requestId))).isEqualTo(reviewed);
                assertThat(QUALITY_CALLS.entrySet().stream().collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().get()))).isEqualTo(callsBeforeReview);
                if (scenario.equals("signed-url")) {
                    QUALITY_URL_EXPIRED.set(true);
                    int downloaded = QUALITY_DOWNLOADS.get();
                    assertThat(request("POST", submissionPath, submission, 200).path("requestId").asLong()).isEqualTo(requestId);
                    assertThat(QUALITY_DOWNLOADS.get()).isEqualTo(downloaded);
                }
                assertThat(units.findByRequest(new FileParseExecutionScope(1L, 2L, requestId))).isEmpty();
                assertThat(jdbc.queryForObject("select string_agg(plan_snapshot::text,'') from file_parse_execution_unit where request_id=?", String.class, requestId)).doesNotContain(URL_TOKEN);
            } finally {
                QUALITY_REPAIR_RELEASE.get().countDown(); QUALITY_ACTIVE.set(false); QUALITY_URL_EXPIRED.set(false);
                QUALITY_SCENARIO.set(null); QUALITY_CALLS.clear(); QUALITY_ASSESSMENTS.clear(); QUALITY_DOWNLOADS.set(0);
            }
        }
        assertThat(jdbc.queryForObject("select string_agg(payload::text,'') from async_job", String.class)).doesNotContain(URL_TOKEN, "quality%2Bpage");
        await().atMost(Duration.ofSeconds(90)).pollInterval(Duration.ofSeconds(1)).untilAsserted(() -> {
            assertThat(CALLBACK_FAILURE.get()).isNull();
            assertThat(CALLBACKS).hasSize(callbacksBefore+4);
            assertThat(DELIVERIES.values()).allSatisfy(count -> assertThat(count.get()).isEqualTo(2));
            assertThat(jdbc.queryForObject("select count(*) from async_job where job_type='FILE_PARSE_COMPLETION_DELIVERY' and status='SUCCEEDED' and attempts=2", Long.class)).isEqualTo(callbacksBefore+4);
        });
    }

    private static List<FileParseProfileDefinition.StageDefinition> postQualityEntry(String targetCode,boolean toolFlow) {
        var stages=List.of(stage(FileParseStageCode.INPUT_VALIDATE, "builtin.input-validate", Map.of()),
                stage(FileParseStageCode.PREPROCESS, "builtin.document-preprocess", Map.of("groupingMode", "PER_REQUEST", "regions",
                        Map.of("detectorCode", "local.whitespace", "options", Map.of("axis", "X", "minimumGapPixels", 10, "minimumContentPixels", 20)))),
                stage(FileParseStageCode.INITIALIZE, "builtin.initialize", Map.of()),
                stage(FileParseStageCode.PREPARSE, "live.p1-probe", Map.of()),
                stage(FileParseStageCode.ROUTE, "document.route", Map.of("routes", List.of(Map.of("routeCode", "quality-route", "fallback", true,
                        "profileCode", targetCode, "profileVersionNo", 1, "granularity", "PAGE")))),
                stage(FileParseStageCode.EXTRACT, "document.routed-extract", Map.of()),
                stage(FileParseStageCode.CLEAN, "builtin.clean", Map.of("rules", Map.of("version", "1", "trim", true))),
                stage(FileParseStageCode.MAP, "builtin.map", Map.of("rules", Map.of("version", "1", "fields", List.of(
                        Map.of("source", "/textBlocks/0", "target", "/amount", "type", "decimal", "factor", "100", "repairOnInvalid", true))))),
                stage(FileParseStageCode.AGGREGATE, "builtin.aggregate", Map.of("rules", Map.of("version", "1", "arrayPolicy", "APPEND", "collectAt", "/items"))),
                stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", Map.of("repair", Map.of("rounds", List.of(Map.of(
                        "code", "second-provider", "processorCode", "document.ocr-extract", "processorVersion", "1", "parameters",
                        Map.of("ocrRecognitionType", "GENERAL_TEXT", "ocrProviderCode", "huawei", "executionProfile", Map.of("code", "p1-text", "version", "huawei-1"))))))),
                stage(FileParseStageCode.BUSINESS_VALIDATE, "business-handler.validate", Map.of()),
                stage(FileParseStageCode.BUILD_CANDIDATE, "builtin.build-candidate", Map.of()));
        if(!toolFlow)return stages;
        return stages.stream().map(value->Set.of(FileParseStageCode.CLEAN,FileParseStageCode.MAP,FileParseStageCode.AGGREGATE).contains(value.stageCode())
                ?projectionStage(value.stageCode(),value.safeParameters()):value).toList();
    }

    private void verifyGenericP1RegionStrategyFlows(SecurityContext context) throws Exception {
        var selected = ocrProfiles.freeze(1L, new io.saasforge.ocr.application.OcrProfileSelection("p1-text", "huawei-1"));
        var otherApp = ocrProfiles.freeze(2L, new io.saasforge.ocr.application.OcrProfileSelection("p1-text", "huawei-1"));
        assertThat(selected.providerCode()).isEqualTo("huawei");
        assertThat(otherApp.providerCode()).isEqualTo("local");
        assertThat(selected.digest()).isNotEqualTo(otherApp.digest());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> ocrProfiles.requireFrozen(1L, otherApp))
                .isInstanceOf(io.saasforge.ocr.application.OcrCapabilityException.class);
        publish(context, "p1-target", "live.p1", p1Target(), p1Schema(), Set.of("image/png"));
        publish(context, "p1-grid", "live.entry", p1Entry(Map.of("detectorCode", "configured.grid",
                "options", Map.of("rows", 1, "columns", 2))), JSON.createObjectNode().put("type", "object"), Set.of("image/png"));
        publish(context, "p1-rectangles", "live.entry", p1Entry(Map.of("detectorCode", "configured.rectangles",
                "options", Map.of("rectangles", List.of(Map.of("regionCode", "synthetic-region", "x", 0, "y", 0,
                        "width", .5, "height", 1))))), JSON.createObjectNode().put("type", "object"), Set.of("image/png"));
        JsonNode asset = uploadImage("p1-grid");
        Map<String, Object> fileSubmission = Map.of("profileCode", "p1-grid", "inputs", List.of(Map.of(
                "fileCode", asset.path("fileCode").asText(), "filename", asset.path("originalFilename").asText(),
                "contentType", "image/png", "sizeBytes", asset.path("sizeBytes").asLong(),
                "checksumSha256", asset.path("checksumSha256").asText())), "key", "p1-grid-file");
        String authorized = token;
        token = null;
        request("POST", "/api/v1/live-general/submit", fileSubmission, 401);
        token = authorized;
        assertThat(NATIVE_CALLS).doesNotContainKeys("p1-local", "p1-huawei");
        long grid = request("POST", "/api/v1/live-general/submit", fileSubmission, 200).path("requestId").asLong();
        verifyP1Candidate(grid, 2, "configured.grid");
        assertThat(NATIVE_CALLS.get("p1-local")).hasValue(2);
        assertThat(NATIVE_CALLS.get("p1-huawei")).hasValue(3); // only the second transport attempt retries.
        assertThat(jdbc.queryForObject("select count(*) from file_parse_execution_unit where request_id=? and parent_unit_code is null and state='SUCCEEDED'", Long.class, grid)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_execution_unit where request_id=? and parent_unit_code is not null and state='SUCCEEDED'", Long.class, grid)).isEqualTo(4);
        assertThat(jdbc.queryForObject("select max(attempt) from file_parse_execution_unit where request_id=? and parent_unit_code is null", Integer.class, grid)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_execution_unit where request_id=? and parent_unit_code is not null and executed_by_type='SYSTEM' and executed_by_id is null and parent_attempt>0", Long.class, grid)).isEqualTo(4);
        assertThat(units.findByRequest(new FileParseExecutionScope(1L, 1L, grid))).hasSize(2);
        assertThat(units.findByRequest(new FileParseExecutionScope(1L, 2L, grid))).isEmpty();
        assertThat(artifacts.findByRequestId(1L, 2L, grid)).isEmpty();
        assertThat(candidates.findByRequestId(2L, 1L, grid)).isEmpty();
        long rectangles = request("POST", "/api/v1/file-parsing/requests/from-url", Map.of("profileCode", "p1-rectangles", "bizType", BIZ,
                "bizId", "batch-1", "idempotencyKey", "p1-rectangles-url", "safeFilename", "synthetic-region.png",
                "sourceUrl", remoteUrl("/native-source/p1.png?token=" + URL_TOKEN).toString()), 200).path("requestId").asLong();
        verifyP1Candidate(rectangles, 1, "configured.rectangles");
        assertThat(NATIVE_CALLS.get("p1-local")).hasValue(3);
        assertThat(NATIVE_CALLS.get("p1-huawei")).hasValue(4);
        await().atMost(Duration.ofSeconds(90)).pollInterval(Duration.ofSeconds(1)).untilAsserted(() -> {
            assertThat(CALLBACK_FAILURE.get()).isNull();
            assertThat(CALLBACKS).hasSize(19);
            assertThat(DELIVERIES.values()).allSatisfy(count -> assertThat(count.get()).isEqualTo(2));
            assertThat(jdbc.queryForObject("select count(*) from async_job where job_type='FILE_PARSE_COMPLETION_DELIVERY' and status='SUCCEEDED' and attempts=2", Long.class)).isEqualTo(19);
        });
        assertThat(jdbc.queryForObject("select count(*) from live_business_adoption where request_id in (?,?) and adopted_by_type='SYS_USER' and adopted_by_id=1", Long.class, grid, rectangles)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select string_agg(plan_snapshot::text,'') from file_parse_execution_unit where request_id in (?,?)", String.class, grid, rectangles))
                .contains("p1-text", "huawei-1", "local-1").doesNotContain(URL_TOKEN);
    }

    private void verifyContentFallbackAndLayoutScopes(SecurityContext context) throws Exception {
        publish(context, "content-target", "live.p1", contentTarget(), p1Schema(), Set.of("image/png"));
        var entry = p1Entry(Map.of("detectorCode", "configured.rectangles", "options", Map.of("rectangles",
                List.of(Map.of("regionCode", "content-region", "x", 0, "y", 0, "width", .5, "height", 1))))).stream()
                .map(s -> s.stageCode() == FileParseStageCode.ROUTE ? stage(FileParseStageCode.ROUTE, "document.route",
                        Map.of("routes", List.of(Map.of("routeCode", "content-route", "fallback", true,
                                "profileCode", "content-target", "profileVersionNo", 1, "granularity", "PAGE")))) : s).toList();
        publish(context, "content-entry", "live.entry", entry, JSON.createObjectNode().put("type", "object"), Set.of("image/png"));
        int callbacks = CALLBACKS.size();
        try {
            for (var scenario : List.of("missing-file", "ambiguous-url", "normal-url")) {
                CONTENT_SCENARIO.set(scenario);
                long requestId;
                if (scenario.equals("missing-file")) {
                    var asset = uploadImage("content-file");
                    requestId = request("POST", "/api/v1/live-general/submit", Map.of("profileCode", "content-entry",
                            "inputs", List.of(Map.of("fileCode", asset.path("fileCode").asText(), "filename", asset.path("originalFilename").asText(),
                                    "contentType", "image/png", "sizeBytes", asset.path("sizeBytes").asLong(),
                                    "checksumSha256", asset.path("checksumSha256").asText())), "key", scenario), 200).path("requestId").asLong();
                } else {
                    requestId = request("POST", "/api/v1/file-parsing/requests/from-url", Map.of("profileCode", "content-entry",
                            "bizType", BIZ, "bizId", "batch-1", "idempotencyKey", scenario, "safeFilename", "content.png",
                            "sourceUrl", remoteUrl("/native-source/content.png?token=" + URL_TOKEN).toString()), 200).path("requestId").asLong();
                }
                awaitStatus(requestId, "CANDIDATE_READY");
                var scope = new FileParseExecutionScope(1L, 1L, requestId);
                var roots = units.findByRequest(scope);
                assertThat(roots).hasSize(1);
                var root = roots.getFirst();
                assertThat(root.result().at("/_fileParseStrategyProof/attempts").size()).isEqualTo(scenario.equals("normal-url") ? 1 : 2);
                var children = units.findAttempts(scope, root.plan().unitCode());
                var failures = children.stream().filter(u -> u.contentFailure() != null).toList();
                assertThat(failures).hasSize(scenario.equals("normal-url") ? 0 : 1);
                assertThat(CONTENT_CALLS.get(scenario + ":local")).hasValue(1);
                if (scenario.equals("normal-url")) {
                    assertThat(CONTENT_CALLS).doesNotContainKey(scenario + ":huawei");
                } else {
                    var failed = failures.getFirst();
                    assertThat(failed.state()).isEqualTo(FileParseUnitSnapshot.State.FAILED);
                    assertThat(failed.retryable()).isFalse();
                    assertThat(failed.attempt()).isEqualTo(1);
                    assertThat(failed.parentAttempt()).isEqualTo(1);
                    assertThat(failed.contentFailure().evidence().reasons()).containsExactly(scenario.equals("missing-file")
                            ? io.saasforge.fileparsing.core.quality.FileParseContentFailureReason.FIELD_MISSING
                            : io.saasforge.fileparsing.core.quality.FileParseContentFailureReason.AMBIGUOUS_LAYOUT);
                    assertThat(CONTENT_CALLS.get(scenario + ":huawei")).hasValue(scenario.equals("missing-file") ? 2 : 1);
                    assertThat(root.attempt()).isEqualTo(scenario.equals("missing-file") ? 2 : 1);
                    var extraction = artifacts.findByRequestId(1L, 1L, requestId).stream().filter(a -> a.artifactRole() == FileParseArtifactRole.EXTRACTED_JSON
                            && a.safeSummary().containsKey("fieldEvidence")).findFirst().orElseThrow();
                    JsonNode evidence = JSON.valueToTree(extraction.safeSummary().get("fieldEvidence"));
                    assertThat(evidence.at("/0/scope/0/mode").asText()).isEqualTo("ANCHOR_OFFSET");
                    assertThat(evidence.at("/0/scope/0/ruleDigest").asText()).hasSize(64);
                    assertThat(evidence.at("/0/anchors").size()).isEqualTo(2);
                    assertThat(evidence.at("/0/rawArtifactId").asText()).isNotBlank();
                    assertThat(jdbc.queryForObject("select failure_evidence::text from file_parse_execution_unit where id=?", String.class, failed.unitId()))
                            .doesNotContain(URL_TOKEN, "Synthetic value", "SectionB", "sourceUrl");
                }
                assertThat(units.findByRequest(new FileParseExecutionScope(1L, 2L, requestId))).isEmpty();
                assertThat(artifacts.findByRequestId(2L, 1L, requestId)).isEmpty();
                var candidate = candidates.findByRequestId(1L, 1L, requestId).getFirst();
                assertThat(candidate.candidatePayload().at("/items/0/value").asText()).isEqualTo("Synthetic value");
                var edited = candidate.candidatePayload().deepCopy();
                ((tools.jackson.databind.node.ObjectNode) edited.at("/items/0")).put("value", "Reviewed synthetic value");
                var review = Map.of("candidateItemVersionNo", Long.toString(candidate.versionNo()), "candidateDigest",
                        candidate.candidateDigest(), "reviewedCandidate", edited);
                String path = "/api/v1/file-parsing/requests/" + requestId + "/candidate-items/" + candidate.candidateItemId() + "/reviews/accept";
                request("POST", path, review, 200); request("POST", path, review, 200);
                awaitStatus(requestId, "ACCEPTED");
                assertThat(JSON.readTree(jdbc.queryForObject("select snapshot::text from live_business_adoption where request_id=?", String.class, requestId))).isEqualTo(edited);
                assertThat(units.findAttempts(scope, root.plan().unitCode())).isEqualTo(children);
                assertThat(CONTENT_CALLS.get(scenario + ":local")).hasValue(1);
            }
            await().atMost(Duration.ofSeconds(90)).pollInterval(Duration.ofSeconds(1)).untilAsserted(() -> {
                assertThat(CALLBACK_FAILURE.get()).isNull();
                assertThat(CALLBACKS).hasSize(callbacks + 6);
                assertThat(DELIVERIES.values()).allSatisfy(count -> assertThat(count.get()).isEqualTo(2));
            });
        } finally { CONTENT_SCENARIO.set(null); }
    }

    private static List<FileParseProfileDefinition.StageDefinition> contentTarget() {
        var label = Map.<String, Object>of("target", "/value", "anchor", Map.of("text", "Label"), "direction", "RIGHT",
                "maxDistance", .75, "required", true);
        var scoped = new LinkedHashMap<>(label);
        scoped.put("scope", Map.of("anchor", Map.of("text", "SectionB"), "offset", Map.of("x", 0, "y", .1, "width", .96, "height", .2)));
        var first = Map.<String, Object>of("code", "local-layout", "processorCode", "document.layout-extract", "processorVersion", "2",
                "parameters", Map.of("ocrRecognitionType", "GENERAL_TEXT", "ocrProviderCode", "local",
                        "executionProfile", Map.of("code", "p1-text", "version", "local-1"),
                        "layoutRules", Map.of("version", "v2", "fields", List.of(label))),
                "quality", Map.of("requiredPaths", List.of("/fields/value")), "onContentFailure", List.of("FIELD_MISSING", "AMBIGUOUS_LAYOUT"));
        var second = Map.<String, Object>of("code", "huawei-scoped", "processorCode", "document.layout-extract", "processorVersion", "2",
                "parameters", Map.of("ocrRecognitionType", "GENERAL_TEXT", "ocrProviderCode", "huawei",
                        "executionProfile", Map.of("code", "p1-text", "version", "huawei-1"),
                        "layoutRules", Map.of("version", "v2", "fields", List.of(scoped))),
                "quality", Map.of("requiredPaths", List.of("/fields/value")));
        return p1Target().stream().map(s -> s.stageCode() == FileParseStageCode.EXTRACT
                ? stage(FileParseStageCode.EXTRACT, "document.strategy-extract", Map.of("strategies", List.of(first, second))) : s).toList();
    }

    private void verifyP1Candidate(long requestId, int pages, String detectorCode) throws Exception {
        awaitStatus(requestId, "CANDIDATE_READY");
        var candidate = candidates.findByRequestId(1L, 1L, requestId);
        assertThat(candidate).hasSize(1);
        JsonNode payload = candidate.getFirst().candidatePayload();
        assertThat(payload.path("items")).hasSize(pages);
        for (JsonNode item : payload.path("items")) assertThat(item.path("value").asText()).isEqualTo("Synthetic value");
        assertThat(payload.toString()).doesNotContain("nativeEvidence", "SDK-HMAC", URL_TOKEN);
        var persisted = artifacts.findByRequestId(1L, 1L, requestId);
        var regions = persisted.stream().filter(a -> a.artifactRole() == FileParseArtifactRole.PREPROCESS_PAGE && a.safeSummary().containsKey("geometry")).toList();
        assertThat(regions).hasSize(pages);
        for (var region : regions) {
            var geometry = io.saasforge.fileparsing.core.region.FileParseRegionGeometry.fromSummary((Map<?, ?>) region.safeSummary().get("geometry"));
            assertThat(geometry.detectorCode()).isEqualTo(detectorCode);
            assertThat(region.width()).isEqualTo(50);
            assertThat(region.height()).isEqualTo(100);
            assertThat(geometry.fromSourcePixels(geometry.toSourcePixels(10, 10).x(), geometry.toSourcePixels(10, 10).y()).x()).isEqualTo(10);
            assertThat(persisted).anySatisfy(source -> assertThat(source.artifactId()).isEqualTo(geometry.sourceArtifactId()));
        }
        var acceptedProfiles = persisted.stream().filter(a -> a.artifactRole() == FileParseArtifactRole.EVIDENCE
                && "OCR_EXECUTION_PROFILE".equals(a.safeSummary().get("kind"))).toList();
        assertThat(acceptedProfiles).isNotEmpty();
        Set<String> acceptedProviders = new java.util.HashSet<>();
        for (var evidence : acceptedProfiles) {
            var content = artifactContents.readContent(new io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand(
                    1L, 1L, requestId, evidence.fileCode(), evidence.artifactRole(), "p1-profile-proof", Set.of("application/json")));
            var profile = JSON.readValue(content.bytes(), io.saasforge.ocr.domain.OcrExecutionProfile.class);
            assertThat(profile.sourceAppId()).isEqualTo(1L);
            assertThat(profile.digest()).isEqualTo(evidence.safeSummary().get("digest"));
            assertThat(ocrProfiles.requireFrozen(1L, profile)).isEqualTo(profile);
            assertThat(evidence.producedByType()).isEqualTo("SYSTEM");
            assertThat(evidence.producedById()).isNull();
            if (profile.providerCode().equals("local")) assertThat(profile.options()).containsEntry("protocol", "BASE64_FORM");
            else assertThat(profile.options()).containsEntry("operation", "GENERAL_TEXT");
            acceptedProviders.add(profile.providerCode());
        }
        assertThat(acceptedProviders).containsExactlyInAnyOrder("local", "huawei");
        var raws = persisted.stream().filter(a -> a.artifactRole() == FileParseArtifactRole.OCR_RAW).toList();
        assertThat(raws).hasSize(pages * 2);
        for (var raw : raws) {
            var content = artifactContents.readContent(new io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand(
                    1L, 1L, requestId, raw.fileCode(), raw.artifactRole(), "p1-native-proof", Set.of("application/json")));
            var result = JSON.readValue(content.bytes(), io.saasforge.ocr.domain.OcrProviderResult.class);
            assertThat(result.nativeEvidence()).isNotNull();
            assertThat(result.nativeEvidence().digest()).hasSize(64);
            for (var page : result.layout().pages()) for (var block : page.blocks()) {
                assertThat(result.nativeEvidence().resolve(block.providerPath()).isMissingNode()).isFalse();
            }
            assertThat(result.nativeEvidence().payload()).doesNotContain(URL_TOKEN, "Authorization");
        }
        assertThat(persisted.stream().filter(a -> a.artifactRole() == FileParseArtifactRole.EXTRACTED_JSON && a.safeSummary().containsKey("fieldEvidence")).toList()).hasSize(pages);
        acceptAll(requestId);
        assertThat(JSON.readTree(jdbc.queryForObject("select snapshot::text from live_business_adoption where request_id=?", String.class, requestId)))
                .isEqualTo(payload);
    }

    private static List<FileParseProfileDefinition.StageDefinition> p1Target() {
        var layoutRules = Map.of("version", "v2", "fields", List.of(Map.of("target", "/value", "anchor", Map.of("text", "Label", "match", "EXACT"),
                "direction", "RIGHT", "maxDistance", .75, "required", true)));
        return List.of(stage(FileParseStageCode.INPUT_VALIDATE, "builtin.input-validate", Map.of()),
                stage(FileParseStageCode.PREPROCESS, "builtin.document-preprocess", Map.of("groupingMode", "PER_REQUEST")),
                stage(FileParseStageCode.EXTRACT, "document.strategy-extract", Map.of("strategies", List.of(
                        Map.of("code", "local-quality", "processorCode", "document.ocr-extract", "processorVersion", "1",
                                "parameters", Map.of("ocrRecognitionType", "GENERAL_TEXT", "ocrProviderCode", "local", "executionProfile", Map.of("code", "p1-text", "version", "local-1")),
                                "quality", Map.of("requiredPaths", List.of("/fields/missing"))),
                        Map.of("code", "layout-quality", "processorCode", "document.layout-extract", "processorVersion", "2",
                                "parameters", Map.of("ocrRecognitionType", "GENERAL_TEXT", "ocrProviderCode", "huawei", "executionProfile", Map.of("code", "p1-text", "version", "huawei-1"), "layoutRules", layoutRules),
                                "quality", Map.of("requiredPaths", List.of("/fields/value"), "minimumFieldCount", 1))))),
                stage(FileParseStageCode.CLEAN, "builtin.clean", Map.of("rules", Map.of("version", "1", "trim", true))),
                stage(FileParseStageCode.MAP, "builtin.map", Map.of("rules", Map.of("version", "1", "fields", List.of(Map.of("source", "/fields/value", "target", "/value", "type", "string"))))),
                stage(FileParseStageCode.AGGREGATE, "builtin.aggregate", Map.of("rules", Map.of("version", "1", "arrayPolicy", "APPEND", "collectAt", "/items"))),
                stage(FileParseStageCode.BUSINESS_VALIDATE, "business-handler.validate", Map.of()),
                stage(FileParseStageCode.BUILD_CANDIDATE, "builtin.build-candidate", Map.of()));
    }

    private static List<FileParseProfileDefinition.StageDefinition> p1Entry(Map<String, Object> regions) {
        return List.of(stage(FileParseStageCode.INPUT_VALIDATE, "builtin.input-validate", Map.of()),
                stage(FileParseStageCode.PREPROCESS, "builtin.document-preprocess", Map.of("groupingMode", "PER_REQUEST", "regions", regions)),
                stage(FileParseStageCode.INITIALIZE, "builtin.initialize", Map.of()),
                stage(FileParseStageCode.PREPARSE, "live.p1-probe", Map.of()),
                stage(FileParseStageCode.ROUTE, "document.route", Map.of("routes", List.of(Map.of("routeCode", "synthetic-route", "fallback", true,
                        "profileCode", "p1-target", "profileVersionNo", 1, "granularity", "PAGE")))),
                stage(FileParseStageCode.EXTRACT, "document.routed-extract", Map.of()),
                stage(FileParseStageCode.CLEAN, "builtin.clean", Map.of()), stage(FileParseStageCode.MAP, "builtin.map", Map.of()),
                stage(FileParseStageCode.AGGREGATE, "builtin.aggregate", Map.of()),
                stage(FileParseStageCode.BUSINESS_VALIDATE, "business-handler.validate", Map.of()),
                stage(FileParseStageCode.BUILD_CANDIDATE, "builtin.build-candidate", Map.of()));
    }

    private static JsonNode p1Schema() {
        return JSON.readTree("{\"type\":\"object\",\"required\":[\"items\"],\"properties\":{\"items\":{\"type\":\"array\",\"items\":{\"type\":\"object\",\"required\":[\"value\"],\"properties\":{\"value\":{\"type\":\"string\"}}}}}}");
    }

    private void verifyNativeOcrHttpFlows(SecurityContext context) throws Exception {
        for (String provider : List.of("huawei", "local")) {
            String profile = "native-ocr-" + provider;
            publish(context, profile, "live." + provider, List.of(
                    stage(FileParseStageCode.INPUT_VALIDATE, "builtin.input-validate", Map.of()),
                    stage(FileParseStageCode.PREPROCESS, "builtin.document-preprocess", Map.of("groupingMode", "PER_INPUT")),
                    stage(FileParseStageCode.EXTRACT, "document.ocr-extract", Map.of("ocrRecognitionType", "GENERAL_TEXT", "ocrProviderCode", provider)),
                    stage(FileParseStageCode.NORMALIZE, "builtin.normalize", Map.of()),
                    stage(FileParseStageCode.BUSINESS_VALIDATE, "business-handler.validate", Map.of()),
                    stage(FileParseStageCode.BUILD_CANDIDATE, "builtin.build-candidate", Map.of())),
                    JSON.createObjectNode().put("type", "object"), Set.of("image/png"));
            NATIVE_FAIL_ONCE.add(provider);
            JsonNode asset = uploadImage(provider);
            long fileRequest = request("POST", "/api/v1/live-general/submit", Map.of("profileCode", profile, "inputs", List.of(Map.of(
                    "fileCode", asset.path("fileCode").asText(), "filename", asset.path("originalFilename").asText(),
                    "contentType", "image/png", "sizeBytes", asset.path("sizeBytes").asLong(),
                    "checksumSha256", asset.path("checksumSha256").asText())), "key", "native-file-" + provider), 200).path("requestId").asLong();
            verifyNativeCandidate(fileRequest, provider);
            assertThat(NATIVE_CALLS.get(provider).get()).isEqualTo(2); // native 503 is retried by the actual worker.
            Map<String, Object> urlCommand = Map.of("profileCode", profile, "bizType", BIZ, "bizId", "batch-1",
                    "idempotencyKey", "native-url-" + provider, "safeFilename", "external.png",
                    "sourceUrl", remoteUrl("/native-source/" + provider + ".png?token=" + URL_TOKEN).toString());
            long urlRequest = request("POST", "/api/v1/file-parsing/requests/from-url", urlCommand, 200).path("requestId").asLong();
            verifyNativeCandidate(urlRequest, provider);
            assertThat(request("POST", "/api/v1/file-parsing/requests/from-url", urlCommand, 200).path("requestId").asLong()).isEqualTo(urlRequest);
            assertThat(NATIVE_CALLS.get(provider).get()).isEqualTo(3);
        }
        await().atMost(Duration.ofSeconds(90)).pollInterval(Duration.ofSeconds(1)).untilAsserted(() -> {
            assertThat(CALLBACK_FAILURE.get()).isNull();
            assertThat(CALLBACKS).hasSize(15);
            assertThat(DELIVERIES.values()).allSatisfy(count -> assertThat(count.get()).isEqualTo(2));
            assertThat(jdbc.queryForObject("select count(*) from async_job where job_type='FILE_PARSE_COMPLETION_DELIVERY' and status='SUCCEEDED' and attempts=2", Long.class)).isEqualTo(15);
            assertThat(jdbc.queryForObject("select count(*) from inbox_message where biz_type='file-parse-request' and recipient_id='1'", Long.class)).isEqualTo(15);
        });
        assertThat(jdbc.queryForObject("select count(*) from live_business_adoption where adopted_by_type='SYS_USER' and adopted_by_id=1 and tenant_id=1 and source_app_id=1", Long.class)).isEqualTo(7);
        assertThat(jdbc.queryForObject("select string_agg(payload::text,'') from async_job", String.class)).doesNotContain(URL_TOKEN);
    }

    private void verifyNativeCandidate(long requestId, String provider) throws Exception {
        awaitStatus(requestId, "CANDIDATE_READY");
        var candidate = candidates.findByRequestId(1L, 1L, requestId).getFirst();
        JsonNode payload = candidate.candidatePayload();
        assertThat(payload.at("/layout/providerCode").asText()).isEqualTo(provider);
        assertThat(payload.at("/ocrSource/sourceArtifactId").asText()).isNotBlank();
        assertThat(payload.at("/ocrSource/ocrArtifactId").asText()).isNotBlank();
        JsonNode page = payload.at("/layout/pages/0");
        if (provider.equals("huawei")) {
            assertThat(payload.path("fields").path("receipts[0].amount").asText()).isEqualTo("1234567890123456.7890123");
            assertThat(page.path("groups")).hasSize(2);
            assertThat(page.at("/groups/0/region/normalizedPolygon/0/x").asDouble()).isEqualTo(0.1);
            assertThat(page.at("/fields/0/providerPath").asText()).isEqualTo("/result/bank_receipt_list/0/kv_pair_list/0/value");
            assertThat(page.at("/fields/0/region").isMissingNode() || page.at("/fields/0/region").isNull()).isTrue();
        } else {
            assertThat(payload.at("/textBlocks/0").asText()).isEqualTo("synthetic-native");
            assertThat(page.at("/blocks/0/region/normalizedPolygon/0/x").asDouble()).isEqualTo(0.1);
            assertThat(page.at("/blocks/0/providerPath").asText()).isEqualTo("/data/raw_out/0/1");
        }
        assertThat(request("GET", "/api/v1/file-parsing/requests/" + requestId, null, 200).path("artifacts").toString())
                .contains("PREPROCESS_PAGE", "OCR_RAW", "EXTRACTED_JSON");
        acceptAll(requestId);
        JsonNode adopted = JSON.readTree(jdbc.queryForObject("select snapshot::text from live_business_adoption where request_id=?", String.class, requestId));
        assertThat(adopted.path("layout")).isEqualTo(payload.path("layout"));
        assertThat(adopted.path("ocrSource")).isEqualTo(payload.path("ocrSource"));
    }

    private JsonNode uploadImage(String provider) throws Exception { return uploadImage(provider, IMAGE); }

    private JsonNode uploadImage(String provider, byte[] image) throws Exception {
        String boundary = "native-image-" + UUID.randomUUID();
        var body = new ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + provider
                + ".png\"\r\nContent-Type: image/png\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(image); body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        var response = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                + "/api/v1/files/direct-upload?filePurpose=general-live&bizType=" + BIZ + "&bizId=batch-1&bizRole=INPUT"))
                .header("Origin", ORIGIN).header("Authorization", "Bearer " + token)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return JSON.readTree(response.body()).path("data");
    }

    private List<Map<String,Object>> nativePublicationPredicates(Long requestId) {
        var rows=new ArrayList<Map<String,Object>>();
        for(Long id:jdbc.queryForList("select id from file_parse_preprocess_unit where tenant_id=1 and source_app_id=1 and request_id=?",Long.class,requestId)) {
            var fact=nativePreprocessResults.find(new FileParseExecutionScope(1L,1L,requestId),id).orElseThrow();
            var result=fact.unit().result();if(result==null)continue;
            var actual=nativeArtifacts.findById(1L,1L,requestId,result.artifact().artifactId()).orElseThrow();
            rows.add(Map.of("artifactEqual",result.artifact().equals(actual),"artifactDigestEqual",
                    io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(JSON.valueToTree(result.artifact())).equals(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(JSON.valueToTree(actual))),
                    "createdAtEqual",result.artifact().createdAt().equals(actual.createdAt()),"metadataEqual",result.artifact().safeSummary().equals(actual.safeSummary()),
                    "resultPlanEqual",result.planDigest().equals(fact.unit().plan().digest()),"preparedPlanEqual",fact.returnedArtifact().nativePlanDigest().equals(fact.unit().plan().digest()),
                    "published",fact.publishedByAttemptId()!=null));
        }
        return rows;
    }
    private void rememberStrategyFailure(Long requestId,RuntimeException failure) {
        if(!"CONTROLLED_LOST_REMOTE_ACCEPTANCE".equals(failure.getMessage()))strategyFailures.putIfAbsent(requestId,failure);
    }
    private void awaitStatus(long id, String status) {
        await().atMost(Duration.ofSeconds(90)).pollInterval(Duration.ofSeconds(1)).untilAsserted(() -> {
            if((Boolean.getBoolean("saasforge.test.remoteToolFlowOnly") || Boolean.getBoolean("saasforge.test.remoteToolReuseOnly")) && CALLBACK_FAILURE.get()!=null)throw new IllegalStateException("Controlled Tool supplier failed",CALLBACK_FAILURE.get());
            if((Boolean.getBoolean("saasforge.test.remoteToolFlowOnly") || Boolean.getBoolean("saasforge.test.remoteToolReuseOnly")) && strategyFailures.get(id)!=null && !"CONTROLLED_LOST_REMOTE_ACCEPTANCE".equals(strategyFailures.get(id).getMessage()))throw new IllegalStateException("Remote owner acceptance failed",strategyFailures.get(id));
            String current = request("GET", "/api/v1/file-parsing/requests/" + id, null, 200).path("status").asText();
            if (!status.equals(current) && Set.of("FAILED", "CANCELLED", "REJECTED").contains(current)) {
                var receipts = jdbc.queryForList("select stage_code,processor_code,status,error_code,retryable from file_parse_stage_receipt where tenant_id=1 and source_app_id=1 and request_id=? order by stage_order,stage_attempt", id);
                var nodes=jdbc.queryForList("select n.node_path,n.state,n.error_code from file_parse_flow_node n join file_parse_flow_run r on r.id=n.flow_run_id and r.tenant_id=n.tenant_id and r.source_app_id=n.source_app_id where r.tenant_id=1 and r.source_app_id=1 and r.production_request_id=? order by n.id",id);
                throw new IllegalStateException("Synthetic parsing request " + id + " reached " + current
                        + " while awaiting " + status + "; safe receipts=" + receipts+"; safe nodes="+nodes, strategyFailures.get(id));
            }
            assertThat(current).isEqualTo(status);
        });
    }
    private void acceptAll(long id) throws Exception {
        for (var candidate : candidates.findByRequestId(1L, 1L, id)) {
            Map<String, Object> body = Map.of("candidateItemVersionNo", Long.toString(candidate.versionNo()),
                    "candidateDigest", candidate.candidateDigest(), "reviewedCandidate", candidate.candidatePayload());
            String path = "/api/v1/file-parsing/requests/" + id + "/candidate-items/" + candidate.candidateItemId() + "/reviews/accept";
            String reviewId = request("POST", path, body, 200).path("reviewId").asText();
            assertThat(request("POST", path, body, 200).path("reviewId").asText()).isEqualTo(reviewId).isNotBlank();
        }
        awaitStatus(id, "ACCEPTED");
    }
    private long submitUrl(String key, String path, String filename) throws Exception {
        return request("POST", "/api/v1/file-parsing/requests/from-url", Map.of("profileCode", "native-entry", "bizType", BIZ,
                "bizId", "batch-1", "idempotencyKey", key, "safeFilename", filename, "sourceUrl", remoteUrl(path).toString()), 200)
                .path("requestId").asLong();
    }
    private JsonNode upload(String filename, String type, String name, String value) throws Exception {
        String boundary = "boundary-" + UUID.randomUUID();
        String body = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + filename
                + ".json\"\r\nContent-Type: application/json\r\n\r\n"
                + JSON.writeValueAsString(Map.of("type", type, "name", name, "value", value)) + "\r\n--" + boundary + "--\r\n";
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                + "/api/v1/files/direct-upload?filePurpose=general-live&bizType=" + BIZ + "&bizId=batch-1&bizRole=INPUT"))
                .header("Origin", ORIGIN).header("Authorization", "Bearer " + token)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).describedAs("upload status: %s", response.body()).isEqualTo(200);
        return JSON.readTree(response.body()).path("data");
    }
    private JsonNode request(String method, String path, Object body, int expected) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(20)).header("Origin", ORIGIN);
        if (token != null) builder.header("Authorization", "Bearer " + token);
        builder.header("Content-Type", "application/json").method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        var response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        // Do not include login responses (access credentials) in assertion diagnostics.
        assertThat(response.statusCode()).describedAs("%s %s", method, path).isEqualTo(expected);
        return JSON.readTree(response.body()).path("data");
    }
    private void configureNotification(SecurityContext context) {
        var notifications = messagingContext.getBean(io.saasforge.notification.application.NotificationApplicationService.class);
        var template = notifications.createTemplate(new io.saasforge.notification.application.CreateMessageTemplateCommand(
                context, io.saasforge.metadata.MetadataScope.TENANT, "general-live", "General live",
                io.saasforge.notification.domain.MessageChannel.INBOX, io.saasforge.notification.domain.MessageType.TRANSACTIONAL,
                "en-HK", 1, "Parsing updated", "Parsing updated", null, "{}", "{}"));
        notifications.publishTemplate(new io.saasforge.notification.application.PublishMessageTemplateCommand(
                context, io.saasforge.metadata.MetadataScope.TENANT, template.id()));
        var bindings = List.of(new io.saasforge.notification.application.TemplateBinding(
                io.saasforge.notification.domain.MessageChannel.INBOX, template.templateCode(), true));
        var recipients = List.of(new io.saasforge.notification.application.recipient.RecipientStrategyBinding(
                "FIXED_RECIPIENTS", List.of(io.saasforge.notification.domain.MessageChannel.INBOX), true,
                Map.of("recipients", List.of(Map.of("recipientType", "SYS_USER", "recipientId", context.actor().actorId().toString(), "channels", List.of("INBOX"))))));
        for (var kind : FileParseCompletionFact.Kind.values()) {
            var rule = notifications.createEventRule(new io.saasforge.notification.application.CreateMessageEventRuleCommand(
                    context, io.saasforge.metadata.MetadataScope.TENANT,
                    "live-" + kind.name().toLowerCase(java.util.Locale.ROOT).replace('_', '-'), "General live",
                    io.saasforge.notification.domain.MessageTriggerKey.event(kind.eventType(), 1),
                    null, null, bindings, recipients, List.of(), 0, 0, null));
            var head = notifications.eventRulePublication(context, rule);
            notifications.publishEventRule(context, rule.id(), rule.tenantId(), head.draftRevisionId(), head.draftRevisionId().toString());
        }
    }

    private Long publish(SecurityContext context, String code, String handler, List<FileParseProfileDefinition.StageDefinition> stages, JsonNode schema) {
        return publish(context, code, handler, stages, schema, Set.of("application/json"));
    }
    private Long publish(SecurityContext context, String code, String handler, List<FileParseProfileDefinition.StageDefinition> stages, JsonNode schema, Set<String> contentTypes) {
        List<FileParseProfileDefinition.StageDefinition> weighted = new ArrayList<>();
        for (int i = 0; i < stages.size(); i++) {
            var stage = stages.get(i);
            weighted.add(new FileParseProfileDefinition.StageDefinition(stage.stageCode(), stage.processorCode(),
                    stage.stageCode() == FileParseStageCode.BUSINESS_MATCH ? "2" : "1", "local-only-v1",
                    i + 1 == stages.size() ? 101 - stages.size() : 1, false, stage.safeParameters()));
        }
        var created = profiles.create(context, new FileParseProfileManagementApplicationService.CreateProfileCommand(code, code, handler,
                new FileParseProfileDefinition.InputPolicy(contentTypes, 1024 * 1024, 10, 1_000_000), weighted, schema,
                new FileParseProfileDefinition.QualityPolicy(0), new FileParseProfileDefinition.ReviewPolicy(true), new FileParseProfileDefinition.RetentionPolicy(7)));
        return profiles.publishDraft(context, new FileParseProfileManagementApplicationService.PublishDraftCommand(code,
                created.draftVersion().orElseThrow().rowVersionNo())).currentVersionId();
    }
    private static FileParseProfileDefinition.StageDefinition normalizationStage() {
        return stage(FileParseStageCode.NORMALIZE,"flow.normalize",Map.of("flow",JSON.readTree("""
            {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"TOOL","id":"normalize","tool":{"code":"candidate.normalize","version":"1"},"inputs":{"projection":{"type":"REFERENCE","from":"STAGE_INPUT","pointer":"/projection"}},"parameters":{},"retry":{"maxAttempts":1}}}
            """)));
    }

    private static FileParseProfileDefinition.StageDefinition preparseFeaturesStage() {
        var flow=JSON.readTree("""
            {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"FOREACH","id":"groups","parallelism":2,"maximumItems":3,"failurePolicy":"REQUIRE_ALL",
             "items":{"type":"REFERENCE","from":"STAGE_INPUT","pointer":"/groups"},"body":{"type":"SEQUENCE","id":"features","steps":[
              {"type":"TOOL","id":"observe","tool":{"code":"expression.eval","version":"1"},"inputs":{"value":{"type":"EVAL","definition":{"providerCode":"AVIATOR","providerContractVersion":"1","dialectVersion":"SAFE_V1","source":"input.observed"},"resultType":"BOOLEAN","inputs":{"observed":{"type":"CONSTANT","value":true}}}},"parameters":{},"retry":{"maxAttempts":1}}],
             "yield":{"type":"CONSTANT","value":{"documentType":"synthetic","confidence":1}}}}}
            """);
        var schema=JSON.readTree("{\"type\":\"object\",\"additionalProperties\":false,\"required\":[\"documentType\",\"confidence\"],\"properties\":{\"documentType\":{\"type\":\"string\"},\"confidence\":{\"type\":\"number\",\"minimum\":0,\"maximum\":1}}}");
        return stage(FileParseStageCode.PREPARSE,"flow.preparse",Map.of("flow",flow,"contract",Map.of("featureSchema",schema)));
    }

    private static FileParseProfileDefinition.StageDefinition auxiliaryStage(FileParseStageCode stage) {
        var graph = JSON.valueToTree(Map.of("schemaVersion", "file-parse-tool-flow/v1", "body", Map.of("type", "TOOL", "id", "inspect",
                "tool", Map.of("code", "expression.eval", "version", "1"),
                "inputs", Map.of("value", Map.of("type", "EVAL", "definition", Map.of("providerCode", "AVIATOR", "providerContractVersion", "1", "dialectVersion", "SAFE_V1", "source", "input.allowed"),
                        "resultType", "BOOLEAN", "inputs", Map.of("allowed", Map.of("type", "CONSTANT", "value", true)))), "parameters", Map.of(), "retry", Map.of("maxAttempts", 1))));
        return stage(stage, "flow." + stage.name().toLowerCase(java.util.Locale.ROOT).replace('_', '-'), Map.of("flow", graph));
    }

    private static FileParseProfileDefinition.StageDefinition projectionStage(FileParseStageCode stage, Map<String, Object> parameters) {
        String suffix = stage.name().toLowerCase(java.util.Locale.ROOT);
        var graph = JSON.valueToTree(Map.of("schemaVersion", "file-parse-tool-flow/v1", "body", Map.of("type", "TOOL", "id", "transform",
                "tool", Map.of("code", "builtin." + suffix, "version", "1"),
                "inputs", Map.of("projection", Map.of("type", "REFERENCE", "from", "STAGE_INPUT", "pointer", "/projection")),
                "parameters", parameters, "retry", Map.of("maxAttempts", 1))));
        return stage(stage, "flow." + suffix, Map.of("flow", graph));
    }

    private static List<FileParseProfileDefinition.StageDefinition> leaf(String collection, String name, String amount) {
        return List.of(stage(FileParseStageCode.INPUT_VALIDATE, "builtin.input-validate", Map.of()),
                stage(FileParseStageCode.PREPROCESS, "builtin.document-preprocess", Map.of("groupingMode", "PER_REQUEST")),
                stage(FileParseStageCode.EXTRACT, "live.native-retry", Map.of()),
                stage(FileParseStageCode.CLEAN, "builtin.clean", Map.of("rules", Map.of("version", "1", "trim", true))),
                stage(FileParseStageCode.MAP, "builtin.map", Map.of("rules", Map.of("version", "1", "fields", List.of(
                        Map.of("source", "/fields/name", "target", "/" + name, "type", "string"),
                        Map.of("source", "/fields/value", "target", "/" + amount, "type", "decimal", "factor", "100"))))),
                stage(FileParseStageCode.AGGREGATE, "builtin.aggregate", Map.of("rules", Map.of("version", "1", "arrayPolicy", "APPEND", "collectAt", "/" + collection))),
                stage(FileParseStageCode.BUSINESS_VALIDATE, "business-handler.validate", Map.of()),
                stage(FileParseStageCode.BUILD_CANDIDATE, "builtin.build-candidate", Map.of()));
    }
    private static List<FileParseProfileDefinition.StageDefinition> entry() {
        return List.of(stage(FileParseStageCode.INPUT_VALIDATE, "builtin.input-validate", Map.of()),
                stage(FileParseStageCode.PREPROCESS, "builtin.document-preprocess", Map.of("groupingMode", "PER_REQUEST")),
                stage(FileParseStageCode.INITIALIZE, "builtin.initialize", Map.of()),
                stage(FileParseStageCode.PREPARSE, "builtin.native-preparse", Map.of("rules", List.of(
                        Map.of("contains", "alpha", "documentType", "alpha", "confidence", 1),
                        Map.of("contains", "beta", "documentType", "beta", "confidence", 1)))),
                stage(FileParseStageCode.ROUTE, "document.route", Map.of("routes", List.of(route("alpha"), route("beta")))),
                stage(FileParseStageCode.EXTRACT, "document.routed-extract", Map.of()), stage(FileParseStageCode.CLEAN, "builtin.clean", Map.of()),
                stage(FileParseStageCode.MAP, "builtin.map", Map.of()), stage(FileParseStageCode.AGGREGATE, "builtin.aggregate", Map.of()),
                stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", Map.of()),
                stage(FileParseStageCode.BUSINESS_VALIDATE, "business-handler.validate", Map.of()),
                stage(FileParseStageCode.BUILD_CANDIDATE, "builtin.build-candidate", Map.of()));
    }
    private static Map<String, Object> route(String type) {
        return Map.of("routeCode", type, "when", Map.of("pointer", "/probe/documentType", "equals", type),
                "profileCode", "native-" + type, "profileVersionNo", 1, "granularity", "PAGE", "minimumConfidence", 0.8);
    }
    private static FileParseProfileDefinition.StageDefinition stage(FileParseStageCode code, String processor, Map<String, Object> params) {
        return new FileParseProfileDefinition.StageDefinition(code, processor, code == FileParseStageCode.BUSINESS_MATCH ? "2" : "1", "local-only-v1", 1, false, params);
    }
    private static JsonNode schema(String collection, String name, String amount) {
        var schema = JSON.createObjectNode().put("type", "object"); schema.putArray("required").add(collection);
        var item = schema.putObject("properties").putObject(collection).put("type", "array").putObject("items").put("type", "object");
        item.putArray("required").add(name).add(amount);
        var fields = item.putObject("properties"); fields.putObject(name).put("type", "string"); fields.putObject(amount).put("type", "number");
        return schema;
    }
    private record ContentBlock(String text, int x, int y, int width, int height) { }
    private static byte[] contentOcrResponse(String scenario, String provider) {
        List<ContentBlock> blocks = List.of(new ContentBlock("SectionA", 2, 2, 16, 6), new ContentBlock("Label", 2, 15, 18, 10),
                new ContentBlock("Wrong value", 25, 15, 23, 10), new ContentBlock("SectionB", 2, 50, 16, 10),
                new ContentBlock("Label", 2, 65, 18, 10), new ContentBlock("Synthetic value", 25, 65, 23, 10));
        if (provider.equals("local") && scenario.equals("missing-file")) blocks = List.of();
        if (provider.equals("local") && scenario.equals("normal-url")) blocks = blocks.subList(4, 6);
        Object response = provider.equals("huawei")
                ? Map.of("result", Map.of("words_block_count", blocks.size(), "words_block_list", blocks.stream().map(b -> Map.of(
                        "words", b.text(), "confidence", .99, "location", List.of(List.of(b.x(), b.y()), List.of(b.x() + b.width(), b.y()),
                                List.of(b.x() + b.width(), b.y() + b.height()), List.of(b.x(), b.y() + b.height())))).toList()))
                : Map.of("code", 200, "data", Map.of("raw_out", blocks.stream().map(b -> List.of(
                        List.of(b.x() + b.width() / 2.0, b.y() + b.height() / 2.0, b.width(), b.height(), 0), b.text(), .99)).toList()));
        return JSON.writeValueAsBytes(response);
    }
    private static URI remoteUrl(String path) { return URI.create("http://127.0.0.1:" + REMOTE.getAddress().getPort() + path); }
    private static HttpServer remote() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                int status = 200; byte[] body = new byte[0];
                try {
                    String path = exchange.getRequestURI().getPath();
                    if(path.equals("/tool-v1")) {
                        var outer=JSON.readTree(exchange.getRequestBody().readAllBytes());
                        var process=new ProcessBuilder("python3","-c",TOOL_SDK_PROGRAM);
                        process.environment().put("PYTHONPATH",toolSdkDirectory().toString());
                        var running=process.start();
                        try(var input=running.getOutputStream()) {input.write(JSON.writeValueAsBytes(outer.path("input")));}
                        assertThat(running.waitFor(20,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                        assertThat(running.exitValue()).as("controlled Tool SDK subprocess exit: %s",new String(running.getErrorStream().readAllBytes(),StandardCharsets.UTF_8)).isZero();
                        var completion=JSON.readTree(running.getInputStream().readAllBytes());
                        body=JSON.writeValueAsBytes(Map.of("schemaVersion","v1","functionCode",outer.path("functionCode").asText(),
                            "invocationCode",outer.path("invocationCode").asText(),"executionStatus","COMPLETED","runtimeRequestId","controlled-tool-sdk","output",completion));
                        var result=(tools.jackson.databind.node.ObjectNode)JSON.readTree(body);result.putNull("error");body=JSON.writeValueAsBytes(result);
                        exchange.getResponseHeaders().set("Content-Type","application/json");
                    } else if(path.equals("/ai/v1/chat/completions")) {
                        assertThat(exchange.getRequestHeaders().getFirst("Authorization")).isEqualTo("Bearer " + AI_FIXTURE_KEY);
                        var input=JSON.readTree(exchange.getRequestBody().readAllBytes());
                        assertThat(input.path("model").asText()).isEqualTo("controlled-vision");
                        assertThat(input.at("/messages/1/content/1/image_url/url").asText()).startsWith("data:image/png;base64,");
                        var encoded=input.at("/messages/1/content/1/image_url/url").asText();
                        var media=ImageIO.read(new java.io.ByteArrayInputStream(java.util.Base64.getDecoder().decode(encoded.substring(encoded.indexOf(',')+1))));
                        assertThat(media).isNotNull();AI_IMAGE_WIDTHS.add(media.getWidth());
                        body=JSON.writeValueAsBytes(Map.of("id","controlled-native-ai", "choices",List.of(Map.of("finish_reason","stop","message",Map.of("role","assistant","content","{\"fields\":{\"value\":\" Synthetic AI \"}}"))),
                                "usage",Map.of("prompt_tokens",32,"completion_tokens",16)));
                    } else if (path.equals("/callback")) {
                        String payload = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                        String event = exchange.getRequestHeaders().getFirst("X-File-Parse-Event-Id");
                        String timestamp = exchange.getRequestHeaders().getFirst("X-File-Parse-Timestamp");
                        Mac mac = Mac.getInstance("HmacSHA256"); mac.init(new SecretKeySpec(SIGNING_KEY, "HmacSHA256"));
                        assertThat(exchange.getRequestHeaders().getFirst("X-File-Parse-Signature")).isEqualTo("sha256="
                                + HexFormat.of().formatHex(mac.doFinal((timestamp + "." + payload).getBytes(StandardCharsets.UTF_8))));
                        assertThat(event).isNotBlank();
                        JsonNode decoded = JSON.readTree(payload);
                        assertThat(decoded.path("eventId").asText()).isEqualTo(event);
                        assertThat(decoded.path("tenantId").asText()).isEqualTo("1");
                        assertThat(decoded.path("sourceAppId").asText()).isEqualTo("1");
                        JsonNode previous = CALLBACKS.putIfAbsent(event, decoded);
                        if (previous != null) assertThat(decoded).isEqualTo(previous);
                        status = DELIVERIES.computeIfAbsent(event, ignored -> new AtomicInteger()).incrementAndGet() == 1 ? 503 : 204;
                    } else if (path.startsWith("/v2/") || path.equals("/native-local")) {
                        String provider = path.startsWith("/v2/") ? "huawei" : "local";
                        boolean p1 = path.endsWith("/general-text") || provider.equals("local")
                                && exchange.getRequestHeaders().getFirst("Content-Type").startsWith("application/x-www-form-urlencoded");
                        byte[] source;
                        if (provider.equals("huawei")) {
                            assertThat(path).isEqualTo("/v2/synthetic-project/ocr/" + (p1 ? "general-text" : "bank-receipt"));
                            assertThat(exchange.getRequestHeaders().getFirst("Authorization")).startsWith("SDK-HMAC-SHA256 Access=synthetic-ak,");
                            URI url = URI.create(JSON.readTree(exchange.getRequestBody().readAllBytes()).path("url").asText());
                            assertThat(url.getHost()).isEqualTo("127.0.0.1");
                            assertThat(url.getPort()).isEqualTo(MINIO.getMappedPort(9000));
                            var download = HttpClient.newHttpClient().send(HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(5)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
                            assertThat(download.statusCode()).isEqualTo(200); source = download.body();
                        } else {
                            assertThat(exchange.getRequestHeaders().getFirst("Authorization")).isEqualTo("synthetic-native-local");
                            String type = exchange.getRequestHeaders().getFirst("Content-Type");
                            if (p1) {
                                assertThat(type).isEqualTo("application/x-www-form-urlencoded");
                                String form = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                                assertThat(form).endsWith("&compress=0").doesNotContain(URL_TOKEN);
                                source = java.util.Base64.getDecoder().decode(java.net.URLDecoder.decode(form.substring(4, form.indexOf('&')), StandardCharsets.UTF_8));
                            } else {
                            assertThat(type).startsWith("multipart/form-data; boundary=");
                            String boundary = type.substring(type.indexOf("boundary=") + 9);
                            String multipart = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1);
                            String header = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"compress\"\r\n\r\n0\r\n--" + boundary
                                    + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"input.png\"\r\nContent-Type: image/png\r\n\r\n";
                            String tail = "\r\n--" + boundary + "--\r\n";
                            assertThat(multipart).startsWith(header).endsWith(tail).doesNotContain(URL_TOKEN, "dz_gs_id");
                            source = multipart.substring(header.length(), multipart.length() - tail.length()).getBytes(StandardCharsets.ISO_8859_1);
                            }
                        }
                        if (CONTENT_SCENARIO.get() != null) {
                            assertThat(ImageIO.read(new ByteArrayInputStream(source)).getWidth()).isEqualTo(50);
                            String scenario = CONTENT_SCENARIO.get();
                            int attempt = CONTENT_CALLS.computeIfAbsent(scenario + ":" + provider, ignored -> new AtomicInteger()).incrementAndGet();
                            if (scenario.equals("missing-file") && provider.equals("huawei") && attempt == 1) {
                                status = 503; body = "{}".getBytes(StandardCharsets.UTF_8);
                            } else body = contentOcrResponse(scenario, provider);
                        } else if (QUALITY_ACTIVE.get()) {
                            var decoded = ImageIO.read(new ByteArrayInputStream(source));
                            assertThat(decoded.getWidth()).isEqualTo(35);
                            assertThat(decoded.getHeight()).isEqualTo(100);
                            int pixel = decoded.getRGB(decoded.getWidth() / 2, decoded.getHeight() / 2);
                            boolean badRoot = ((pixel >>> 16) & 255) > (pixel & 255);
                            String color = badRoot ? "bad" : "good";
                            int attempt = QUALITY_CALLS.computeIfAbsent(QUALITY_SCENARIO.get() + ":" + provider + ":" + color,
                                    ignored -> new AtomicInteger()).incrementAndGet();
                            if (provider.equals("huawei") && attempt == 1) {
                                assertThat(badRoot).isTrue();
                                QUALITY_REPAIR_STARTED.get().countDown();
                                assertThat(QUALITY_REPAIR_RELEASE.get().await(4, TimeUnit.SECONDS)).isTrue();
                                status = 503; body = "{}".getBytes(StandardCharsets.UTF_8);
                            } else {
                                String value = provider.equals("huawei") ? " 10 " : badRoot ? " invalid " : " 20 ";
                                body = (provider.equals("huawei")
                                        ? JSON.writeValueAsString(Map.of("result", Map.of("words_block_count", 1, "words_block_list", List.of(
                                                Map.of("words", value, "confidence", .99, "location", List.of(List.of(2, 10), List.of(30, 10), List.of(30, 20), List.of(2, 20)))))))
                                        : JSON.writeValueAsString(Map.of("code", 200, "data", Map.of("raw_out", List.of(
                                                List.of(List.of(16, 15, 28, 10, 0), value, .99)))))).getBytes(StandardCharsets.UTF_8);
                            }
                        } else {
                        assertThat(ImageIO.read(new ByteArrayInputStream(source)).getWidth()).isEqualTo(p1 ? 50 : 100);
                        int nativeAttempt = NATIVE_CALLS.computeIfAbsent(p1 ? "p1-" + provider : provider, ignored -> new AtomicInteger()).incrementAndGet();
                        if (p1 && provider.equals("huawei") && nativeAttempt == 2) { status = 503; body = "{}".getBytes(StandardCharsets.UTF_8); }
                        else if (p1) {
                            body = (provider.equals("huawei") ? """
                                    {"result":{"words_block_count":2,"words_block_list":[
                                    {"words":"Label","confidence":0.98,"location":[[2,10],[20,10],[20,20],[2,20]]},
                                    {"words":"Synthetic value","confidence":0.99,"location":[[25,10],[48,10],[48,20],[25,20]]}]}}
                                    """ : "{\"code\":200,\"data\":{\"raw_out\":[[[11,15,18,10,0],\"Label\",0.98],[[36,15,22,10,0],\"Synthetic value\",0.99]]}}")
                                    .getBytes(StandardCharsets.UTF_8);
                        }
                        else if (NATIVE_FAIL_ONCE.remove(provider)) { status = 503; body = "{}".getBytes(StandardCharsets.UTF_8); }
                        else body = (provider.equals("huawei") ? """
                                {"result":{"bank_receipt_count":2,"bank_receipt_list":[
                                {"bank_receipt_location":[[10,10],[40,10],[40,30],[10,30]],"kv_pair_list":[{"key":"amount","value":1234567890123456.7890123}]},
                                {"kv_pair_list":[{"key":"currency","value":"SYN"}]}]}}
                                """ : "{\"code\":200,\"data\":{\"raw_out\":[[[25,20,30,20,0],\"synthetic-native\",0.98]]}}")
                                .getBytes(StandardCharsets.UTF_8);
                        }
                        exchange.getResponseHeaders().set("Content-Type", "application/json");
                    } else if (path.equals("/quality-source.png")) {
                        assertThat(exchange.getRequestURI().getRawQuery()).isEqualTo("name=quality%2Bpage&token=" + URL_TOKEN);
                        QUALITY_DOWNLOADS.incrementAndGet();
                        if (QUALITY_URL_EXPIRED.get()) status = 403;
                        else { body = QUALITY_IMAGE; exchange.getResponseHeaders().set("Content-Type", "image/png"); }
                    } else if (path.startsWith("/native-source/")) {
                        assertThat(exchange.getRequestURI().getRawQuery()).isEqualTo("token=" + URL_TOKEN);
                        body = IMAGE; exchange.getResponseHeaders().set("Content-Type", "image/png");
                    } else {
                        DOWNLOADS.incrementAndGet();
                        if (path.equals("/signed.json") && (URL_EXPIRED.get()
                                || !("name=a%2Bb&token=" + URL_TOKEN).equals(exchange.getRequestURI().getRawQuery()))) status = 403;
                        String type = path.equals("/plain.json") ? "beta" : path.equals("/unknown.json") ? "unknown" : "alpha";
                        body = JSON.writeValueAsBytes(Map.of("type", type, "name", " URL " + type + " ", "value", "3.75"));
                        exchange.getResponseHeaders().set("Content-Type", "application/json");
                    }
                } catch (Throwable failure) { CALLBACK_FAILURE.compareAndSet(null, failure); status = 500; }
                exchange.sendResponseHeaders(status, status == 204 ? -1 : body.length);
                if (status != 204) exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
            server.start(); return server;
        } catch (Exception failure) { throw new IllegalStateException(failure); }
    }

    private static byte[] qualityImage() {
        try (var output = new ByteArrayOutputStream()) {
            var image = new BufferedImage(100, 100, BufferedImage.TYPE_INT_RGB);
            var graphics = image.createGraphics();
            graphics.setColor(java.awt.Color.WHITE); graphics.fillRect(0, 0, 100, 100);
            graphics.setColor(java.awt.Color.RED); graphics.fillRect(5, 10, 35, 80);
            graphics.setColor(java.awt.Color.BLUE); graphics.fillRect(60, 10, 35, 80);
            graphics.dispose(); ImageIO.write(image, "png", output);
            return output.toByteArray();
        } catch (Exception failure) { throw new IllegalStateException(failure); }
    }

    private static byte[] image() {
        try (var output = new ByteArrayOutputStream()) {
            ImageIO.write(new BufferedImage(100, 100, BufferedImage.TYPE_INT_RGB), "png", output);
            return output.toByteArray();
        } catch (Exception failure) { throw new IllegalStateException(failure); }
    }

    @Autowired FixtureClock contextClock;
    static final class FixtureClock extends Clock {
        private final java.util.concurrent.atomic.AtomicReference<Duration> offset=new java.util.concurrent.atomic.AtomicReference<>(Duration.ZERO);
        public java.time.ZoneId getZone() {return java.time.ZoneOffset.UTC;}
        public Clock withZone(java.time.ZoneId zone) {if(zone.equals(getZone()))return this;return Clock.offset(Clock.system(zone),offset.get());}
        public java.time.Instant instant() {return java.time.Instant.now().plus(offset.get());}
        void advance(Duration amount) {offset.updateAndGet(previous->previous.plus(amount));}
    }

    private static final String TOOL_SDK_PROGRAM="""
        import json,sys
        from saasforge_file_parse_tool import Invocation
        invocation=Invocation.from_json(sys.stdin.read())
        # Actual bound File bytes pass through the SDK's size/SHA checks.
        invocation.download(0)
        statement=invocation.upload("evidence",b'{"observed":true}',"application/json")
        print(invocation.complete({"observed":True},[statement]))
        """;
    private static java.nio.file.Path toolSdkDirectory() {
        var root=java.nio.file.Path.of("").toAbsolutePath();
        while(root!=null && !java.nio.file.Files.isDirectory(root.resolve("functions/file-parse-tool-sdk/src")))root=root.getParent();
        if(root==null)throw new IllegalStateException("controlled Tool SDK source is missing");return root.resolve("functions/file-parse-tool-sdk/src");
    }
    static final class RemoteArtifactTool implements io.saasforge.fileparsing.port.toolflow.FileParseRemoteTool {
        private final io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor descriptor;
        RemoteArtifactTool() {
            var input=io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas.object(Map.of("group",io.saasforge.fileparsing.core.toolflow.schema.FileParseProjectionFrameSchema.projection()),Set.of("group"));
            var profile=io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas.object(Map.of("code",io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas.string(128),"version",io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas.string(128),"targetCode",io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas.string(128)),Set.of("code","version","targetCode"));
            var parameters=io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas.object(Map.of("executionProfile",profile),Set.of("executionProfile"));
            var output=io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas.object(Map.of("artifact",io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas.artifact()),Set.of("artifact"));
            descriptor=new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor("fixture.remote-artifact","1",io.saasforge.fileparsing.core.transform.FileParseImplementationDigests.of(RemoteArtifactTool.class),
                Set.of(FileParseStageCode.PREPARSE),Set.of(FileParseExecutionTarget.IN_PROCESS),input,parameters,output,io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.EffectClass.EXTERNAL_CALL,
                io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.ResourceLimits.defaults(),Set.of(),io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.ReplayContract.NATIVE_FACT_VERIFY,Set.of(),Set.of(FileParseArtifactRole.EVIDENCE),"native-tool-sdk-fixture/v1",
                new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.RetryContract(Set.of(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.FailureKind.TEMPORARY),2,true,true),Set.of(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant.REMOTE_TOOL,io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant.PREPROCESS,io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant.ARTIFACT_READ,io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant.ARTIFACT_WRITE));
        }
        public io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor descriptor() {return descriptor;}
        public io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution.Producer producer() {return io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution.Producer.MANAGED_FUNCTION;}
        public io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult project(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput input,io.saasforge.fileparsing.core.toolflow.remote.FileParseToolCompletion completion,Map<String,io.saasforge.fileparsing.core.toolflow.proof.AcceptedArtifactRef> files) {
            assertThat(completion.result().value().path("observed").asBoolean()).isTrue();var actual=files.get("evidence");
            return new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult(JSON.valueToTree(Map.of("artifact",Map.of("artifactId",actual.artifactId().toString(),"checksumSha256",actual.checksumSha256()))),List.of(actual.artifactId()),List.of(),null);
        }
    }
    static final class ToolFunctionProvider implements io.saasforge.fileparsing.port.toolflow.FileParseToolFunctionDefinitionProvider {
        public List<io.saasforge.managedfunction.application.FunctionDefinition> definitions() {
            return List.of(new io.saasforge.managedfunction.application.FunctionDefinition("tool.native-fixture",Set.of(io.saasforge.managedfunction.domain.InvocationMode.SYNC),Set.of(io.saasforge.managedfunction.domain.ManagedFunctionTransport.DIRECT_HTTP),Duration.ofSeconds(60),1048576,1048576,
                value->"file-parse-tool/v1".equals(value.get("contractVersion")),value->"file-parse-tool/v1".equals(value.get("contractVersion"))));
        }
        public io.saasforge.expression.model.ExpressionImplementationManifest implementation() {
            try {
                return new io.saasforge.expression.model.ExpressionImplementationManifest(Map.of("function-provider","sha256:"+io.saasforge.fileparsing.core.transform.FileParseImplementationDigests.of(ToolFunctionProvider.class)),
                    Map.of("function-program","sha256:"+io.saasforge.common.crypto.Sha256Digests.bytes(TOOL_SDK_PROGRAM.getBytes(StandardCharsets.UTF_8)),
                        "python-sdk","sha256:"+io.saasforge.common.crypto.Sha256Digests.bytes(java.nio.file.Files.readAllBytes(toolSdkDirectory().resolve("saasforge_file_parse_tool/__init__.py")))),Map.of());
            } catch(java.io.IOException failure) {throw new IllegalStateException("Controlled Tool SDK artifact missing",failure);}
        }
    }

    static final class RetryExtractor implements FileParseStageProcessor {
        private final NativeDocumentExtractProcessor delegate;
        final Map<String, AtomicInteger> attempts = new ConcurrentHashMap<>();
        private final AtomicInteger seenUnits = new AtomicInteger();
        private final AtomicReference<String> failedUnit = new AtomicReference<>();
        RetryExtractor(NativeDocumentExtractProcessor delegate) { this.delegate = delegate; }
        @Override public FileParseProcessorDescriptor descriptor() {
            return FileParseProcessorDescriptor.builder("live.native-retry", "1", FileParseStageCode.EXTRACT)
                    .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS)).inputRoles(Set.of(FileParseArtifactRole.NATIVE_TEXT))
                    .outputRoles(Set.of(FileParseArtifactRole.EXTRACTED_JSON)).build();
        }
        @Override public long maximumInputBytes() { return delegate.maximumInputBytes(); }
        @Override public long maximumOutputBytes() { return delegate.maximumOutputBytes(); }
        @Override public FileParseProcessorResult execute(FileParseProcessorContext context) {
            String key = context.requestId() + ":" + context.safeInputs().get("executionUnitCode");
            int attempt = attempts.computeIfAbsent(key, ignored -> {
                if (seenUnits.incrementAndGet() == 2) failedUnit.set(key);
                return new AtomicInteger();
            }).incrementAndGet();
            if (key.equals(failedUnit.get()) && attempt == 1) throw new FileParseStageExecutionException("synthetic second-page transient failure", true);
            return delegate.execute(context);
        }
    }
    @RestController
    @RequirePrincipal(PrincipalType.SYS_USER)
    @AllowAuthenticationMethods(AuthenticationMethod.BEARER)
    static class BusinessController {
        private final FileParseBusinessSubmissionService submissions;
        BusinessController(FileParseBusinessSubmissionService submissions) { this.submissions = submissions; }
        @PostMapping("/api/v1/live-general/submit")
        @RequirePermission(permissionCode = "file-parsing:request:submit", resourceCode = "file-parsing:request", scope = DataScopeType.ALL)
        public WebResponse<?> submit(@RequestBody Submit body) {
            List<SubmitFileParseInputItemCommand> inputs = new ArrayList<>();
            for (Input input : body.inputs()) inputs.add(new SubmitFileParseInputItemCommand(input.fileCode(), input.fileCode(),
                    input.filename(), input.contentType() == null ? "application/json" : input.contentType(), input.sizeBytes(), input.checksumSha256(), inputs.size(), FileParseInputSourceKind.BOUND_FILE));
            return WebResponse.success(submissions.submit(new SubmitBusinessFileParseCommand(SecurityContextHolder.requireContext(),
                    body.profileCode() == null ? "native-entry" : body.profileCode(), inputs, new FileParseBusinessReference(BIZ, "batch-1"), body.key())));
        }
        record Submit(List<Input> inputs, String key, String profileCode) { }
        record Input(String fileCode, String filename, Long sizeBytes, String checksumSha256, String contentType) { }
    }
    @TestConfiguration(proxyBeanMethods = false)
    static class FixtureConfiguration {
        @Bean @org.springframework.context.annotation.Primary FixtureClock fixtureClock() {return new FixtureClock();}
        @Bean RemoteArtifactTool remoteArtifactTool() {return new RemoteArtifactTool();}
        @Bean ToolFunctionProvider toolFunctionProvider() {return new ToolFunctionProvider();}
        @Bean io.saasforge.managedfunction.application.ManagedFunctionRouteSource toolFixtureRoutes() {
            return new io.saasforge.managedfunction.application.ManagedFunctionRouteSource() {
                public List<io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot> targetSnapshots(long app,String code) {
                    return app==1L && code.equals("tool.native-fixture")?List.of(new io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot("native-http",io.saasforge.managedfunction.domain.ManagedFunctionPlatform.GENERIC,
                        io.saasforge.managedfunction.domain.ManagedFunctionTransport.DIRECT_HTTP,io.saasforge.managedfunction.domain.InvocationMode.SYNC,1,true,null,null,null,null,remoteUrl("/tool-v1"),
                        io.saasforge.managedfunction.application.ManagedFunctionSessionRouting.none(),Duration.ofSeconds(60),"remote-1")):List.of();
                }
                public java.util.Optional<io.saasforge.managedfunction.application.ManagedFunctionRouteView> find(long app,String code) {return java.util.Optional.empty();}
                public List<io.saasforge.managedfunction.application.ManagedFunctionRouteView> list(long app) {return List.of();}
            };
        }
        @Bean Declarables liveTopology() {
            var declarations = new ArrayList<org.springframework.amqp.core.Declarable>();
            for (String channel : List.of("domain-event", "async-job")) {
                var exchange = new DirectExchange("live-" + channel); var queue = new Queue("live-" + channel);
                declarations.add(exchange); declarations.add(queue); declarations.add(BindingBuilder.bind(queue).to(exchange).with(channel));
            }
            return new Declarables(declarations);
        }
        @Bean FileParseUrlDownloader liveUrlDownloader() {
            // Only this isolated test application permits its controlled loopback server; production policy stays unchanged.
            return new HttpFileParseUrlDownloader(new HttpFileParseUrlDownloader.Policy(Set.of("127.0.0.1"), 1024 * 1024, Duration.ofSeconds(5), 0, true));
        }
        @Bean FlywayMigrationStrategy fileParseDeliveryLegacyFixture() {
            return flyway -> FileParseDeliveryAdoptionFixture.migrateLegacy(flyway,
                    new FileParseDeliveryAdoptionFactory.LegacySubscription(1L, 1L, "live", remoteUrl("/callback"),
                            "test:live", Set.of(FileParseCompletionFact.Kind.values()), true), SIGNING_KEY, Map.of(
                                    "AI_ENABLED", "true", "AI_PROVIDER", "controlled-ai",
                                    "AI_OPENAI_COMPATIBLE_BASE_URL", remoteUrl("/ai/v1").toString(),
                                    "AI_OPENAI_COMPATIBLE_API_KEY", AI_FIXTURE_KEY));
        }
        @Bean io.saasforge.ocr.application.OcrExecutionProfileRegistry p1ExecutionProfiles() {
            return new io.saasforge.ocr.application.OcrExecutionProfileRegistry(List.of(
                    new io.saasforge.ocr.application.OcrExecutionProfileRegistry.RegisteredProfile(1L, "p1-text", "local-1", "local", Map.of("protocol", "BASE64_FORM"), true),
                    new io.saasforge.ocr.application.OcrExecutionProfileRegistry.RegisteredProfile(1L, "p1-text", "huawei-1", "huawei", Map.of("operation", "GENERAL_TEXT"), true),
                    new io.saasforge.ocr.application.OcrExecutionProfileRegistry.RegisteredProfile(2L, "p1-text", "huawei-1", "local", Map.of("protocol", "MULTIPART"), true)));
        }
        @Bean FileParseBusinessHandler liveQuality(JdbcTemplate jdbc, Clock clock) { return handler("live.quality", jdbc, clock); }
        @Bean FileParseBusinessHandler liveP1(JdbcTemplate jdbc, Clock clock) { return handler("live.p1", jdbc, clock); }
        @Bean FileParseStageProcessor p1Probe() {
            // The PNG routing fixture supplies classification at its extension boundary; no AI accuracy is claimed.
            return new FileParseStageProcessor() {
                @Override public FileParseProcessorDescriptor descriptor() {
                    return FileParseProcessorDescriptor.builder("live.p1-probe", "1", FileParseStageCode.PREPARSE)
                            .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                            .inputRoles(Set.of(FileParseArtifactRole.PREPROCESS_PAGE)).build();
                }
                @Override public long maximumInputBytes() { return 1024 * 1024; }
                @Override public long maximumOutputBytes() { return 1024 * 1024; }
                @Override public FileParseProcessorResult execute(FileParseProcessorContext context) {
                    assertThat(context.stageCode()).isEqualTo(FileParseStageCode.PREPARSE);
                    var workspace = context.requireWorkspace();
                    assertThat(workspace.request().tenantId()).isEqualTo(context.tenantId());
                    assertThat(workspace.request().sourceAppId()).isEqualTo(context.sourceAppId());
                    assertThat(workspace.request().requestId()).isEqualTo(context.requestId());
                    assertThat(workspace.groups()).isNotEmpty();
                    var probes = new java.util.LinkedHashMap<String, Object>();
                    for (var group : workspace.groups()) {
                        assertThat(group.state()).isEqualTo(io.saasforge.fileparsing.core.workspace.FileParseGroupState.CONFIRMED);
                        probes.put(group.groupId().toString(), Map.of("documentType", "SYNTHETIC", "confidence", 1));
                    }
                    var output = new java.util.LinkedHashMap<String, Object>(context.safeInputs());
                    output.put("documentProbes", Map.copyOf(probes));
                    return FileParseProcessorResult.success(output);
                }
            };
        }
        @Bean RetryExtractor liveRetryExtractor(NativeDocumentExtractProcessor delegate) { return new RetryExtractor(delegate); }
        @Bean FileParseBusinessHandler liveEntry(JdbcTemplate jdbc, Clock clock) { return handler("live.entry", jdbc, clock); }
        @Bean FileParseBusinessHandler liveAlpha(JdbcTemplate jdbc, Clock clock) { return handler("live.alpha", jdbc, clock); }
        @Bean FileParseBusinessHandler liveBeta(JdbcTemplate jdbc, Clock clock) { return handler("live.beta", jdbc, clock); }
        @Bean FileParseBusinessHandler liveHuawei(JdbcTemplate jdbc, Clock clock) { return handler("live.huawei", jdbc, clock); }
        @Bean FileParseBusinessHandler liveLocal(JdbcTemplate jdbc, Clock clock) { return handler("live.local", jdbc, clock); }
        private static FileParseBusinessHandler handler(String code, JdbcTemplate jdbc, Clock clock) {
            return new FileParseBusinessHandler() {
                @Override public String handlerCode() { return code; }
                @Override public void requireAccess(FileParseBusinessContext ctx, FileParseBusinessReference ref, FileParseBusinessAction action) {
                    if (!BIZ.equals(ref.bizType()) || ctx.appId() != 1L || ctx.tenantId() != 1L || ctx.principalId() != 1L)
                        throw new IllegalArgumentException("fixture business access denied");
                }
                @Override public FileParseBusinessReadScope resolveReadScope(FileParseBusinessContext ctx, FileParseBusinessAction action, FileParseBusinessReadCriteria criteria) { return FileParseBusinessReadScope.all(); }
                @Override public FileParseSubmissionAuthorization authorizeSubmission(FileParseBusinessContext ctx, FileParseBusinessReference ref, String fileCode) {
                    requireAccess(ctx, ref, FileParseBusinessAction.OPERATE);
                    return new FileParseSubmissionAuthorization(fileCode, ref, new FileParseSourceBinding(BIZ, ref.bizId(), "INPUT"));
                }
                @Override public FileParseSourceBinding authorizeSourceImport(FileParseBusinessContext ctx, FileParseBusinessReference ref) {
                    requireAccess(ctx, ref, FileParseBusinessAction.OPERATE); return new FileParseSourceBinding(BIZ, ref.bizId(), "INPUT");
                }
                @Override public io.saasforge.fileparsing.core.quality.FileParseQualityAssessment assessQuality(FileParseBusinessContext ctx,
                        FileParseBusinessReference ref, io.saasforge.fileparsing.core.quality.FileParseQualityView view) {
                    if (!code.equals("live.quality")) return io.saasforge.fileparsing.core.quality.FileParseQualityAssessment.accepted();
                    requireAccess(ctx, ref, FileParseBusinessAction.OPERATE);
                    QUALITY_ASSESSMENTS.computeIfAbsent(view.candidate().identity().requestId(), ignored -> new AtomicInteger()).incrementAndGet();
                    var repairs = view.pending().stream().map(finding -> new io.saasforge.fileparsing.core.quality.FileParseQualityAssessment.Repair(
                            finding.unitCode(), "SYNTHETIC_VALUE_INVALID")).distinct().toList();
                    return repairs.isEmpty() ? io.saasforge.fileparsing.core.quality.FileParseQualityAssessment.accepted()
                            : new io.saasforge.fileparsing.core.quality.FileParseQualityAssessment(
                                    io.saasforge.fileparsing.core.quality.FileParseQualityAssessment.Decision.REPAIR_REQUIRED, repairs);
                }
                @Override public BusinessMatchResult match(FileParseBusinessContext ctx, FileParseBusinessReference ref, FileParseCandidateView candidate) { return BusinessMatchResult.matched(); }
                @Override public BusinessValidationResult validate(FileParseBusinessContext ctx, FileParseBusinessReference ref, FileParseCandidateView candidate) {
                    requireAccess(ctx, ref, FileParseBusinessAction.OPERATE);
                    if (code.equals("live.entry")) throw new IllegalStateException("target Profile Handler must validate routed candidates");
                    assertThat(candidate.identity().inputReferences()).isNotEmpty();
                    assertThat(candidate.identity().artifactReferences()).isNotEmpty();
                    return BusinessValidationResult.valid();
                }
                @Override public BusinessAdoptionResult adopt(FileParseBusinessContext ctx, FileParseBusinessReference ref, FileParseReviewedCandidate candidate) {
                    requireAccess(ctx, ref, FileParseBusinessAction.OPERATE);
                    jdbc.update("insert into live_business_adoption values(?,?,?,?, 'SYS_USER',?,?,cast(? as jsonb))", ctx.tenantId(), ctx.appId(),
                            candidate.identity().candidateItemId(), candidate.identity().requestId(), ctx.principalId(),
                            java.sql.Timestamp.from(clock.instant()), JSON.writeValueAsString(candidate.candidate()));
                    return new BusinessAdoptionResult(BIZ, ref.bizId(), "ADOPTED");
                }
            };
        }
    }
}
