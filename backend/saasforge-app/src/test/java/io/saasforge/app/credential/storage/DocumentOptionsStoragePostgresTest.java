package io.saasforge.app.credential.storage;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.contract.adapter.messaging.ContractGenerateJobHandler;
import io.saasforge.contract.application.ContractApplicationService;
import io.saasforge.contract.application.ContractException;
import io.saasforge.contract.application.ContractGenerationApplicationService;
import io.saasforge.contract.application.ContractPdfDocument;
import io.saasforge.contract.application.ContractSigningApplicationService;
import io.saasforge.contract.domain.ContractInstanceStatus;
import io.saasforge.contract.port.ContractPdfConversionPort;
import io.saasforge.contract.port.FormalContractSourceProof;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.document.application.DocumentTemplateManagementApplicationService;
import io.saasforge.document.application.DocumentTemplatePublicationService;
import io.saasforge.document.application.DocumentTemplateManagementApplicationService.SaveDocumentTemplateCommand;
import io.saasforge.document.application.DocumentTemplateManagementApplicationService.SaveDocumentTemplateMappingCommand;
import io.saasforge.document.application.DocumentTemplateManagementApplicationService.TemplateFileUpload;
import io.saasforge.document.domain.DocumentTemplateMappingDefinition;
import io.saasforge.document.domain.DocumentTemplateMappingStatus;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.document.port.DocumentTemplateRevisionRepository;
import io.saasforge.document.port.PublishedDocumentVariableSource;
import io.saasforge.esign.adapter.messaging.EsignPrepareFlowJobHandler;
import io.saasforge.esign.port.EsignPrepareStorageProof;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.application.StorageOperationFixture;
import io.saasforge.file.application.StorageWriteLifecycle;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.port.GetObjectResponse;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;

