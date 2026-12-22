package io.saasforge.app.ocr;

import com.sun.net.httpserver.HttpServer;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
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
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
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
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import java.io.IOException;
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

/** Real normal-source pipeline and public Golden APIs with owned HTTP/PG/File/broker fixtures. */
@SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.autoconfigure.exclude=io.saasforge.messaging.kafka.autoconfigure.KafkaMessagingAutoConfiguration,"
                        + "io.saasforge.messaging.rocketmq.autoconfigure.RocketMqMessagingAutoConfiguration,"
                        + "org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration",
                "saasforge.redis.enabled=false", "saasforge.ai.enabled=false", "saasforge.ocr.enabled=true",
                "saasforge.ocr.provider=huawei", "saasforge.ocr.request-timeout=5s",
                "saasforge.ocr.aliyun.access-key-id=", "saasforge.ocr.aliyun.access-key-secret=",
                "saasforge.ocr.tencent.secret-id=", "saasforge.ocr.tencent.secret-key=",
                "saasforge.ocr.volcengine.access-key-id=", "saasforge.ocr.volcengine.secret-access-key=",
                "saasforge.ocr.huawei.access-key-id=synthetic-ak", "saasforge.ocr.huawei.secret-access-key=synthetic-sk",
                "saasforge.ocr.huawei.project-id=synthetic-project", "saasforge.ocr.huawei.session-token=",
                "saasforge.ocr.huawei.text-operation=GENERAL_TEXT", "saasforge.ocr.local.protocol=BASE64_FORM",
                "saasforge.ocr.local.authorization=synthetic-native-local", "saasforge.ocr.local.source-allowed-hosts=127.0.0.1",
                "saasforge.ocr.local.allow-private-sources=true",
                "saasforge.sandbox.enabled=false", "saasforge.messaging.enabled=true",
                "saasforge.scheduled-task.bootstrap-enabled=true", "saasforge.scheduled-task.async-job-scanner.fixed-delay=1s",
                "saasforge.messaging.outbox.enabled=true", "saasforge.messaging.outbox.scan-interval=200ms",
                "saasforge.messaging.outbox.retry-delay=200ms", "saasforge.messaging.consumer.enabled=true",
                "saasforge.async-task.retry-delay=200ms",
                "saasforge.file.storage.provider=minio", "saasforge.file.storage.minio-region=us-east-1",
                "spring.main.keep-alive=false", "logging.file.name=/tmp/saasforge-task7-http-app.log"
        })
