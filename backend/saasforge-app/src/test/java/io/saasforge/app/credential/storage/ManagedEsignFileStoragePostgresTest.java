package io.saasforge.app.credential.storage;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.app.credential.esignbao.EsignbaoCredentialTarget;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.esign.adapter.messaging.EsignArchiveSignedFileJobHandler;
import io.saasforge.esign.adapter.messaging.EsignPrepareFlowJobHandler;
import io.saasforge.esign.adapter.provider.esignbao.ControlledEsignbaoNativePeer;
import io.saasforge.esign.adapter.provider.esignbao.EsignbaoOpenApiTransport;
import io.saasforge.esign.adapter.provider.esignbao.EsignbaoPresignedTransfer;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.port.EsignArchiveStorageProof;
import io.saasforge.esign.port.EsignFilePort;
import io.saasforge.esign.port.EsignPrepareStorageProof;
import io.saasforge.esign.port.EsignProviderExecution.JobClaim;
import io.saasforge.file.adapter.storage.ManagedObjectStoragePort;
import io.saasforge.file.application.DirectFileUploadCommand;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileCodeGenerator;
import io.saasforge.file.application.FileProperties;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.application.FileStorageOwner;
import io.saasforge.file.application.StorageWriteLifecycle;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.port.FileMutationGuard;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.file.port.StorageTargetAdmission;
import io.saasforge.file.port.StorageWriteRepository;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import io.minio.GetObjectArgs;
import io.minio.ListObjectsArgs;
import io.minio.MinioClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = {SaaSForgeApplication.class, ManagedEsignFileStoragePostgresTest.StorageFixture.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"saasforge.redis.enabled=false", "saasforge.messaging.enabled=false",
                "saasforge.bootstrap.admin.enabled=true", "saasforge.bootstrap.admin.execution-id=esign-storage-fixture",
                "saasforge.bootstrap.admin.username=admin", "saasforge.bootstrap.admin.password=Synthetic-Esign-Storage",
                "saasforge.esign.provider=esignbao", "saasforge.esign.esignbao.credential-mode=managed",
                "saasforge.credential.keyring.active-version=fixture-v1",
                "saasforge.credential.keyring.keys.fixture-v1=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="})
