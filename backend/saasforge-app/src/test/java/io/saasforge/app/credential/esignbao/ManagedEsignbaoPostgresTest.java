package io.saasforge.app.credential.esignbao;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.RotateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialEnvelopeStore;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.esign.adapter.messaging.EsignArchiveSignedFileJobHandler;
import io.saasforge.esign.adapter.messaging.EsignPrepareFlowJobHandler;
import io.saasforge.esign.adapter.provider.esignbao.ControlledEsignbaoNativePeer;
import io.saasforge.esign.adapter.provider.esignbao.EsignbaoOpenApiTransport;
import io.saasforge.esign.adapter.provider.esignbao.EsignbaoPresignedTransfer;
import io.saasforge.esign.application.EsignApplicationService;
import io.saasforge.esign.application.EsignDocumentConversionApplicationService;
import io.saasforge.esign.application.EsignException;
import io.saasforge.esign.application.command.ConvertEsignDocumentCommand;
import io.saasforge.esign.port.EsignDocumentProviderPort;
import io.saasforge.esign.port.EsignFilePort;
import io.saasforge.esign.port.EsignSourceFile;
import io.saasforge.esign.port.EsignProviderPort;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static io.saasforge.app.credential.esignbao.EsignbaoCredentialTarget.CALLBACK;
import static io.saasforge.app.credential.esignbao.EsignbaoCredentialTarget.GLOBAL;
import static io.saasforge.app.credential.esignbao.EsignbaoCredentialTarget.OUTBOUND;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = {SaaSForgeApplication.class, ManagedEsignbaoPostgresTest.ControlledNetwork.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"saasforge.redis.enabled=false", "saasforge.messaging.enabled=false",
                "saasforge.bootstrap.admin.enabled=true", "saasforge.bootstrap.admin.execution-id=managed-esign-fixture",
                "saasforge.esign.provider=esignbao", "saasforge.esign.esignbao.credential-mode=managed"})
