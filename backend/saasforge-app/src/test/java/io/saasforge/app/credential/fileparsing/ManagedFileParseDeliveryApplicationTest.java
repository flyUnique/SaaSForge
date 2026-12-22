package io.saasforge.app.credential.fileparsing;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.http.BoundedPinnedHttpTransport;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialActionMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialRecordMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialSecretMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialVersionMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.MybatisCredentialRepository;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.service.RotateCredentialCommand;
import io.saasforge.credential.port.CredentialCipherPort;
import io.saasforge.credential.port.CredentialEnvelopeStore;
import io.saasforge.credential.port.CredentialMaterialCodec;
import io.saasforge.credential.port.CredentialMaterialValidationPort;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.model.StandardEventContext;
import io.saasforge.fileparsing.adapter.delivery.FileParseHttpDeliveryJobHandler;
import io.saasforge.fileparsing.application.delivery.FileParseCompletionDeliveryListener;
import io.saasforge.fileparsing.application.delivery.FileParseDeliveryJobPayload;
import io.saasforge.fileparsing.application.delivery.FileParseDeliverySubscriptionRepository;
import io.saasforge.fileparsing.application.delivery.FileParseDeliverySubscriptionService;
import io.saasforge.fileparsing.core.delivery.FileParseDeliverySubscription;
import io.saasforge.fileparsing.config.FileParseDeliveryProperties;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.SecurityContext;
import io.saasforge.testsupport.ControlledHttpsIdentity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"saasforge.redis.enabled=false", "saasforge.messaging.enabled=false",
                "saasforge.async-task.retry-delay=25ms", "saasforge.bootstrap.admin.enabled=true",
                "saasforge.bootstrap.admin.execution-id=file-parse-managed-test"})