class DocumentOptionsStoragePostgresTest {
    @Test
    void publishedContractDocumentOptionsReadTheActualOwnedFile() throws Exception {
        try (var database = new PostgreSQLContainer(System.getProperty("saasforge.documentStorage.postgres", "postgres:16-alpine"));
                var minio = new OwnedMinioFixture();
                var peer = new NotificationStorageApplicationPostgresTest.CountingStoragePeer(URI.create(minio.endpoint()));
                var http = HttpClient.newHttpClient()) {
            database.start();
            var target = new Target(MybatisPlusIdGenerator.nextId(), "MINIO", minio.bucket(), peer.endpoint(), "us-east-1", "us-east-1");
            try (var app = new SpringApplicationBuilder(SaaSForgeApplication.class, NotificationStorageApplicationPostgresTest.FixtureConfiguration.class)
                    .initializers(context -> context.getBeanFactory().registerSingleton("documentStorageFixture",
                            new NotificationStorageApplicationPostgresTest.StorageFixture(target)))
                    .web(WebApplicationType.SERVLET).run("--server.port=0",
                            "--spring.datasource.url=" + database.getJdbcUrl(), "--spring.datasource.username=" + database.getUsername(),
                            "--spring.datasource.password=" + database.getPassword(), "--saasforge.redis.enabled=false",
                            "--saasforge.messaging.enabled=false", "--saasforge.sandbox.enabled=false", "--saasforge.apollo.enabled=false",
                            "--saasforge.scheduled-task.xxl-job.enabled=false", "--saasforge.bootstrap.admin.enabled=true",
                            "--saasforge.bootstrap.admin.execution-id=document-storage-fixture", "--saasforge.bootstrap.admin.username=admin",
                            "--saasforge.bootstrap.admin.password=Synthetic-Document-Storage-Only",
                            "--saasforge.credential.keyring.active-version=test",
                            "--saasforge.credential.keyring.keys.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                            "--saasforge.verification.code-secret=synthetic-document-storage-verification-code-secret")) {
                var caller = session(app);
                var credentials = app.getBean(CredentialManagementService.class);
                app.getBean(StorageWriteLifecycle.class).registerTarget(target, Execution.platform(caller.tenantId(), "document-storage-registration"));
                var root = credentials.create(caller, new CreateCredentialCommand(CredentialScope.global(), "document-storage",
                        "Document template storage", new CredentialMaterial.AwsAccessKey(minio.access(), minio.secret(), null, null), null));
                app.getBean(ManagedStorageCredentials.class).bind(caller, target.revisionId(), root.id());
                assertThat(app.getBean(FileApplicationService.class).usesScopedStorageDispatch()).isTrue();
                var template = publishTemplate(app, caller);
                var viewer = crossTenantViewer(app, caller.appId());
                assertThat(viewer.tenantId()).isNotEqualTo(caller.tenantId());
                var operation = new AtomicReference<FileStorageOperation>();
                var storage = app.getBean(NotificationStorageApplicationPostgresTest.AutoCloseableManagedStorage.class).storage();
                doAnswer(call -> {
                    operation.set(call.getArgument(0));
                    return call.callRealMethod();
                }).when(storage).openObjectBounded(any(FileStorageOperation.class), anyString(), anyInt());
                int before = peer.connections();

                var response = options(app, http, viewer);
                doCallRealMethod().when(storage).openObjectBounded(any(FileStorageOperation.class), anyString(), anyInt());
                assertThat(response.statusCode()).as("contract document options %s", response.body()).isEqualTo(200);
                var documents = app.getBean(ObjectMapper.class).readTree(response.body()).path("data").path("documents");
                assertThat(documents).hasSize(1);
                var document = documents.get(0);
                assertThat(document.path("documentTemplateId").asText()).isEqualTo(template.templateId().toString());
                assertThat(document.path("documentRevisionId").asText()).isEqualTo(template.id().toString());
                assertThat(document.path("placeholders").get(0).asText()).isEqualTo("contractNumber");
                assertThat(peer.connections()).isGreaterThan(before);
                var exact = operation.get();
                assertThat(exact).isNotNull();
                var proof = (PublishedDocumentVariableSource) exact.systemProof();
                assertThat(exact.ownerTenantId()).isEqualTo(caller.tenantId());
                assertThat(proof.viewer().tenantId()).isEqualTo(viewer.tenantId());
                var jdbc = app.getBean(JdbcTemplate.class);
                assertThat(jdbc.queryForList("""
                        select actor_type,actor_id,execution_tenant_id,source_app_id from credential_use_log
                        where credential_id=? and execution_reference=? and admission_phase='DISPATCH_ADMITTED'
                        """, root.id(), proof.reference())).singleElement().satisfies(row -> assertThat(row)
                                .containsEntry("actor_type", "SYS_USER").containsEntry("actor_id", viewer.actor().actorId())
                                .containsEntry("execution_tenant_id", viewer.tenantId()).containsEntry("source_app_id", viewer.appId()));

                int after = peer.connections();
                var forged = new PublishedDocumentVariableSource(proof.viewer(), proof.revisionId() + 1, proof.template());
                var stale = StorageOperationFixture.copy(exact, exact.action(),
                        Execution.system(exact.ownerTenantId(), exact.originalSourceAppId(), forged.reference()), forged, exact.internalPurpose());
                assertThatThrownBy(() -> storage.openObjectBounded(stale, stale.objectKey(), 16 * 1024 * 1024))
                        .isInstanceOf(CredentialException.class);
                var otherAppResponse = options(app, http, sameViewerInAnotherApp(app, viewer));
                assertThat(otherAppResponse.statusCode()).isEqualTo(200);
                assertThat(app.getBean(ObjectMapper.class).readTree(otherAppResponse.body()).path("data").path("documents")).isEmpty();
                assertThat(peer.connections()).isEqualTo(after);

                app.getBean(RefreshSessionService.class).revokeByPrincipal(viewer.tenantId(), PrincipalType.SYS_USER,
                        viewer.actor().actorId(), RefreshClientType.ADMIN_WEB, "platform-admin-web", "document-options-test");
                assertThatThrownBy(() -> storage.openObjectBounded(exact, exact.objectKey(), 16 * 1024 * 1024))
                        .isInstanceOf(CredentialException.class);
                assertThat(jdbc.update("""
                        update file_binding set unbound_at=now(),unbound_by_type='SYSTEM',unbound_execution_reference='test:document-options'
                        where tenant_id=? and source_app_id=? and id=? and unbound_at is null
                        """, caller.tenantId(), caller.appId(), exact.validatedBinding().bindingId())).isOne();
                var withoutBinding = options(app, http, caller);
                assertThat(withoutBinding.statusCode()).isEqualTo(403);
                assertThat(app.getBean(ObjectMapper.class).readTree(withoutBinding.body()).path("code").asText())
                        .isEqualTo("FILE_ACCESS_DENIED");
                assertThat(peer.connections()).isEqualTo(after);
            }
        }
    }

    @Test
    void formalWorkerReadsThePinnedTemplateAndStoresItsGeneratedPdfForTheOwningTenant() throws Exception {
        try (var database = new PostgreSQLContainer(System.getProperty("saasforge.documentStorage.postgres", "postgres:16-alpine"));
                var minio = new OwnedMinioFixture();
                var peer = new NotificationStorageApplicationPostgresTest.CountingStoragePeer(URI.create(minio.endpoint()))) {
            database.start();
            var target = new Target(MybatisPlusIdGenerator.nextId(), "MINIO", minio.bucket(), peer.endpoint(), "us-east-1", "us-east-1");
            try (var app = new SpringApplicationBuilder(SaaSForgeApplication.class,
                    NotificationStorageApplicationPostgresTest.FixtureConfiguration.class, FormalPdfFixture.class)
                    .initializers(context -> context.getBeanFactory().registerSingleton("documentStorageFixture",
                            new NotificationStorageApplicationPostgresTest.StorageFixture(target)))
                    .web(WebApplicationType.SERVLET).run("--server.port=0",
                            "--spring.datasource.url=" + database.getJdbcUrl(), "--spring.datasource.username=" + database.getUsername(),
                            "--spring.datasource.password=" + database.getPassword(), "--saasforge.redis.enabled=false",
                            "--saasforge.messaging.enabled=false", "--saasforge.sandbox.enabled=false", "--saasforge.apollo.enabled=false",
                            "--saasforge.scheduled-task.xxl-job.enabled=false", "--saasforge.esign.provider=noop",
                            "--saasforge.bootstrap.admin.enabled=true",
                            "--saasforge.bootstrap.admin.execution-id=contract-source-storage-fixture", "--saasforge.bootstrap.admin.username=admin",
                            "--saasforge.bootstrap.admin.password=Synthetic-Document-Storage-Only",
                            "--saasforge.credential.keyring.active-version=test",
                            "--saasforge.credential.keyring.keys.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                            "--saasforge.verification.code-secret=synthetic-document-storage-verification-code-secret")) {
                var converter = app.getBean(FormalPdfConversionFixture.class);
                var pdf = converter.output.get();
                assertThat(app.getBeansOfType(ContractGenerateJobHandler.class)).hasSize(1);
                var owner = session(app);
                app.getBean(StorageWriteLifecycle.class).registerTarget(target, Execution.platform(owner.tenantId(), "contract-source-storage-registration"));
                var credential = app.getBean(CredentialManagementService.class).create(owner,
                        new CreateCredentialCommand(CredentialScope.global(), "contract-source-storage", "Contract source storage",
                                new CredentialMaterial.AwsAccessKey(minio.access(), minio.secret(), null, null), null));
                app.getBean(ManagedStorageCredentials.class).bind(owner, target.revisionId(), credential.id());

                var first = publishTemplate(app, owner);
                var documents = app.getBean(DocumentTemplateManagementApplicationService.class);
                var withMapping = documents.createMapping(owner, first.templateId(), new SaveDocumentTemplateMappingCommand(
                        null, "contract", "Formal mapping", DocumentTemplateMappingStatus.ACTIVE,
                        new DocumentTemplateMappingDefinition(List.of())));
                Long mappingId = withMapping.mappings().getFirst().id();
                var revisions = app.getBean(DocumentTemplateRevisionRepository.class);
                var publication = app.getBean(DocumentTemplatePublicationService.class);
                Long pinned = publication.head(owner.appId(), first.templateId()).draftRevisionId();
                publication.publish(owner, first.templateId(), pinned,
                        revisions.find(owner.appId(), first.templateId(), pinned).orElseThrow().digest());
                documents.updateMapping(owner, first.templateId(), mappingId, new SaveDocumentTemplateMappingCommand(
                        withMapping.mappings().getFirst().versionNo(), "contract", "New mapping head", DocumentTemplateMappingStatus.ACTIVE,
                        new DocumentTemplateMappingDefinition(List.of())));
                Long head = publication.head(owner.appId(), first.templateId()).draftRevisionId();
                publication.publish(owner, first.templateId(), head,
                        revisions.find(owner.appId(), first.templateId(), head).orElseThrow().digest());
                assertThat(head).isNotEqualTo(pinned);

                var jobTenant = crossTenantViewer(app, owner.appId());
                var jdbc = app.getBean(JdbcTemplate.class);
                var job = submitFormalJob(app, jdbc, jobTenant, first.templateId(), pinned, mappingId);
                assertThat(job.timeoutAt()).isNull();
                var otherApp = sameViewerInAnotherApp(app, jobTenant);
                var operation = new AtomicReference<FileStorageOperation>();
                var storage = app.getBean(NotificationStorageApplicationPostgresTest.AutoCloseableManagedStorage.class).storage();
                doAnswer(call -> {
                    FileStorageOperation current = call.getArgument(0);
                    operation.set(current);
                    // Probe forged proofs while the real Job still owns its active attempt.
                    doCallRealMethod().when(storage).openObjectBounded(any(FileStorageOperation.class), anyString(), anyInt());
                    var proof = (FormalContractSourceProof) current.systemProof();
                    assertThat(proof.revisionId()).isEqualTo(pinned);
                    assertThat(proof.mappingId()).isEqualTo(mappingId);
                    var actual = proof.owner();
                    assertThat(actual.attempt().jobId()).isEqualTo(job.jobId());
                    assertThat(actual.attempt().number()).isOne();
                    assertThat(jdbc.queryForObject("select status from async_job where job_id=?", String.class, job.jobId()))
                            .isEqualTo("RUNNING");
                    var staleAttempt = new FormalContractSourceProof.Owner(actual.app(), actual.tenantId(),
                            actual.instanceId(), actual.instanceVersion(), actual.templateId(), actual.templateVersionId(),
                            new FormalContractSourceProof.Attempt(job.jobId(), actual.attempt().number() + 1, actual.attempt().startedAt()));
                    var crossedApp = new FormalContractSourceProof.Owner(otherApp.appContext(), actual.tenantId(),
                            actual.instanceId(), actual.instanceVersion(), actual.templateId(), actual.templateVersionId(), actual.attempt());
                    int beforeRejected = peer.connections();
                    for (var forged : List.of(new FormalContractSourceProof(actual, head, proof.mappingId(), proof.template()),
                            new FormalContractSourceProof(staleAttempt, pinned, proof.mappingId(), proof.template()),
                            new FormalContractSourceProof(crossedApp, pinned, proof.mappingId(), proof.template()))) {
                        var forgedRead = StorageOperationFixture.copy(current, current.action(),
                                Execution.system(forged.owner().tenantId(), forged.owner().app().appId(), forged.reference()),
                                forged, current.internalPurpose());
                        assertThatThrownBy(() -> storage.openObjectBounded(forgedRead, current.objectKey(), 16 * 1024 * 1024))
                                .isInstanceOf(CredentialException.class);
                    }
                    assertThat(peer.connections()).isEqualTo(beforeRejected);
                    return call.callRealMethod();
                }).when(storage).openObjectBounded(any(FileStorageOperation.class), anyString(), anyInt());
                int before = peer.connections();

                assertThat(app.getBean(AsyncJobWorker.class).runById(job.jobId())).isTrue();

                assertThat(operation.get()).as("formal worker must read the original exact managed source").isNotNull();
                var read = operation.get();
                assertThat(read.execution().tenantId()).isEqualTo(jobTenant.tenantId());
                assertThat(read.ownerTenantId()).isEqualTo(owner.tenantId());
                assertThat(read.systemProof()).isNotNull();
                assertThat(peer.connections()).isGreaterThan(before);
                assertThat(jdbc.queryForList("""
                        select actor_type,actor_id,execution_tenant_id,source_app_id from credential_use_log
                        where credential_id=? and execution_reference=? and admission_phase='DISPATCH_ADMITTED'
                        """, credential.id(), read.execution().executionReference())).singleElement().satisfies(row -> assertThat(row)
                                .containsEntry("actor_type", "SYSTEM").containsEntry("actor_id", null)
                                .containsEntry("execution_tenant_id", jobTenant.tenantId()).containsEntry("source_app_id", jobTenant.appId()));
                assertThat(converter.invocations.get()).as("configured conversion produced the PDF").isOne();
                assertThat(jdbc.queryForObject("select status from async_job where job_id=?", String.class, job.jobId()))
                        .as("normal generation completes its managed PDF output").isEqualTo("SUCCEEDED");
                assertThat(jdbc.queryForList("""
                        select w.wire_result,w.ownership,w.requested_execution_reference,a.checksum_sha256,b.biz_role
                        from contract_instance i
                        join file_asset a on a.tenant_id=i.tenant_id and a.file_code=i.generated_file_code
                        join file_binding b on b.tenant_id=i.tenant_id and b.source_app_id=i.source_app_id and b.file_id=a.id
                        join file_storage_write_obligation w on w.file_id=a.id and w.tenant_id=i.tenant_id
                            and w.source_app_id=i.source_app_id and w.binding_id=b.id
                        where i.id=? and i.tenant_id=? and i.source_app_id=? and i.status='GENERATED'
                            and a.status='AVAILABLE' and b.biz_type='CONTRACT_INSTANCE' and b.biz_id=i.id::text and b.unbound_at is null
                        """, Long.valueOf(job.bizId()), jobTenant.tenantId(), jobTenant.appId()))
                        .singleElement().satisfies(row -> assertThat(row)
                                .containsEntry("wire_result", "RETURNED").containsEntry("ownership", "ADOPTED")
                                .containsEntry("requested_execution_reference", "async_job:" + job.jobId())
                                .containsEntry("checksum_sha256", pdf.checksumSha256())
                                .containsEntry("biz_role", "CONTRACT_GENERATED_FILE"));
                int after = peer.connections();
                assertThatThrownBy(() -> storage.openObjectBounded(read, read.objectKey(), 16 * 1024 * 1024))
                        .isInstanceOf(CredentialException.class);
                assertThat(peer.connections()).isEqualTo(after);
                assertThat(jdbc.queryForList("""
                        select actor_type,actor_id,execution_tenant_id,source_app_id
                        from credential_use_log where credential_id=? and execution_reference=?
                            and admission_phase='DISPATCH_ADMITTED'
                        """, credential.id(), "contract-generate-output:" + job.jobId() + ":1"))
                        .singleElement().satisfies(row -> assertThat(row).containsEntry("actor_type", "SYSTEM")
                                .containsEntry("actor_id", null).containsEntry("execution_tenant_id", jobTenant.tenantId())
                                .containsEntry("source_app_id", jobTenant.appId()));

                var worker = app.getBean(AsyncJobWorker.class);
                var rolledBack = submitFormalJob(app, jdbc, jobTenant, first.templateId(), pinned, mappingId);
                var puts = new AtomicInteger();
                doAnswer(call -> {
                    puts.incrementAndGet();
                    return call.callRealMethod();
                }).when(storage).putObject(any(FileStorageOperation.class), any(PutObjectRequest.class));
                jdbc.execute("""
                        create function fixture_reject_contract_publication() returns trigger language plpgsql as $$
                        begin
                            raise exception 'Fixture rejected Contract publication';
                        end;
                        $$
                        """);
                jdbc.execute("""
                        create trigger fixture_reject_contract_publication before update on contract_instance
                        for each row when (new.id=%s and new.status='GENERATED')
                        execute function fixture_reject_contract_publication()
                        """.formatted(rolledBack.bizId()));
                try {
                    assertThat(worker.runById(rolledBack.jobId())).isTrue();
                } finally {
                    jdbc.execute("drop trigger fixture_reject_contract_publication on contract_instance");
                    jdbc.execute("drop function fixture_reject_contract_publication()");
                }
                assertThat(puts.get()).isOne();
                assertThat(jdbc.queryForObject("select status from async_job where job_id=?", String.class, rolledBack.jobId()))
                        .isEqualTo("WAITING_RETRY");
                var prior = jdbc.queryForMap("""
                        select w.file_code,w.file_id,w.binding_id,w.checksum_sha256
                        from file_storage_write_obligation w
                        where tenant_id=? and source_app_id=? and biz_type='CONTRACT_INSTANCE' and biz_id=?
                            and wire_result='RETURNED' and ownership='ADOPTED'
                        """, jobTenant.tenantId(), jobTenant.appId(), rolledBack.bizId());
                assertThat(prior).containsEntry("checksum_sha256", pdf.checksumSha256());
                var changed = generatedPdf("changed on retry");
                assertThat(changed.checksumSha256()).isNotEqualTo(pdf.checksumSha256());
                converter.output.set(changed);
                int conversionsBeforeRecovery = converter.invocations.get();
                makeJobDue(jdbc, rolledBack);
                assertThat(worker.runById(rolledBack.jobId())).isTrue();
                assertThat(jdbc.queryForObject("select status from async_job where job_id=?", String.class, rolledBack.jobId()))
                        .as("retry publishes the original adopted PDF").isEqualTo("SUCCEEDED");
                assertThat(converter.invocations.get()).isEqualTo(conversionsBeforeRecovery);
                assertThat(puts.get()).isOne();
                assertThat(jdbc.queryForMap("""
                        select a.file_code,a.id as file_id,b.id as binding_id,a.checksum_sha256
                        from contract_instance i join file_asset a on a.tenant_id=i.tenant_id and a.file_code=i.generated_file_code
                        join file_binding b on b.tenant_id=i.tenant_id and b.source_app_id=i.source_app_id and b.file_id=a.id
                        where i.id=? and i.status='GENERATED' and a.status='AVAILABLE' and b.unbound_at is null
                            and b.biz_type='CONTRACT_INSTANCE' and b.biz_role='CONTRACT_GENERATED_FILE' and b.biz_id=i.id::text
                        """, Long.valueOf(rolledBack.bizId()))).isEqualTo(prior);

                converter.output.set(pdf);
                var unadopted = submitFormalJob(app, jdbc, jobTenant, first.templateId(), pinned, mappingId);
                puts.set(0);
                jdbc.execute("""
                        create function fixture_reject_contract_file() returns trigger language plpgsql as $$
                        begin
                            raise exception 'Fixture rejected Contract File adoption';
                        end;
                        $$
                        """);
                jdbc.execute("""
                        create trigger fixture_reject_contract_file before insert on file_asset
                        for each row when (new.idempotency_key='contract-generated-pdf:%s')
                        execute function fixture_reject_contract_file()
                        """.formatted(unadopted.bizId()));
                try {
                    assertThat(worker.runById(unadopted.jobId())).isTrue();
                } finally {
                    jdbc.execute("drop trigger fixture_reject_contract_file on file_asset");
                    jdbc.execute("drop function fixture_reject_contract_file()");
                }
                assertThat(puts.get()).isOne();
                String original = """
                        select to_jsonb(w)::text from file_storage_write_obligation w
                        where tenant_id=? and source_app_id=? and biz_type='CONTRACT_INSTANCE'
                            and biz_id=? and biz_role='CONTRACT_GENERATED_FILE' and wire_result=? and ownership='UNADOPTED'
                        """;
                var returned = jdbc.queryForObject(original, String.class, jobTenant.tenantId(), jobTenant.appId(),
                        unadopted.bizId(), "RETURNED");
                converter.output.set(changed);
                int conversionsBeforeUnadopted = converter.invocations.get();
                makeJobDue(jdbc, unadopted);
                assertThat(worker.runById(unadopted.jobId())).isTrue();
                assertThat(converter.invocations.get()).isEqualTo(conversionsBeforeUnadopted);
                assertThat(puts.get()).isOne();
                assertThat(jdbc.queryForObject(original, String.class, jobTenant.tenantId(), jobTenant.appId(),
                        unadopted.bizId(), "RETURNED")).isEqualTo(returned);

                converter.output.set(pdf);
                var generation = app.getBean(ContractGenerationApplicationService.class);
                var jobRepository = app.getBean(AsyncJobRepository.class);
                var stale = submitFormalJob(app, jdbc, jobTenant, first.templateId(), pinned, mappingId);
                var running = jobRepository.claimById(stale.jobId(), app.getBean(Clock.class).instant()).orElseThrow();
                var staleContext = generationContext(jobTenant, running);
                var staleOutput = generation.preparePdf(staleContext, Long.valueOf(stale.bizId()), attempt(running));
                app.getBean(AsyncJobControlService.class).cancel(jobTenant.tenantId(), jobTenant.appId(), stale.jobId());
                assertThatThrownBy(() -> generation.markGenerated(staleContext, staleOutput))
                        .isInstanceOf(ContractException.class);
                assertThat(jdbc.queryForObject("select status from contract_instance where id=?", String.class, Long.valueOf(stale.bizId())))
                        .isEqualTo("PREPARING");

                var predecessor = submitFormalJob(app, jdbc, jobTenant, first.templateId(), pinned, mappingId);
                var predecessorRunning = jobRepository.claimById(predecessor.jobId(), app.getBean(Clock.class).instant()).orElseThrow();
                var predecessorContext = generationContext(jobTenant, predecessorRunning);
                var predecessorId = Long.valueOf(predecessor.bizId());
                String priorKey = "contract-generated-pdf:" + predecessorId + ":0:" + pdf.checksumSha256();
                Long priorObligation = MybatisPlusIdGenerator.nextId();
                Long priorFile = MybatisPlusIdGenerator.nextId();
                Long priorBinding = MybatisPlusIdGenerator.nextId();
                String priorCode = "F-PREDECESSOR-" + priorFile;
                String priorObject = "predecessor/" + priorCode + ".pdf";
                String priorExecution = "async_job:" + predecessor.jobId();
                // Seed the older producer's completed identity without mutating any original File facts.
                assertThat(jdbc.update("""
                        insert into file_storage_write_obligation
                        select (jsonb_populate_record(null::file_storage_write_obligation,to_jsonb(w)||jsonb_build_object(
                            'id',?::bigint,'file_id',?::bigint,'binding_id',?::bigint,'file_code',?::text,
                            'object_key',?::text,'biz_id',?::text,'idempotency_key',?::text,
                            'requested_execution_reference',?::text,'adopted_execution_reference',?::text))).*
                        from file_storage_write_obligation w where w.file_code=? and w.wire_result='RETURNED' and w.ownership='ADOPTED'
                        """, priorObligation, priorFile, priorBinding, priorCode, priorObject, predecessor.bizId(), priorKey,
                        priorExecution, priorExecution, staleOutput.file().fileCode())).isOne();
                assertThat(jdbc.update("""
                        insert into file_asset
                        select (jsonb_populate_record(null::file_asset,to_jsonb(a)||jsonb_build_object(
                            'id',?::bigint,'file_code',?::text,'object_key',?::text,'idempotency_key',?::text))).*
                        from file_asset a where a.file_code=? and a.status='AVAILABLE'
                        """, priorFile, priorCode, priorObject, priorKey, staleOutput.file().fileCode())).isOne();
                assertThat(jdbc.update("""
                        insert into file_binding
                        select (jsonb_populate_record(null::file_binding,to_jsonb(b)||jsonb_build_object(
                            'id',?::bigint,'file_id',?::bigint,'biz_id',?::text,'bound_execution_reference',?::text))).*
                        from file_binding b join file_asset a on a.tenant_id=b.tenant_id and a.id=b.file_id
                        where a.file_code=? and b.source_app_id=? and b.biz_role='CONTRACT_GENERATED_FILE' and b.unbound_at is null
                        """, priorBinding, priorFile, predecessor.bizId(), priorExecution,
                        staleOutput.file().fileCode(), jobTenant.appId())).isOne();
                converter.output.set(changed);
                int conversionsBeforePredecessor = converter.invocations.get();
                int putsBeforePredecessor = puts.get();
                assertThatThrownBy(() -> generation.preparePdf(predecessorContext, predecessorId, attempt(predecessorRunning)))
                        .isInstanceOf(CredentialException.class);
                assertThat(converter.invocations.get()).isEqualTo(conversionsBeforePredecessor);
                assertThat(puts.get()).isEqualTo(putsBeforePredecessor);
                assertThat(jdbc.queryForObject("""
                        select count(*) from file_binding b join file_storage_write_obligation w on w.binding_id=b.id
                        where b.id=? and b.unbound_at is null and w.id=? and w.idempotency_key=? and w.ownership='ADOPTED'
                        """, Long.class, priorBinding, priorObligation, priorKey)).isOne();

                converter.output.set(pdf);
                var retry = submitFormalJob(app, jdbc, jobTenant, first.templateId(), pinned, mappingId);
                puts.set(0);
                doAnswer(call -> {
                    puts.incrementAndGet();
                    call.callRealMethod();
                    throw new IllegalStateException("Fixture lost the PUT acknowledgment");
                }).when(storage).putObject(any(FileStorageOperation.class), any(PutObjectRequest.class));
                assertThat(worker.runById(retry.jobId())).isTrue();
                assertThat(puts.get()).isOne();
                var unknown = jdbc.queryForObject(original, String.class, jobTenant.tenantId(), jobTenant.appId(),
                        retry.bizId(), "UNKNOWN");
                converter.output.set(changed);
                int conversionsBeforeUnknown = converter.invocations.get();
                makeJobDue(jdbc, retry);
                assertThat(worker.runById(retry.jobId())).isTrue();
                assertThat(converter.invocations.get()).isEqualTo(conversionsBeforeUnknown);
                assertThat(puts.get()).isOne();
                assertThat(jdbc.queryForObject(original, String.class, jobTenant.tenantId(), jobTenant.appId(),
                        retry.bizId(), "UNKNOWN")).isEqualTo(unknown);
                assertThat(jdbc.queryForObject("select count(*) from file_storage_write_obligation where tenant_id=? and source_app_id=? and biz_type='CONTRACT_INSTANCE' and biz_id=?",
                        Long.class, jobTenant.tenantId(), jobTenant.appId(), retry.bizId())).isOne();
                assertThat(jdbc.queryForObject("select status from contract_instance where id=?", String.class, Long.valueOf(retry.bizId())))
                        .isEqualTo("PREPARING");

                converter.output.set(pdf);
                doCallRealMethod().when(storage).putObject(any(FileStorageOperation.class), any(PutObjectRequest.class));
                var signingReads = new ConcurrentLinkedQueue<EsignPrepareStorageProof>();
                doAnswer(call -> {
                    FileStorageOperation current = call.getArgument(0);
                    assertThat(current.systemProof()).as("only the accepted eSign preparation can open signing bytes")
                            .isInstanceOf(EsignPrepareStorageProof.class);
                    GetObjectResponse content = (GetObjectResponse) call.callRealMethod();
                    assertThat(Sha256Digests.bytes(content.content())).isEqualTo(pdf.checksumSha256());
                    signingReads.add((EsignPrepareStorageProof) current.systemProof());
                    return content;
                }).when(storage).getObject(any(FileStorageOperation.class), anyString());

                var manual = submitFormalJob(app, jdbc, jobTenant, first.templateId(), pinned, mappingId);
                seedSigningSnapshot(jdbc, manual);
                assertThat(worker.runById(manual.jobId())).isTrue();
                var signing = app.getBean(ContractSigningApplicationService.class);
                var generatedVersion = jdbc.queryForObject("select version_no from contract_instance where id=?",
                        Long.class, Long.valueOf(manual.bizId()));
                assertThatThrownBy(() -> signing.startSigning(otherApp, Long.valueOf(manual.bizId()), generatedVersion))
                        .isInstanceOfSatisfying(ContractException.class,
                                error -> assertThat(error.errorCode()).isEqualTo("CONTRACT_INSTANCE_NOT_FOUND"));
                var manualResult = signing.startSigning(jobTenant, Long.valueOf(manual.bizId()), generatedVersion);
                assertThat(manualResult.status()).isEqualTo(ContractInstanceStatus.SIGNING);
                assertThat(signing.startSigning(jobTenant, Long.valueOf(manual.bizId()), generatedVersion).status())
                        .isEqualTo(ContractInstanceStatus.SIGNING);

                var automatic = submitFormalJob(app, jdbc, jobTenant, first.templateId(), pinned, mappingId, true);
                seedSigningSnapshot(jdbc, automatic);
                assertThat(worker.runById(automatic.jobId())).isTrue();
                assertThat(jdbc.queryForObject("select status from async_job where job_id=?", String.class, automatic.jobId()))
                        .as("generate-and-sign Job completes its signing admission").isEqualTo("SUCCEEDED");

                for (var signed : List.of(manual, automatic)) {
                    await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(jdbc.queryForList("""
                            select i.status as contract_status, f.id as flow_id, f.status as flow_status,
                                f.source_file_code, f.provider_file_id, j.job_id, j.status as job_status
                            from contract_instance i join esign_flow f on f.tenant_id=i.tenant_id and f.source_app_id=i.source_app_id
                                and f.biz_type='CONTRACT_INSTANCE' and f.biz_id=i.id::text and f.source_file_code=i.generated_file_code
                            join async_job j on j.tenant_id=f.tenant_id and j.source_app_id=f.source_app_id
                                and j.job_type=? and j.biz_type='esign_flow' and j.biz_id=f.id::text
                            where i.id=?
                            """, EsignPrepareFlowJobHandler.JOB_TYPE, Long.valueOf(signed.bizId())))
                            .singleElement().satisfies(row -> {
                                assertThat(row).containsEntry("contract_status", "SIGNING").containsEntry("flow_status", "SIGN_URL_READY")
                                        .containsEntry("job_status", "SUCCEEDED");
                                assertThat((String) row.get("provider_file_id")).startsWith("noop-file-");
                                assertThat(signingReads).filteredOn(proof -> proof.source().flowId().equals(row.get("flow_id")))
                                        .singleElement().satisfies(proof -> {
                                            assertThat(proof.source().fileCode()).isEqualTo(row.get("source_file_code"));
                                            assertThat(proof.source().claim().jobId()).isEqualTo(row.get("job_id"));
                                            assertThat(proof.role()).isEqualTo("CONTRACT_GENERATED_FILE");
                                        });
                            }));
                }
                assertThat(signingReads).hasSize(2);
            }
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FormalPdfFixture {
        @Bean
        @Primary
        FormalPdfConversionFixture formalContractPdfConverter() throws Exception {
            return new FormalPdfConversionFixture(generatedPdf("original generation"));
        }
    }

    private static final class FormalPdfConversionFixture implements ContractPdfConversionPort {
        private final AtomicReference<ContractPdfDocument> output;
        private final AtomicInteger invocations = new AtomicInteger();

        private FormalPdfConversionFixture(ContractPdfDocument output) {
            this.output = new AtomicReference<>(output);
        }

        @Override
        public ContractPdfDocument convert(SecurityContext context, Long jobId, SourceDocument source,
                List<KeywordQuery> keywords, PhaseObserver observer) {
            invocations.incrementAndGet();
            return output.get();
        }
    }

    private static ContractPdfDocument generatedPdf(String title) throws Exception {
        try (var document = new PDDocument(); var bytes = new ByteArrayOutputStream()) {
            document.getDocumentInformation().setTitle(title);
            document.addPage(new PDPage());
            document.save(bytes);
            byte[] content = bytes.toByteArray();
            return new ContractPdfDocument("contract.pdf", content, Sha256Digests.bytes(content),
                    List.of(new ContractPdfDocument.Page(1, "612", "792", 0)), List.of());
        }
    }

    private static SecurityContext generationContext(SecurityContext owner, AsyncJob job) {
        return SecurityContext.systemExecution(owner.tenantContext(), owner.appContext(), job.traceId(), "async_job:" + job.jobId());
    }

    private static FormalContractSourceProof.Attempt attempt(AsyncJob job) {
        return new FormalContractSourceProof.Attempt(job.jobId(), job.attempts(), job.startedAt());
    }

    private static void makeJobDue(JdbcTemplate jdbc, AsyncJob job) {
        jdbc.update("update async_job set next_run_at=now()-interval '1 second' where job_id=?", job.jobId());
    }

    private static AsyncJob submitFormalJob(ConfigurableApplicationContext app,
            JdbcTemplate jdbc, SecurityContext caller, Long document, Long revision, Long mapping) {
        return submitFormalJob(app, jdbc, caller, document, revision, mapping, false);
    }

    private static AsyncJob submitFormalJob(ConfigurableApplicationContext app,
            JdbcTemplate jdbc, SecurityContext caller, Long document, Long revision, Long mapping, boolean startSigning) {
        Long template = MybatisPlusIdGenerator.nextId();
        Long version = MybatisPlusIdGenerator.nextId();
        Long instance = MybatisPlusIdGenerator.nextId();
        jdbc.update("""
                insert into contract_template(id,app_id,template_code,template_name,biz_scene,status,created_at,updated_at)
                values (?,?,?,'Pinned contract','TEST','ACTIVE',now(),now())
                """, template, caller.appId(), "PIN_CONTRACT_" + template);
        jdbc.update("""
                insert into contract_template_version(id,app_id,template_id,version_no,version_name,status,
                    document_template_id,document_mapping_id,document_revision_id,created_by,updated_by,published_by,retired_by,
                    created_at,updated_at,published_at,retired_at)
                values (?,?,?,1,'v1','RETIRED',?,?,?,?,?,?,?,now(),now(),now(),now())
                """, version, caller.appId(), template, document, mapping, revision,
                caller.actor().actorId(), caller.actor().actorId(), caller.actor().actorId(), caller.actor().actorId());
        jdbc.update("""
                insert into contract_instance(id,tenant_id,source_app_id,biz_type,biz_id,contract_no,template_id,template_version_id,
                    status,idempotency_key,signing_entity_id,signer_profile_id,signing_entity_snapshot,signing_policy_snapshot,created_at,updated_at)
                values (?,?,?,'TEST',?,?,?,?,'PREPARING',?,1,1,'{}'::jsonb,'{}'::jsonb,now(),now())
                """, instance, caller.tenantId(), caller.appId(), instance.toString(), "CT-" + instance,
                template, version, "contract-source-fixture-" + instance);
        return app.getBean(AsyncJobService.class).submit(new SubmitAsyncJobCommand(caller.tenantId(), caller.appId(),
                ContractApplicationService.GENERATE_JOB_TYPE, ContractApplicationService.INSTANCE_BIZ_TYPE, instance.toString(),
                Map.of("contractInstanceId", instance.toString(), "startSigning", startSigning), 3, "contract-generate:" + instance,
                AsyncJobTriggerMode.SCHEDULED, 0, null));
    }

    private static void seedSigningSnapshot(JdbcTemplate jdbc, AsyncJob job) {
        assertThat(jdbc.update("""
                update contract_instance
                set signer_snapshot='[{"signerKey":"customer","signerType":"PERSON","signerRole":"Customer",
                    "source":"BUSINESS_PARTY","signOrder":1,"required":true,"name":"Controlled signer","email":"signer@example.test"}]'::jsonb,
                    signing_policy_snapshot='{"signMode":"SEQUENTIAL","signDeadlineDays":2}'::jsonb,
                    sign_field_snapshot='[{"fieldKey":"signature","signerKey":"customer","action":"PERSON_SIGNATURE",
                        "positionType":"COORDINATE","pageNo":1,"x":"100","y":"200","width":"100","height":"45",
                        "coordinateOrigin":"PDF_BOTTOM_LEFT"}]'::jsonb
                where id=? and tenant_id=? and source_app_id=? and status='PREPARING'
                """, Long.valueOf(job.bizId()), job.tenantId(), job.sourceAppId())).isOne();
    }

    private static io.saasforge.document.domain.DocumentTemplateRevision publishTemplate(
            ConfigurableApplicationContext app, SecurityContext caller) throws Exception {
        byte[] content;
        try (var docx = new XWPFDocument(); var bytes = new ByteArrayOutputStream()) {
            docx.createParagraph().createRun().setText("Number ${contractNumber}");
            docx.write(bytes);
            content = bytes.toByteArray();
        }
        var service = app.getBean(DocumentTemplateManagementApplicationService.class);
        var template = service.create(caller, new SaveDocumentTemplateCommand(null, "managed-contract-document", "v1",
                "Managed contract document", DocumentTemplateType.DOCX_TEXT, DocumentTemplateStatus.ACTIVE, Map.of()),
                new TemplateFileUpload("template.docx", DocumentTemplateManagementApplicationService.DOCX_CONTENT_TYPE,
                        (long) content.length, new ByteArrayInputStream(content))).template();
        var publication = app.getBean(DocumentTemplatePublicationService.class);
        Long revisionId = publication.head(caller.appId(), template.id()).draftRevisionId();
        var revision = app.getBean(DocumentTemplateRevisionRepository.class).find(caller.appId(), template.id(), revisionId).orElseThrow();
        return publication.publish(caller, template.id(), revisionId, revision.digest());
    }

    private static HttpResponse<String> options(ConfigurableApplicationContext app, HttpClient http, SecurityContext caller) throws Exception {
        String token = app.getBean(AuthTokenService.class).issueToken(caller).accessToken();
        int port = ((ServletWebServerApplicationContext) app).getWebServer().getPort();
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/contracts/templates/document-options"))
                .header("Authorization", "Bearer " + token).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private static SecurityContext crossTenantViewer(ConfigurableApplicationContext app, Long appId) throws Exception {
        var jdbc = app.getBean(JdbcTemplate.class);
        long tenant = 98241L;
        long actor = 98242L;
        long role = 98243L;
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), appId, tenant);
        jdbc.update("""
                insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                values(98244,?,?,'ACTIVE',now(),now(),now())
                """, tenant, appId);
        jdbc.update("""
                insert into sys_user(id,user_type,username,display_name,status,created_at,updated_at,created_by_type,
                    created_execution_reference,updated_by_type,updated_execution_reference)
                values(?,'INTERNAL','contract-storage-viewer','Contract viewer','ACTIVE',now(),now(),
                    'SYSTEM','test:document-options','SYSTEM','test:document-options')
                """, actor);
        jdbc.update("insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at) values(98245,?,?,'ACTIVE',now(),now())", actor, tenant);
        jdbc.update("""
                insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at)
                values(?,?,'CONTRACT_STORAGE_VIEWER','Contract viewer','INTERNAL','ACTIVE',now(),now())
                """, role, tenant);
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values(98246,?,?,?,now())", tenant, actor, role);
        Long permission = jdbc.queryForObject("""
                select id from sys_permission where metadata_scope='GLOBAL' and permission_code='contract:template:read'
                """, Long.class);
        jdbc.update("insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at) values(98247,?,?,?,now())", tenant, role, permission);
        jdbc.update("""
                insert into sys_data_scope(id,tenant_id,resource_code,scope_type,created_at,updated_at)
                values(98248,?,'contract:template','ALL',now(),now())
                """, tenant);
        jdbc.update("insert into sys_role_data_scope(id,tenant_id,role_id,data_scope_id,created_at) values(98249,?,?,98248,now())", tenant, role);
        var context = app.getBean(IamAuthenticationService.class).createSecurityContext(actor, tenant,
                app.getBean(AppContextResolver.class).requireAppContext(appId));
        return withSession(app, context);
    }

    private static SecurityContext sameViewerInAnotherApp(ConfigurableApplicationContext app, SecurityContext viewer) throws Exception {
        long otherApp = 98251L;
        var jdbc = app.getBean(JdbcTemplate.class);
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), otherApp, viewer.tenantId());
        jdbc.update("""
                insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                values(98252,?,?,'ACTIVE',now(),now(),now())
                """, viewer.tenantId(), otherApp);
        jdbc.update("""
                insert into sys_app_client(id,app_id,client_code,client_name,client_type,status,allowed_origins,
                    config_payload,created_at,updated_at,version)
                values(98253,?,'document-options-other-app','Contract viewer fixture','ADMIN_WEB','ACTIVE','[]','{}',now(),now(),0)
                """, otherApp);
        var context = app.getBean(IamAuthenticationService.class).createSecurityContext(viewer.actor().actorId(), viewer.tenantId(),
                app.getBean(AppContextResolver.class).requireAppContext(otherApp));
        return withSession(app, context, "document-options-other-app");
    }

    private static SecurityContext session(ConfigurableApplicationContext app) {
        Long admin = app.getBean(JdbcTemplate.class).queryForObject("select id from sys_user where username='admin'", Long.class);
        var caller = app.getBean(IamAuthenticationService.class).createSecurityContext(admin, 1L,
                app.getBean(AppContextResolver.class).requireAppContext(1L));
        return withSession(app, caller);
    }

    private static SecurityContext withSession(ConfigurableApplicationContext app, SecurityContext caller) {
        return withSession(app, caller, "platform-admin-web");
    }

    private static SecurityContext withSession(ConfigurableApplicationContext app, SecurityContext caller, String clientCode) {
        var session = app.getBean(RefreshSessionService.class).create(new CreateRefreshSessionCommand(caller,
                RefreshClientType.ADMIN_WEB, clientCode, SessionAuthenticationOrigin.nativeAuthentication()));
        return caller.withSessionId(session.sessionId());
    }
}