class ManagedEsignFileStoragePostgresTest {
    private static final String BIZ_TYPE = "controlled-signing";
    private static final String ESIGN_KEY = "synthetic-esign-storage-outbound";
    private static final String SIGNED_ROLE = "ESIGN_SIGNED_FILE";
    private static final JsonMapper JSON = new JsonMapper();
    private static final ControlledEsignbaoNativePeer PEER = peer();

    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired IamAuthenticationService authentication;
    @Autowired RefreshSessionService sessions;
    @Autowired AppContextResolver apps;
    @Autowired AuthTokenService tokens;
    @Autowired CredentialManagementService credentials;
    @Autowired CredentialBindingRepository bindings;
    @Autowired PlatformStorageTargetManagement targets;
    @Autowired ManagedStorageCredentials managed;
    @Autowired StorageWriteLifecycle writes;
    @Autowired FileApplicationService files;
    @Autowired FileRepository fileRows;
    @Autowired ManagedObjectStoragePort nativeStorage;
    @Autowired EsignPrepareFlowJobHandler prepare;
    @Autowired EsignArchiveSignedFileJobHandler archive;
    @Autowired AsyncJobRepository jobs;
    @Autowired AsyncJobControlService controls;
    @Autowired AsyncJobWorker worker;
    @Autowired EsignFilePort esignFiles;
    @Autowired TransactionTemplate transactions;
    @Autowired Clock clock;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", DATABASE::getJdbcUrl);
        properties.add("spring.datasource.username", DATABASE::getUsername);
        properties.add("spring.datasource.password", DATABASE::getPassword);
    }

    @AfterAll static void closePeer() { PEER.close(); }

    @Test
    void originalSourceReadAndSignedArchiveUseNativeStorage() throws Exception {
        try (var minio = new OwnedMinioFixture(true); var objects = MinioClient.builder().endpoint(minio.endpoint())
                .region("us-east-1").credentials(minio.access(), minio.secret()).build()) {
            var user = session();
            registerStorage(user, minio);
            var signing = registerSigning(user);
            byte[] pdf = PEER.pdfContent();
            Long flow = id();
            var source = files.directUpload(new DirectFileUploadCommand(user, "source.pdf", "application/pdf", (long) pdf.length,
                    Sha256Digests.bytes(pdf), "esign_source_file", BIZ_TYPE, flow.toString(), "SOURCE",
                    FileVisibility.INTERNAL, FileSensitivityLevel.INTERNAL, "source:" + flow, new ByteArrayInputStream(pdf)));
            flow(flow, 1L, 1L, source.fileCode(), "PREPARING", null, signing);
            jdbc.update("""
                    insert into esign_signer(id,tenant_id,source_app_id,flow_id,signer_key,signer_type,signer_role,
                        signer_name,email,ref_type,ref_id,sign_order,status,created_at,updated_at)
                    values(?,1,1,?,'controlled','PERSON','signer','Controlled Signer','fixture@example.test','fixture','1',
                        1,'PENDING',now(),now())
                    """, id(), flow);

            var completedReads = new AtomicInteger();
            var archiveWrites = new AtomicInteger();
            var afterArchiveWrite = new AtomicReference<Consumer<FileStorageOperation>>();
            doAnswer(call -> {
                var result = call.callRealMethod();
                completedReads.incrementAndGet();
                return result;
            }).when(nativeStorage).getObject(any(FileStorageOperation.class), anyString());
            doAnswer(call -> {
                FileStorageOperation operation = call.getArgument(0);
                var result = call.callRealMethod();
                if (operation.systemProof() instanceof EsignArchiveStorageProof) {
                    archiveWrites.incrementAndGet();
                    var action = afterArchiveWrite.getAndSet(null);
                    if (action != null) action.accept(operation);
                }
                return result;
            }).when(nativeStorage).putObject(any(FileStorageOperation.class), any(PutObjectRequest.class));

            PEER.createdFlow("storage-provider-flow");
            var prepareJob = job(1L, 1L, EsignPrepareFlowJobHandler.JOB_TYPE, flow);
            denyUnownedPreparation(user, source.fileCode(), signing, flow, prepareJob);
            assertThat(completedReads).hasValue(0);
            assertThat(PEER.requests()).isEmpty();
            var prepared = prepare.handle(prepareJob);
            assertThat(prepared.succeeded()).as(prepared.errorMessage()).isTrue();
            assertThat(completedReads).hasValue(1);
            assertThat(count("PUT", "/transfer/")).isEqualTo(1);
            assertThat(count("POST", "/v3/sign-flow/create-by-file")).isEqualTo(1);

            jdbc.update("update esign_flow set status='COMPLETED_PENDING_ARCHIVE',completed_at=now() where id=?", flow);
            var archiveJob = job(1L, 1L, EsignArchiveSignedFileJobHandler.JOB_TYPE, flow);
            var archived = archive.handle(archiveJob);
            assertThat(archived.succeeded()).as(archived.errorMessage()).isTrue();
            assertThat(count("GET", "/v3/sign-flow/storage-provider-flow/file-download-url")).isEqualTo(1);
            assertThat(count("GET", "/download/signed")).isEqualTo(1);
            var archivedCode = jdbc.queryForObject("select signed_file_code from esign_flow where id=?", String.class, flow);
            var asset = fileRows.findAssetByCode(1L, archivedCode).orElseThrow();
            assertThat(asset.contentType()).isEqualTo("application/pdf");
            assertThat(fileRows.findBindingsByFileId(1L, 1L, asset.fileId())).singleElement()
                    .satisfies(binding -> assertThat(binding.bizRole()).isEqualTo(SIGNED_ROLE));
            try (var stored = objects.getObject(GetObjectArgs.builder().bucket(minio.bucket()).object(asset.objectKey()).build())) {
                assertThat(stored.readAllBytes()).isEqualTo(pdf);
            }
            assertThat(objects.listObjects(ListObjectsArgs.builder().bucket(minio.bucket()).prefix(asset.objectKey())
                    .includeVersions(true).build())).hasSize(1);
            assertThat(archive.handle(archiveJob).succeeded()).isTrue();
            assertThat(count("GET", "/download/signed")).isEqualTo(1);
            assertThat(archiveWrites).hasValue(1);
            assertThat(PEER.requests().stream().filter(request -> request.path().startsWith("/v3/")))
                    .allSatisfy(request -> {
                        assertThat(request.signatureValid()).isTrue();
                        assertThat(request.md5Valid()).isTrue();
                    });

            Long unknownFlow = id();
            flow(unknownFlow, 1L, 1L, source.fileCode(), "COMPLETED_PENDING_ARCHIVE", "archive-lost-result", signing);
            var unknownJob = pending(1L, 1L, EsignArchiveSignedFileJobHandler.JOB_TYPE, unknownFlow);
            jobs.insert(unknownJob);
            afterArchiveWrite.set(operation -> { throw new IllegalStateException("Fixture lost the native storage result"); });
            assertThat(worker.runById(unknownJob.jobId())).isTrue();
            assertUnknownJob(unknownJob.jobId(), 1);
            assertThat(archiveWrites).hasValue(2);
            var original = assertInvisibleOriginal(unknownFlow, "UNKNOWN", minio, objects);
            controls.retry(1L, 1L, unknownJob.jobId());
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertUnknownJob(unknownJob.jobId(), 2));
            assertThat(archiveWrites).hasValue(2);
            assertThat(assertInvisibleOriginal(unknownFlow, "UNKNOWN", minio, objects)).isEqualTo(original);

            Long interruptedFlow = id();
            flow(interruptedFlow, 1L, 1L, source.fileCode(), "COMPLETED_PENDING_ARCHIVE", "archive-publish-rollback", signing);
            var interruptedJob = pending(1L, 1L, EsignArchiveSignedFileJobHandler.JOB_TYPE, interruptedFlow);
            jobs.insert(interruptedJob);
            jdbc.execute("""
                    create function fixture_fail_archive_visibility() returns trigger language plpgsql as $$
                    begin
                      if new.id = %d and new.signed_file_code is not null then
                        raise exception using errcode='40001', message='controlled archive visibility rollback';
                      end if;
                      return new;
                    end $$;
                    create trigger fixture_fail_archive_visibility before update on esign_flow
                    for each row execute function fixture_fail_archive_visibility()
                    """.formatted(interruptedFlow));
            Map<String, Object> returned;
            try {
                assertThat(worker.runById(interruptedJob.jobId())).isTrue();
                var waiting = jobs.findById(1L, 1L, interruptedJob.jobId()).orElseThrow();
                assertThat(waiting.status()).as(waiting.lastError()).isEqualTo(AsyncJobStatus.WAITING_RETRY);
                assertThat(waiting.lastError()).isEqualTo("ESIGN_SIGNED_FILE_LOCAL_PUBLICATION_RETRY");
                assertThat(archiveWrites).hasValue(3);
                returned = assertInvisibleOriginal(interruptedFlow, "RETURNED", minio, objects);
            } finally {
                jdbc.execute("drop trigger fixture_fail_archive_visibility on esign_flow; drop function fixture_fail_archive_visibility()");
            }
            jdbc.update("update async_job set next_run_at=clock_timestamp() where tenant_id=1 and source_app_id=1 and job_id=?",
                    interruptedJob.jobId());
            assertThat(worker.runById(interruptedJob.jobId())).isTrue();
            var recovered = jobs.findById(1L, 1L, interruptedJob.jobId()).orElseThrow();
            assertThat(recovered.status()).as(recovered.lastError()).isEqualTo(AsyncJobStatus.SUCCEEDED);
            assertThat(recovered.attempts()).isEqualTo(2);
            String recoveredCode = jdbc.queryForObject("select signed_file_code from esign_flow where id=?", String.class, interruptedFlow);
            var recoveredFile = fileRows.findAssetByCode(1L, recoveredCode).orElseThrow();
            assertThat(recoveredFile.fileId()).isEqualTo(returned.get("file_id"));
            assertThat(recoveredFile.objectKey()).isEqualTo(returned.get("object_key"));
            assertThat(archiveWrites).hasValue(3);
            assertThat(objects.listObjects(ListObjectsArgs.builder().bucket(minio.bucket()).prefix(recoveredFile.objectKey())
                    .includeVersions(true).build())).hasSize(1);

            Long cancelledFlow = id();
            flow(cancelledFlow, 1L, 1L, source.fileCode(), "COMPLETED_PENDING_ARCHIVE", "archive-late-cancel", signing);
            var cancelledJob = job(1L, 1L, EsignArchiveSignedFileJobHandler.JOB_TYPE, cancelledFlow);
            afterArchiveWrite.set(operation -> controls.cancel(1L, 1L, cancelledJob.jobId()));
            var cancelled = archive.handle(cancelledJob);
            assertThat(cancelled.succeeded()).as(cancelled.errorMessage()).isFalse();
            assertThat(cancelled.retryable()).isFalse();
            assertThat(archiveWrites).hasValue(4);
            assertInvisibleOriginal(cancelledFlow, "RETURNED", minio, objects);
            assertThat(archive.handle(cancelledJob).succeeded()).isFalse();
            assertThat(count("GET", "/v3/sign-flow/archive-late-cancel/file-download-url")).isEqualTo(1);
            assertThat(archiveWrites).hasValue(4);
        }
    }

    private void denyUnownedPreparation(SecurityContext user, String fileCode, SigningTarget signing, Long flow, AsyncJob prepareJob)
            throws Exception {
        var claim = JobClaim.from(prepareJob);
        var stale = new JobClaim(claim.tenantId(), claim.sourceAppId(), claim.jobId(), claim.attempt() + 1, claim.deadline());
        var proof = new EsignPrepareStorageProof.FlowSource(stale, flow, 0, EsignProvider.ESIGNBAO, fileCode, BIZ_TYPE, flow.toString());
        var context = SecurityContext.systemExecution(user.tenantContext(), user.appContext(), "controlled-stale-source", "fixture");
        assertThatThrownBy(() -> ((EsignFilePort.OwnedPreparation) esignFiles).openOwnedPreparationSource(context, proof))
                .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");

        for (var scope : List.of(new Scope(1L, 985L), new Scope(986L, 1L))) {
            PlatformSchemaFixture.seedScope(jdbc.getDataSource(), scope.app(), scope.tenant());
            jdbc.update("""
                    insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                    values(?,?,?,'ACTIVE',now(),now(),now())
                    """, id(), scope.tenant(), scope.app());
            var foreign = job(scope.tenant(), scope.app(), EsignArchiveSignedFileJobHandler.JOB_TYPE, flow);
            assertThat(archive.handle(foreign).succeeded()).isFalse();
            var foreignFlow = id();
            flow(foreignFlow, scope.tenant(), scope.app(), fileCode, "PREPARING", null, signing);
            var prepareForeign = job(scope.tenant(), scope.app(), EsignPrepareFlowJobHandler.JOB_TYPE, foreignFlow);
            assertThat(prepare.handle(prepareForeign).succeeded()).isFalse();
        }
    }

    private void assertUnknownJob(Long jobId, int attempt) {
        var job = jobs.findById(1L, 1L, jobId).orElseThrow();
        assertThat(job.attempts()).isEqualTo(attempt);
        assertThat(job.status()).isEqualTo(AsyncJobStatus.FAILED);
        assertThat(job.lastError()).isEqualTo("ESIGN_SIGNED_FILE_STORAGE_RESULT_UNKNOWN");
    }

    private Map<String, Object> assertInvisibleOriginal(Long flow, String wire, OwnedMinioFixture minio, MinioClient objects) {
        var original = jdbc.queryForMap("""
                select file_id,object_key,wire_result,ownership from file_storage_write_obligation
                where tenant_id=1 and source_app_id=1 and idempotency_key=?
                """, "esign_signed_file:" + flow);
        assertThat(original).containsEntry("wire_result", wire).containsEntry("ownership", "UNADOPTED");
        assertThat(jdbc.queryForObject("select signed_file_code from esign_flow where id=?", String.class, flow)).isNull();
        assertThat(jdbc.queryForObject("select count(*) from file_asset where tenant_id=1 and id=?", Integer.class,
                original.get("file_id"))).isZero();
        assertThat(jdbc.queryForObject("select count(*) from file_binding where tenant_id=1 and file_id=?", Integer.class,
                original.get("file_id"))).isZero();
        assertThat(objects.listObjects(ListObjectsArgs.builder().bucket(minio.bucket()).prefix((String) original.get("object_key"))
                .includeVersions(true).build())).hasSize(1);
        return original;
    }

    private record Scope(Long tenant, Long app) { }

    private SecurityContext session() {
        Long admin = jdbc.queryForObject("select id from sys_user where username='admin'", Long.class);
        var context = authentication.createSecurityContext(admin, 1L, apps.requireAppContext(1L));
        var session = sessions.create(new CreateRefreshSessionCommand(context, RefreshClientType.ADMIN_WEB,
                "platform-admin-web", SessionAuthenticationOrigin.nativeAuthentication()));
        return context.withSessionId(session.sessionId());
    }

    private void registerStorage(SecurityContext user, OwnedMinioFixture minio) {
        var target = new Target(id(), "MINIO", minio.bucket(), minio.endpoint(), "us-east-1", "us-east-1");
        writes.registerTarget(target, Execution.platform(user.tenantId(), "esign-owned-storage-fixture"));
        var root = credentials.create(user, new CreateCredentialCommand(CredentialScope.global(), "esign-native-minio",
                "eSign fixture storage", new CredentialMaterial.AwsAccessKey(minio.access(), minio.secret(), null, null), null));
        var binding = managed.bind(user, target.revisionId(), root.id());
        targets.select(user, target.revisionId(), binding.id(), null, 0);
    }

    private SigningTarget registerSigning(SecurityContext user) throws Exception {
        var token = tokens.issueToken(user).accessToken();
        var target = request(token, "POST", "", Map.of("providerAppId", "esign-storage-peer", "apiOrigin", PEER.endpoint().toASCIIString(),
                "callbackUrl", "https://saasforge.test/api/v1/esign/providers/esignbao/callback", "authorizedApps", List.of("1"),
                "configuration", new EsignbaoCredentialTarget.Configuration(4000, 60_000, 3000, 4096, Set.of(), Set.of(), false)));
        var targetId = target.path("id").textValue();
        String outbound = bind(user, token, targetId, "OUTBOUND", ESIGN_KEY);
        bind(user, token, targetId, "CALLBACK", "synthetic-esign-storage-callback");
        request(token, "PUT", "/selection", Map.of("providerId", targetId, "selectionVersion", "0", "callbackOverlap", false));
        var binding = bindings.find(CredentialScope.global(), Long.valueOf(outbound)).orElseThrow();
        return new SigningTarget(Long.valueOf(targetId), binding.id(), binding.bindingGeneration());
    }

    private String bind(SecurityContext user, String token, String target, String purpose, String value) throws Exception {
        var material = new CredentialMaterial.SigningKey(CredentialMaterial.SigningAlgorithm.NATIVE_HMAC_SHA256,
                Base64.getEncoder().encodeToString(value.getBytes(UTF_8)));
        var credential = credentials.create(user, new CreateCredentialCommand(CredentialScope.global(),
                "esign-storage-" + purpose.toLowerCase(java.util.Locale.ROOT), purpose, material, null));
        return request(token, "PUT", "/binding", Map.of("providerId", target, "purpose", purpose,
                "credentialId", credential.id().toString(), "materialVersion", Long.toString(credential.currentVersion())))
                .path(purpose.toLowerCase(java.util.Locale.ROOT)).path("id").textValue();
    }

    private JsonNode request(String token, String method, String suffix, Object body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/credential-esignbao-providers" + suffix))
                .timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build();
        try (var http = HttpClient.newHttpClient()) {
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            var result = JSON.readTree(response.body());
            assertThat(response.statusCode()).as(result.path("code").asText() + " " + result.path("message").asText()).isEqualTo(200);
            return result.path("data");
        }
    }

    private void flow(Long flow, Long tenant, Long app, String fileCode, String status, String providerFlow, SigningTarget signing) {
        jdbc.update("""
                insert into esign_flow(id,tenant_id,source_app_id,provider,flow_no,biz_type,biz_id,source_file_code,status,
                    idempotency_key,provider_flow_id,provider_file_id,expires_at,completed_at,created_at,updated_at,version_no)
                values(?,?,?,'ESIGNBAO',?,?,?,?,?,?,?,?,now()+interval '10 minutes',case when ? then now() end,now(),now(),0)
                """, flow, tenant, app, "ESIGN-" + flow, BIZ_TYPE, flow.toString(), fileCode, status, "key-" + flow, providerFlow,
                providerFlow == null ? null : "provider-file-" + flow, "COMPLETED_PENDING_ARCHIVE".equals(status));
        jdbc.update("""
                insert into esignbao_execution_pin(tenant_id,source_app_id,owner_kind,owner_id,revision_id,binding_id,
                    binding_generation,pinned_at) values(?,?,'FLOW',?,?,?,?,now())
                """, tenant, app, flow, signing.target(), signing.binding(), signing.generation());
    }

    private AsyncJob job(Long tenant, Long app, String type, Long flow) {
        var job = pending(tenant, app, type, flow);
        return transactions.execute(status -> {
            jobs.insert(job);
            return jobs.claimById(job.jobId(), clock.instant()).orElseThrow();
        });
    }

    private AsyncJob pending(Long tenant, Long app, String type, Long flow) {
        return AsyncJob.create(tenant, app, id(), type, "esign_flow", flow.toString(),
                Map.of("flowId", flow.toString(), "providerSmsNoticeEnabled", "false"), 3, type + ":" + flow,
                AsyncJobTriggerMode.THREAD, 0, Duration.ofMinutes(2), "esign-storage-fixture", clock.instant());
    }

    private static long count(String method, String path) {
        return PEER.requests().stream().filter(request -> method.equals(request.method()) && request.path().startsWith(path)).count();
    }

    private static Long id() { return MybatisPlusIdGenerator.nextId(); }

    private static ControlledEsignbaoNativePeer peer() {
        try {
            var result = new ControlledEsignbaoNativePeer(ESIGN_KEY);
            result.enableArchiveDownloads();
            return result;
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    private record SigningTarget(Long target, Long binding, long generation) { }

    @TestConfiguration(proxyBeanMethods = false)
    static class StorageFixture {
        @Bean @Primary EsignbaoOpenApiTransport esignbaoStorageTransport() { return PEER.transport(); }
        @Bean @Primary EsignbaoPresignedTransfer esignbaoStoragePresigned() { return PEER.presigned(); }

        @Bean ThreadPoolTaskScheduler esignStorageScheduler() {
            var scheduler = new ThreadPoolTaskScheduler();
            scheduler.setRemoveOnCancelPolicy(true);
            return scheduler;
        }

        @Bean ManagedObjectStoragePort esignNativeStorage(ManagedStorageCredentials credentials,
                @Qualifier("esignStorageScheduler") ThreadPoolTaskScheduler scheduler) {
            return spy(credentials.createObjectStorage(scheduler));
        }

        @Bean @Primary FileApplicationService esignManagedFileService(FileRepository files, StorageWriteLifecycle writes,
                ManagedObjectStoragePort storage, JdbcPlatformStorageTargets registrations, StorageWriteRepository targets,
                PlatformTransactionManager transactions,
                FileCodeGenerator codes, FileProperties properties, Clock clock, List<FileMutationGuard> guards) {
            var admission = new StorageTargetAdmission() {
                @Override public Target currentTarget(Execution execution) {
                    return targets.globalTarget(registrations.selection().revisionId());
                }

                @Override public void requireReservation(Execution execution, Target target) {
                    assertThat(registrations.lockSelection().revisionId()).isEqualTo(target.revisionId());
                    assertThat(registrations.lockRevision(target.revisionId())).isEqualTo(target);
                }
            };
            var owner = new FileStorageOwner(writes, files, storage, admission, MybatisPlusIdGenerator::nextId, transactions);
            return new FileApplicationService(files, storage, MybatisPlusIdGenerator::nextId, codes, clock, properties, guards, owner);
        }
    }
}