class ManagedFileParseDeliveryApplicationTest {
    private static final String API = "/api/v1/file-parsing/delivery-subscriptions";
    private static final String ORIGIN = "http://127.0.0.1:15173";
    private static final String PASSWORD = "Synthetic-" + UUID.randomUUID();
    private static final byte[] KEY = "fixture-hmac-16!".getBytes(StandardCharsets.UTF_8);
    private static final HttpServer APPROVED_RECEIVER = loopbackReceiver();
    private static final CredentialScope OWNER = new CredentialScope(1L, 1L);
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired org.springframework.context.ApplicationContext beans;
    @Autowired AuthTokenService tokens;
    @Autowired IamAuthenticationService authentication;
    @Autowired AppContextResolver apps;
    @Autowired CredentialManagementService credentials;
    @Autowired CredentialAdoptionReadiness readiness;
    @Autowired AsyncJobRepository jobs;
    @Autowired AsyncJobWorker worker;
    @Autowired AsyncJobService jobService;
    @Autowired FileParseDeliverySubscriptionService maintenance;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactions;
    @Autowired FileParseDeliverySubscriptionRepository subscriptions;
    @Autowired ManagedFileParseDeliveryCredentials bridge;
    @Autowired FileParseDeliveryAuthority authority;
    @Autowired io.saasforge.credential.core.service.CredentialAccessService vault;
    @Autowired io.saasforge.credential.port.CredentialBindingRepository credentialBindings;
    @Autowired @Qualifier("fileParseCandidateReadyDeliveryListener") FileParseCompletionDeliveryListener listener;
    @Autowired FileParseDeliveryProperties properties;
    @Autowired ObjectMapper json;
    @Autowired Clock clock;
    private final HttpClient client = HttpClient.newHttpClient();
    private SecurityContext user;
    private String token;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("saasforge.bootstrap.admin.username", () -> "admin");
        registry.add("saasforge.bootstrap.admin.password", () -> PASSWORD);
        registry.add("saasforge.file-parsing.delivery.approved-loopback-endpoints[0].app-id", () -> "1");
        registry.add("saasforge.file-parsing.delivery.approved-loopback-endpoints[0].tenant-id", () -> "1");
        registry.add("saasforge.file-parsing.delivery.approved-loopback-endpoints[0].endpoint",
                ManagedFileParseDeliveryApplicationTest::approvedLoopbackAddress);
        registry.add("saasforge.credential.keyring.active-version", () -> FileParseDeliveryAdoptionFixture.KEYRING_VERSION);
        registry.add("saasforge.credential.keyring.keys." + FileParseDeliveryAdoptionFixture.KEYRING_VERSION,
                () -> FileParseDeliveryAdoptionFixture.KEYRING_KEY);
    }

    @BeforeEach
    void login() throws Exception {
        jdbc.update("update sys_app_client set allowed_origins=cast(? as jsonb) where client_code='platform-admin-web'",
                json.writeValueAsString(List.of(ORIGIN)));
        token = request("POST", "/api/v1/auth/login",
                Map.of("clientCode", "platform-admin-web", "account", "admin", "password", PASSWORD), 200).path("accessToken").asText();
        var claims = tokens.parse(token);
        user = authentication.createSecurityContext(claims.principalId(), claims.tenantId(),
                apps.requireAppContext(claims.appId())).withSessionId(claims.sessionId());
    }

    @Test
    void startsWithVerifiedEmptyAndSendsTheOriginalWireAcrossAnActualJobRetry() throws Exception {
        assertThat(readiness.status(FileParseDeliveryCutover.BATCH, FileParseDeliveryCutover.STAGE, false))
                .isEqualTo(CredentialAdoptionReadiness.Status.VERIFIED_EMPTY);
        var received = new CopyOnWriteArrayList<Received>();
        var callbacks = new AtomicInteger();
        var server = APPROVED_RECEIVER;
        server.createContext("/wire", exchange -> {
            received.add(receive(exchange));
            byte[] body = "remote-body-must-not-be-persisted".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(callbacks.getAndIncrement() == 0 ? 503 : 200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            var root = createCredential("loopback-hmac", CredentialMaterial.SigningAlgorithm.NATIVE_HMAC_SHA256, KEY);
            var wrong = createCredential("wrong-algorithm", CredentialMaterial.SigningAlgorithm.HMAC_SHA256, new byte[32]);
            String address = approvedLoopbackAddress();
            request("POST", API, create("loopback", address, wrong.id()), 400);
            assertThat(subscriptions.subscriptions(1L, 1L)).noneMatch(row -> "loopback".equals(row.code()));
            var created = request("POST", API, create("loopback", address, root.id()), 200);
            assertThat(created.path("credentialId").asText()).isEqualTo(root.id().toString());
            assertThat(created.path("versionNo").asText()).isEqualTo("0");
            Long id = Long.valueOf(created.path("id").asText());
            request("PUT", API + "/" + id, update(address + "/suffix", root.id(), "0"), 403);
            var exact = subscriptions.find(1L, 1L, id).orElseThrow();
            assertThat(authority.targetAllowed(exact)).isTrue();
            assertThat(authority.targetAllowed(new FileParseDeliverySubscription(id, 1L, 2L, exact.code(),
                    exact.definition(), exact.versionNo(), exact.bindingId()))).isFalse();
            var binding = credentialBindings.find(OWNER, exact.bindingId()).orElseThrow();
            var platform = new io.saasforge.credential.core.model.CredentialUseContext(OWNER, OWNER,
                    binding.consumer(), binding.purpose(), binding.consumerPolicy(), clock.instant().plusSeconds(5),
                    new io.saasforge.credential.core.model.CredentialExecution.Platform(1L, "fixture:platform"),
                    binding.bindingGeneration());
            assertThatThrownBy(() -> vault.openMaterial(platform, binding.id())).isInstanceOf(CredentialException.class);

            assertThat(jdbc.queryForMap("select created_by_type, created_by_id from file_parse_delivery_subscription where id=?", id))
                    .containsEntry("created_by_type", "SYS_USER").containsEntry("created_by_id", user.actor().actorId());

            var page = request("GET", API + "?pageNo=1&pageSize=1", null, 200);
            assertThat(page.path("pageSize").asInt()).isEqualTo(1);
            assertThat(page.path("items").size()).isEqualTo(1);
            request("GET", API + "?pageNo=1&pageSize=101", null, 400);

            var event = event("event-loopback");
            listener.onEvent(event);
            listener.onEvent(event);
            var job = job("event-loopback", "loopback");
            assertThat(job.payload()).containsEntry("subscriptionId", id.toString())
                    .containsEntry("materialVersion", "1").containsEntry("subscriptionVersion", "0");
            assertThat(job.payload().toString()).doesNotContain(address, Base64.getEncoder().encodeToString(KEY));
            assertThat(worker.runById(job.jobId())).isTrue();
            assertThat(jobs.findById(job.jobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.WAITING_RETRY);
            await().atMost(Duration.ofSeconds(3)).until(() -> worker.runById(job.jobId()));
            var result = jobs.findById(job.jobId()).orElseThrow();
            assertThat(result.status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
            assertThat(result.attempts()).isEqualTo(2);
            assertThat(result.resultPayload()).containsEntry("deliveryStatus", "ACKNOWLEDGED").doesNotContainKey("responseBody");
            assertThat(result.resultPayload().toString()).doesNotContain("remote-body-must-not-be-persisted", address);
            assertThat(received).hasSize(2);
            assertThat(received).allSatisfy(value -> assertWire(value, "event-loopback"));
            assertThat(received.getFirst().body()).isEqualTo(received.getLast().body());
            assertThat(jdbc.queryForList("""
                    select execution_reference from credential_use_log
                    where credential_id=? and admission_phase='DISPATCH_ADMITTED' order by id
                    """, String.class, root.id())).containsExactly("async-job:" + job.jobId() + ":attempt:1",
                    "async-job:" + job.jobId() + ":attempt:2");
            var withdrawn = event("event-loopback-approval-withdrawn");
            listener.onEvent(withdrawn);
            var pending = job(withdrawn.eventId(), "loopback");
            var approvals = properties.getApprovedLoopbackEndpoints();
            try {
                properties.setApprovedLoopbackEndpoints(List.of());
                assertThat(worker.runById(pending.jobId())).isTrue();
                assertThat(callbacks.get()).isEqualTo(2);
            } finally {
                properties.setApprovedLoopbackEndpoints(approvals);
            }
            var lawfulEdit = new java.util.LinkedHashMap<>(update(address, root.id(), "0"));
            lawfulEdit.put("eventKinds", List.of("CANDIDATE_READY", "PARSING_FAILED"));
            assertThat(request("PUT", API + "/" + id, lawfulEdit, 200).path("versionNo").asText()).isEqualTo("1");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void ordinaryWriterCannotAuthorizeAnArbitraryLocalEndpoint() throws Exception {
        var root = createCredential("local-policy", CredentialMaterial.SigningAlgorithm.NATIVE_HMAC_SHA256, KEY);
        var input = create("unapproved-local", "http://localhost:9876/internal", root.id());
        request("POST", API, input, 403);
        var forbiddenSwitch = new java.util.LinkedHashMap<>(input);
        forbiddenSwitch.put("allowLoopbackHttp", true);
        request("POST", API, forbiddenSwitch, 400);
    }

    @ParameterizedTest
    @ValueSource(strings = {FileParseDeliveryJobPayload.JOB_TYPE, "ordinary-job"})
    void genericCreateCannotUseDeliveryTypeOrReserveItsKey(String jobType) throws Exception {
        String key = FileParseDeliveryJobPayload.JOB_TYPE.equals(jobType) ? "unrelated-key" : "file-parse-delivery:fake:other";
        request("POST", "/api/v1/async-jobs", Map.of("jobType", jobType, "bizType", "fixture",
                "bizId", "9001", "payload", Map.of(), "maxAttempts", 2, "idempotencyKey", key,
                "triggerMode", "SCHEDULED"), 404);
    }

    @Test
    void terminalLegacyDeliveryIsReadableButCannotBeReactivated() throws Exception {
        var root = createCredential("legacy-history", CredentialMaterial.SigningAlgorithm.NATIVE_HMAC_SHA256, KEY);
        request("POST", API, create("old", "https://callbacks.example.com/legacy", root.id()), 200);
        var event = event("event-legacy");
        var payload = FileParseDeliveryJobPayload.fromEvent(event, "old", apps, json);
        String historical = json.writeValueAsString(Map.of("eventId", payload.eventId(), "eventType", payload.eventType(),
                "subscriptionCode", payload.subscriptionCode(), "canonicalBody", payload.canonicalBody()));
        jdbc.update("""
                insert into async_job(job_id,tenant_id,source_app_id,job_type,biz_type,biz_id,idempotency_key,
                    trigger_mode,status,payload,max_attempts,next_run_at,created_at,updated_at,requested_by_type,execution_scope)
                values(767001,1,1,'FILE_PARSE_COMPLETION_DELIVERY','FILE_PARSE_COMPLETION_DELIVERY','301',
                    'file-parse-delivery:event-legacy:old','SCHEDULED','FAILED',cast(? as jsonb),
                    5,now(),now(),now(),'SYSTEM','APP')
                """, historical);
        listener.onEvent(event);
        assertThat(job("event-legacy", "old").jobId()).isEqualTo(767001L);
        assertThat(job("event-legacy", "old").payload()).doesNotContainKey("subscriptionId");
        request("GET", "/api/v1/async-jobs/767001", null, 200);
        request("POST", "/api/v1/async-jobs/767001/retry", null, 409);
        assertThat(jobs.findById(767001L).orElseThrow().status()).isEqualTo(AsyncJobStatus.FAILED);
    }

    @Test
    void concurrentActiveEditSelectsTheLockedCurrentSubscription() throws Exception {
        var root = createCredential("concurrent-hmac", CredentialMaterial.SigningAlgorithm.NATIVE_HMAC_SHA256, KEY);
        var created = request("POST", API, create("concurrent-edit", "https://callbacks.example.com/v1", root.id()), 200);
        long id = created.path("id").asLong();
        var before = subscriptions.find(1L, 1L, id).orElseThrow();
        var next = new FileParseDeliverySubscription.Definition(URI.create("https://callbacks.example.com/v2"),
                before.definition().kinds(), true, false);
        var event = event("event-concurrent-owner-edit");
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var fromStaleRead = new FileParseCompletionDeliveryListener((appId, tenantId) -> {
                try {
                    executor.submit(() -> maintenance.update(user, id, 0, next, root.id())).get(5, java.util.concurrent.TimeUnit.SECONDS);
                } catch (Exception failed) {
                    throw new AssertionError(failed);
                }
                return List.of(before);
            }, bridge, jobService, apps, properties, json);
            new org.springframework.transaction.support.TransactionTemplate(transactions)
                    .executeWithoutResult(tx -> fromStaleRead.onEvent(event));
        }
        assertThat(jobs.findByIdempotencyKey(ExecutionScope.APP, 1L, 1L,
                "file-parse-delivery:" + event.eventId() + ":concurrent-edit")).hasValueSatisfying(job ->
                assertThat(job.payload()).containsEntry("subscriptionVersion", "1"));
    }

    @Test
    void nativeHmacUnderSixteenBytesCannotBindToFileParse() throws Exception {
        var shortKey = createCredential("small-bind", CredentialMaterial.SigningAlgorithm.NATIVE_HMAC_SHA256, new byte[15]);
        request("POST", API, create("small-bind", "https://callbacks.example.com/bind", shortKey.id()), 400);
    }

    @Test
    void activeFileParseBindingRejectsRotationToAShortKey() throws Exception {
        var root = createCredential("small-rotation", CredentialMaterial.SigningAlgorithm.NATIVE_HMAC_SHA256, KEY);
        request("POST", API, create("small-rotation", "https://callbacks.example.com/rotate", root.id()), 200);
        assertThatThrownBy(() -> credentials.rotate(user, new RotateCredentialCommand(OWNER, root.id(), root.versionNo(),
                material(CredentialMaterial.SigningAlgorithm.NATIVE_HMAC_SHA256, new byte[15]), null)))
                .isInstanceOf(CredentialException.class).hasMessage("FILE_PARSE_DELIVERY_SIGNING_KEY_TOO_SHORT");
    }

    @Test
    void olderNativeSigningVersionNeedsAnAuthorizedRotationBeforeBinding() throws Exception {
        var legacyProjection = new MybatisCredentialRepository(beans.getBean(CredentialRecordMapper.class),
                beans.getBean(CredentialVersionMapper.class), beans.getBean(CredentialSecretMapper.class),
                beans.getBean(CredentialActionMapper.class), beans.getBean(CredentialEnvelopeStore.class), false);
        var historical = new CredentialManagementService(legacyProjection, beans.getBean(CredentialCipherPort.class),
                beans.getBean(CredentialMaterialCodec.class), beans.getBean(CredentialUnitOfWork.class),
                MybatisPlusIdGenerator::nextId, clock, beans.getBean(CredentialMaterialValidationPort.class));
        var root = historical.create(user, new CreateCredentialCommand(OWNER, "older-hmac", "older-hmac",
                material(CredentialMaterial.SigningAlgorithm.NATIVE_HMAC_SHA256, KEY), null));
        assertThat(jdbc.queryForObject("select symmetric_signing_key_bytes from credential_version where credential_id=?",
                Integer.class, root.id())).isNull();
        var input = create("older-hmac", "https://callbacks.example.com/older", root.id());
        request("POST", API, input, 400);
        var rotated = credentials.rotate(user, new RotateCredentialCommand(OWNER, root.id(), root.versionNo(),
                material(CredentialMaterial.SigningAlgorithm.NATIVE_HMAC_SHA256, KEY), null));
        assertThat(rotated.currentVersion()).isEqualTo(2L);
        request("POST", API, input, 200);
    }

    @Test
    void controlledHttpsPinsTheOriginalTlsIdentityAndStaleMaterialOrRevisionNeverSends() throws Exception {
        var received = new CopyOnWriteArrayList<Received>();
        try (var identity = ControlledHttpsIdentity.create(List.of("file-parse-callback.test"))) {
            var server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setHttpsConfigurator(new HttpsConfigurator(identity.sslContext()));
            server.createContext("/wire", exchange -> {
                received.add(receive(exchange));
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
            });
            server.start();
            try {
                var root = createCredential("https-hmac", CredentialMaterial.SigningAlgorithm.NATIVE_HMAC_SHA256, KEY);
                String address = "https://file-parse-callback.test:" + server.getAddress().getPort() + "/wire";
                var created = request("POST", API, create("https", address, root.id()), 200);
                Long id = Long.valueOf(created.path("id").asText());
                var event = event("event-https");
                listener.onEvent(event);
                var job = claim(job("event-https", "https"));
                var controlled = new FileParseHttpDeliveryJobHandler(subscriptions, bridge,
                        new BoundedPinnedHttpTransport(identity.sslContext()), (target, timeout) -> {
                            assertThat(target.endpoint().getHost()).isEqualTo("file-parse-callback.test");
                            return List.of(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}));
                        }, properties, clock, json);
                assertThat(controlled.handle(job).succeeded()).isTrue();
                assertThat(received).hasSize(1);
                assertWire(received.getFirst(), "event-https");

                listener.onEvent(event("event-rotate"));
                var rotating = claim(job("event-rotate", "https"));
                var row = subscriptions.find(1L, 1L, id).orElseThrow();
                var admission = FileParseDeliveryJobPayload.fromJob(rotating, json).admission();
                try (var lease = bridge.open(rotating, row, admission)) {
                    credentials.rotate(user, new RotateCredentialCommand(OWNER, root.id(), root.versionNo(), material(
                            CredentialMaterial.SigningAlgorithm.NATIVE_HMAC_SHA256, KEY), null));
                    assertThatThrownBy(lease::consumePermit).isInstanceOf(CredentialException.class);
                }
                assertThat(controlled.handle(rotating).succeeded()).isFalse();
                assertThat(received).hasSize(1);

                var staleEvent = event("event-stale-subscription");
                listener.onEvent(staleEvent);
                var stale = job(staleEvent.eventId(), "https");
                var changed = request("PUT", API + "/" + id, update(address + "-replacement", root.id(), "0"), 200);
                assertThat(changed.path("versionNo").asText()).isEqualTo("1");
                request("PUT", API + "/" + id, update(address, root.id(), "0"), 409);
                listener.onEvent(staleEvent);
                assertThat(job(staleEvent.eventId(), "https").jobId()).isEqualTo(stale.jobId());
                assertThat(job(staleEvent.eventId(), "https").payload()).isEqualTo(stale.payload());
                assertThat(worker.runById(stale.jobId())).isTrue();
                assertThat(jobs.findById(stale.jobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.FAILED);
                request("POST", "/api/v1/async-jobs/" + stale.jobId() + "/retry", null, 200);
                assertThat(jobs.findById(stale.jobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.PENDING);
                request("POST", "/api/v1/async-jobs/" + stale.jobId() + "/cancel", null, 200);
                assertThat(jobs.findById(stale.jobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.CANCELLED);
                assertThat(received).hasSize(1);
            } finally {
                server.stop(0);
            }
        }
    }

    private io.saasforge.credential.core.model.CredentialRecord createCredential(String code,
            CredentialMaterial.SigningAlgorithm algorithm, byte[] key) {
        return credentials.create(user, new CreateCredentialCommand(OWNER, code, code, material(algorithm, key), null));
    }

    private static CredentialMaterial.SigningKey material(CredentialMaterial.SigningAlgorithm algorithm, byte[] key) {
        return new CredentialMaterial.SigningKey(algorithm, Base64.getEncoder().encodeToString(key));
    }

    private static Map<String, Object> create(String code, String target, Long credential) {
        return Map.of("code", code, "endpoint", target, "active", true,
                "eventKinds", List.of("CANDIDATE_READY"), "credentialId", credential.toString());
    }

    private static Map<String, Object> update(String target, Long credential, String version) {
        return Map.of("versionNo", version, "endpoint", target, "active", true,
                "eventKinds", List.of("CANDIDATE_READY"), "credentialId", credential.toString());
    }

    private EventEnvelope event(String eventId) {
        var time = clock.instant();
        return new EventEnvelope(eventId, "file-parsing.candidate-ready", 1, "file-parse-request", "301", time,
                Map.of("requestId", "301", "resultId", "302", "candidateItemId", "303", "resultDigest", "a".repeat(64),
                        "status", "READY", "occurredAt", time.toString(), "executionReference", "job:304"),
                new StandardEventContext(1L, apps.requireAppContext(1L), "file-parse-test").toEventContext().values());
    }

    private AsyncJob job(String eventId, String code) {
        return jobs.findByIdempotencyKey(ExecutionScope.APP, 1L, 1L, "file-parse-delivery:" + eventId + ":" + code).orElseThrow();
    }

    private AsyncJob claim(AsyncJob job) {
        return jobs.claimById(job.jobId(), clock.instant()).orElseThrow();
    }

    private JsonNode request(String method, String path, Object body, int expected) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(15))
                .header("Origin", ORIGIN);
        if (token != null) builder.header("Authorization", "Bearer " + token);
        if (body != null) builder.header("Content-Type", "application/json");
        var response = client.send(builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(method + " " + path + " " + response.body()).isEqualTo(expected);
        assertThat(response.body()).doesNotContain(Base64.getEncoder().encodeToString(KEY), "remote-body-must-not-be-persisted");
        return json.readTree(response.body()).path("data");
    }

    private static HttpServer loopbackReceiver() {
        try {
            return HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private static String approvedLoopbackAddress() {
        return "http://127.0.0.1:" + APPROVED_RECEIVER.getAddress().getPort() + "/wire";
    }

    private static Received receive(HttpExchange exchange) throws IOException {
        var headers = exchange.getRequestHeaders();
        return new Received(headers.getFirst("X-File-Parse-Event-Id"), headers.getFirst("X-File-Parse-Timestamp"),
                headers.getFirst("X-File-Parse-Signature"), new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
    }

    private static void assertWire(Received received, String eventId) throws Exception {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(KEY, "HmacSHA256"));
        assertThat(received.id()).isEqualTo(eventId);
        assertThat(received.body()).contains("\"sourceAppId\":\"1\"", "\"tenantId\":\"1\"", "\"resultId\":\"302\"");
        assertThat(received.signature()).isEqualTo("sha256=" + HexFormat.of().formatHex(mac.doFinal(
                (received.timestamp() + "." + received.body()).getBytes(StandardCharsets.UTF_8))));
    }

    private record Received(String id, String timestamp, String signature, String body) { }
}
