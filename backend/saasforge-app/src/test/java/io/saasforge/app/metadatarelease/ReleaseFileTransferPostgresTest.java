package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.domain.FileAssetStatus;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.GetObjectResponse;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.PresignedAccessRequest;
import io.saasforge.file.port.PresignedAccessResponse;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PresignedUploadResponse;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.ReleaseAttachmentService;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort;
import io.saasforge.metadatarelease.port.ReleaseAttachmentRepository;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"saasforge.redis.enabled=false", "saasforge.messaging.enabled=false"})
@Import(ReleaseFileTransferPostgresTest.StorageConfiguration.class)
class ReleaseFileTransferPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    @Autowired private ApplicationContext context;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ReleasePromotionRepository promotions;
    @Autowired private ReleaseInstallationRepository installations;
    @Autowired private FileRepository files;
    @Autowired private StorageFixture storage;
    @Autowired private PlatformTransactionManager manager;
    @Autowired private IamAuthenticationService authentication;
    @Autowired private AppContextResolver applications;
    @Autowired private RefreshSessionService sessions;
    @Autowired private LiveReleaseAuthorizationPort liveAuthorization;
    private final Map<Long, SecurityContext> callers = new HashMap<>();
    private final byte[] bytes = new byte[] {1,2,3,4};
    private ReleaseAccess access;
    private PortableArtifact artifact;
    private Long installationId;

    @DynamicPropertySource static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
    }

    @BeforeEach void seedTechnicalReception() {
        jdbc.update("update sys_user set status='ACTIVE',updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference='test:ReleaseFileTransferPostgresTest',updated_at=now(),version_no=version_no+1 where id=1 and status<>'ACTIVE'");
        callers.clear();
        seedOtherOperationTenant();
        access = access(1L);
        var descriptor = new PortableAttachment("source", "SOURCE_DOCUMENT", "test.pdf", "application/pdf", bytes.length, Sha256Digests.bytes(bytes));
        var json = new PortableArtifactJson();
        var key = new ArtifactKey("DOCUMENT_TEMPLATE", "APP", "platform", null, "document");
        String digest = json.artifactDigest(key,"source","1",1,"{}",List.of(),List.of(),List.of(),List.of(descriptor));
        var ref = new ArtifactRef(key,"source","1",digest);
        artifact = new PortableArtifact(ref,1,"{}",List.of(),List.of(),List.of(),List.of(descriptor));
        String request = "attachment-" + UUID.randomUUID();
        var bundle = new ReleaseBundle(2,request,List.of(ref),List.of(artifact),json.digestValue(Map.of("schemaVersion",2,"originBundleKey",request,"roots",List.of(ref),"artifacts",List.of(artifact))));
        installationId = new TransactionTemplate(manager).execute(status -> {
            var originId = promotions.resolveOrigin(access,"source");
            return promotions.receive(access,originId,bundle,request,"target").installationId();
        });
        storage.failNextWrite = false;
        storage.failNextDelete = false;
        storage.writeEntered = null;
        storage.releaseWrite = null;
    }

    @ParameterizedTest
    @ValueSource(longs = {88101L, 88102L})
    void globalMaterializationKeepsActualEntryAppWithoutInventingOwnerApp(long entryApp) throws Exception {
        String appCode = "global-attachment-" + entryApp;
        jdbc.update("""
                insert into sys_app(id,app_code,app_name,app_type,status,config_payload,created_at,updated_at,version_no)
                values(?,?,'Global attachment fixture','BUSINESS','ACTIVE','{}'::jsonb,now(),now(),0)
                """, entryApp, appCode);
        jdbc.update("""
                insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                values(?,2,?,'ACTIVE',now(),now(),now())
                """, entryApp, entryApp);
        jdbc.update("""
                insert into sys_app_client(id,app_id,client_code,client_name,client_type,status)
                values(?,?,?,'Global attachment fixture','ADMIN_WEB','ACTIVE')
                """, entryApp, entryApp, appCode);
        var authenticated = authentication.createSecurityContext(1L, 2L, applications.requireAppContext(entryApp));
        var session = sessions.create(new CreateRefreshSessionCommand(authenticated, RefreshClientType.ADMIN_WEB, appCode, io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()));
        var security = authenticated.withSessionId(session.sessionId());
        assertThat(security.isSuperAdmin()).isTrue();
        var caller = liveAuthorization.admit(new ReleaseAccess(entryApp, appCode, 2L,
                new ReleaseActor(PrincipalType.SYS_USER, 1L, null), security), ReleaseAttachmentService.MANAGE_PERMISSION);
        var json = new PortableArtifactJson();
        var key = new ArtifactKey("DOCUMENT_TEMPLATE", "GLOBAL", null, null, "global-document");
        var descriptors = artifact.attachments();
        String digest = json.artifactDigest(key, "source", "1", 1, "{}", List.of(), List.of(), List.of(), descriptors);
        var ref = new ArtifactRef(key, "source", "1", digest);
        var globalArtifact = new PortableArtifact(ref, 1, "{}", List.of(), List.of(), List.of(), descriptors);
        String request = "global-attachment-" + UUID.randomUUID();
        var bundle = new ReleaseBundle(2, request, List.of(ref), List.of(globalArtifact), json.digestValue(Map.of(
                "schemaVersion", 2, "originBundleKey", request, "roots", List.of(ref), "artifacts", List.of(globalArtifact))));
        Long reception = new TransactionTemplate(manager).execute(status -> promotions.receive(caller,
                promotions.resolveOrigin(caller, "source"), bundle, request, "target").installationId());
        var service = context.getBean(ReleaseAttachmentService.class);
        service.receive(caller, reception, digest, "source", new ByteArrayInputStream(bytes));
        var owner = new NativeMetadataOwner(MetadataScope.GLOBAL, null, null);
        var file = service.materialize(caller, reception, digest, "source", owner);
        assertThat(file.sourceAppId()).isEqualTo(entryApp);
        assertThat(file.tenantId()).isEqualTo(2L);
        var repository = context.getBean(ReleaseAttachmentRepository.class);
        var transfer = repository.list(entryApp, reception).stream().filter(value -> value.key().owner().equals(owner)).findFirst().orElseThrow();
        assertThat(transfer.key().artifactDigest()).isEqualTo(digest);
        assertThat(transfer.descriptor()).isEqualTo(descriptors.getFirst());
        assertThat(transfer.state().name()).isEqualTo("AVAILABLE");
        assertThat(transfer.requestedById()).isEqualTo(1L);
        assertThat(repository.findById(entryApp == 88101L ? 88102L : 88101L, transfer.id(), false)).isEmpty();
        try (var content = service.openMaterialized(caller, reception, digest, owner, file, 16)) {
            assertThat(content.readAllBytes()).containsExactly(bytes);
        }
        var actions = jdbc.queryForList("""
                select execution_scope,source_app_id,tenant_id,action,actor_type,actor_id,execution_reference,
                    payload->>'ownerScope' as owner_scope,jsonb_exists(payload,'ownerAppId') as has_owner_app,
                    jsonb_exists(payload,'ownerTenantId') as has_owner_tenant,(payload->>'installationId')::bigint as installation_id,
                    payload->>'afterDigest' as after_digest,(payload->>'sessionId')::bigint as session_id
                from audit_log where resource_type='METADATA_RELEASE_ATTACHMENT' and resource_id=? order by id
                """, transfer.id().toString());
        assertThat(actions).isEmpty();
    }

    @Test void appAttachmentOwnerStillRequiresExplicitApp() {
        assertThatThrownBy(() -> new NativeMetadataOwner(MetadataScope.APP, null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("appId");
    }

    @Test void immutableMaterialPinsNativeFileAndKeepsExactOperationOwner() {
        var attachments = context.getBean(ReleaseAttachmentService.class);
        attachments.receive(access, installationId, artifact.ref().portableDigest(), "source", new ByteArrayInputStream(bytes));
        var owner = new NativeMetadataOwner(MetadataScope.APP, 1L, null);
        var file = attachments.materialize(access, installationId, artifact.ref().portableDigest(), "source", owner);
        jdbc.update("update metadata_release_installation set plan_revision=1,state='READY_TO_INSTALL' where id=?", installationId);
        var material = io.saasforge.metadatarelease.core.model.InstallationMaterial.create(
                io.saasforge.common.id.MybatisPlusIdGenerator.nextId(), 1L, 1L, installationId, 1, artifact, owner,
                Map.of(), Map.of(), Map.of("source", file), access.actor(),
                new ReleaseActor(PrincipalType.SYSTEM, null, "async-job:material-test"), java.time.Instant.parse("2026-10-03T05:00:00.123456789Z"));
        var materials = context.getBean(io.saasforge.metadatarelease.port.InstallationMaterialRepository.class);
        var scope = new io.saasforge.metadatarelease.port.InstallationMaterialRepository.Scope(1L, 1L, installationId, 1);
        var mode = io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL;
        new TransactionTemplate(manager).executeWithoutResult(status -> materials.create(material, mode));
        assertThat(materials.find(scope, artifact.ref())).contains(material);
        assertThat(materials.find(new io.saasforge.metadatarelease.port.InstallationMaterialRepository.Scope(1L, 2L, installationId, 1), artifact.ref())).isEmpty();
        assertThat(materials.find(new io.saasforge.metadatarelease.port.InstallationMaterialRepository.Scope(2L, 1L, installationId, 1), artifact.ref())).isEmpty();
        var transfer = context.getBean(ReleaseAttachmentRepository.class).list(1L, installationId).stream()
                .filter(value -> value.file() != null && value.file().equals(file)).findFirst().orElseThrow();
        assertThatThrownBy(() -> attachments.discard(access, transfer.id(), transfer.revision()))
                .hasMessage("RELEASE_ATTACHMENT_IN_USE");
        assertThat(jdbc.queryForObject("select status from file_asset where id=?", String.class, file.fileId())).isEqualTo("AVAILABLE");
        assertThatThrownBy(() -> jdbc.update("update metadata_installation_material set material_json='{}' where id=?", material.id()))
                .isInstanceOf(RuntimeException.class);
        assertThat(materials.find(scope, artifact.ref())).contains(material);
    }

    @Test void materializedInputReadsTheExactAuthorizedFileAndRejectsChangedOwnerAndBinding() throws Exception {
        var attachments = context.getBean(ReleaseAttachmentService.class);
        attachments.receive(access, installationId, artifact.ref().portableDigest(), "source", new ByteArrayInputStream(bytes));
        var owner = new NativeMetadataOwner(MetadataScope.APP, 1L, null);
        var file = attachments.materialize(access, installationId, artifact.ref().portableDigest(), "source", owner);
        try (var stream = attachments.openMaterialized(access, installationId, artifact.ref().portableDigest(), owner, file, 16)) {
            assertThat(stream.readAllBytes()).containsExactly(bytes);
        }
        assertThatThrownBy(() -> attachments.openMaterialized(access, installationId, artifact.ref().portableDigest(),
                new NativeMetadataOwner(MetadataScope.TENANT, 1L, 1L), file, 16)).hasMessage("RELEASE_ATTACHMENT_MATERIALIZATION_OWNER_DENIED");
        assertThatThrownBy(() -> attachments.openMaterialized(access(2L), installationId, artifact.ref().portableDigest(), owner, file, 16))
                .hasMessage("RELEASE_ATTACHMENT_RECEPTION_SCOPE_DENIED");
        assertThatThrownBy(() -> attachments.openMaterialized(access, installationId, artifact.ref().portableDigest(), owner, file, 3))
                .hasMessage("RELEASE_ATTACHMENT_FILE_LIMIT_EXCEEDED");
        jdbc.update("update file_binding set unbound_at=now(),unbound_by_type='SYS_USER',unbound_by_id=1 where file_id=? and unbound_at is null", file.fileId());
        assertThatThrownBy(() -> attachments.openMaterialized(access, installationId, artifact.ref().portableDigest(), owner, file, 16))
                .isInstanceOf(io.saasforge.file.application.FileAccessDeniedException.class);
    }

    @Test void preparedMappingCannotForgeSourceCodeAndPortableMaterialKeepsNativeIdsAbsent() {
        var saved = savedMaterial(io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL, access.actor());
        var material = saved.material();
        var reference = new io.saasforge.metadatarelease.core.model.PreparedArtifact.Reference(material.id(), installationId, 1,
                artifact.ref(), material.owner(), material.materialDigest(),
                io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL, null);
        var installed = new io.saasforge.metadatarelease.core.model.InstalledArtifact(reference);
        assertThat(installed.localResourceId()).isNull();
        assertThat(installed.localVersionId()).isNull();
        String referenceJson = new io.saasforge.metadatarelease.adapter.json.InstallationMaterialJson().writeReference(reference);
        String insert = """
                insert into metadata_release_resource_mapping(id,app_id,portable_identity,resource_type,metadata_scope,source_app_code,resource_code,
                    origin_domain,source_version,portable_digest,materialization_digest,local_resource_id,local_version_id,installed_digest,
                    installed_at,execution_reference,material_id,prepared_reference_json,reference_schema_version)
                values(?,1,?,'DOCUMENT_TEMPLATE','APP','platform',?,?,?,?,?,null,null,?,now(),'test:mapping',?,?::jsonb,2)
                """;
        Long mappingId = io.saasforge.common.id.MybatisPlusIdGenerator.nextId();
        assertThatThrownBy(() -> jdbc.update(insert, mappingId, artifact.ref().versionIdentity(), "forged-source-code",
                artifact.ref().originDomain(), artifact.ref().version(), artifact.ref().portableDigest(), installed.installedDigest(),
                installed.installedDigest(), material.id(), referenceJson)).hasMessageContaining("RELEASE_MAPPING_REFERENCE_MISMATCH");
        jdbc.update(insert, mappingId, artifact.ref().versionIdentity(), artifact.ref().key().resourceCode(),
                artifact.ref().originDomain(), artifact.ref().version(), artifact.ref().portableDigest(), installed.installedDigest(),
                installed.installedDigest(), material.id(), referenceJson);
        assertThatThrownBy(() -> jdbc.update("update metadata_release_resource_mapping set installed_digest=? where id=?",
                "f".repeat(64), mappingId)).hasMessageContaining("RELEASE_MAPPING_IMMUTABLE");
    }

    @Test void databaseRejectsCandidateAssociationWithDifferentJsonOwner() {
        var saved = savedMaterial(io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE);
        var material = saved.material();
        var candidate = new io.saasforge.metadatarelease.core.model.NativeCandidateRef(material.id(), installationId, 1,
                artifact.ref(), new NativeMetadataOwner(MetadataScope.TENANT, 1L, 2L), material.materialDigest(), 9001L, 9002L,
                new io.saasforge.metadata.installation.NativeMetadataRevision.Counter(0), "d".repeat(64));
        assertThatThrownBy(() -> new TransactionTemplate(manager).executeWithoutResult(status -> saved.repository().associateCandidate(material, candidate)))
                .hasMessage("RELEASE_MATERIAL_REFERENCE_CONFLICT");
        assertThatThrownBy(() -> jdbc.update("""
                insert into metadata_installation_native_candidate(id,app_id,installation_id,plan_revision,material_id,
                native_resource_id,native_version_id,native_revision,candidate_digest,candidate_json)
                values(?,1,?,1,?,9001,9002,'{"kind":"COUNTER","value":"0"}',?,cast(? as jsonb))
                """, io.saasforge.common.id.MybatisPlusIdGenerator.nextId(), installationId, material.id(),
                new PortableArtifactJson().digestValue(candidate), new io.saasforge.metadatarelease.adapter.json.InstallationMaterialJson().writeCandidate(candidate)))
                .isInstanceOf(RuntimeException.class).hasMessageContaining("Installation candidate subject mismatch");
    }

    @Test void nativeEvidenceKeepsExactActorAndExpiryAndRejectsForgedOwner() {
        var saved = savedMaterial(io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL);
        var material = saved.material();
        var prepared = new io.saasforge.metadatarelease.core.model.PreparedArtifact(material, saved.mode(), null,
                Set.of(io.saasforge.metadatarelease.core.model.GateEvidence.Kind.VALIDATION), List.of(),
                new io.saasforge.metadatarelease.core.model.ValidationReport(List.of(), "b".repeat(64)));
        var proof = new io.saasforge.metadatarelease.core.model.GateEvidence(io.saasforge.common.id.MybatisPlusIdGenerator.nextId(),
                io.saasforge.metadatarelease.core.model.GateEvidence.Kind.VALIDATION, prepared.subject(),
                io.saasforge.metadatarelease.core.model.GateEvidence.Outcome.PASSED, "native-validator-v1", material.preparedBy(),
                material.createdAt(), material.createdAt().plusSeconds(600), "f".repeat(64));
        new TransactionTemplate(manager).executeWithoutResult(status -> saved.repository().appendEvidence(material, proof));
        assertThat(saved.repository().evidence(saved.scope(), material.id())).containsExactly(proof);
        assertThat(jdbc.queryForObject("select actor_id from metadata_installation_gate_evidence where id=?", Long.class, proof.id())).isNull();
        assertThatThrownBy(() -> jdbc.update("delete from metadata_installation_gate_evidence where id=?", proof.id())).isInstanceOf(RuntimeException.class);
        var expected = proof.subject();
        var foreign = new io.saasforge.metadatarelease.core.model.GateEvidence.Subject(material.id(), installationId, 1,
                artifact.ref(), new NativeMetadataOwner(MetadataScope.APP, 2L, null), material.materialDigest(), expected.targetDigest(),
                expected.dependencyDigest(), expected.bindingDigest(), expected.filesDigest());
        var forged = new io.saasforge.metadatarelease.core.model.GateEvidence(io.saasforge.common.id.MybatisPlusIdGenerator.nextId(),
                proof.kind(), foreign, proof.outcome(), proof.validatorVersion(), proof.actor(), proof.issuedAt(), proof.expiresAt(), proof.evidenceDigest());
        assertThatThrownBy(() -> jdbc.update("""
                insert into metadata_installation_gate_evidence(id,app_id,installation_id,plan_revision,material_id,gate_kind,outcome,
                target_digest,validator_version,actor_type,actor_id,execution_reference,issued_at,expires_at,evidence_json)
                values(?,1,?,1,?,'VALIDATION','PASSED',?,'native-validator-v1','SYSTEM',null,'async-job:material-test',?,?,cast(? as jsonb))
                """, forged.id(), installationId, material.id(), foreign.targetDigest(), java.sql.Timestamp.from(forged.issuedAt()),
                java.sql.Timestamp.from(forged.expiresAt()), new io.saasforge.metadatarelease.adapter.json.InstallationMaterialJson().writeEvidence(forged)))
                .isInstanceOf(RuntimeException.class).hasMessageContaining("Installation gate subject mismatch");
        var shifted = new io.saasforge.metadatarelease.core.model.GateEvidence(io.saasforge.common.id.MybatisPlusIdGenerator.nextId(),
                proof.kind(),proof.subject(),proof.outcome(),proof.validatorVersion(),proof.actor(),proof.issuedAt(),proof.expiresAt(),proof.evidenceDigest());
        assertThatThrownBy(() -> jdbc.update("""
                insert into metadata_installation_gate_evidence(id,app_id,installation_id,plan_revision,material_id,gate_kind,outcome,
                target_digest,validator_version,actor_type,actor_id,execution_reference,issued_at,expires_at,evidence_json)
                values(?,1,?,1,?,'VALIDATION','PASSED',?,'native-validator-v1','SYSTEM',null,'async-job:material-test',?,?,cast(? as jsonb))
                """,shifted.id(),installationId,material.id(),shifted.subject().targetDigest(),java.sql.Timestamp.from(shifted.issuedAt()),
                java.sql.Timestamp.from(shifted.expiresAt().plusSeconds(300)),new io.saasforge.metadatarelease.adapter.json.InstallationMaterialJson().writeEvidence(shifted)))
                .isInstanceOf(RuntimeException.class).hasMessageContaining("Installation gate subject mismatch");
    }

    @Test void preparationSnapshotRetainsPendingGatesAcrossRestartAndSeparatesRetryExecutor() {
        var saved = savedMaterial(io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL);
        var material = saved.material();
        var gates = Set.of(io.saasforge.metadatarelease.core.model.GateEvidence.Kind.VALIDATION,
                io.saasforge.metadatarelease.core.model.GateEvidence.Kind.APPROVAL);
        var pending = new io.saasforge.metadatarelease.core.model.PreparedArtifact(material,saved.mode(),null,gates,List.of(),
                new io.saasforge.metadatarelease.core.model.ValidationReport(List.of(),"b".repeat(64)));
        var retry = new ReleaseActor(PrincipalType.SYSTEM,null,"async-job:retry-2");
        new TransactionTemplate(manager).executeWithoutResult(status -> saved.repository().recordPreparation(pending,retry,material.createdAt().plusSeconds(1)));
        var restarted = new io.saasforge.metadatarelease.adapter.persistence.mybatis.MybatisInstallationMaterialRepository(
                context.getBean(io.saasforge.metadatarelease.adapter.persistence.mybatis.InstallationMaterialMapper.class));
        assertThat(restarted.prepared(saved.scope(),material.id())).contains(pending);
        assertThat(restarted.prepared(new io.saasforge.metadatarelease.port.InstallationMaterialRepository.Scope(1L,2L,installationId,1),material.id())).isEmpty();
        assertThat(jdbc.queryForObject("select execution_reference from metadata_installation_preparation where material_id=?",String.class,material.id()))
                .isEqualTo("async-job:retry-2");
        assertThat(jdbc.queryForObject("select executor_id from metadata_installation_preparation where material_id=?",Long.class,material.id())).isNull();
        assertThatThrownBy(() -> jdbc.update("delete from metadata_installation_preparation where material_id=?",material.id())).isInstanceOf(RuntimeException.class);
    }

    @Test void nativeTaskFenceUsesStoredScopeAndAttemptWithTheRealRepository() {
        var clock = context.getBean(java.time.Clock.class);
        var now = clock.instant();
        var jobs = context.getBean(io.saasforge.asynctask.port.AsyncJobRepository.class);
        Long jobId = io.saasforge.common.id.MybatisPlusIdGenerator.nextId();
        var job = io.saasforge.asynctask.core.AsyncJob.create(1L,1L,jobId,
                new io.saasforge.asynctask.core.AsyncJobRequester(PrincipalType.SYS_USER,1L),
                io.saasforge.metadatarelease.adapter.async.MetadataReleaseInstallJobHandler.JOB_TYPE,
                io.saasforge.metadatarelease.adapter.async.MetadataReleaseInstallJobHandler.BIZ_TYPE,installationId.toString(),
                Map.of("planRevision","1","requesterSessionId",access.securityContext().sessionId().toString()),
                3,"fence-"+jobId,io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED,0,java.time.Duration.ofMinutes(5),"test-fence",now);
        job.markRunning(now);
        jobs.insert(job);
        var execution = new io.saasforge.metadatarelease.port.PreparationExecutionPort.Execution(access,installationId,1,jobId,1);
        var fence = context.getBean(io.saasforge.metadatarelease.port.PreparationExecutionPort.class);
        fence.requireCurrent(execution,false);
        new TransactionTemplate(manager).executeWithoutResult(ignored -> fence.requireCurrent(execution,true));
        long previous = job.versionNo();
        job.markRunning(now.plusSeconds(1));
        assertThat(jobs.updateIfVersionMatches(job,previous)).isTrue();
        assertThatThrownBy(() -> new TransactionTemplate(manager).executeWithoutResult(ignored -> fence.requireCurrent(execution,true)))
                .hasMessage("METADATA_RELEASE_EXECUTION_NO_LONGER_CURRENT");
        var cancelled = new io.saasforge.metadatarelease.port.PreparationExecutionPort.Execution(access,installationId,1,jobId,2);
        previous = job.versionNo();
        job.requestCancellation(now.plusSeconds(2));
        assertThat(jobs.updateIfVersionMatches(job,previous)).isTrue();
        assertThatThrownBy(() -> fence.requireCurrent(cancelled,false)).hasMessage("METADATA_RELEASE_EXECUTION_NO_LONGER_CURRENT");
    }

    private SavedMaterial savedMaterial(io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode mode) {
        return savedMaterial(mode,access.actor());
    }

    @Test void nativeMaterialPreservesAnExplicitRequesterExecutionReference() {
        var requester = new ReleaseActor(PrincipalType.SYS_USER,1L,"trace:request-1");
        var saved = savedMaterial(io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL,requester);
        assertThat(saved.repository().findById(saved.scope(),saved.material().id()).orElseThrow().requestedBy()).isEqualTo(requester);
        assertThat(jdbc.queryForObject("select requested_execution_reference from metadata_installation_material where id=?",String.class,saved.material().id()))
                .isEqualTo("trace:request-1");
    }

    private SavedMaterial savedMaterial(io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode mode,ReleaseActor requester) {
        var attachments = context.getBean(ReleaseAttachmentService.class);
        attachments.receive(access, installationId, artifact.ref().portableDigest(), "source", new ByteArrayInputStream(bytes));
        var owner = new NativeMetadataOwner(MetadataScope.APP, 1L, null);
        var file = attachments.materialize(access, installationId, artifact.ref().portableDigest(), "source", owner);
        jdbc.update("update metadata_release_installation set plan_revision=1,state='READY_TO_INSTALL' where id=?", installationId);
        var material = io.saasforge.metadatarelease.core.model.InstallationMaterial.create(
                io.saasforge.common.id.MybatisPlusIdGenerator.nextId(), 1L, 1L, installationId, 1, artifact, owner,
                Map.of(), Map.of(), Map.of("source", file), requester,
                new ReleaseActor(PrincipalType.SYSTEM, null, "async-job:material-test"), java.time.Instant.parse("2026-10-03T05:00:00.123456789Z"));
        var materials = context.getBean(io.saasforge.metadatarelease.port.InstallationMaterialRepository.class);
        new TransactionTemplate(manager).executeWithoutResult(status -> materials.create(material, mode));
        return new SavedMaterial(material, materials, io.saasforge.metadatarelease.port.InstallationMaterialRepository.Scope.of(material), mode);
    }
    private record SavedMaterial(io.saasforge.metadatarelease.core.model.InstallationMaterial material,
            io.saasforge.metadatarelease.port.InstallationMaterialRepository repository,
            io.saasforge.metadatarelease.port.InstallationMaterialRepository.Scope scope,
            io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode mode) { }

    @Test void bindingVariantCopiesReceivedFilesWithInstallerCapabilityAndKeepsNewIdentity() {
        var attachments = context.getBean(ReleaseAttachmentService.class);
        var original = attachments.receive(access, installationId, artifact.ref().portableDigest(), "source", new ByteArrayInputStream(bytes));
        var installerSecurity = new SecurityContext(access.securityContext().tenantContext(), access.securityContext().appContext(),
                access.securityContext().actor(), Set.of(), Set.of(ReleaseAttachmentService.MANAGE_PERMISSION), List.of(), "variant-installer")
                .withSessionId(access.securityContext().sessionId());
        var installer = liveAuthorization.admit(new ReleaseAccess(1L, "platform", 1L, access.actor(), installerSecurity),
                ReleaseAttachmentService.MANAGE_PERMISSION);
        var bindings = context.getBean(io.saasforge.metadatarelease.port.EnvironmentBindingRepository.class);
        var variant = new TransactionTemplate(manager).execute(status -> bindings.createVariant(installer, installationId,
                "d".repeat(64), "e".repeat(64), List.of(), java.time.Instant.now()));
        var inherited = attachments.inheritVariantAttachments(installer, variant);
        assertThat(inherited).hasSize(1);
        assertThat(inherited.getFirst().fileId()).isNotEqualTo(original.fileId());
        assertThat(attachments.inheritVariantAttachments(installer, variant)).isEqualTo(inherited);
        var transfer = context.getBean(ReleaseAttachmentRepository.class).list(1L, variant).getFirst();
        assertThat(transfer.inheritedFromTransferId()).isEqualTo(context.getBean(ReleaseAttachmentRepository.class).list(1L, installationId).getFirst().id());
        var materialized = attachments.materialize(installer, variant, artifact.ref().portableDigest(), "source", new NativeMetadataOwner(MetadataScope.APP, 1L, null));
        assertThat(Set.of(original.fileId(), inherited.getFirst().fileId(), materialized.fileId())).hasSize(3);
        assertThat(installer.operationTenantId()).isEqualTo(1L);
        assertThat(installer.securityContext()).isSameAs(installerSecurity);
        assertThat(jdbc.queryForObject("select count(*) from metadata_installation_material where installation_id=?", Integer.class, variant)).isZero();
    }

    @Test void interruptedVariantFileCopyRetriesSameNativeFileWithoutReceiverCapability() {
        var attachments = context.getBean(ReleaseAttachmentService.class);
        attachments.receive(access, installationId, artifact.ref().portableDigest(), "source", new ByteArrayInputStream(bytes));
        var bindings = context.getBean(io.saasforge.metadatarelease.port.EnvironmentBindingRepository.class);
        var variant = new TransactionTemplate(manager).execute(status -> bindings.createVariant(access, installationId,
                "d".repeat(64), "e".repeat(64), List.of(), java.time.Instant.now()));
        storage.failNextWrite = true;
        assertThatThrownBy(() -> attachments.inheritVariantAttachments(access, variant)).hasMessage("Reserved upload storage write failed");
        var pending = context.getBean(ReleaseAttachmentRepository.class).list(1L, variant).getFirst();
        assertThat(pending.state().name()).isEqualTo("FAILED");
        var retried = attachments.inheritVariantAttachments(access, variant).getFirst();
        assertThat(retried.fileId()).isEqualTo(pending.file().fileId());
        assertThatThrownBy(() -> attachments.inheritVariantAttachments(access(2L), variant)).hasMessage("RELEASE_ATTACHMENT_RECEPTION_SCOPE_DENIED");
    }

    @Test void attachmentPersistenceRejectsAnotherOperationTenantBeforeMutation() {
        var repository = context.getBean(ReleaseAttachmentRepository.class);
        var foreign = access(2L);
        var owner = new NativeMetadataOwner(MetadataScope.TENANT, 1L, 1L);
        assertThatThrownBy(() -> new TransactionTemplate(manager).execute(status -> repository.create(foreign,
                installationId, artifact.ref(), artifact.attachments().getFirst(),
                io.saasforge.metadatarelease.core.model.AttachmentTransfer.Purpose.RECEIVED, owner, null, java.time.Instant.now())))
                .hasMessage("RELEASE_ATTACHMENT_OPERATION_TENANT_MISMATCH");
        assertThat(repository.list(1L, installationId)).isEmpty();
        context.getBean(ReleaseAttachmentService.class).receive(access, installationId,
                artifact.ref().portableDigest(), "source", new ByteArrayInputStream(bytes));
        var before = repository.list(1L, installationId).getFirst();
        assertThatThrownBy(() -> new TransactionTemplate(manager).executeWithoutResult(status -> repository.discard(before, foreign, java.time.Instant.now())))
                .hasMessage("RELEASE_ATTACHMENT_OPERATION_TENANT_MISMATCH");
        assertThat(repository.list(1L, installationId)).containsExactly(before);
        assertThat(jdbc.queryForObject("select count(*) from audit_log", Integer.class)).isZero();
    }

    @Test void nativeVariantCreationCannotCopyAnotherOperationTenantsInstallation() {
        var bindings = context.getBean(io.saasforge.metadatarelease.port.EnvironmentBindingRepository.class);
        assertThatThrownBy(() -> new TransactionTemplate(manager).execute(status -> bindings.createVariant(access(2L), installationId,
                "d".repeat(64), "e".repeat(64), List.of(), java.time.Instant.now())))
                .hasMessage("METADATA_RELEASE_VARIANT_NOT_CREATED");
        assertThat(jdbc.queryForObject("select count(*) from metadata_release_installation where supersedes_installation_id=?", Integer.class, installationId)).isZero();
    }

    @Test void receiverCreatesRealNativeFileAndRetryKeepsIdentityWithoutCentralAudit() {
        var service = context.getBean(ReleaseAttachmentService.class);
        var first = service.receive(access,installationId,artifact.ref().portableDigest(),"source",new ByteArrayInputStream(bytes));
        var repeat = service.receive(access,installationId,artifact.ref().portableDigest(),"source",new ByteArrayInputStream(bytes));
        assertThat(repeat).isEqualTo(first);
        var nativeFile = files.findAssetByCode(1L,first.fileCode()).orElseThrow();
        assertThat(nativeFile.status()).isEqualTo(FileAssetStatus.AVAILABLE);
        assertThat(jdbc.queryForObject("""
                select count(*) from audit_log where source_app_id=1 and tenant_id=1 and resource_id=?
                """, Integer.class, nativeFile.fileCode())).isZero();
        assertThat(nativeFile.createdById()).isNull();
        assertThat(nativeFile.createdByType().name()).isEqualTo("SYSTEM");
        assertThat(installations.loadBundle(1L,jdbc.queryForObject("select bundle_id from metadata_release_installation where id=?",Long.class,installationId))
                .artifacts().getFirst().attachments()).isEqualTo(artifact.attachments());
        assertThat(jdbc.queryForObject("select count(*) from metadata_release_attachment where installation_id=?",Integer.class,installationId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from audit_log where (payload->>'installationId')::bigint=? and resource_type='METADATA_RELEASE_ATTACHMENT'",Integer.class,installationId)).isZero();
        var materialized = service.materialize(access,installationId,artifact.ref().portableDigest(),"source",new NativeMetadataOwner(MetadataScope.APP,1L,null));
        assertThat(materialized.fileId()).isNotEqualTo(first.fileId());
        assertThat(materialized.fileCode()).isNotEqualTo(first.fileCode());
        assertThat(files.findAssetByCode(1L,materialized.fileCode()).orElseThrow().isAvailable()).isTrue();
    }

    @Test void failedStorageRetainsPendingNativeIdentityThenRetryCompletesTheSameFile() {
        var service = context.getBean(ReleaseAttachmentService.class);
        storage.failNextWrite = true;
        assertThatThrownBy(() -> service.receive(access,installationId,artifact.ref().portableDigest(),"source",new ByteArrayInputStream(bytes)))
                .hasMessage("Reserved upload storage write failed").hasNoCause();
        Long reservedId = jdbc.queryForObject("select native_file_id from metadata_release_attachment where installation_id=?",Long.class,installationId);
        assertThat(files.findAssetById(1L,reservedId).orElseThrow().status()).isEqualTo(FileAssetStatus.PENDING_UPLOAD);
        var received = service.receive(access,installationId,artifact.ref().portableDigest(),"source",new ByteArrayInputStream(bytes));
        assertThat(received.fileId()).isEqualTo(reservedId);
        assertThat(files.findAssetById(1L,reservedId).orElseThrow().isAvailable()).isTrue();
    }

    @Test void authorizedInstallerCanPrepareAReceivedFileWithoutReceiverApiKeyCapability() {
        var service = context.getBean(ReleaseAttachmentService.class);
        service.receive(access,installationId,artifact.ref().portableDigest(),"source",new ByteArrayInputStream(bytes));
        var security = new SecurityContext(access.securityContext().tenantContext(),access.securityContext().appContext(),
                access.securityContext().actor(),Set.of(),Set.of(ReleaseAttachmentService.MANAGE_PERMISSION),List.of(),"installer")
                .withSessionId(access.securityContext().sessionId());
        var installer = liveAuthorization.admit(new ReleaseAccess(1L,"platform",1L,access.actor(),security),
                ReleaseAttachmentService.MANAGE_PERMISSION);
        assertThat(installer.securityContext().hasPermission(ReleaseAttachmentService.RECEIVE_PERMISSION)).isFalse();
        var prepared = service.materialize(installer,installationId,artifact.ref().portableDigest(),"source",new NativeMetadataOwner(MetadataScope.APP,1L,null));
        assertThat(files.findAssetByCode(1L,prepared.fileCode()).orElseThrow().isAvailable()).isTrue();
        assertThatThrownBy(() -> service.receive(installer,installationId,artifact.ref().portableDigest(),"source",new ByteArrayInputStream(bytes)))
                .hasMessage("RELEASE_ATTACHMENT_ACCESS_DENIED");
    }

    @Test void malformedContentAndForeignTenantNeverReuseAChecksumOrReserveAFile() {
        var service = context.getBean(ReleaseAttachmentService.class);
        assertThatThrownBy(() -> service.receive(access,installationId,artifact.ref().portableDigest(),"source",new ByteArrayInputStream(new byte[] {1,2})))
                .hasMessage("RELEASE_ATTACHMENT_SIZE_MISMATCH");
        assertThatThrownBy(() -> service.receive(access(2L),installationId,artifact.ref().portableDigest(),"source",new ByteArrayInputStream(bytes)))
                .hasMessage("RELEASE_ATTACHMENT_RECEPTION_SCOPE_DENIED");
        assertThat(jdbc.queryForObject("select count(*) from metadata_release_attachment where installation_id=?",Integer.class,installationId)).isZero();
    }

    @Test void referencedFileBlocksDiscardAndExclusiveFileCanBeWithdrawnWithCleanup() {
        var service = context.getBean(ReleaseAttachmentService.class);
        var received = service.receive(access,installationId,artifact.ref().portableDigest(),"source",new ByteArrayInputStream(bytes));
        var repository = context.getBean(ReleaseAttachmentRepository.class);
        var transfer = repository.list(1L,installationId).getFirst();
        jdbc.update("""
                insert into file_binding(id,tenant_id,source_app_id,file_id,biz_type,biz_id,biz_role,visibility,sort_order,bound_by_type,bound_by_id,bound_at)
                values(?,1,1,?,'native-candidate','candidate','SOURCE','INTERNAL',0,'SYS_USER',1,now())
                """, transfer.id()+1,received.fileId());
        assertThatThrownBy(() -> service.discard(access,transfer.id(),transfer.revision())).hasMessageContaining("exclusively");
        assertThat(repository.list(1L,installationId).getFirst().state().name()).isEqualTo("AVAILABLE");
        jdbc.update("delete from file_binding where id=?",transfer.id()+1);
        service.discard(access,transfer.id(),transfer.revision());
        assertThat(repository.list(1L,installationId).getFirst().state().name()).isEqualTo("DISCARDED");
        assertThat(jdbc.queryForObject("select status from file_asset where id=?",String.class,received.fileId())).isEqualTo("DELETED");
    }

    @Test void manifestReceiptCannotBeReadOrReusedFromAnotherOperationTenant() {
        String key = jdbc.queryForObject("select request_key from metadata_release_installation where id=?", String.class, installationId);
        assertThat(promotions.findReceipt(1L, 1L, 1L, key, "target", "platform")).isPresent();
        assertThat(promotions.findReceipt(1L, 2L, 1L, key, "target", "platform")).isEmpty();
        assertThatThrownBy(() -> new TransactionTemplate(manager).execute(status -> {
            Long bundleId = jdbc.queryForObject("select bundle_id from metadata_release_installation where id=?", Long.class, installationId);
            return promotions.receive(access(2L), promotions.resolveOrigin(access(2L), "source"),
                    installations.loadBundle(1L, bundleId), key, "target");
        })).hasMessage("METADATA_RELEASE_IDEMPOTENCY_CONFLICT");
    }

    @Test void sameChecksumMaterializesAsDistinctAuthorizedTargetTenantFilesWithoutChangingCaller() {
        jdbc.update("""
                insert into sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at)
                values(2,'target-tenant','Target','ORGANIZATION','ACTIVE','SHARED_SCHEMA',now(),now()) on conflict do nothing
                """);
        jdbc.update("""
                insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                values(2,2,1,'ACTIVE',now(),now(),now()) on conflict do nothing
                """);
        jdbc.update("""
                insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at)
                values(2,1,2,'ACTIVE',now(),now()) on conflict do nothing
                """);
        var json = new PortableArtifactJson();
        var tenantKey = new ArtifactKey("MESSAGE_TEMPLATE", "TENANT", "platform", "source-tenant", "message");
        var attachments = artifact.attachments();
        var digest = json.artifactDigest(tenantKey,"source","1",1,"{}",List.of(),List.of(),List.of(),attachments);
        var ref = new ArtifactRef(tenantKey,"source","1",digest);
        var tenantArtifact = new PortableArtifact(ref,1,"{}",List.of(),List.of(),List.of(),attachments);
        String request = "tenant-files-" + UUID.randomUUID();
        var bundle = new ReleaseBundle(2,request,List.of(ref),List.of(tenantArtifact),json.digestValue(Map.of("schemaVersion",2,
                "originBundleKey",request,"roots",List.of(ref),"artifacts",List.of(tenantArtifact))));
        Long tenantInstallation = new TransactionTemplate(manager).execute(status -> promotions.receive(access,
                promotions.resolveOrigin(access,"source"),bundle,request,"target").installationId());
        var service = context.getBean(ReleaseAttachmentService.class);
        var received = service.receive(access,tenantInstallation,digest,"source",new ByteArrayInputStream(bytes));
        var first = service.materialize(access,tenantInstallation,digest,"source",new NativeMetadataOwner(MetadataScope.TENANT,1L,1L));
        var second = service.materialize(access,tenantInstallation,digest,"source",new NativeMetadataOwner(MetadataScope.TENANT,1L,2L));
        assertThat(Set.of(received.fileId(),first.fileId(),second.fileId())).hasSize(3);
        assertThat(second.tenantId()).isEqualTo(2L);
        assertThat(access.operationTenantId()).isEqualTo(1L);
        assertThat(access.securityContext().tenantId()).isEqualTo(1L);
        assertThat(files.findAssetByCode(2L,second.fileCode()).orElseThrow().isAvailable()).isTrue();
        assertThat(files.findAssetByCode(1L,second.fileCode())).isEmpty();
        jdbc.update("update sys_tenant_app set status='DISABLED',disabled_at=now() where tenant_id=2 and app_id=1");
        assertThatThrownBy(() -> service.materialize(access,tenantInstallation,digest,"source",new NativeMetadataOwner(MetadataScope.TENANT,1L,2L)))
                .hasMessage("Metadata attachment file authority unavailable");
        assertThatThrownBy(() -> service.materialize(access,tenantInstallation,digest,"source",new NativeMetadataOwner(MetadataScope.TENANT,2L,2L)))
                .hasMessage("RELEASE_ATTACHMENT_MATERIALIZATION_OWNER_DENIED");
    }

    @Test void concurrentTransferAndLateWorkerCannotOverwriteNewerCompletionFacts() throws Exception {
        var service = context.getBean(ReleaseAttachmentService.class);
        var centralAuditRowsBefore = jdbc.queryForObject("select count(*) from audit_log", Long.class);
        var entered = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        storage.writeEntered = entered;
        storage.releaseWrite = resume;
        var first = CompletableFuture.supplyAsync(() -> service.receive(access,installationId,artifact.ref().portableDigest(),
                "source",new ByteArrayInputStream(bytes)));
        try {
            assertThat(entered.await(5,TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> service.receive(access,installationId,artifact.ref().portableDigest(),"source",new ByteArrayInputStream(bytes)))
                    .hasMessage("RELEASE_ATTACHMENT_TRANSFER_IN_PROGRESS");
            var repository = context.getBean(ReleaseAttachmentRepository.class);
            var reserved = repository.list(1L, installationId).getFirst();
            jdbc.update("update metadata_release_attachment set lease_expires_at=now()-interval '1 second' where installation_id=?",installationId);
            var recovered = service.receive(access,installationId,artifact.ref().portableDigest(),"source",new ByteArrayInputStream(bytes));
            var winnerTransfer = repository.list(1L, installationId).getFirst();
            var winnerAsset = files.findAssetById(1L, recovered.fileId()).orElseThrow();
            var winnerBindings = jdbc.queryForList("select * from file_binding where file_id=? order by id", recovered.fileId());
            var winnerActions = jdbc.queryForList("select * from audit_log where (payload->>'installationId')::bigint=? order by id", installationId);
            var winnerAudit = jdbc.queryForList("select * from audit_log where source_app_id=1 and tenant_id=1 and resource_id=? order by id", recovered.fileCode());
            assertThat(winnerTransfer.file()).isEqualTo(recovered);
            assertThat(recovered).isEqualTo(reserved.file());
            assertThat(winnerTransfer.requestedById()).isEqualTo(access.actor().id());
            assertThat(winnerTransfer.executionReference()).isEqualTo(reserved.executionReference());
            assertThat(winnerTransfer.executionReference()).isEqualTo("metadata-attachment:" + winnerTransfer.id());
            assertThat(winnerTransfer.state().name()).isEqualTo("AVAILABLE");
            assertThat(winnerAsset.isAvailable()).isTrue();
            assertThat(winnerAsset.createdByType().name()).isEqualTo("SYSTEM");
            assertThat(winnerAsset.createdById()).isNull();
            assertThat(winnerAsset.checksumSha256()).isEqualTo(Sha256Digests.bytes(bytes));
            assertThat(winnerBindings).hasSize(1);
            assertThat(winnerBindings).allSatisfy(row -> {
                assertThat(row.get("source_app_id")).isEqualTo(1L);
                assertThat(row.get("tenant_id")).isEqualTo(1L);
                assertThat(row.get("file_id")).isEqualTo(recovered.fileId());
                assertThat(row.get("biz_id")).isEqualTo(winnerTransfer.id().toString());
                assertThat(row.get("bound_by_type")).isEqualTo("SYSTEM");
                assertThat(row.get("bound_by_id")).isNull();
                assertThat(row.get("bound_execution_reference")).isEqualTo(winnerTransfer.executionReference());
                assertThat(row.get("unbound_at")).isNull();
            });
            assertThat(winnerActions).isEmpty();
            assertThat(winnerAudit).isEmpty();
            resume.countDown();
            assertThatThrownBy(() -> first.get(5,TimeUnit.SECONDS))
                    .hasRootCauseInstanceOf(IllegalStateException.class)
                    .hasRootCauseMessage("RELEASE_ATTACHMENT_TRANSFER_LEASE_LOST");
            assertThat(repository.list(1L, installationId)).containsExactly(winnerTransfer);
            assertThat(files.findAssetById(1L, recovered.fileId())).contains(winnerAsset);
            assertThat(jdbc.queryForList("select * from file_binding where file_id=? order by id", recovered.fileId())).isEqualTo(winnerBindings);
            assertThat(jdbc.queryForList("select * from audit_log where (payload->>'installationId')::bigint=? order by id", installationId)).isEqualTo(winnerActions);
            assertThat(jdbc.queryForList("select * from audit_log where source_app_id=1 and tenant_id=1 and resource_id=? order by id", recovered.fileCode())).isEqualTo(winnerAudit);
            assertThat(storage.content.get(winnerAsset.objectKey())).containsExactly(bytes);
            assertThat(service.receive(access,installationId,artifact.ref().portableDigest(),"source",new ByteArrayInputStream(bytes)))
                    .isEqualTo(recovered);
            assertThat(jdbc.queryForObject("select state from metadata_release_attachment where installation_id=?",String.class,installationId))
                    .isEqualTo("AVAILABLE");
            assertThat(jdbc.queryForObject("select count(*) from metadata_release_attachment where installation_id=?",Integer.class,installationId))
                    .isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from audit_log", Long.class)).isEqualTo(centralAuditRowsBefore);
        } finally { resume.countDown(); }
    }

    @Test void logicalDiscardIsDurableWhenStorageCleanupFailsAndCanBeRetried() {
        var service = context.getBean(ReleaseAttachmentService.class);
        var received = service.receive(access,installationId,artifact.ref().portableDigest(),"source",new ByteArrayInputStream(bytes));
        var repository = context.getBean(ReleaseAttachmentRepository.class);
        var before = repository.list(1L,installationId).getFirst();
        storage.failNextDelete = true;
        service.discard(access,before.id(),before.revision());
        var after = repository.list(1L,installationId).getFirst();
        assertThat(after.state().name()).isEqualTo("DISCARDED");
        assertThat(jdbc.queryForObject("select status from file_asset where id=?",String.class,received.fileId())).isEqualTo("DELETED");
        service.discard(access,after.id(),after.revision());
        assertThat(repository.list(1L,installationId).getFirst()).isEqualTo(after);
    }

    private ReleaseAccess access(Long tenant) {
        var security = callers.computeIfAbsent(tenant, selected -> {
            var authenticated = authentication.createSecurityContext(1L, selected, applications.requireAppContext(1L));
            var issued = sessions.create(new CreateRefreshSessionCommand(authenticated, RefreshClientType.ADMIN_WEB,
                    clientCode(selected), io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()));
            return authenticated.withSessionId(issued.sessionId());
        });
        return liveAuthorization.admit(new ReleaseAccess(1L,security.appCode(),tenant,
                new ReleaseActor(PrincipalType.SYS_USER,1L,null),security), ReleaseAttachmentService.MANAGE_PERMISSION);
    }

    private static String clientCode(Long tenant) {
        return "attachment-postgres-" + tenant;
    }

    private void seedOtherOperationTenant() {
        jdbc.update("""
                insert into sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at)
                values(2,'target-tenant','Target','ORGANIZATION','ACTIVE','SHARED_SCHEMA',now(),now()) on conflict do nothing
                """);
        jdbc.update("""
                insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                values(2,2,1,'ACTIVE',now(),now(),now()) on conflict(tenant_id,app_id)
                do update set status='ACTIVE',disabled_at=null
                """);
        jdbc.update("""
                insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at)
                values(2,1,2,'ACTIVE',now(),now()) on conflict do nothing
                """);
        jdbc.update("""
                insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at)
                values(2,2,'SUPER_ADMIN','Attachment tenant fixture','INTERNAL','ACTIVE',now(),now()) on conflict do nothing
                """);
        jdbc.update("""
                insert into sys_user_role(id,tenant_id,user_id,role_id,created_at)
                values(2,2,1,2,now()) on conflict do nothing
                """);
        for (Long tenant : List.of(1L, 2L)) {
            jdbc.update("""
                    insert into sys_app_client(id,app_id,client_code,client_name,client_type,status,
                        allowed_origins,config_payload,created_at,updated_at,version)
                    values(?,1,?,'Attachment transfer fixture','ADMIN_WEB','ACTIVE','[]'::jsonb,'{}'::jsonb,now(),now(),0)
                    on conflict(client_code) do nothing
                    """, io.saasforge.common.id.MybatisPlusIdGenerator.nextId(), clientCode(tenant));
            assertThat(jdbc.queryForObject("""
                    select count(*) from sys_app_client where app_id=1 and client_code=?
                        and client_type='ADMIN_WEB' and status='ACTIVE'
                    """, Integer.class, clientCode(tenant))).isEqualTo(1);
            for (String permission : List.of(ReleaseAttachmentService.RECEIVE_PERMISSION, ReleaseAttachmentService.MANAGE_PERMISSION)) {
                jdbc.update("""
                        insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at)
                        select ?,?,?,id,now() from sys_permission where metadata_scope='GLOBAL' and permission_code=?
                        on conflict(tenant_id,role_id,permission_id) do nothing
                        """, io.saasforge.common.id.MybatisPlusIdGenerator.nextId(), tenant, tenant, permission);
            }
        }
    }

    @TestConfiguration static class StorageConfiguration { @Bean StorageFixture storageFixture() { return new StorageFixture(); } }
    /** Storage fixture performs real bounded byte IO; native File, IAM, repositories and transactions remain production implementations. */
    static final class StorageFixture implements ObjectStoragePort {
        final Map<String,byte[]> content = new ConcurrentHashMap<>();
        volatile boolean failNextWrite;
        volatile boolean failNextDelete;
        volatile CountDownLatch writeEntered;
        volatile CountDownLatch releaseWrite;
        public void putObject(PutObjectRequest request) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            if (failNextWrite) { failNextWrite=false; throw new IllegalStateException("private-provider-url"); }
            var entered = writeEntered;
            var resume = releaseWrite;
            if (entered != null) {
                writeEntered = null;
                entered.countDown();
                try { assertThat(resume.await(5,TimeUnit.SECONDS)).isTrue(); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException("interrupted"); }
            }
            try { byte[] read = request.inputStream().readNBytes((int)(request.sizeBytes()+1));
                assertThat(read.length).isEqualTo(request.sizeBytes().intValue()); content.put(request.objectKey(),read);
            } catch (java.io.IOException failure) { throw new IllegalStateException(failure); }
        }
        public InputStream openObjectBounded(String key,int limit) { assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse(); return new ByteArrayInputStream(content.get(key)); }
        public void deleteObject(String key) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            if (failNextDelete) { failNextDelete=false; throw new IllegalStateException("private-provider-url"); }
            content.remove(key);
        }
        public GetObjectResponse getObject(String key) { throw new AssertionError("Unbounded read forbidden"); }
        public ObjectMetadata getObjectMetadata(String key) { throw new AssertionError("Completion must not call storage inside transaction"); }
        public PresignedUploadResponse createPresignedUpload(PresignedUploadRequest request) { throw new AssertionError("Presigned transfer forbidden"); }
        public PresignedAccessResponse createPresignedAccess(PresignedAccessRequest request) { throw new AssertionError("Source URL transfer forbidden"); }
    }
}