@Import({FileParseExtensibilityRecoveryDebugHttpTest.FixtureConfiguration.class, FileParseExtensibilityRecoveryDebugHttpTest.BusinessController.class})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class FileParseExtensibilityRecoveryDebugHttpTest {
    private static final String BIZ = "SYNTHETIC_DOCUMENT";
    private static final String CLIENT = "platform-admin-web";
    private static final String ORIGIN = "http://127.0.0.1:15173";
    private static final String PASSWORD = "Synthetic-" + UUID.randomUUID();
    private static final String SECRET = UUID.randomUUID().toString();
    private static final String URL_TOKEN = UUID.randomUUID().toString();
    private static final byte[] SIGNING_KEY = UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8);
    private static final JsonMapper JSON = new JsonMapper();
    private static final byte[] IMAGE = image();
    private static final AtomicInteger PARTIAL_CANCEL_CALLS = new AtomicInteger();
    private static final CountDownLatch CANCEL_CALL_STARTED = new CountDownLatch(1);
    private static final CountDownLatch CANCEL_CALL_RELEASE = new CountDownLatch(1);
    private static final AtomicBoolean REVOKED = new AtomicBoolean();
    private static final AtomicBoolean EXPIRED = new AtomicBoolean();
    private static final AtomicInteger DOWNLOADS = new AtomicInteger();
    private static final AtomicInteger CALLS = new AtomicInteger();
    private static final AtomicReference<String> SCENARIO = new AtomicReference<>("normal");
    private static final Map<String, AtomicInteger> HTTP_CALLS = new ConcurrentHashMap<>();
    private static final Map<String, AtomicInteger> PROVIDER_CALLS = new ConcurrentHashMap<>();
    private static final Map<String, AtomicInteger> DELIVERIES = new ConcurrentHashMap<>();
    private static final Map<String, JsonNode> CALLBACKS = new ConcurrentHashMap<>();
    private static final AtomicReference<Throwable> REMOTE_FAILURE = new AtomicReference<>();
    private static final HttpServer REMOTE = remote();
    private static final String MANAGED_OCR_HEADER = "Literal fixture " + java.util.UUID.randomUUID();
    private static final String REGION_PROFILE = "task7-region";
    private static final io.saasforge.testsupport.ControlledHttpsIdentity OCR_TLS =
            io.saasforge.testsupport.ControlledHttpsIdentity.create(List.of("fileparse-ocr.test"));
    private static final com.sun.net.httpserver.HttpsServer MANAGED_OCR = managedOcr();
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    @Container static final GenericContainer<?> MINIO = new GenericContainer<>(DockerImageName.parse(
            System.getProperty("saasforge.test.minio-image", "minio/minio:RELEASE.2025-09-07T16-13-09Z")))
            .withEnv("MINIO_ROOT_USER", "task7-fixture").withEnv("MINIO_ROOT_PASSWORD", SECRET)
            .withCommand("server", "/data").withExposedPorts(9000)
            .waitingFor(Wait.forHttp("/minio/health/ready").forPort(9000));
    @Container static final GenericContainer<?> RABBIT = new GenericContainer<>("rabbitmq:3.13-management-alpine")
            .withEnv("RABBITMQ_DEFAULT_USER", "task7").withEnv("RABBITMQ_DEFAULT_PASS", SECRET)
            .withExposedPorts(5672,15672).waitingFor(Wait.forLogMessage(".*Server startup complete.*", 1));
    @LocalServerPort int port;
    @Autowired org.springframework.context.ApplicationContext messagingContext;
    @Autowired JdbcTemplate jdbc;
    @Autowired io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry toolRegistry;
    @Autowired IamAuthenticationService authentication;
    @Autowired AppClientResolver clients;
    @Autowired FileParseProfileManagementApplicationService profiles;
    @Autowired FileParseCandidateItemRepository candidates;
    @Autowired io.saasforge.fileparsing.adapter.capability.DocumentLayoutExtractProcessor layoutProcessor;
    @Autowired FileParseExecutionUnitRepository units;
    @Autowired io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseStageReceiptMapper receiptMapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private String token;
    private final AtomicReference<Throwable> pipelineFailure = new AtomicReference<>();
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    io.saasforge.fileparsing.adapter.capability.DocumentRoutedExtractProcessor observedExtraction;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    io.saasforge.fileparsing.adapter.capability.BuiltinBuildCandidateProcessor observedBuild;

    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("saasforge.credential.keyring.active-version", () -> FileParseDeliveryAdoptionFixture.KEYRING_VERSION);
        registry.add("saasforge.credential.keyring.keys." + FileParseDeliveryAdoptionFixture.KEYRING_VERSION,
                () -> FileParseDeliveryAdoptionFixture.KEYRING_KEY);
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("saasforge.messaging.consumer.worker-group", () -> io.saasforge.app.messaging.RabbitPersistentMessagingFixture.WORKERS);
        registry.add("saasforge.file.storage.endpoint", () -> "http://127.0.0.1:" + MINIO.getMappedPort(9000));
        registry.add("saasforge.file.storage.bucket", () -> "task7-documents");
        registry.add("saasforge.file.storage.access-key", () -> "task7-fixture");
        registry.add("saasforge.file.storage.secret-key", () -> SECRET);
        registry.add("saasforge.ocr.huawei.endpoint", () -> remoteUrl("/").toString());
        registry.add("saasforge.ocr.local.endpoint", () -> remoteUrl("/ocr").toString());
        registry.add("saasforge.ocr.custom-http.auth-mode", () -> "AUTHENTICATED");
        registry.add("saasforge.ocr.custom-http.base-url", () -> managedOcrEndpoint().toString());
        registry.add("saasforge.ocr.custom-http.provider-id", () -> io.saasforge.app.credential.upgrade.HttpProviderAdoptionFixture.OCR_ID);
        registry.add("saasforge.bootstrap.admin.enabled", () -> true);
        registry.add("saasforge.bootstrap.admin.username", () -> "admin");
        registry.add("saasforge.bootstrap.admin.password", () -> PASSWORD);
        registry.add("saasforge.bootstrap.admin.execution-id", () -> "task7-synthetic");

    }
    @AfterAll static void closeRemote() {
        REMOTE.stop(0);
        MANAGED_OCR.stop(0);
        OCR_TLS.close();
    }

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier observedFlowProofs;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    io.saasforge.fileparsing.application.debug.FileParseDebugFlowCaseProgram observedGoldenProgram;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    io.saasforge.fileparsing.application.debug.FileParseDebugCompareService observedCompare;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    io.saasforge.fileparsing.port.FileParseResourceAdmission observedResourceAdmission;

    private SecurityContext loginAdmin() throws Exception {
        jdbc.update("update sys_app_client set allowed_origins=cast(? as jsonb) where client_code=?", JSON.writeValueAsString(List.of(ORIGIN)), CLIENT);
        JsonNode login = request("POST", "/api/v1/auth/login", Map.of("clientCode", CLIENT, "account", "admin", "password", PASSWORD), 200);
        token = login.path("accessToken").asText();
        return authentication.createSecurityContext(1L, 1L,
                clients.resolve(CLIENT, Set.of(RefreshClientType.ADMIN_WEB), ORIGIN).appContext())
                .withSessionId(Long.parseLong(login.path("sessionId").asText()));
    }

    @Order(2)
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void regionRetryReusesTheCompletedEmptyPageAndRetriesOnlyTheFailedPage(boolean confirmFailure) throws Exception {
        if (!confirmFailure) {
            // Simulate losing the owner write after the upstream 503 has returned. Expiry still cannot authorize replay.
            org.mockito.Mockito.doAnswer(call -> {
                var permit = call.<io.saasforge.fileparsing.application.scheduling.FileParseResourcePermit>getArgument(0);
                assertThat(permit.context().callIdentity()).startsWith("ocr-region:");
                assertThat(jdbc.update("""
                        update file_parse_resource_lease set state='EXPIRED' where id=? and lease_token=? and outcome_unknown
                        """, permit.leaseId(), permit.token())).isOne();
                return false;
            }).when(observedResourceAdmission).confirmOcrRetryableFailure(org.mockito.ArgumentMatchers.any(),
                    org.mockito.ArgumentMatchers.eq(1));
        }
        SecurityContext context = loginAdmin();
        var stages = documentStages("custom-http").stream().map(value -> value.stageCode() == FileParseStageCode.PREPROCESS
                ? stage(FileParseStageCode.PREPROCESS, value.processorCode(), value.processorVersion(),
                        Map.of("groupingMode", "PER_INPUT", "regions", Map.of("detectorCode", "ocr.layout-groups",
                                "emptyResultPolicy", "KEEP_PAGE", "options", Map.of("kind", "absent-group", "executionProfile", Map.of("code", REGION_PROFILE, "version", "1")))))
                : value).toList();
        String code = confirmFailure ? "task7-region-confirmed" : "task7-region-unconfirmed";
        publish(context, code, stages);
        io.saasforge.app.messaging.RabbitPersistentMessagingFixture.configure(messagingContext, context,
                RABBIT.getHost(), RABBIT.getMappedPort(5672), RABBIT.getMappedPort(15672), "task7", SECRET, "task7");
        PROVIDER_CALLS.remove("region-retry:custom-http:white");
        PROVIDER_CALLS.remove("region-retry:custom-http:black");
        SCENARIO.set("region-retry");
        try {
            long id = batch(code, code, List.of(upload(), upload(image(java.awt.Color.BLACK))));
            awaitStatus(id, confirmFailure ? "CANDIDATE_READY" : "FAILED");
            assertThat(REMOTE_FAILURE.get()).isNull();
            // The successful retry also has one separate final extraction per page.
            assertThat(PROVIDER_CALLS.get("region-retry:custom-http:white")).hasValue(confirmFailure ? 2 : 1);
            assertThat(PROVIDER_CALLS.get("region-retry:custom-http:black")).hasValue(confirmFailure ? 3 : 1);
            assertThat(jdbc.queryForList("""
                    select count(*) as calls, count(d.returned_at) as returned,
                        count(*) filter (where l.ocr_retry_attempt=d.attempt_no) as confirmed_retry
                    from http_provider_dispatch d
                    join file_parse_resource_lease l on l.id=d.owner_id and l.tenant_id=d.tenant_id and l.source_app_id=d.source_app_id
                    join file_parse_artifact a on a.artifact_id::text=split_part(l.call_identity,':',3)
                        and a.request_id=l.owner_id and a.tenant_id=l.tenant_id and a.source_app_id=l.source_app_id
                    where d.owner_kind='FILE_PARSE_RESOURCE' and l.owner_type='REQUEST' and l.call_identity like 'ocr-region:%'
                        and l.tenant_id=1 and l.source_app_id=1 and l.owner_id=?
                    group by a.artifact_id order by min(d.dispatched_at)
                    """, id)).containsExactly(Map.of("calls", 1L, "returned", 1L, "confirmed_retry", 0L),
                            confirmFailure ? Map.of("calls", 2L, "returned", 2L, "confirmed_retry", 1L)
                                    : Map.of("calls", 1L, "returned", 1L, "confirmed_retry", 0L));
            assertThat(jdbc.queryForObject("""
                    select count(*) from file_parse_stage_receipt where request_id=? and tenant_id=1 and source_app_id=1
                        and stage_code='PREPROCESS' and error_code='OCR_PROVIDER_UNAVAILABLE'
                    """, Long.class, id)).isOne();
        } finally {
            SCENARIO.set("normal");
        }
    }

    // This scenario checks delivery totals across the initially empty database.
    @Order(1)
    @Test
    void normalHttpSourcesAreReviewedAndDeliveredThenFeedIsolatedGoldenRuns() throws Exception {
        org.mockito.Mockito.doAnswer(call -> {
            try {return call.callRealMethod();}catch(Throwable failure) {
                if(Boolean.getBoolean("saasforge.test.debugMixedRecipeToolFlowOnly"))failure.printStackTrace();
                pipelineFailure.compareAndSet(null,failure);throw failure;
            }
        }).when(observedCompare).extract(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyMap());
        org.mockito.Mockito.doAnswer(call -> {
            try {return call.callRealMethod();}catch(Throwable failure) {pipelineFailure.compareAndSet(null,failure);throw failure;}
        }).when(observedGoldenProgram).start(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.doAnswer(call -> {
            try {return call.callRealMethod();}catch(Throwable failure) {pipelineFailure.compareAndSet(null,failure);throw failure;}
        }).when(observedGoldenProgram).finish(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.doAnswer(call -> {
            try {return call.callRealMethod();}catch(Throwable failure) {pipelineFailure.compareAndSet(null,failure);throw failure;}
        }).when(observedFlowProofs).prove(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.doAnswer(call -> {
            try {return call.callRealMethod();}catch(Throwable failure) {pipelineFailure.compareAndSet(null,failure);throw failure;}
        }).when(observedFlowProofs).verify(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.doAnswer(call -> {
            try { return call.callRealMethod(); }
            catch (Throwable failure) { pipelineFailure.set(failure); throw failure; }
        }).when(observedExtraction).execute(org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.doAnswer(call -> {
            try { return call.callRealMethod(); }
            catch (Throwable failure) { pipelineFailure.set(failure); throw failure; }
        }).when(observedBuild).execute(org.mockito.ArgumentMatchers.any());
        SecurityContext context = loginAdmin();
        io.saasforge.app.messaging.RabbitPersistentMessagingFixture.configure(messagingContext,context,
                RABBIT.getHost(),RABBIT.getMappedPort(5672),RABBIT.getMappedPort(15672),"task7",SECRET,"task7");
        // Immutable adoption action facts: trusted actor and explicit App/tenant, no physical FK.
        jdbc.execute("create table task7_adoption (tenant_id bigint not null, source_app_id bigint not null, candidate_id bigint primary key, request_id bigint not null, adopted_by bigint not null, adopted_at timestamptz not null, snapshot jsonb not null)");
        Long target = publish(context, "task7-layout");
        publishEntry(context,"task7-entry","task7-layout");
        JsonNode asset = upload();
        long fileRequest = request("POST", "/api/v1/task7/submit", Map.of("fileCode", asset.path("fileCode").asText(),
                "filename", asset.path("originalFilename").asText(), "sizeBytes", asset.path("sizeBytes").asLong(),
                "checksumSha256", asset.path("checksumSha256").asText(), "key", "file"), 200).path("requestId").asLong();
        awaitStatus(fileRequest, "CANDIDATE_READY");
        assertThat(CALLS).hasValue(1);
        assertThat(jdbc.queryForObject("select count(*) from task7_adoption", Long.class)).isZero();
        accept(fileRequest);
        Map<String,Object> source = Map.of("profileCode", "task7-entry", "bizType", BIZ, "bizId", "document-1",
                "idempotencyKey", "signed", "safeFilename", "external.png", "sourceUrl", remoteUrl("/source.png?token=" + URL_TOKEN).toString());
        long urlRequest = request("POST", "/api/v1/file-parsing/requests/from-url", source, 200).path("requestId").asLong();
        EXPIRED.set(true);
        awaitStatus(urlRequest, "CANDIDATE_READY");
        assertThat(request("POST", "/api/v1/file-parsing/requests/from-url", source, 200).path("requestId").asLong()).isEqualTo(urlRequest);
        assertThat(DOWNLOADS).hasValue(1);
        assertThat(CALLS).hasValue(2);
        accept(urlRequest);
        await().atMost(Duration.ofSeconds(90)).untilAsserted(() -> {
            assertThat(REMOTE_FAILURE.get()).isNull();
            assertThat(CALLBACKS).hasSize(4);
            assertThat(DELIVERIES.values()).allSatisfy(count -> assertThat(count).hasValue(2));
            assertThat(jdbc.queryForObject("select count(*) from async_job where job_type='FILE_PARSE_COMPLETION_DELIVERY' and status='SUCCEEDED'", Long.class)).isEqualTo(4);
        });
        assertThat(jdbc.queryForObject("select count(*) from task7_adoption where adopted_by=1 and tenant_id=1 and source_app_id=1", Long.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select string_agg(payload::text,'') from async_job", String.class)).doesNotContain(URL_TOKEN);
        if (managedOcrFixture()) {
            if (nativeFileFlowFixture()) {
                long flowTarget = publish(context, "task7-managed-ocr-native", goldenFlowStages(preprocessFlowFixture()));
                verifyGolden(urlRequest, flowTarget);
                verifyBrowserFormalFlow(context, flowTarget);
            } else {
                verifyGolden(urlRequest, target);
            }
            assertThat(jdbc.queryForList("""
                    select tenant_id,source_app_id,job_id,returned_at from http_provider_dispatch where operation='OCR_RECOGNIZE'
                    """)).hasSize(CALLS.get()).allSatisfy(row -> {
                assertThat(row).containsEntry("tenant_id", 1L).containsEntry("source_app_id", 1L);
                assertThat(row.get("job_id")).isNotNull();
            }).filteredOn(row -> row.get("returned_at") != null).hasSizeGreaterThanOrEqualTo(4);
            assertThat(REMOTE_FAILURE.get()).isNull();
            return;
        }
        if(Boolean.getBoolean("saasforge.test.debugToolFlowOnly") || nativeFileFlowFixture() || partialReuseFixture()) {
            long flowTarget=publish(context,"task7-native-golden",goldenFlowStages(preprocessFlowFixture()));
            verifyGolden(urlRequest,flowTarget);
            assertThat(REMOTE_FAILURE.get()).isNull();holdForBrowser(context,flowTarget);return;
        }
        verifyGolden(urlRequest, target);
        verifyStrategiesAndRecovery(context);
        verifyEqualSourceCandidates();
        assertThat(REMOTE_FAILURE.get()).isNull();
        assertThat(CALLS).hasValue(17);
        var evidence=new LinkedHashMap<String,Object>();
        evidence.put("providerCalls",new java.util.TreeMap<>(PROVIDER_CALLS)); evidence.put("httpCalls",new java.util.TreeMap<>(HTTP_CALLS));
        evidence.put("sourceDownloads",DOWNLOADS.get()); evidence.put("callbackEvents",CALLBACKS.size());
        evidence.put("callbackAttempts",DELIVERIES.values().stream().mapToInt(AtomicInteger::get).sum());
        evidence.put("completionFacts",jdbc.queryForList("select payload::jsonb->>'eventType' event_type,count(*) events from async_job where job_type='FILE_PARSE_COMPLETION_DELIVERY' group by 1 order by 1"));
        evidence.put("formalRequestCount",jdbc.queryForObject("select count(*) from file_parse_request",Long.class));
        evidence.put("adoptions",jdbc.queryForObject("select count(*) from task7_adoption",Long.class));
        System.out.println("TASK7_HTTP_EVIDENCE="+JSON.writeValueAsString(evidence));
        if(System.getProperty("saasforge.test.browserEvidenceDirectory")!=null)holdForBrowser(context,publish(context,"task22-browser-flow",goldenFlowStages(false)));
    }

    /** Optional local browser acceptance retains only this test-owned application and its containers. */
    private void holdForBrowser(SecurityContext context,long flowProfile) throws Exception {
        String destination=System.getProperty("saasforge.test.browserEvidenceDirectory");
        if(destination==null)return;
        verifyBrowserFormalFlow(context,flowProfile);
        var directory=java.nio.file.Path.of(destination).toAbsolutePath();
        java.nio.file.Files.createDirectories(directory);
        java.nio.file.Files.setPosixFilePermissions(directory,java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
        String origin="http://127.0.0.1:15183";
        jdbc.update("update sys_app_client set allowed_origins=cast(? as jsonb) where client_code=?",JSON.writeValueAsString(List.of(ORIGIN,origin)),CLIENT);
        var connection=directory.resolve("browser-connection.json");
        java.nio.file.Files.writeString(connection,JSON.writeValueAsString(Map.of("backendUrl","http://127.0.0.1:"+port,
                "clientCode",CLIENT,"account","admin","password",PASSWORD,"flowProfileVersionId",Long.toString(flowProfile))));
        java.nio.file.Files.setPosixFilePermissions(connection,java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
        try {
            await().atMost(Duration.ofMinutes(30)).pollInterval(Duration.ofMillis(500))
                    .until(() -> java.nio.file.Files.exists(directory.resolve("release")));
        } finally {java.nio.file.Files.deleteIfExists(connection);}
    }

    /** Browser-only evidence uses a real formal request and the same registered v1 descriptors. */
    private void verifyBrowserFormalFlow(SecurityContext context,long flowProfile) throws Exception {
        String targetCode=jdbc.queryForObject("select p.profile_code from file_parse_profile p join file_parse_profile_version v on v.profile_id=p.id and v.app_id=p.app_id where v.id=? and p.app_id=1",String.class,flowProfile);
        publishEntry(context,"task22-browser-entry",targetCode);
        long requestId=batch("task22-browser-entry","browser-formal-flow",List.of(upload()));
        awaitStatus(requestId,"CANDIDATE_READY");
        var plans=jdbc.queryForList("select plan_snapshot::text from file_parse_flow_run where tenant_id=1 and source_app_id=1 and production_request_id=? and owning_stage_code='EXTRACT' and state='SUCCEEDED'",String.class,requestId);
        assertThat(plans).isNotEmpty();
        for(String code:List.of("document.layout-extract","candidate.collect-pages")) {
            String digest=toolRegistry.require(code,"1").descriptor().implementationDigest();
            assertThat(plans.stream().map(JSON::readTree).anyMatch(plan -> {
                for(var dependency:plan.path("tools"))if(code.equals(dependency.path("code").asString()) && "1".equals(dependency.path("version").asString())
                        && digest.equals(dependency.path("implementationDigest").asString()))return true;
                return false;
            })).as("formal Flow freezes registered %s@1",code).isTrue();
            String descriptorDigest=io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler.descriptorDigest(toolRegistry.require(code,"1").descriptor());
            String path=code.equals("document.layout-extract")?"%/steps/pages/body%":"%/steps/collect";
            assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_attempt a join file_parse_flow_node n on n.id=a.node_id and n.tenant_id=a.tenant_id and n.source_app_id=a.source_app_id join file_parse_flow_run r on r.id=a.flow_run_id and r.tenant_id=a.tenant_id and r.source_app_id=a.source_app_id where r.tenant_id=1 and r.source_app_id=1 and r.production_request_id=? and r.owning_stage_code='EXTRACT' and n.kind='TOOL' and n.node_path like ? and n.state='SUCCEEDED' and a.outcome='SUCCEEDED' and a.tool_digest=?",Long.class,requestId,path,descriptorDigest))
                    .as("formal Flow executes registered %s@1",code).isGreaterThan(0L);
        }
    }

    private void verifyStrategiesAndRecovery(SecurityContext context) throws Exception {
        for (String scenario:List.of("primary","hard","variant")) {
            SCENARIO.set(scenario);
            var firstField=new LinkedHashMap<String,Object>(Map.of("target","/name","anchor",Map.of("text",scenario.equals("variant")?"Absent":"Label"),"direction","RIGHT","required",true));
            if(scenario.equals("hard")) firstField.put("scope",Map.of("anchor",Map.of("text","Label"),"offset",Map.of("x",.5,"y",.5,"width",1,"height",1)));
            var first=Map.<String,Object>of("code","primary","processorCode",layoutProcessor.processorCode(),"processorVersion",layoutProcessor.processorVersion(),
                    "parameters",Map.of("ocrRecognitionType","GENERAL_TEXT","ocrProviderCode","local","layoutRules",Map.of("version","v2","fields",List.of(firstField))),
                    "quality",Map.of("requiredPaths",List.of("/fields/name")),"onContentFailure",List.of("FIELD_MISSING"));
            var second=Map.<String,Object>of("code","variant","processorCode",layoutProcessor.processorCode(),"processorVersion",layoutProcessor.processorVersion(),
                    "parameters",Map.of("ocrRecognitionType","GENERAL_TEXT","ocrProviderCode","huawei","layoutRules",Map.of("version","v2","fields",List.of(Map.of("target","/name","anchor",Map.of("text","Label"),"direction","RIGHT","required",true)))),
                    "quality",Map.of("requiredPaths",List.of("/fields/name")),"inputRecipe",Map.of("code","half-size","version","1","steps",List.of(Map.of(
                            "operation",JSON.convertValue(io.saasforge.fileparsing.adapter.preprocess.LocalImagePreprocessOperation.descriptor(),Map.class),"parameters",Map.of("maxWidth",50,"maxHeight",40)))));
            var stages=documentStages().stream().map(stage -> stage.stageCode()==FileParseStageCode.EXTRACT
                    ? stage(FileParseStageCode.EXTRACT,"document.strategy-extract","1",Map.of("strategies",List.of(first,second))):stage).toList();
            publish(context,"task7-"+scenario,stages);
            publishEntry(context,"task7-entry-"+scenario,"task7-"+scenario);
            long requestId=batch("task7-entry-"+scenario,scenario,List.of(upload()));
            awaitStatus(requestId,scenario.equals("hard")?"FAILED":"CANDIDATE_READY");
            assertThat(PROVIDER_CALLS.get(scenario+":local:white")).hasValue(1);
            if(scenario.equals("variant")) {
                assertThat(PROVIDER_CALLS.get("variant:huawei:white")).hasValue(2);
                var scope=new FileParseExecutionScope(1L,1L,requestId);
                var attempts=units.findByRequest(scope).stream().flatMap(root -> units.findAttempts(scope,root.plan().unitCode()).stream()).toList();
                assertThat(attempts).anySatisfy(unit -> { assertThat(unit.plan().derivedInputBinding()).isNotNull(); assertThat(unit.attempt()).isGreaterThanOrEqualTo(2);
                    assertThat(unit.plan().derivedInputBinding().sources()).singleElement().satisfies(source -> {
                        assertThat(source.attempt()).isEqualTo(1);
                        assertThat(source.geometry().toSource(50,40)).containsExactly(100,80);
                        assertThat(source.artifactId()).isNotEqualTo(source.originalArtifactId());
                    }); });
                assertThat(jdbc.queryForObject("select count(*) from file_parse_preprocess_unit where request_id=? and state='SUCCEEDED' and attempt=1",Long.class,requestId)).isGreaterThanOrEqualTo(2);
                assertThat(jdbc.queryForObject("select count(*) from file_parse_preprocess_unit where request_id=? and attempt<>1",Long.class,requestId)).isZero();
                accept(requestId);
            } else {
                assertThat(PROVIDER_CALLS.get(scenario+":huawei:white")).isNull();
                if(scenario.equals("hard")) assertThat(candidates.findByRequestId(1L,1L,requestId)).isEmpty();
                else accept(requestId);
            }
        }
        SCENARIO.set("pages");
        var red=ImageIO.read(new ByteArrayInputStream(IMAGE)); red.setRGB(0,0,0xffff0000);
        var bytes=new ByteArrayOutputStream(); ImageIO.write(red,"png",bytes);
        long requestId=batch("task7-entry","pages",List.of(upload(),upload(bytes.toByteArray())));
        awaitStatus(requestId,"CANDIDATE_READY");
        assertThat(PROVIDER_CALLS.get("pages:local:white")).hasValue(1);
        assertThat(PROVIDER_CALLS.get("pages:local:red")).hasValue(2);
        var pageUnits=units.findByRequest(new FileParseExecutionScope(1L,1L,requestId));
        assertThat(pageUnits).hasSize(2).allSatisfy(unit -> assertThat(unit.state()).isEqualTo(FileParseUnitSnapshot.State.SUCCEEDED));
        assertThat(pageUnits).filteredOn(unit -> unit.attempt()==1).hasSize(1);
        assertThat(pageUnits).filteredOn(unit -> unit.attempt()>1).hasSize(1);
        assertThat(candidates.findByRequestId(1L,1L,requestId)).hasSize(2)
                .extracting(candidate -> candidate.candidatePayload().at("/items/0/name").asText())
                .containsExactlyInAnyOrder("Synthetic value","Synthetic second");
        accept(requestId,Set.of("Synthetic value","Synthetic second"));
        await().atMost(Duration.ofSeconds(90)).untilAsserted(() -> {
            assertThat(REMOTE_FAILURE.get()).isNull();
            assertThat(CALLBACKS).hasSize(13);
            assertThat(DELIVERIES.values()).allSatisfy(count -> assertThat(count).hasValue(2));
            assertThat(jdbc.queryForObject("select count(*) from async_job where job_type='FILE_PARSE_COMPLETION_DELIVERY' and status='SUCCEEDED'",Long.class)).isEqualTo(13);
        });
        assertThat(jdbc.queryForObject("select count(*) from task7_adoption",Long.class)).isEqualTo(6);
        for (String type:List.of("file-parsing.candidate-ready","file-parsing.adopted","file-parsing.parsing-failed"))
            assertThat(jdbc.queryForObject("select count(*) from async_job where job_type='FILE_PARSE_COMPLETION_DELIVERY' and payload::jsonb->>'eventType'=?",Long.class,type))
                    .isEqualTo(type.equals("file-parsing.parsing-failed")?1L:6L);
    }
    private void verifyEqualSourceCandidates() throws Exception {
        SCENARIO.set("equal-sources");
        var otherSource=ImageIO.read(new ByteArrayInputStream(IMAGE));
        otherSource.setRGB(99,79,0xff0000ff);
        var otherBytes=new ByteArrayOutputStream(); ImageIO.write(otherSource,"png",otherBytes);
        var firstSource=upload(); var secondSource=upload(otherBytes.toByteArray());
        assertThat(firstSource.path("fileCode")).isNotEqualTo(secondSource.path("fileCode"));
        assertThat(firstSource.path("checksumSha256")).isNotEqualTo(secondSource.path("checksumSha256"));
        long requestId=batch("task7-entry","equal-sources",List.of(firstSource,secondSource));
        awaitStatus(requestId,"CANDIDATE_READY");
        var originals=candidates.findByRequestId(1L,1L,requestId);
        assertThat(originals).hasSize(2);
        assertThat(originals.get(0).groupId()).isNotEqualTo(originals.get(1).groupId());
        assertThat(originals.get(0).itemCode()).isNotEqualTo(originals.get(1).itemCode());
        assertThat(originals.get(0).candidatePayload()).isEqualTo(originals.get(1).candidatePayload());
        assertThat(originals.get(0).candidateDigest()).isEqualTo(originals.get(1).candidateDigest());
        for(int index=0;index<2;index++) {
            var candidate=originals.get(index);
            var edited=(tools.jackson.databind.node.ObjectNode)candidate.candidatePayload().deepCopy();
            String correction=index==0?"First independent correction":"Second independent correction";
            ((tools.jackson.databind.node.ObjectNode)edited.at("/items/0")).put("name",correction);
            var body=Map.of("candidateItemVersionNo",Long.toString(candidate.versionNo()),"candidateDigest",candidate.candidateDigest(),"reviewedCandidate",edited);
            String path="/api/v1/file-parsing/requests/"+requestId+"/candidate-items/"+candidate.candidateItemId()+"/reviews/accept";
            var accepted=request("POST",path,body,200);
            assertThat(accepted.path("reviewId").asLong()).isPositive();
            assertThat(request("POST",path,body,200).path("reviewId")).isEqualTo(accepted.path("reviewId"));
            assertThat(JSON.readTree(jdbc.queryForObject("select snapshot::text from task7_adoption where candidate_id=?",String.class,candidate.candidateItemId())).at("/items/0/name").asText()).isEqualTo(correction);
            if(index==0) assertThat(candidates.findById(1L,1L,requestId,originals.get(1).candidateItemId()).orElseThrow()).isEqualTo(originals.get(1));
        }
        awaitStatus(requestId,"ACCEPTED");
        await().atMost(Duration.ofSeconds(90)).untilAsserted(() -> {
            assertThat(CALLBACKS).hasSize(17);
            assertThat(DELIVERIES.values()).allSatisfy(count -> assertThat(count).hasValue(2));
            assertThat(jdbc.queryForObject("select count(*) from async_job where job_type='FILE_PARSE_COMPLETION_DELIVERY' and status='SUCCEEDED'",Long.class)).isEqualTo(17);
        });
        assertThat(jdbc.queryForObject("select count(*) from task7_adoption",Long.class)).isEqualTo(8);
    }

    private long batch(String profile,String key,List<JsonNode> files) throws Exception {
        var inputs=files.stream().map(file -> Map.of("fileCode",file.path("fileCode").asText(),"filename",file.path("originalFilename").asText(),"sizeBytes",file.path("sizeBytes").asLong(),"checksumSha256",file.path("checksumSha256").asText())).toList();
        return request("POST","/api/v1/task7/batch",Map.of("profileCode",profile,"key",key,"inputs",inputs),200).path("requestId").asLong();
    }

    private void verifyGolden(long requestId, long target) throws Exception {
        Map<String,String> formal = formalCounts();
        JsonNode roots = request("GET", "/api/v1/file-parsing/debug/sources/" + requestId + "/roots?mode=RULE_REPLAY", null, 200);
        assertThat(roots.path("entries")).hasSize(1);
        JsonNode root = roots.path("entries").get(0);
        JsonNode items = request("GET", "/api/v1/file-parsing/debug/sources/" + requestId + "/roots/" + root.path("rootCode").asText() + "/items?mode=RULE_REPLAY", null, 200);
        List<String> pages = new ArrayList<>(), raw = new ArrayList<>();
        items.path("pages").forEach(page -> pages.add(page.path("artifactId").asText()));
        items.path("replay").forEach(replay -> {
            if (replay.path("role").asText().equals("OCR_RAW")) {
                assertThat(replay.path("selectable").asBoolean()).isTrue();
                assertThat(units.findByUnitCode(new FileParseExecutionScope(1L,1L,requestId),replay.path("producerCode").asText()).orElseThrow().plan().processorCode()).isEqualTo(layoutProcessor.descriptor().processorCode());
                raw.add(replay.path("artifactId").asText());
            }
        });
        assertThat(raw).hasSize(1);
        JsonNode golden = request("POST", "/api/v1/file-parsing/debug/cases", Map.of("code", "task7-normal", "description", "Synthetic normal HTTP source", "tags", List.of("synthetic")), 200);
        var selection = Map.of("sourceRequestId", Long.toString(requestId), "roots", List.of(Map.of("groupId", root.path("groupId").asText(),
                "rootCode", root.path("rootCode").asText(), "pageArtifactIds", pages, "replayArtifactIds", raw)));
        JsonNode revision = request("POST", "/api/v1/file-parsing/debug/cases/" + golden.path("caseId").asText() + "/revisions", Map.of(
                "expectedVersion", golden.path("versionNo").asLong(), "source", selection, "captureMode", "RULE_REPLAY",
                "expected", Map.of("items",List.of(Map.of("name","Synthetic value"))), "assertions", io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions.exact().withCounts(1,1)), 200);
        var version = jdbc.queryForMap("select row_version_no,content_hash from file_parse_profile_version where id=?", target);
        var targetChoice = Map.of("side", "CANDIDATE", "kind", "PUBLISHED", "versionId", Long.toString(target),
                "rowVersion", ((Number)version.get("row_version_no")).longValue(), "contentHash", version.get("content_hash"), "templates", List.of());
        int callsBefore = CALLS.get();
        if(!nativeFileFlowFixture())run(revision.path("revisionId").asText(), "RULE_REPLAY", targetChoice);
        assertThat(CALLS).hasValue(callsBefore);
        assertThat(formalCounts()).isEqualTo(formal);
        JsonNode compare = run(revision.path("revisionId").asText(), "PARSE_COMPARE", targetChoice);
        assertThat(CALLS).hasValue(callsBefore + 2);
        assertThat(formalCounts()).isEqualTo(formal);
        if(Boolean.getBoolean("saasforge.test.debugMixedPreprocessToolFlowOnly")) {
            assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_technical_file raw join file_parse_debug_technical_file input on input.id=raw.parent_technical_file_id and input.tenant_id=raw.tenant_id and input.source_app_id=raw.source_app_id where raw.run_id=? and raw.role='OCR_RAW' and raw.flow_attempt_id is null and input.flow_attempt_id is not null",Integer.class,Long.valueOf(compare.path("runId").asText()))).isEqualTo(2);
        }
        if(Boolean.getBoolean("saasforge.test.debugMixedRecipeToolFlowOnly")) {
            assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_technical_file raw join file_parse_debug_technical_file input on input.id=raw.parent_technical_file_id and input.run_id=raw.run_id and input.run_case_id=raw.run_case_id and input.side=raw.side and input.source_app_id=raw.source_app_id and input.tenant_id=raw.tenant_id join file_parse_debug_technical_file selected on selected.id=input.parent_technical_file_id and selected.run_id=input.run_id and selected.run_case_id=input.run_case_id and selected.side=input.side and selected.source_app_id=input.source_app_id and selected.tenant_id=input.tenant_id where raw.run_id=? and raw.role='OCR_RAW' and raw.flow_attempt_id is null and input.flow_attempt_id is null and input.output_width=50 and selected.flow_attempt_id is not null",Integer.class,compare.path("runId").asLong())).isEqualTo(2);
        }
        if(extractCropFlowFixture()) {
            assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_technical_file raw join file_parse_debug_technical_file input on input.id=raw.parent_technical_file_id and input.tenant_id=raw.tenant_id and input.source_app_id=raw.source_app_id and input.run_id=raw.run_id and input.run_case_id=raw.run_case_id and input.side=raw.side and input.root_code=raw.root_code and input.plan_digest=raw.plan_digest where raw.run_id=? and raw.role='OCR_RAW' and raw.flow_attempt_id is not null and input.flow_attempt_id is not null and input.call_digest=raw.call_digest",Integer.class,Long.valueOf(compare.path("runId").asText()))).isEqualTo(2);
        }
        JsonNode resumed = request("POST", "/api/v1/file-parsing/debug/runs/" + compare.path("runId").asText() + "/resume", Map.of("idempotencyKey", "compare-resume"), 200);
        assertThat(resumed.path("runId").asText()).isNotEqualTo(compare.path("runId").asText());
        assertThat(resumed.path("frozenDigest")).isEqualTo(compare.path("frozenDigest"));
        awaitRun(resumed.path("runId").asText());
        assertThat(CALLS).hasValue(callsBefore + 2);
        assertThat(formalCounts()).isEqualTo(formal);
        JsonNode resumedCases = request("GET", "/api/v1/file-parsing/debug/runs/" + resumed.path("runId").asText() + "/cases", null, 200);
        assertThat(resumedCases.get(0).path("reusedFromRunCaseId").asText()).isNotBlank();
        var future=java.time.Instant.now().plus(Duration.ofDays(365));
        assertThat(receiptMapper.findArtifactRetentionCandidates(1L,1L,future,null,null,100)).extracting(value -> value.requestId()).hasSize(1).doesNotContain(requestId);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_source_pin where source_request_id=? and unbound_at is null",Long.class,requestId)).isPositive();
        String outputPath="/api/v1/file-parsing/debug/runs/"+resumed.path("runId").asText()+"/cases/"+resumedCases.get(0).path("runCaseId").asText()+"/output";
        REVOKED.set(true);
        try {
            request("GET",outputPath,null,403);
            request("GET","/api/v1/file-parsing/debug/revisions/"+revision.path("revisionId").asText()+"/expected",null,403);
            assertThat(CALLS).hasValue(callsBefore+2);
        } finally { REVOKED.set(false); }
        assertThat(request("GET",outputPath,null,200).at("/candidateValue/items/0/name").asText()).isEqualTo("Synthetic value");
        var diagnosticPath="/api/v1/file-parsing/debug/runs/"+resumed.path("runId").asText()+"/cases/"+resumedCases.get(0).path("runCaseId").asText()+"/diagnostics?offset=0&limit=100&side=CANDIDATE";
        assertThat(request("GET",diagnosticPath,null,200).path("entries").isArray()).isTrue();
        assertThat(formalCounts()).isEqualTo(formal);
        verifyCancelledRun(revision.path("revisionId").asText(),targetChoice,formal);
        assertThat(CALLBACKS).hasSize(4);
    }
    private void verifyCancelledRun(String revision,Map<String,Object> target,Map<String,String> formal) throws Exception {
        SCENARIO.set("cancel");
        var baseline=new LinkedHashMap<String,Object>(target); baseline.put("side","BASELINE");
        int before=CALLS.get();
        JsonNode run=request("POST","/api/v1/file-parsing/debug/runs",Map.of("idempotencyKey","cancel-compare","mode","PARSE_COMPARE",
                "cases",List.of(Map.of("revisionId",revision,"targets",List.of(baseline,target)))),200);
        long bytesBeforeCancel;
        try {
            assertThat(CANCEL_CALL_STARTED.await(nativeFileFlowFixture()?45:15,TimeUnit.SECONDS)).isTrue();
            if(partialReuseFixture())await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(100)).untilAsserted(()->
                    assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_technical_file where tenant_id=1 and source_app_id=1 and run_id=? and role='OCR_RAW' and flow_attempt_id is not null",Integer.class,run.path("runId").asLong())).isEqualTo(1));
            var beforeCancel=request("GET","/api/v1/file-parsing/debug/runs/"+run.path("runId").asText()+"/cases",null,200);
            bytesBeforeCancel=beforeCancel.get(0).path("outputBytes").asLong();
            if(nativeFileFlowFixture() || partialReuseFixture())assertThat(bytesBeforeCancel).isPositive();
            else assertThat(bytesBeforeCancel).isZero();
            assertThat(request("POST","/api/v1/file-parsing/debug/runs/"+run.path("runId").asText()+"/cancel",null,200).path("state").asText()).isEqualTo("CANCELLED");
        } finally { CANCEL_CALL_RELEASE.countDown(); }
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(jdbc.queryForObject("select status from async_job where job_id=?",String.class,run.path("asyncJobId").asLong())).isEqualTo("CANCELLED"));
        int dispatched=CALLS.get()-before;
        if(Boolean.getBoolean("saasforge.test.debugToolFlowOnly") || nativeFileFlowFixture() || partialReuseFixture())assertThat(dispatched).isBetween(1,2);
        else assertThat(dispatched).isEqualTo(1);
        JsonNode originalCases=request("GET","/api/v1/file-parsing/debug/runs/"+run.path("runId").asText()+"/cases",null,200);
        assertThat(originalCases.get(0).path("state").asText()).isEqualTo("CANCELLED");
        assertThat(originalCases.get(0).path("outputBytes").asLong()).isEqualTo(bytesBeforeCancel);
        JsonNode resumed=request("POST","/api/v1/file-parsing/debug/runs/"+run.path("runId").asText()+"/resume",Map.of("idempotencyKey","cancel-resume"),200);
        assertThat(resumed.path("runId")).isNotEqualTo(run.path("runId"));
        assertThat(resumed.path("frozenDigest")).isEqualTo(run.path("frozenDigest"));
        awaitRun(resumed.path("runId").asText());
        assertThat(CALLS).hasValue(before+dispatched+(partialReuseFixture()?1:2));
        if(partialReuseFixture())assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_technical_file where tenant_id=1 and source_app_id=1 and run_id=? and role='OCR_RAW' and flow_attempt_id is not null",Integer.class,resumed.path("runId").asLong())).isEqualTo(1);
        assertThat(request("GET","/api/v1/file-parsing/debug/runs/"+run.path("runId").asText(),null,200).path("state").asText()).isEqualTo("CANCELLED");
        assertThat(formalCounts()).isEqualTo(formal);
        SCENARIO.set("normal");
    }
    private JsonNode run(String revision, String mode, Map<String,Object> target) throws Exception {
        var baseline=new LinkedHashMap<String,Object>(target); baseline.put("side","BASELINE");
        var targets=mode.equals("PARSE_COMPARE")?List.of(baseline,target):List.of(target);
        JsonNode run = request("POST", "/api/v1/file-parsing/debug/runs", Map.of("idempotencyKey", mode, "mode", mode,
                "cases", List.of(Map.of("revisionId", revision, "targets", targets))), 200);
        awaitRun(run.path("runId").asText());
        JsonNode cases = request("GET", "/api/v1/file-parsing/debug/runs/" + run.path("runId").asText() + "/cases", null, 200);
        assertThat(cases).hasSize(1);
        if(!"PASS".equals(cases.get(0).path("state").asText())) {
            if(pipelineFailure.get()!=null)pipelineFailure.get().printStackTrace();
            System.err.println("Golden native runs: "+jdbc.queryForList("select id,owning_stage_code,state,safe_error_code from file_parse_flow_run where debug_run_id=? order by id",run.path("runId").asLong()));
            System.err.println("Golden native nodes: "+jdbc.queryForList("select node_path,state,error_type,error_code from file_parse_flow_node where flow_run_id in (select id from file_parse_flow_run where debug_run_id=?) order by id",run.path("runId").asLong()));
        }
        assertThat(cases.get(0).path("state").asText()).as("actual native Golden case %s",cases.get(0)).isEqualTo("PASS");
        JsonNode output = request("GET", "/api/v1/file-parsing/debug/runs/" + run.path("runId").asText() + "/cases/" + cases.get(0).path("runCaseId").asText() + "/output", null, 200);
        assertThat(output.at("/candidateValue/items/0/name").asText()).isEqualTo("Synthetic value");
        if(mode.equals("PARSE_COMPARE")) assertThat(output.at("/baselineValue/items/0/name").asText()).isEqualTo("Synthetic value");
        return run;
    }
    private void awaitRun(String runId) {
        await().pollInterval(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(nativeFileFlowFixture() || System.getProperty("saasforge.test.browserEvidenceDirectory") != null ? 180 : 90)).untilAsserted(() -> {
            if(Boolean.getBoolean("saasforge.test.debugMixedRecipeToolFlowOnly")) {
                var cases=request("GET","/api/v1/file-parsing/debug/runs/"+runId+"/cases",null,200);
                for(var item:cases)if("ERROR".equals(item.path("state").asText()))throw new IllegalStateException("Actual mixed Golden case failed: "+item.path("errorCode"),pipelineFailure.get());
            }
            assertThat(request("GET", "/api/v1/file-parsing/debug/runs/" + runId, null, 200).path("state").asText()).isEqualTo("COMPLETED");
        });
    }
    private Map<String,String> formalCounts() {
        var result = new LinkedHashMap<String,String>();
        for (String table : List.of("file_parse_request", "file_parse_group", "file_parse_artifact", "file_parse_execution_unit", "file_parse_stage_receipt", "file_parse_candidate_item", "file_parse_result", "file_parse_review", "task7_adoption"))
            result.put(table, jdbc.queryForObject("select count(*)::text || '-' || md5(coalesce(string_agg(to_jsonb(fact)::text,'|' order by to_jsonb(fact)::text),'')) from " + table + " fact", String.class));
        return result;
    }
    private void publishEntry(SecurityContext context,String entryCode,String targetCode) {
        var stages = List.of(
                stage(FileParseStageCode.INPUT_VALIDATE,"builtin.input-validate","1",Map.of()),
                stage(FileParseStageCode.PREPROCESS,"builtin.document-preprocess","1",Map.of("groupingMode","PER_INPUT")),
                stage(FileParseStageCode.INITIALIZE,"builtin.initialize","1",Map.of()),
                stage(FileParseStageCode.PREPARSE,"task7.classify","1",Map.of()),
                stage(FileParseStageCode.ROUTE,"document.route","1",Map.of("routes",List.of(Map.of("routeCode","document","when",Map.of("pointer","/probe/documentType","equals","SYNTHETIC"),"profileCode",targetCode,"profileVersionNo",1,"granularity","PAGE","minimumConfidence",.8)))),
                stage(FileParseStageCode.EXTRACT,"document.routed-extract","1",Map.of()),
                stage(FileParseStageCode.CLEAN,"builtin.clean","1",Map.of()),
                stage(FileParseStageCode.MAP,"builtin.map","1",Map.of()),
                stage(FileParseStageCode.AGGREGATE,"builtin.aggregate","1",Map.of()),
                stage(FileParseStageCode.BUSINESS_MATCH,"business-handler.match","2",Map.of()),
                stage(FileParseStageCode.BUSINESS_VALIDATE,"business-handler.validate","1",Map.of()),
                stage(FileParseStageCode.BUILD_CANDIDATE,"builtin.build-candidate","1",Map.of()));
        publish(context,entryCode,stages);
    }
    private Long publish(SecurityContext context, String code) {
        return publish(context,code,documentStages());
    }
    private static boolean managedOcrFixture() { return Boolean.getBoolean("saasforge.test.managedHttpOcrOnly"); }
    private static String fixtureOcrCode() { return managedOcrFixture() ? "custom-http" : "local"; }
    private static boolean preprocessFlowFixture() {return Boolean.getBoolean("saasforge.test.debugPreprocessToolFlowOnly") || Boolean.getBoolean("saasforge.test.debugMixedPreprocessToolFlowOnly") || Boolean.getBoolean("saasforge.test.debugMixedRecipeToolFlowOnly");}
    private static boolean partialReuseFixture() {return Boolean.getBoolean("saasforge.test.debugPartialRawReuseOnly");}
    private static boolean extractCropFlowFixture() {return Boolean.getBoolean("saasforge.test.debugExtractCropToolFlowOnly");}
    private static boolean nativeFileFlowFixture() {return preprocessFlowFixture() || extractCropFlowFixture();}
    private List<FileParseProfileDefinition.StageDefinition> goldenFlowStages(boolean preprocess) {
        var graph=JSON.readTree("""
            {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"SEQUENCE","id":"extract","steps":[
             {"type":"FOREACH","id":"pages","parallelism":2,"maximumItems":10,"failurePolicy":"REQUIRE_ALL","items":{"type":"REFERENCE","from":"STAGE_INPUT","pointer":"/pages"},"body":
              {"type":"TOOL","id":"layout","tool":{"code":"document.layout-extract","version":"1"},"inputs":{"page":{"type":"REFERENCE","from":"ITEM","pointer":""}},
               "parameters":{"executionProfile":{"code":"task7-local","version":"1"},"layoutRules":{"version":"v2","fields":[{"target":"/name","anchor":{"text":"Label"},"direction":"RIGHT","required":true}]}},"retry":{"maxAttempts":1}}},
             {"type":"TOOL","id":"collect","tool":{"code":"candidate.collect-pages","version":"1"},"inputs":{"pages":{"type":"REFERENCE","from":"NODE_OUTPUT","node":"pages","pointer":""}},"parameters":{},"retry":{"maxAttempts":1}}],
             "yield":{"type":"REFERENCE","from":"NODE_OUTPUT","node":"collect","pointer":""}}}
            """);
        if(extractCropFlowFixture()) {
            var foreach=(tools.jackson.databind.node.ObjectNode)graph.path("body").path("steps").get(0);
            var layout=(tools.jackson.databind.node.ObjectNode)foreach.path("body").deepCopy();
            ((tools.jackson.databind.node.ObjectNode)layout.path("inputs")).set("source",JSON.valueToTree(Map.of("type","REFERENCE","from","NODE_OUTPUT","node","extract-crop","pointer","/artifact")));
            var crop=JSON.readTree("""
                {"type":"TOOL","id":"extract-crop","tool":{"code":"region.crop","version":"1"},"inputs":{"source":{"type":"REFERENCE","from":"ITEM","pointer":"/source"}},
                 "parameters":{"rectangle":{"x":0,"y":0,"width":1,"height":1},"regionCode":"extract-page"},"retry":{"maxAttempts":1}}
                """);
            var body=JSON.createObjectNode().put("type","SEQUENCE").put("id","crop-page");body.putArray("steps").add(crop).add(layout);
            body.set("yield",JSON.valueToTree(Map.of("type","REFERENCE","from","NODE_OUTPUT","node","layout","pointer","")));foreach.set("body",body);
        }
        return documentStages().stream().map(stage->{
            if(preprocess && stage.stageCode()==FileParseStageCode.PREPROCESS) {
                var crop=JSON.readTree("""
                    {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"FOREACH","id":"sources","parallelism":2,"maximumItems":10,"failurePolicy":"REQUIRE_ALL",
                     "items":{"type":"REFERENCE","from":"STAGE_INPUT","pointer":"/sources"},"body":{"type":"TOOL","id":"crop","tool":{"code":"region.crop","version":"1"},
                     "inputs":{"source":{"type":"REFERENCE","from":"ITEM","pointer":"/source"}},
                     "parameters":{"regionCode":"full-page","rectangle":{"x":0,"y":0,"width":1,"height":1}},"retry":{"maxAttempts":1}}}}
                    """);
                return stage(FileParseStageCode.PREPROCESS,"flow.preprocess","1",Map.of("flow",crop));
            }
            if(stage.stageCode()==FileParseStageCode.EXTRACT && Boolean.getBoolean("saasforge.test.debugMixedRecipeToolFlowOnly")) {
                var parameters=new LinkedHashMap<String,Object>(stage.safeParameters());
                parameters.put("inputRecipe",JSON.convertValue(new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe("golden-resize","1",List.of(
                        new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe.Step(
                                io.saasforge.fileparsing.adapter.preprocess.LocalImagePreprocessOperation.descriptor(),Map.of("maxWidth",50,"maxHeight",40)))),
                        new tools.jackson.core.type.TypeReference<Map<String,Object>>() {}));
                return stage(stage.stageCode(),stage.processorCode(),stage.processorVersion(),parameters);
            }
            if(stage.stageCode()==FileParseStageCode.EXTRACT && !Boolean.getBoolean("saasforge.test.debugMixedPreprocessToolFlowOnly"))return stage(FileParseStageCode.EXTRACT,"flow.extract","1",Map.of("flow",graph));
            if(Set.of(FileParseStageCode.CLEAN,FileParseStageCode.AGGREGATE).contains(stage.stageCode())) {
                String suffix=stage.stageCode().name().toLowerCase(java.util.Locale.ROOT);
                var flow=JSON.valueToTree(Map.of("schemaVersion","file-parse-tool-flow/v1","body",Map.of("type","TOOL","id","transform",
                        "tool",Map.of("code","builtin."+suffix,"version","1"),"inputs",Map.of("projection",Map.of("type","REFERENCE","from","STAGE_INPUT","pointer","/projection")),
                        "parameters",stage.safeParameters(),"retry",Map.of("maxAttempts",1))));
                return stage(stage.stageCode(),"flow."+suffix,"1",Map.of("flow",flow));
            }
            return stage;
        }).toList();
    }
    private List<FileParseProfileDefinition.StageDefinition> documentStages() {
        return documentStages(fixtureOcrCode());
    }

    private List<FileParseProfileDefinition.StageDefinition> documentStages(String provider) {
        return List.of(
                stage(FileParseStageCode.INPUT_VALIDATE, "builtin.input-validate", "1", Map.of()),
                stage(FileParseStageCode.PREPROCESS, "builtin.document-preprocess", "1", Map.of("groupingMode", "PER_INPUT")),
                stage(FileParseStageCode.EXTRACT, layoutProcessor.processorCode(), layoutProcessor.processorVersion(), Map.of("ocrRecognitionType", "GENERAL_TEXT", "ocrProviderCode", provider,
                        "layoutRules", Map.of("version", "v2", "fields", List.of(Map.of("target", "/name", "anchor", Map.of("text", "Label"), "direction", "RIGHT", "required", true))))),
                stage(FileParseStageCode.CLEAN, "builtin.clean", "1", Map.of("rules", Map.of("version", "1", "trim", true))),
                stage(FileParseStageCode.MAP, "task7.project-name", "1", Map.of()),
                stage(FileParseStageCode.AGGREGATE, "builtin.aggregate", "1", Map.of("rules", Map.of("version", "1", "arrayPolicy", "APPEND", "collectAt", "/items"))),
                stage(FileParseStageCode.BUSINESS_VALIDATE, "business-handler.validate", "1", Map.of()),
                stage(FileParseStageCode.BUILD_CANDIDATE, "builtin.build-candidate", "1", Map.of()));
    }
    private Long publish(SecurityContext context,String code,List<FileParseProfileDefinition.StageDefinition> stages) {
        List<FileParseProfileDefinition.StageDefinition> weighted = new ArrayList<>();
        for (int i=0; i<stages.size(); i++) {
            var value=stages.get(i);
            weighted.add(new FileParseProfileDefinition.StageDefinition(value.stageCode(),value.processorCode(),value.processorVersion(),"local-only-v1",i==stages.size()-1?101-stages.size():1,false,value.safeParameters()));
        }
        var created = profiles.create(context, new FileParseProfileManagementApplicationService.CreateProfileCommand(code, code, "task7.document",
                new FileParseProfileDefinition.InputPolicy(Set.of("image/png"),1024*1024,10,1_000_000),weighted,JSON.readTree("{\"type\":\"object\",\"required\":[\"items\"]}"),
                new FileParseProfileDefinition.QualityPolicy(0),new FileParseProfileDefinition.ReviewPolicy(true),new FileParseProfileDefinition.RetentionPolicy(7)));
        return profiles.publishDraft(context,new FileParseProfileManagementApplicationService.PublishDraftCommand(code,created.draftVersion().orElseThrow().rowVersionNo())).currentVersionId();
    }
    private static FileParseProfileDefinition.StageDefinition stage(FileParseStageCode code,String processor,String version,Map<String,Object> params) {
        return new FileParseProfileDefinition.StageDefinition(code,processor,version,"local-only-v1",1,false,params);
    }
    private void accept(long id) throws Exception { accept(id,Set.of("Synthetic value")); }
    private void accept(long id,Set<String> expectedNames) throws Exception {
        for(var candidate:candidates.findByRequestId(1L,1L,id)) {
            assertThat(candidate.candidatePayload().at("/items/0/name").asText()).isIn(expectedNames);
            var edited=(tools.jackson.databind.node.ObjectNode)candidate.candidatePayload().deepCopy();
            ((tools.jackson.databind.node.ObjectNode)edited.at("/items/0")).put("name","Human correction");
            var body=Map.of("candidateItemVersionNo",Long.toString(candidate.versionNo()),"candidateDigest",candidate.candidateDigest(),"reviewedCandidate",edited);
            String path="/api/v1/file-parsing/requests/"+id+"/candidate-items/"+candidate.candidateItemId()+"/reviews/accept";
            var accepted=request("POST",path,body,200);
            assertThat(request("POST",path,body,200).path("reviewId")).isEqualTo(accepted.path("reviewId"));
            assertThat(JSON.readTree(jdbc.queryForObject("select snapshot::text from task7_adoption where candidate_id=?",String.class,candidate.candidateItemId())).at("/items/0/name").asText()).isEqualTo("Human correction");
        }
        awaitStatus(id,"ACCEPTED");
    }
    private void awaitStatus(long id,String expected) {
        await().atMost(Duration.ofSeconds(180)).pollInterval(Duration.ofSeconds(1)).untilAsserted(() -> {
            String status=request("GET","/api/v1/file-parsing/requests/"+id,null,200).path("status").asText();
            if (status.equals("FAILED") && !expected.equals("FAILED")) throw new IllegalStateException("Normal request failed: "+jdbc.queryForList("select stage_code,error_code from file_parse_stage_receipt where request_id=?",id),pipelineFailure.get());
            assertThat(status).isEqualTo(expected);
        });
    }
    private JsonNode upload() throws Exception { return upload(IMAGE); }
    private JsonNode upload(byte[] image) throws Exception {
        HTTP_CALLS.computeIfAbsent("POST /api/v1/files/direct-upload",ignored -> new AtomicInteger()).incrementAndGet();
        String boundary="task7-"+UUID.randomUUID();
        var bytes=new ByteArrayOutputStream();
        bytes.write(("--"+boundary+"\r\nContent-Disposition: form-data; name=\"file\"; filename=\"synthetic.png\"\r\nContent-Type: image/png\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        bytes.write(image); bytes.write(("\r\n--"+boundary+"--\r\n").getBytes(StandardCharsets.UTF_8));
        var response=http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1/files/direct-upload?filePurpose=task7&bizType="+BIZ+"&bizId=document-1&bizRole=INPUT"))
                .header("Origin",ORIGIN).header("Authorization","Bearer "+token).header("Content-Type","multipart/form-data; boundary="+boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(bytes.toByteArray())).build(),HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200); return JSON.readTree(response.body()).path("data");
    }
    private JsonNode request(String method,String path,Object body,int expected) throws Exception {
        HTTP_CALLS.computeIfAbsent(method+" "+path.replaceAll("/[0-9]+(?=/|$)","/{id}"),ignored -> new AtomicInteger()).incrementAndGet();
        var builder=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).timeout(Duration.ofSeconds(20)).header("Origin",ORIGIN).header("Content-Type","application/json");
        if(token!=null) builder.header("Authorization","Bearer "+token);
        var response=http.send(builder.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).describedAs("%s %s code=%s",method,path,JSON.readTree(response.body()).path("code")).isEqualTo(expected);
        return JSON.readTree(response.body()).path("data");
    }
    private static byte[] image() { return image(java.awt.Color.WHITE); }
    private static byte[] image(java.awt.Color color) {
        try { var image=new BufferedImage(100,80,BufferedImage.TYPE_INT_RGB); var graphics=image.createGraphics(); graphics.setColor(color); graphics.fillRect(0,0,100,80); graphics.dispose(); var out=new ByteArrayOutputStream(); ImageIO.write(image,"png",out); return out.toByteArray(); }
        catch(Exception failure) { throw new IllegalStateException(failure); }
    }
    private static URI remoteUrl(String path) { return URI.create("http://127.0.0.1:"+REMOTE.getAddress().getPort()+path); }
    private static HttpServer remote() {
        try {
            var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.createContext("/",exchange -> {
                int status=200; byte[] body=new byte[0];
                try {
                    String path=exchange.getRequestURI().getPath();
                    if(path.equals("/source.png")) {
                        DOWNLOADS.incrementAndGet();
                        assertThat(exchange.getRequestURI().getRawQuery()).isEqualTo("token="+URL_TOKEN);
                        if(EXPIRED.get()) status=403; else body=IMAGE;
                        exchange.getResponseHeaders().set("Content-Type","image/png");
                    } else if(path.equals("/ocr") || path.equals("/v2/synthetic-project/ocr/general-text")) {
                        CALLS.incrementAndGet();
                        String provider=path.equals("/ocr")?"local":"huawei";
                        byte[] image;
                        if(provider.equals("local")) {
                            String form=new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
                            image=java.util.Base64.getDecoder().decode(java.net.URLDecoder.decode(form.substring(4,form.indexOf('&')),StandardCharsets.UTF_8));
                        } else {
                            assertThat(exchange.getRequestHeaders().getFirst("Authorization")).startsWith("SDK-HMAC-SHA256 Access=synthetic-ak,");
                            URI source=URI.create(JSON.readTree(exchange.getRequestBody().readAllBytes()).path("url").asText());
                            assertThat(source.getHost()).isEqualTo("127.0.0.1"); assertThat(source.getPort()).isEqualTo(MINIO.getMappedPort(9000));
                            var response=HttpClient.newHttpClient().send(HttpRequest.newBuilder(source).GET().build(),HttpResponse.BodyHandlers.ofByteArray());
                            assertThat(response.statusCode()).isEqualTo(200); image=response.body();
                        }
                        var decoded=ImageIO.read(new ByteArrayInputStream(image));
                        boolean red=(decoded.getRGB(0,0)&0xffffff)==0xff0000;
                        int attempt=PROVIDER_CALLS.computeIfAbsent(SCENARIO.get()+":"+provider+":"+(red?"red":"white"),ignored -> new AtomicInteger()).incrementAndGet();
                        if(Boolean.getBoolean("saasforge.test.debugMixedRecipeToolFlowOnly") && provider.equals("local")) {
                            assertThat(decoded.getWidth()).isIn(50,100);assertThat(decoded.getHeight()).isIn(40,80);
                        } else {assertThat(decoded.getWidth()).isEqualTo(provider.equals("huawei")?50:100);
                            assertThat(decoded.getHeight()).isEqualTo(provider.equals("huawei")?40:80);}
                        if(SCENARIO.get().equals("cancel") && (partialReuseFixture()?PARTIAL_CANCEL_CALLS.incrementAndGet()==2:attempt==1)) {
                            CANCEL_CALL_STARTED.countDown();
                            assertThat(CANCEL_CALL_RELEASE.await(partialReuseFixture()?45:5,TimeUnit.SECONDS)).isTrue();
                        }
                        if((SCENARIO.get().equals("variant") && provider.equals("huawei") || SCENARIO.get().equals("pages") && red) && attempt==1) {
                            status=503; body="{}".getBytes(StandardCharsets.UTF_8);
                        } else if(provider.equals("local")) {
                            double scale=Boolean.getBoolean("saasforge.test.debugMixedRecipeToolFlowOnly")?decoded.getWidth()/100.0:1;
                            body=JSON.writeValueAsBytes(Map.of("code",200,"data",Map.of("raw_out",List.of(List.of(List.of(15*scale,15*scale,20*scale,10*scale,0),"Label",.99),List.of(List.of(65*scale,15*scale,60*scale,10*scale,0),red?" Synthetic second ":" Synthetic value ",.99)))));
                        } else {
                            body=JSON.writeValueAsBytes(Map.of("result",Map.of("words_block_count",2,"words_block_list",List.of(
                                    Map.of("words","Label","confidence",.99,"location",List.of(List.of(2,5),List.of(12,5),List.of(12,10),List.of(2,10))),
                                    Map.of("words","Synthetic value","confidence",.99,"location",List.of(List.of(16,5),List.of(48,5),List.of(48,10),List.of(16,10)))))));
                        }
                        exchange.getResponseHeaders().set("Content-Type","application/json");
                    } else if(path.equals("/callback")) {
                        String payload=new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
                        String event=exchange.getRequestHeaders().getFirst("X-File-Parse-Event-Id");
                        String timestamp=exchange.getRequestHeaders().getFirst("X-File-Parse-Timestamp");
                        Mac mac=Mac.getInstance("HmacSHA256"); mac.init(new SecretKeySpec(SIGNING_KEY,"HmacSHA256"));
                        assertThat(exchange.getRequestHeaders().getFirst("X-File-Parse-Signature")).isEqualTo("sha256="+HexFormat.of().formatHex(mac.doFinal((timestamp+"."+payload).getBytes(StandardCharsets.UTF_8))));
                        JsonNode decoded=JSON.readTree(payload);
                        assertThat(decoded.path("tenantId").asText()).isEqualTo("1"); assertThat(decoded.path("sourceAppId").asText()).isEqualTo("1");
                        var previous=CALLBACKS.putIfAbsent(event,decoded); if(previous!=null) assertThat(decoded).isEqualTo(previous);
                        status=DELIVERIES.computeIfAbsent(event,ignored -> new AtomicInteger()).incrementAndGet()==1?503:204;
                    } else status=404;
                } catch(Throwable failure) { REMOTE_FAILURE.compareAndSet(null,failure); status=500; }
                exchange.sendResponseHeaders(status,status==204?-1:body.length); if(status!=204) exchange.getResponseBody().write(body); exchange.close();
            });
            server.start(); return server;
        } catch(Exception failure) { throw new IllegalStateException(failure); }
    }
    private static URI managedOcrEndpoint() {
        return URI.create("https://127.0.0.1:" + MANAGED_OCR.getAddress().getPort() + "/registered-ocr");
    }

    private static com.sun.net.httpserver.HttpsServer managedOcr() {
        try {
            var server = com.sun.net.httpserver.HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setHttpsConfigurator(new com.sun.net.httpserver.HttpsConfigurator(OCR_TLS.sslContext()));
            server.createContext("/registered-ocr", exchange -> {
                try {
                    CALLS.incrementAndGet();
                    assertThat(exchange.getRequestMethod()).isEqualTo("POST");
                    assertThat(exchange.getRequestHeaders().getFirst("Authorization")).isEqualTo(MANAGED_OCR_HEADER);
                    var request = JSON.readTree(exchange.getRequestBody());
                    assertThat(request.path("recognitionType").asText()).isEqualTo("GENERAL_TEXT");
                    assertThat(request.at("/file/contentType").asText()).isEqualTo("image/png");
                    assertThat(request.at("/file/filename").asText()).isNotBlank();
                    URI source = URI.create(request.at("/file/url").asText());
                    assertThat(source.getHost()).isEqualTo("127.0.0.1");
                    assertThat(source.getPort()).isEqualTo(MINIO.getMappedPort(9000));
                    var response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(source).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
                    assertThat(response.statusCode()).isEqualTo(200);
                    var image = ImageIO.read(new ByteArrayInputStream(response.body()));
                    if ("region-retry".equals(SCENARIO.get())) {
                        String page = image.getRGB(0, 0) == java.awt.Color.BLACK.getRGB() ? "black" : "white";
                        int calls = PROVIDER_CALLS.computeIfAbsent("region-retry:custom-http:" + page, ignored -> new AtomicInteger())
                                .incrementAndGet();
                        if ("black".equals(page) && calls == 1) {
                            exchange.sendResponseHeaders(503, -1);
                            return;
                        }
                    }
                    var geometry = new io.saasforge.ocr.adapter.provider.OcrLayoutBuilder("custom-http", image.getWidth(), image.getHeight(), 0);
                    geometry.block(io.saasforge.ocr.domain.OcrLayout.BlockKind.TEXT, "Label", 99,
                            geometry.region(rectangle(5, 10, 25, 20)), "/textBlocks/0");
                    geometry.block(io.saasforge.ocr.domain.OcrLayout.BlockKind.TEXT, " Synthetic value ", 99,
                            geometry.region(rectangle(35, 10, 95, 20)), "/textBlocks/1");
                    if ("cancel".equals(SCENARIO.get()) && CANCEL_CALL_STARTED.getCount() > 0) {
                        CANCEL_CALL_STARTED.countDown();
                        assertThat(CANCEL_CALL_RELEASE.await(5, TimeUnit.SECONDS)).isTrue();
                    }
                    byte[] body = JSON.writeValueAsBytes(Map.of("providerRequestId", "fixture-managed-" + CALLS.get(),
                            "documentType", "GENERAL_TEXT", "textBlocks", List.of(Map.of("text", "Label", "confidence", .99),
                                    Map.of("text", " Synthetic value ", "confidence", .99)),
                            "layout", geometry.build(io.saasforge.ocr.domain.OcrRecognitionType.GENERAL_TEXT)));
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                } catch (IOException closed) {
                    if (!"cancel".equals(SCENARIO.get())) REMOTE_FAILURE.compareAndSet(null, closed);
                } catch (Throwable failure) {
                    REMOTE_FAILURE.compareAndSet(null, failure);
                    exchange.sendResponseHeaders(500, -1);
                } finally {
                    exchange.close();
                }
            });
            server.start();
            return server;
        } catch (IOException failure) {
            throw new IllegalStateException("FILE_PARSE_OCR_TLS_FIXTURE_UNAVAILABLE", failure);
        }
    }

    private static List<io.saasforge.ocr.domain.OcrLayout.Point> rectangle(int left, int top, int right, int bottom) {
        return List.of(new io.saasforge.ocr.domain.OcrLayout.Point(left, top),
                new io.saasforge.ocr.domain.OcrLayout.Point(right, top),
                new io.saasforge.ocr.domain.OcrLayout.Point(right, bottom),
                new io.saasforge.ocr.domain.OcrLayout.Point(left, bottom));
    }

    @RestController
    @RequirePrincipal(PrincipalType.SYS_USER)
    @AllowAuthenticationMethods(AuthenticationMethod.BEARER)
    static class BusinessController {
        private final FileParseBusinessSubmissionService submissions;
        BusinessController(FileParseBusinessSubmissionService submissions) { this.submissions=submissions; }
        @PostMapping("/api/v1/task7/submit")
        @RequirePermission(permissionCode="file-parsing:request:submit",resourceCode="file-parsing:request",scope=DataScopeType.ALL)
        public WebResponse<?> submit(@RequestBody Input input) {
            return WebResponse.success(submissions.submit(new SubmitBusinessFileParseCommand(SecurityContextHolder.requireContext(),"task7-entry",
                    List.of(new SubmitFileParseInputItemCommand(input.fileCode(),input.fileCode(),input.filename(),"image/png",input.sizeBytes(),input.checksumSha256(),0,FileParseInputSourceKind.BOUND_FILE)),new FileParseBusinessReference(BIZ,"document-1"),input.key())));
        }
        @PostMapping("/api/v1/task7/batch")
        @RequirePermission(permissionCode="file-parsing:request:submit",resourceCode="file-parsing:request",scope=DataScopeType.ALL)
        public WebResponse<?> batch(@RequestBody Batch batch) {
            List<SubmitFileParseInputItemCommand> inputs=new ArrayList<>();
            for(var input:batch.inputs()) inputs.add(new SubmitFileParseInputItemCommand(input.fileCode(),input.fileCode(),input.filename(),"image/png",input.sizeBytes(),input.checksumSha256(),inputs.size(),FileParseInputSourceKind.BOUND_FILE));
            return WebResponse.success(submissions.submit(new SubmitBusinessFileParseCommand(SecurityContextHolder.requireContext(),batch.profileCode(),inputs,new FileParseBusinessReference(BIZ,"document-1"),batch.key())));
        }
        record Batch(String profileCode,String key,List<Input> inputs) { }
        record Input(String fileCode,String filename,Long sizeBytes,String checksumSha256,String key) { }
    }
    static final class NameProjection implements io.saasforge.fileparsing.port.FileParseProjectionTransform {
        @Override public io.saasforge.fileparsing.core.transform.FileParseProjectionDescriptor descriptor() {
            return new io.saasforge.fileparsing.core.transform.FileParseProjectionDescriptor("task7.project-name","1",
                    io.saasforge.fileparsing.core.transform.FileParseImplementationDigests.of(NameProjection.class),FileParseStageCode.MAP,
                    JSON.readTree("{\"type\":\"object\",\"additionalProperties\":false}"),io.saasforge.fileparsing.core.transform.FileParseProjectionDescriptor.Limits.DEFAULT);
        }
        @Override public io.saasforge.fileparsing.core.transform.FileParseTransformEngine.Result execute(io.saasforge.fileparsing.core.transform.FileParseProjectionInput input) {
            var candidate=input.candidates().getFirst();
            var name=candidate.value().at("/fields/name");
            return new io.saasforge.fileparsing.core.transform.FileParseTransformEngine.Result(JSON.createObjectNode().set("name",name.deepCopy()),
                    List.of(new io.saasforge.fileparsing.core.transform.FileParseTransformEngine.Trace("/fields/name","/name","task7-name","1",
                            io.saasforge.fileparsing.core.transform.FileParseTransformEngine.Operation.MAP,candidate.sourceRefs(),name,name)),List.of());
        }
    }
    @TestConfiguration(proxyBeanMethods=false)
    static class FixtureConfiguration {
        @Bean NameProjection projectName() { return new NameProjection(); }
        @Bean
        @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "saasforge.test.managedHttpOcrOnly", havingValue = "true")
        io.saasforge.fileparsing.application.scheduling.FileParseResourceRegistration managedFixtureCpuCapacity(
                io.saasforge.fileparsing.config.FileParsingProperties properties) {
            // Cancellation can keep both original CPU leases active through their deadlines.
            // Give the restarted Golden branches capacity while preserving the production OCR policy.
            var policy = new io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy(false, Set.of(),
                    "cpu:local:flow:local", 4, 4, properties.getResourceAdmissionsPerMinute(), Duration.ofMinutes(1),
                    Duration.ofSeconds(30), properties.getResourcePolicyGeneration());
            return new io.saasforge.fileparsing.application.scheduling.FileParseResourceRegistration("cpu", "local", "flow", 1L, policy);
        }

        @Bean io.saasforge.ocr.application.OcrExecutionProfileRegistry goldenOcrProfiles() {
            return new io.saasforge.ocr.application.OcrExecutionProfileRegistry(List.of(
                    new io.saasforge.ocr.application.OcrExecutionProfileRegistry.RegisteredProfile(1L, "task7-local", "1",
                            fixtureOcrCode(), managedOcrFixture() ? Map.of() : Map.of("protocol", "BASE64_FORM"), true),
                    new io.saasforge.ocr.application.OcrExecutionProfileRegistry.RegisteredProfile(
                            1L, REGION_PROFILE, "1", "custom-http", Map.of(), true)));
        }
        @Bean Declarables topology() {
            var declarations=new ArrayList<org.springframework.amqp.core.Declarable>();
            for(String channel:List.of("domain-event","async-job")) { var exchange=new DirectExchange("task7-"+channel); var queue=new Queue("task7-"+channel); declarations.add(exchange); declarations.add(queue); declarations.add(BindingBuilder.bind(queue).to(exchange).with(channel)); }
            return new Declarables(declarations);
        }
        @Bean FileParseUrlDownloader downloader() { return new HttpFileParseUrlDownloader(new HttpFileParseUrlDownloader.Policy(Set.of("127.0.0.1"),1024*1024,Duration.ofSeconds(5),0,true)); }
        @Bean FlywayMigrationStrategy fileParseDeliveryLegacyFixture() {
            return flyway -> FileParseDeliveryAdoptionFixture.migrateLegacy(flyway,
                    new FileParseDeliveryAdoptionFactory.LegacySubscription(1L, 1L, "task7", remoteUrl("/callback"),
                            "test:task7", Set.of(FileParseCompletionFact.Kind.values()), true), SIGNING_KEY,
                    Map.of("OCR_ENABLED", "true", "OCR_CUSTOM_HTTP_AUTH_MODE", "AUTHENTICATED", "OCR_CUSTOM_HTTP_BASE_URL", managedOcrEndpoint().toString(),
                            "OCR_CUSTOM_HTTP_AUTHORIZATION", MANAGED_OCR_HEADER));
        }
        @Bean("managedProviderHttpClient") HttpClient fixtureManagedProviderClient() {
            return HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                    .sslContext(OCR_TLS.sslContext()).build();
        }
        @Bean FileParseStageProcessor classify() {
            return new FileParseStageProcessor() {
                @Override public FileParseProcessorDescriptor descriptor() { return FileParseProcessorDescriptor.builder("task7.classify","1",FileParseStageCode.PREPARSE).supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS)).inputRoles(Set.of(FileParseArtifactRole.PREPROCESS_PAGE)).build(); }
                @Override public long maximumInputBytes() { return 1024*1024; }
                @Override public long maximumOutputBytes() { return 1024*1024; }
                @Override public FileParseProcessorResult execute(FileParseProcessorContext context) {
                    var probes=new LinkedHashMap<String,Object>();
                    context.requireWorkspace().groups().forEach(group -> probes.put(group.groupId().toString(),Map.of("documentType","SYNTHETIC","confidence",1)));
                    var output=new LinkedHashMap<String,Object>(context.safeInputs()); output.put("documentProbes",probes);
                    return FileParseProcessorResult.success(output);
                }
            };
        }
        @Bean FileParseBusinessHandler document(JdbcTemplate jdbc,Clock clock) {
            return new FileParseBusinessHandler() {
                @Override public String handlerCode() { return "task7.document"; }
                @Override public void requireAccess(FileParseBusinessContext ctx,FileParseBusinessReference ref,FileParseBusinessAction action) {
                    if(REVOKED.get()) throw new io.saasforge.error.ApplicationException(io.saasforge.error.ErrorType.FORBIDDEN,"SYNTHETIC_SOURCE_REVOKED","synthetic source access revoked");
                    if(!BIZ.equals(ref.bizType()) || ctx.appId()!=1L || ctx.tenantId()!=1L || ctx.principalId()!=1L) throw new IllegalArgumentException("synthetic business access denied");
                }
                @Override public FileParseBusinessReadScope resolveReadScope(FileParseBusinessContext ctx,FileParseBusinessAction action,FileParseBusinessReadCriteria criteria) { return FileParseBusinessReadScope.all(); }
                @Override public FileParseSubmissionAuthorization authorizeSubmission(FileParseBusinessContext ctx,FileParseBusinessReference ref,String fileCode) { requireAccess(ctx,ref,FileParseBusinessAction.OPERATE); return new FileParseSubmissionAuthorization(fileCode,ref,new FileParseSourceBinding(BIZ,ref.bizId(),"INPUT")); }
                @Override public FileParseSourceBinding authorizeSourceImport(FileParseBusinessContext ctx,FileParseBusinessReference ref) { requireAccess(ctx,ref,FileParseBusinessAction.OPERATE); return new FileParseSourceBinding(BIZ,ref.bizId(),"INPUT"); }
                @Override public BusinessMatchResult match(FileParseBusinessContext ctx,FileParseBusinessReference ref,FileParseCandidateView candidate) { return BusinessMatchResult.matched(); }
                @Override public BusinessValidationResult validate(FileParseBusinessContext ctx,FileParseBusinessReference ref,FileParseCandidateView candidate) { requireAccess(ctx,ref,FileParseBusinessAction.OPERATE); return BusinessValidationResult.valid(); }
                @Override public BusinessAdoptionResult adopt(FileParseBusinessContext ctx,FileParseBusinessReference ref,FileParseReviewedCandidate candidate) {
                    requireAccess(ctx,ref,FileParseBusinessAction.OPERATE);
                    jdbc.update("insert into task7_adoption values(?,?,?,?,?,?,cast(? as jsonb))",ctx.tenantId(),ctx.appId(),candidate.identity().candidateItemId(),candidate.identity().requestId(),ctx.principalId(),java.sql.Timestamp.from(clock.instant()),JSON.writeValueAsString(candidate.candidate()));
                    return new BusinessAdoptionResult(BIZ,ref.bizId(),"ADOPTED");
                }
            };
        }
    }
}