class ManagedEsignbaoPostgresTest {
    private static final String OUTBOUND_KEY = "synthetic-esign-outbound-key";
    private static final String CALLBACK_KEY = "synthetic-esign-callback-key";
    private static final String PROVIDER_APP = "esign-fixture-provider-app";
    private static final String ADMIN_PATH = "/api/v1/credential-esignbao-providers";
    private static final JsonMapper JSON = new JsonMapper();
    private static final String CALLBACK_PATH = "/api/v1/esign/providers/esignbao/callback";
    private static final ControlledEsignbaoNativePeer PEER = peer();

    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired IamAuthenticationService authentication;
    @Autowired RefreshSessionService sessions;
    @Autowired AppContextResolver apps;
    @Autowired CredentialAdoptionReadiness readiness;
    @Autowired CredentialManagementService credentials;
    @Autowired CredentialBindingRepository bindingRepository;
    @Autowired AuthTokenService tokens;
    @Autowired ManagedEsignbaoManagement management;
    @Autowired CredentialEnvelopeStore keyEnvelopes;
    @Autowired EsignbaoReceiptRetentionContributor receiptRetention;
    @Autowired EsignApplicationService application;
    @Autowired EsignArchiveSignedFileJobHandler archive;
    @Autowired EsignPrepareFlowJobHandler prepare;
    @Autowired EsignDocumentConversionApplicationService conversion;
    @Autowired EsignProviderPort provider;
    @Autowired EsignDocumentProviderPort documentProvider;
    @Autowired AsyncJobRepository jobs;
    @Autowired TransactionTemplate transactions;
    @Autowired Clock clock;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("saasforge.bootstrap.admin.username", () -> "admin");
        registry.add("saasforge.bootstrap.admin.password", () -> "Synthetic-" + java.util.UUID.randomUUID());
        registry.add("saasforge.credential.keyring.active-version", () -> "test-v1");
        registry.add("saasforge.credential.keyring.keys.test-v1",
                () -> java.util.Base64.getEncoder().encodeToString(new byte[32]));
    }

    @AfterAll static void closePeer() { PEER.close(); }

    @Test
    @Order(1)
    void exactOwnedJobAndSessionUseDifferentNativeAndCallbackBindings() throws Exception {
        assertThat(readiness.status(ManagedEsignbaoConfiguration.BATCH, ManagedEsignbaoConfiguration.STAGE, false))
                .isEqualTo(CredentialAdoptionReadiness.Status.VERIFIED_EMPTY);
        assertThat(provider).isInstanceOf(EsignProviderPort.ExecutionBound.class);
        assertThat(documentProvider).isInstanceOf(EsignDocumentProviderPort.ExecutionBound.class);
        var user = session();
        String adminToken = tokens.issueToken(user).accessToken();
        assertThat(adminRequest(null, "GET", "", null).statusCode()).isEqualTo(401);
        var settings = new EsignbaoCredentialTarget.Configuration(4000, 60_000, 3000, 4096, Set.of(), Set.of(), false);
        var callbackUrl = URI.create("https://saasforge.test" + CALLBACK_PATH);
        var target = register(adminToken, callbackUrl, settings);
        var outbound = bind(user, adminToken, target, OUTBOUND, OUTBOUND_KEY);
        var callback = bind(user, adminToken, target, CALLBACK, CALLBACK_KEY);
        var selected = successful(adminRequest(adminToken, "PUT", "/selection", Map.of(
                "providerId", target.id().toString(), "selectionVersion", "0", "callbackOverlap", false)));
        assertThat(selected.path("selected").asBoolean()).isTrue();
        assertThat(selected.path("configuration").path("timeoutMillis").textValue()).isEqualTo("4000");
        assertThat(successful(adminRequest(adminToken, "GET", "", null)).get(0).path("id").textValue()).isEqualTo(target.id().toString());
        var references = successful(httpRequest(adminToken, "GET",
                "/api/v1/platform-credentials/" + outbound.credentialId() + "/bindings", null));
        assertThat(references.size()).isEqualTo(1);
        assertThat(references.get(0).path("consumer").path("type").textValue()).isEqualTo("ESIGNBAO_PROVIDER");

        Long missingPin = flow(1L, 1L, "COMPLETED_PENDING_ARCHIVE", "historical-without-pin", null, null);
        var missingPinJob = job(1L, 1L, EsignArchiveSignedFileJobHandler.JOB_TYPE, "esign_flow", missingPin,
                Map.of("flowId", missingPin.toString()));
        assertThat(archive.handle(missingPinJob).succeeded()).isFalse();
        assertThat(PEER.requests()).isEmpty();

        Long archiveFlow = flow(1L, 1L, "COMPLETED_PENDING_ARCHIVE", "archived-flow", target, outbound);
        var archiveJob = job(1L, 1L, EsignArchiveSignedFileJobHandler.JOB_TYPE, "esign_flow", archiveFlow,
                Map.of("flowId", archiveFlow.toString()));
        assertThat(archive.handle(archiveJob).succeeded()).isFalse();
        assertThat(PEER.requests()).singleElement().satisfies(request -> {
            assertThat(request.method()).isEqualTo("GET");
            assertThat(request.path()).isEqualTo("/v3/sign-flow/archived-flow/file-download-url");
            assertThat(request.providerAppId()).isEqualTo(PROVIDER_APP);
            assertThat(request.signatureValid()).isTrue();
            assertThat(request.md5Valid()).isTrue();
        });

        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 804L, 805L);
        jdbc.update("""
                insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                values(?,?,?,'ACTIVE',now(),now(),now())
                """, id(), 805L, 804L);
        Long foreignFlow = flow(805L, 804L, "COMPLETED_PENDING_ARCHIVE", "ungranted-flow", target, outbound);
        var foreignJob = job(805L, 804L, EsignArchiveSignedFileJobHandler.JOB_TYPE, "esign_flow", foreignFlow,
                Map.of("flowId", foreignFlow.toString()));
        assertThat(archive.handle(foreignJob).succeeded()).isFalse();
        assertThat(PEER.requests()).hasSize(1);

        Long cancelling = flow(1L, 1L, "SIGNING", "unknown-revocation", target, outbound);
        PEER.loseResponse(true);
        for (int retry = 0; retry < 2; retry++) {
            assertThatThrownBy(() -> application.cancelFlow(user, cancelling))
                    .isInstanceOfSatisfying(EsignException.class,
                            failure -> assertThat(failure.errorCode()).isEqualTo("ESIGN_PROVIDER_RESULT_UNKNOWN"));
        }
        assertThat(PEER.requests()).hasSize(2);
        assertThat(PEER.requests().getLast().signatureValid()).isTrue();
        assertThat(jdbc.queryForMap("""
                select status,binding_id,requested_by,requested_session_id from esignbao_provider_effect
                where owner_id=? and operation='CANCEL_FLOW'
                """, cancelling)).containsEntry("status", "ADMITTED").containsEntry("binding_id", outbound.id())
                .containsEntry("requested_by", user.actor().actorId()).containsEntry("requested_session_id", user.sessionId());
        assertThat(jdbc.queryForObject("select status from esign_flow where id=?", String.class, cancelling)).isEqualTo("SIGNING");

        byte[] body = "{\"action\":\"IGNORED_EVENT\",\"signFlowId\":\"archived-flow\",\"notifyId\":\"owned-event\"}".getBytes(UTF_8);
        assertThat(callback(body, OUTBOUND_KEY, PROVIDER_APP, clock.millis())).isEqualTo(400);
        assertThat(callback(body, CALLBACK_KEY, "wrong-provider", clock.millis())).isEqualTo(400);
        assertThat(callback(body, CALLBACK_KEY, PROVIDER_APP, clock.millis() - Duration.ofMinutes(6).toMillis())).isEqualTo(400);
        assertThat(callback(body, CALLBACK_KEY, PROVIDER_APP, clock.millis())).isEqualTo(200);
        assertThat(callback(body, CALLBACK_KEY, PROVIDER_APP, clock.millis())).isEqualTo(200);
        assertThat(jdbc.queryForObject("select count(*) from esign_callback_record where provider_event_id='owned-event'",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                select count(*) from credential_use_log where binding_id=? and execution_scope='PLATFORM'
                    and source_app_id is null and actor_type='SYSTEM' and actor_id is null and admission_phase='DISPATCH_ADMITTED'
                """, Integer.class, callback.id())).isPositive();

        Long instance = contractInstance();
        var generation = job(1L, 1L, "contract_generate", "CONTRACT_INSTANCE", instance,
                Map.of("contractInstanceId", instance.toString()));
        var convert = new ConvertEsignDocumentCommand(1L, 1L, generation.jobId(), "owned.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", new byte[]{1, 2, 3}, List.of());
        for (int retry = 0; retry < 2; retry++) {
            assertThatThrownBy(() -> conversion.convert(convert)).isInstanceOfSatisfying(EsignException.class,
                    failure -> assertThat(failure.errorCode()).isEqualTo("ESIGN_PROVIDER_RESULT_UNKNOWN"));
        }
        assertThat(PEER.requests()).hasSize(3);
        assertThat(PEER.requests().getLast().path()).isEqualTo("/v3/files/file-upload-url");
        assertThat(PEER.requests().getLast().signatureValid()).isTrue();
        assertThat(jdbc.queryForMap("""
                select status,job_id,job_attempt from esignbao_provider_effect where owner_kind='DOCUMENT_JOB' and owner_id=?
                """, generation.jobId())).containsEntry("status", "ADMITTED").containsEntry("job_id", generation.jobId())
                .containsEntry("job_attempt", generation.attempts());
        assertThat(jdbc.queryForObject("select to_jsonb(j)::text from async_job j where job_id=?", String.class,
                generation.jobId())).doesNotContain(OUTBOUND_KEY, CALLBACK_KEY);
        String nextCallbackKey = "synthetic-esign-callback-rotated";
        var next = register(adminToken, callbackUrl, settings);
        var nextOutbound = bind(user, adminToken, next, OUTBOUND, "synthetic-esign-outbound-rotated");
        bind(user, adminToken, next, CALLBACK, nextCallbackKey);
        var rotated = successful(adminRequest(adminToken, "PUT", "/selection", Map.of(
                "providerId", next.id().toString(), "selectionVersion", "0", "callbackOverlap", true)));
        assertThat(rotated.path("selectionVersion").textValue()).isEqualTo("1");
        assertThat(rotated.path("previousCallbackUntil").textValue()).isNotBlank();
        assertThat(management.list(user)).anySatisfy(view -> {
            assertThat(view.id()).isEqualTo(next.id().toString());
            assertThat(view.selected()).isTrue();
            assertThat(view.authorizedApps()).containsExactly("1");
        });
        assertThat(jdbc.queryForMap("select revision_id,version_no,updated_by_id from esignbao_provider_selection"))
                .containsEntry("revision_id", next.id()).containsEntry("version_no", 1L)
                .containsEntry("updated_by_id", user.actor().actorId());

        assertThat(callback(body, CALLBACK_KEY, PROVIDER_APP, clock.millis())).isEqualTo(200);
        assertThat(callback(body, nextCallbackKey, PROVIDER_APP, clock.millis())).isEqualTo(200);
        flow(1L, 1L, "SIGNING", "new-revision-flow", next, nextOutbound);
        byte[] newFlowBody = """
                {"action":"IGNORED_EVENT","signFlowId":"new-revision-flow","notifyId":"new-event"}
                """.getBytes(UTF_8);
        assertThat(callback(newFlowBody, CALLBACK_KEY, PROVIDER_APP, clock.millis())).isEqualTo(400);
        assertThat(callback(newFlowBody, nextCallbackKey, PROVIDER_APP, clock.millis())).isEqualTo(200);
        jdbc.update("update esignbao_provider_selection set previous_callback_until=now()-interval '1 second'");
        assertThat(callback(body, CALLBACK_KEY, PROVIDER_APP, clock.millis())).isEqualTo(400);
        assertThat(callback(body, nextCallbackKey, PROVIDER_APP, clock.millis())).isEqualTo(200);

        PEER.loseResponse(false);
        int beforePrepare = PEER.requests().size();
        Long prepared = flow(1L, 1L, "PREPARING", null, target, outbound);
        Long signerId = id();
        jdbc.update("""
                insert into esign_signer(id,tenant_id,source_app_id,flow_id,signer_key,signer_type,signer_role,
                    signer_name,email,ref_type,ref_id,sign_order,status,created_at,updated_at)
                values(?,1,1,?,'controlled','PERSON','signer','Controlled Signer','fixture@example.test','fixture','1',
                    1,'PENDING',now(),now())
                """, signerId, prepared);
        var prepareJob = job(1L, 1L, EsignPrepareFlowJobHandler.JOB_TYPE, "esign_flow", prepared,
                Map.of("flowId", prepared.toString(), "providerSmsNoticeEnabled", "false"));
        jdbc.update("""
                insert into esignbao_provider_effect(id,tenant_id,source_app_id,owner_kind,owner_id,revision_id,binding_id,
                    binding_generation,operation,operation_resource_id,job_id,job_attempt,status,provider_resource_id,request_digest,admitted_at,observed_at)
                values(?,1,1,'FLOW',?,?,?,?, 'UPLOAD_PUT',?,?,?,'CONFIRMED','prepared-file',?,now(),now())
                """, id(), prepared, target.id(), outbound.id(), outbound.bindingGeneration(), prepared, prepareJob.jobId(), prepareJob.attempts(),
                Sha256Digests.framed("controlled.pdf","application/pdf",Sha256Digests.bytes(new byte[]{1,2,3}),"false"));
        var result = prepare.handle(prepareJob);
        assertThat(result.succeeded()).as(result.toString()).isTrue();
        var preparedRequests = PEER.requests().subList(beforePrepare, PEER.requests().size());
        assertThat(preparedRequests).satisfiesExactly(
                request -> assertThat(request.path()).isEqualTo("/v3/files/prepared-file"),
                request -> assertThat(request.path()).isEqualTo("/v3/sign-flow/create-by-file"),
                request -> assertThat(request.path()).isEqualTo("/v3/sign-flow/prepared-flow/sign-url"));
        assertThat(preparedRequests).allMatch(request -> request.signatureValid() && request.md5Valid());
        assertThat(jdbc.queryForMap("select status,provider_flow_id,provider_file_id from esign_flow where id=?", prepared))
                .containsEntry("status", "SIGN_URL_READY").containsEntry("provider_flow_id", "prepared-flow")
                .containsEntry("provider_file_id", "prepared-file");
        assertThat(jdbc.queryForObject("""
                select binding_id from esignbao_provider_effect where owner_id=? and operation='CREATE_FLOW'
                """, Long.class, prepared)).isEqualTo(outbound.id());


        Long pending = flow(1L, 1L, "PREPARING", null, target, outbound);
        var pendingJob = job(1L, 1L, EsignPrepareFlowJobHandler.JOB_TYPE, "esign_flow", pending,
                Map.of("flowId", pending.toString(), "providerSmsNoticeEnabled", "false"));
        jdbc.update("""
                insert into esignbao_provider_effect(id,tenant_id,source_app_id,owner_kind,owner_id,revision_id,binding_id,
                    binding_generation,operation,operation_resource_id,job_id,job_attempt,status,admitted_at)
                values(?,1,1,'FLOW',?,?,?,?, 'CREATE_FLOW',?,?,?,'ADMITTED',now())
                """, id(), pending, target.id(), outbound.id(), outbound.bindingGeneration(), pending, pendingJob.jobId(), pendingJob.attempts());
        int beforeUnknownCancellation = PEER.requests().size();
        assertThatThrownBy(() -> application.cancelFlow(user, pending)).isInstanceOfSatisfying(EsignException.class,
                error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_RESULT_UNKNOWN"));
        assertThat(jdbc.queryForObject("select status from esign_flow where id=?", String.class, pending)).isEqualTo("PREPARING");
        assertThat(PEER.requests()).hasSize(beforeUnknownCancellation);

    }

    @Test
    @Order(2)
    void uploadAndSigningReceiptsRecoverAfterEachLocalWriteBoundary() throws Exception {
        PEER.loseResponse(false);
        var user = session();
        String token = tokens.issueToken(user).accessToken();
        var settings = new EsignbaoCredentialTarget.Configuration(4000, 60_000, 3000, 4096, Set.of(), Set.of(), false);
        var target = register(token, URI.create("https://saasforge.test" + CALLBACK_PATH), settings);
        var binding = bind(user, token, target, OUTBOUND, OUTBOUND_KEY);
        bind(user, token, target, CALLBACK, CALLBACK_KEY);
        management.select(user, target.id(), 1L, false);

        PEER.createdFlow("before-put-recovery");
        var beforePut = newPreparation(target, binding);
        int allocationBefore = PEER.allocations();
        long putsBefore = count("PUT", "/transfer/");
        PEER.failBeforeTransfer(true);
        var first = prepare.handle(beforePut.job());
        assertThat(first.succeeded()).isFalse();
        assertThat(PEER.allocations()).isEqualTo(allocationBefore + 1);
        assertThat(count("PUT", "/transfer/")).isEqualTo(putsBefore);
        assertThat(jdbc.queryForObject("""
                select count(*) from esignbao_provider_effect where owner_id=? and operation='UPLOAD_PUT'
                """, Long.class, beforePut.flow())).isZero();
        assertThat(jdbc.queryForObject("""
                select to_jsonb(e)::text from esignbao_provider_effect e where owner_id=? and operation='UPLOAD_FILE'
                """, String.class, beforePut.flow())).doesNotContain("synthetic-sensitive-upload", "https://");
        PEER.failBeforeTransfer(false);
        assertThat(prepare.handle(beforePut.job()).succeeded()).isTrue();
        assertThat(PEER.allocations()).isEqualTo(allocationBefore + 1);
        assertThat(count("PUT", "/transfer/")).isEqualTo(putsBefore + 1);
        assertThat(jdbc.queryForObject("""
                select status from esignbao_provider_effect where owner_id=? and operation='UPLOAD_PUT'
                """, String.class, beforePut.flow())).isEqualTo("CONFIRMED");

        PEER.createdFlow("sign-receipt-recovery");
        var sign = newPreparation(target, binding);
        failUpdate("esign_signer", "new.id=" + sign.signer() + " and new.status='SIGN_URL_READY'");
        try {
            assertThat(prepare.handle(sign.job()).succeeded()).isFalse();
        } finally {
            restoreUpdate("esign_signer");
        }
        assertThat(jdbc.queryForObject("select status from esign_signer where id=?", String.class, sign.signer())).isEqualTo("PENDING");
        String effect = jdbc.queryForObject("""
                select to_jsonb(e)::text from esignbao_provider_effect e where owner_id=? and operation='SIGN_URL'
                """, String.class, sign.flow());
        assertThat(effect).doesNotContain("synthetic-sensitive-signature", "https://sign.example.test");
        assertThat(prepare.handle(sign.job()).succeeded()).isTrue();
        assertThat(count("POST", "/v3/sign-flow/sign-receipt-recovery/sign-url")).isEqualTo(1);
        assertThat(jdbc.queryForObject("select sign_url from esign_signer where id=?", String.class, sign.signer()))
                .contains("synthetic-sensitive-signature");

        PEER.createdFlow("put-confirmation-recovery");
        var confirmation = newPreparation(target, binding);
        long beforeConfirmation = count("PUT", "/transfer/");
        failUpdate("esignbao_provider_effect", "new.owner_id=" + confirmation.flow()
                + " and new.operation='UPLOAD_PUT' and new.status='CONFIRMED'");
        try {
            var result = prepare.handle(confirmation.job());
            assertThat(result.errorMessage()).isEqualTo("esign provider result is unknown");
        } finally {
            restoreUpdate("esignbao_provider_effect");
        }
        assertThat(count("PUT", "/transfer/")).isEqualTo(beforeConfirmation + 1);
        assertThat(prepare.handle(confirmation.job()).succeeded()).isTrue();
        assertThat(count("PUT", "/transfer/")).isEqualTo(beforeConfirmation + 1);

        PEER.createdFlow("confirmed-before-local-flow");
        var created = newPreparation(target, binding);
        failUpdate("esign_flow", "new.id=" + created.flow() + " and new.provider_flow_id is not null");
        try {
            assertThat(prepare.handle(created.job()).succeeded()).isFalse();
        } finally {
            restoreUpdate("esign_flow");
        }
        assertThat(jdbc.queryForObject("select provider_flow_id from esign_flow where id=?", String.class, created.flow())).isNull();
        var cancelled = application.cancelFlow(user, created.flow());
        assertThat(cancelled.status().name()).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("select provider_flow_id from esign_flow where id=?", String.class, created.flow()))
                .isEqualTo("confirmed-before-local-flow");
        assertThat(count("POST", "/v3/sign-flow/confirmed-before-local-flow/revoke")).isEqualTo(1);
        assertThat(count("POST", "/v3/sign-flow/create-by-file")).isGreaterThanOrEqualTo(4);

        PEER.createdFlow("concurrent-create-cancel");
        var concurrent = newPreparation(target, binding);
        PEER.holdCreation();
        var ongoing = CompletableFuture.supplyAsync(() -> prepare.handle(concurrent.job()));
        try {
            assertThat(PEER.awaitCreation()).isTrue();
            assertThatThrownBy(() -> application.cancelFlow(user, concurrent.flow())).isInstanceOfSatisfying(EsignException.class,
                    failure -> assertThat(failure.errorCode()).isEqualTo("ESIGN_PROVIDER_RESULT_UNKNOWN"));
            assertThat(jdbc.queryForObject("select status from esign_flow where id=?", String.class, concurrent.flow())).isEqualTo("PREPARING");
            assertThat(count("POST", "/v3/sign-flow/concurrent-create-cancel/revoke")).isZero();
        } finally {
            PEER.releaseCreation();
        }
        assertThat(ongoing.get(10, TimeUnit.SECONDS).succeeded()).isTrue();
        assertThat(count("POST", "/v3/sign-flow/concurrent-create-cancel/sign-url")).isEqualTo(1);

        Long instance = contractInstance();
        var documentJob = job(1L, 1L, "contract_generate", "CONTRACT_INSTANCE", instance,
                Map.of("contractInstanceId", instance.toString()));
        var conversionCommand = new ConvertEsignDocumentCommand(1L, 1L, documentJob.jobId(), "recovery.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", new byte[]{4, 5, 6}, List.of());
        int beforeDocumentAllocation = PEER.allocations();
        long beforeDocumentPut = count("PUT", "/transfer/");
        PEER.losePutResponse(true);
        try {
            assertThatThrownBy(() -> conversion.convert(conversionCommand)).isInstanceOfSatisfying(EsignException.class,
                    error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_RESULT_UNKNOWN"));
        } finally {
            PEER.losePutResponse(false);
        }
        var recovered = conversion.convert(conversionCommand);
        assertThat(recovered.pdfContent()).isNotEmpty();
        assertThat(PEER.allocations()).isEqualTo(beforeDocumentAllocation + 1);
        assertThat(count("PUT", "/transfer/")).isEqualTo(beforeDocumentPut + 1);
        assertThat(jdbc.queryForObject("""
                select steps_payload::text from async_job where job_id=?
                """, String.class, documentJob.jobId())).doesNotContain("synthetic-sensitive-upload", "synthetic-sensitive-signature");

        Long receiptCount = jdbc.queryForObject("""
                select count(*) from esignbao_provider_effect where receipt_key_version='test-v1'
                """, Long.class);
        assertThat(receiptCount).isPositive();
        long allRootEnvelopes = jdbc.queryForObject("""
                select count(*) from credential_secret where key_version='test-v1'
                """, Long.class);
        var keyAssessment = transactions.execute(status -> keyEnvelopes.platformKeyAssessment("test-v1"));
        assertThat(keyAssessment.envelopes()).isEqualTo(allRootEnvelopes + receiptCount);
        var now = clock.instant();
        var cleanup = new RetentionCleanupContext(1L, 1L, 99001L, now.plusSeconds(301), now.plusSeconds(301), false, RetentionResourceScope.APP);
        var expired = receiptRetention.findCandidates(cleanup, null, 1000);
        assertThat(expired.candidates()).isNotEmpty();
        long unknownBefore = jdbc.queryForObject("select count(*) from esignbao_provider_effect where status='ADMITTED'", Long.class);
        var removed = transactions.execute(status -> receiptRetention.apply(cleanup, RetentionAction.DELETE,
                expired.candidates().stream().map(candidate -> candidate.resourceId()).toList()));
        assertThat(removed).isNotNull();
        assertThat(jdbc.queryForObject("select count(*) from esignbao_provider_effect where receipt_ciphertext is not null", Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from esignbao_provider_effect where status='ADMITTED'", Long.class)).isEqualTo(unknownBefore);
    }

    @ParameterizedTest
    @ValueSource(strings = {"disable", "revoke", "expire", "rotate", "generation", "retired-key"})
    @Order(3)
    void allocatedUrlCannotBypassOriginalCredentialAtPutAdmission(String change) throws Exception {
        PEER.loseResponse(false);
        var user = session();
        String token = tokens.issueToken(user).accessToken();
        var settings = new EsignbaoCredentialTarget.Configuration(4000, 60_000, 3000, 4096, Set.of(), Set.of(), false);
        var target = register(token, URI.create("https://saasforge.test" + CALLBACK_PATH), settings);
        var binding = bind(user, token, target, OUTBOUND, OUTBOUND_KEY);
        bind(user, token, target, CALLBACK, CALLBACK_KEY);
        long version = management.list(user).stream().findFirst().map(row -> Long.parseLong(row.selectionVersion())).orElse(0L);
        management.select(user, target.id(), version, false);
        var source = newPreparation(target, binding);
        int allocationBefore = PEER.allocations();
        long putBefore = count("PUT", "/transfer/");
        PEER.failBeforeTransfer(true);
        try {
            assertThat(prepare.handle(source.job()).succeeded()).isFalse();
        } finally {
            PEER.failBeforeTransfer(false);
        }
        assertThat(PEER.allocations()).isEqualTo(allocationBefore + 1);
        assertThat(count("PUT", "/transfer/")).isEqualTo(putBefore);
        var credential = credentials.get(user, GLOBAL, binding.credentialId());
        PEER.beforeNextTransfer(() -> {
            switch (change) {
                case "disable", "revoke" -> credentials.changeStatus(user, GLOBAL, credential.id(), credential.versionNo(),
                        "disable".equals(change) ? CredentialStatus.DISABLED : CredentialStatus.REVOKED);
                case "expire" -> jdbc.update("update credential set expires_at=clock_timestamp()-interval '1 second' where id=?", credential.id());
                case "rotate" -> credentials.rotate(user, new RotateCredentialCommand(GLOBAL, credential.id(), credential.versionNo(),
                        new CredentialMaterial.SigningKey(CredentialMaterial.SigningAlgorithm.NATIVE_HMAC_SHA256,
                                Base64.getEncoder().encodeToString("rotated-synthetic-transfer-key".getBytes(UTF_8))), null));
                case "generation" -> jdbc.update("update credential_binding set binding_generation=binding_generation+1 where id=?", binding.id());
                case "retired-key" -> jdbc.update("""
                        insert into credential_key_retirement(id,scope,key_version,state,drain_until,execution_reference,updated_at,retired_at)
                        values(?,'PLATFORM','test-v1','RETIRED',now(),'test:retired-while-opening',now(),now())
                        """, id());
                default -> throw new IllegalArgumentException();
            }
        });
        try {
            assertThat(prepare.handle(source.job()).succeeded()).isFalse();
            assertThat(PEER.allocations()).isEqualTo(allocationBefore + 1);
            assertThat(count("PUT", "/transfer/")).as(change).isEqualTo(putBefore);
            assertThat(jdbc.queryForObject("""
                    select count(*) from esignbao_provider_effect where owner_id=? and operation='UPLOAD_PUT'
                    """, Long.class, source.flow())).isZero();
            assertThat(jdbc.queryForObject("""
                    select receipt_ciphertext is not null from esignbao_provider_effect where owner_id=? and operation='UPLOAD_FILE'
                    """, Boolean.class, source.flow())).isTrue();
        } finally {
            PEER.beforeNextTransfer(null);
            if ("retired-key".equals(change)) jdbc.update("delete from credential_key_retirement where key_version='test-v1'");
        }
    }

    private record Preparation(Long flow, Long signer, AsyncJob job) { }

    private Preparation newPreparation(EsignbaoCredentialTarget target, CredentialBinding binding) {
        Long flow = flow(1L, 1L, "PREPARING", null, target, binding);
        Long signer = id();
        jdbc.update("""
                insert into esign_signer(id,tenant_id,source_app_id,flow_id,signer_key,signer_type,signer_role,
                    signer_name,email,ref_type,ref_id,sign_order,status,created_at,updated_at)
                values(?,1,1,?,'controlled','PERSON','signer','Controlled Signer','fixture@example.test','fixture','1',
                    1,'PENDING',now(),now())
                """, signer, flow);
        return new Preparation(flow, signer, job(1L, 1L, EsignPrepareFlowJobHandler.JOB_TYPE, "esign_flow", flow,
                Map.of("flowId", flow.toString(), "providerSmsNoticeEnabled", "false")));
    }

    private void failUpdate(String table, String predicate) {
        jdbc.execute("create function fail_" + table + "() returns trigger language plpgsql as $$ begin if "
                + predicate + " then raise exception 'controlled writeback failure'; end if; return new; end $$");
        jdbc.execute("create trigger controlled_writeback before update on " + table
                + " for each row execute function fail_" + table + "()");
    }

    private void restoreUpdate(String table) {
        jdbc.execute("drop trigger controlled_writeback on " + table);
        jdbc.execute("drop function fail_" + table + "()");
    }

    private long count(String method, String pathPrefix) {
        return PEER.requests().stream().filter(request -> method.equals(request.method()) && request.path().startsWith(pathPrefix)).count();
    }

    private static ControlledEsignbaoNativePeer peer() {
        try { return new ControlledEsignbaoNativePeer(OUTBOUND_KEY); }
        catch (Exception exception) { throw new IllegalStateException(exception); }
    }

    private EsignbaoCredentialTarget register(String token, URI callbackUrl, EsignbaoCredentialTarget.Configuration settings) throws Exception {
        var data = successful(adminRequest(token, "POST", "", Map.of("providerAppId", PROVIDER_APP,
                "apiOrigin", PEER.endpoint().toASCIIString(), "callbackUrl", callbackUrl.toASCIIString(),
                "configuration", settings, "authorizedApps", List.of("1"))));
        return new EsignbaoCredentialTarget(Long.valueOf(data.path("id").textValue()),
                Long.parseLong(data.path("revision").textValue()), PROVIDER_APP, PEER.endpoint(), callbackUrl, settings);
    }

    private CredentialBinding bind(SecurityContext user, String token, EsignbaoCredentialTarget target, String purpose, String key) throws Exception {
        var material = new CredentialMaterial.SigningKey(CredentialMaterial.SigningAlgorithm.NATIVE_HMAC_SHA256,
                Base64.getEncoder().encodeToString(key.getBytes(StandardCharsets.UTF_8)));
        var record = credentials.create(user, new CreateCredentialCommand(GLOBAL,
                purpose.toLowerCase(java.util.Locale.ROOT).replace('_', '-') + "-" + target.revision(), purpose, material, null));
        boolean callback = CALLBACK.equals(purpose);
        var data = successful(adminRequest(token, "PUT", "/binding", Map.of("providerId", target.id().toString(),
                "purpose", callback ? "CALLBACK" : "OUTBOUND", "credentialId", record.id().toString(),
                "materialVersion", Long.toString(record.currentVersion()))));
        String bindingId = data.path(callback ? "callback" : "outbound").path("id").textValue();
        return bindingRepository.find(GLOBAL, Long.valueOf(bindingId)).orElseThrow();
    }

    private HttpResponse<String> adminRequest(String token, String method, String suffix, Object body) throws Exception {
        return httpRequest(token, method, ADMIN_PATH + suffix, body);
    }

    private HttpResponse<String> httpRequest(String token, String method, String path, Object body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json");
        if (token != null) request.header("Authorization", "Bearer " + token);
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static JsonNode successful(HttpResponse<String> response) {
        var result = JSON.readTree(response.body());
        assertThat(response.statusCode()).as(result.path("code").asText()).isEqualTo(200);
        return result.path("data");
    }

    private SecurityContext session() {
        Long admin = jdbc.queryForObject("select id from sys_user where username='admin'", Long.class);
        var context = authentication.createSecurityContext(admin, 1L, apps.requireAppContext(1L));
        var session = sessions.create(new CreateRefreshSessionCommand(context, RefreshClientType.ADMIN_WEB,
                "platform-admin-web", SessionAuthenticationOrigin.nativeAuthentication()));
        return context.withSessionId(session.sessionId());
    }

    private Long flow(Long tenant, Long app, String status, String providerFlowId,
            EsignbaoCredentialTarget target, CredentialBinding binding) {
        Long flow = id();
        jdbc.update("""
                insert into esign_flow(id,tenant_id,source_app_id,provider,flow_no,biz_type,biz_id,source_file_code,status,
                    idempotency_key,provider_flow_id,provider_file_id,expires_at,completed_at,created_at,updated_at,version_no)
                values(?,?,?,'ESIGNBAO',?,'controlled-validation',?,'fixture-source',?,?,?,?,now()+interval '10 minutes',
                    case when ? then now() end,now(),now(),0)
                """, flow, tenant, app, "ESIGN-" + flow, flow.toString(), status, "key-" + flow, providerFlowId,
                providerFlowId == null ? null : "file-" + flow, "COMPLETED_PENDING_ARCHIVE".equals(status));
        if (target != null) jdbc.update("""
                insert into esignbao_execution_pin(tenant_id,source_app_id,owner_kind,owner_id,revision_id,binding_id,
                    binding_generation,pinned_at) values(?,?,'FLOW',?,?,?,?,now())
                """, tenant, app, flow, target.id(), binding.id(), binding.bindingGeneration());
        return flow;
    }

    private AsyncJob job(Long tenant, Long app, String type, String bizType, Long biz, Map<String, Object> payload) {
        var job = AsyncJob.create(tenant, app, id(), type, bizType, biz.toString(), payload, 3,
                type + ":" + biz, AsyncJobTriggerMode.THREAD, 0, Duration.ofMinutes(2), "esignbao-fixture", clock.instant());
        return transactions.execute(status -> {
            jobs.insert(job);
            return jobs.claimById(job.jobId(), clock.instant()).orElseThrow();
        });
    }

    private Long contractInstance() {
        Long id = id();
        jdbc.update("""
                insert into contract_instance(id,tenant_id,source_app_id,biz_type,biz_id,contract_no,template_id,template_version_id,
                    status,idempotency_key,signing_entity_id,signer_profile_id,signing_entity_snapshot,signing_policy_snapshot,created_at,updated_at)
                values(?,1,1,'controlled-validation',?,?,1,1,'PREPARING',?,1,1,'{}'::jsonb,'{}'::jsonb,now(),now())
                """, id, id.toString(), "CONTRACT-" + id, "key-" + id);
        return id;
    }

    private int callback(byte[] body, String key, String appId, long timestamp) throws Exception {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.getBytes(UTF_8), "HmacSHA256"));
        mac.update((timestamp + "firstsecondthird").getBytes(UTF_8));
        String signature = HexFormat.of().formatHex(mac.doFinal(body));
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + CALLBACK_PATH
                        + "?z=third&a=first&a=second"))
                .header("Content-Type", "application/json")
                .header("X-Tsign-Open-App-Id", appId)
                .header("X-Tsign-Open-TIMESTAMP", Long.toString(timestamp))
                .header("X-Tsign-Open-SIGNATURE-ALGORITHM", "hmac-sha256")
                .header("X-Tsign-Open-SIGNATURE", signature)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private static Long id() { return MybatisPlusIdGenerator.nextId(); }

    @TestConfiguration(proxyBeanMethods = false)
    static class ControlledNetwork {
        @Bean
        @Primary
        EsignbaoOpenApiTransport esignbaoTestTransport() { return PEER.transport(); }

        @Bean
        @Primary
        EsignbaoPresignedTransfer esignbaoTestPresignedTransfer() { return PEER.presigned(); }

        @Bean
        @Primary
        EsignFilePort esignbaoTestSourceFile() {
            return new EsignFilePort() {
                @Override
                public EsignSourceFile openSourceFile(SecurityContext context, String fileCode, String bizType, String bizId) {
                    assertThat(context.tenantId()).isEqualTo(1L);
                    assertThat(context.appId()).isEqualTo(1L);
                    assertThat(fileCode).isEqualTo("fixture-source");
                    assertThat(bizType).isEqualTo("controlled-validation");
                    assertThat(bizId).matches("[0-9]+");
                    return new EsignSourceFile("controlled.pdf", "application/pdf", new byte[]{1, 2, 3});
                }

                @Override
                public String saveSignedFileReplacingActiveRole(SecurityContext context, String bizType, String bizId,
                        String filename, String contentType, byte[] content, String idempotencyKey) {
                    throw new IllegalStateException("Archive fixture stops at signed metadata request");
                }
            };
        }
    }
}
