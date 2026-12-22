package io.saasforge.app.db;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.metadatarelease.core.routing.RouteService;
import io.saasforge.metadatarelease.core.routing.RouteModels;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.reporting.application.compilation.ReportCompiler;
import io.saasforge.reporting.application.execution.ReportExecutionApplicationService;
import io.saasforge.reporting.application.execution.ReportExecutionWorkerService;
import io.saasforge.reporting.application.execution.ReportSnapshotApplicationService;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportExecutionContextPort;
import io.saasforge.reporting.application.port.ReportExecutionDispatchPort;
import io.saasforge.reporting.application.port.ReportPrincipalContextPort;
import io.saasforge.reporting.application.port.ReportPlanCache;
import io.saasforge.reporting.application.port.ReportPlanCacheKey;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.domain.definition.ReportDefinition;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionOperations;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"saasforge.env=test",
                "saasforge.redis.enabled=false", "saasforge.messaging.enabled=false"})
@Import(ReportingEndToEndAcceptanceTest.AcceptanceConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
class ReportingSealedExecutionIntegrationTest {
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired private io.saasforge.dataexchange.application.query.QueryVersionBindingService queryBindings;
    @Autowired private io.saasforge.bi.application.release.BiNativeApplicationService nativeBi;
    @Autowired private io.saasforge.reporting.application.release.ReportNativeApplicationService nativeReports;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionOperations transactions;
    @Autowired private ReportDefinitionRepository definitions;
    @Autowired private ReportVersionRepository versions;
    @Autowired private ReportCompiler compiler;
    @Autowired private RouteService routes;
    @Autowired private ReportExecutionApplicationService executionService;
    @Autowired private ReportExecutionWorkerService worker;
    @Autowired private ReportSnapshotApplicationService snapshots;
    @Autowired private ReportPlanCache plans;
    @Autowired private io.saasforge.metadatarelease.port.InstallationMaterialRepository installationMaterials;
    @Autowired private io.saasforge.security.AppContextResolver registeredApplications;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean private io.saasforge.notification.application.NotificationApplicationService notifications;
    @MockitoBean private ReportExecutionContextPort executionContexts;
    @MockitoBean private ReportPrincipalContextPort principalContexts;
    @MockitoBean private ReportExecutionDispatchPort dispatch;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void runtimeBoundary() {
        jdbc.update("insert into sys_app (id, app_code, app_name, app_type, status, config_payload, created_at, updated_at, version_no) "
                + "values (2, 'sealed-app', 'Sealed App', 'BUSINESS', 'ACTIVE', '{}'::jsonb, now(), now(), 0) on conflict do nothing");
        for (long tenant : List.of(1L,2L)) {
            jdbc.update("insert into sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at) values(?,?,?,'ADMIN','ACTIVE','SHARED_SCHEMA',now(),now()) on conflict do nothing",tenant,"sealed-tenant-"+tenant,"Sealed Tenant "+tenant);
            for (long app : List.of(1L,2L)) jdbc.update("insert into sys_tenant_app(id,tenant_id,app_id,status,config_payload,enabled_at,created_at,updated_at,version_no) values(?,?,?,'ACTIVE','{}'::jsonb,now(),now(),now(),0) on conflict do nothing",98000000L+app*10+tenant,tenant,app);
        }
        when(dispatch.submit(any())).thenAnswer(invocation -> {
            ReportExecutionDispatchPort.SubmitRequest request = invocation.getArgument(0);
            return new ReportExecutionDispatchPort.Submission(request.executionId(), request.executionId());
        });
        when(executionContexts.reload(any(), any(), any(), any())).thenAnswer(invocation ->
                context(invocation.getArgument(2), invocation.getArgument(1)));
    }

    @Test
    void localBaselineBindingsRemainNativeAfterFinalizationAndWorkerPermissionIsRechecked() {
        for (Long appId : List.of(1L, 2L)) {
            String code = "local_baseline_runtime";
            var fixture = install(appId, 94_000_000L + appId * 1000, code);
            var caller = context(appId, 1L);
            var before = nativeReports.inspect(caller, fixture.version().reportDefinitionId());
            var nativeVersion = transactions.execute(status -> nativeReports.finalizeInstallation(caller, preparation(fixture),
                    fixture.version().id(), List.of(), before, io.saasforge.reporting.application.release.ReportPublicationDisposition.CURRENT, null, true)).version();
            var identity=identity(caller,code);
            var strategy=new RouteModels.Policy(RouteModels.VersionReference.nativeVersion(nativeVersion.id().toString()),"tenant","test-salt",null,List.of(),null);
            var saved=routes.save(caller,identity,routes.rootVersion(identity),strategy,"Capture current native version");
            routes.activate(caller,identity,saved.versionNo(),"activate");
            var selected=routes.resolve(caller,identity,RouteModels.Mode.FOLLOW,null);
            assertThat(selected.version().reference().origin()).isEqualTo(RouteModels.Origin.NATIVE);
            assertThat(selected.version().reference().preparation()).isNull();
            assertThat(selected.version().version()).isEqualTo(nativeVersion.id().toString());
            var execution = executionService.submit(caller, command(code, "local-stable"));
            var denied = executionService.submit(caller, command(code, "local-revoked"));
            var binding = routes.binding(caller,execution.routeBindingId());
            assertThat(binding.decision().version().dependencies()).isEmpty();
            assertThat(binding.decision().version().reference().origin()).isEqualTo(RouteModels.Origin.NATIVE);
            // Fixture transition: atomic formal application is exercised by its own integration suite.
            transactions.executeWithoutResult(status->routes.nativeCurrent(caller,identity,routes.rootVersion(identity),"metadata-application:test"));
            assertThat(routes.managed(caller,identity)).isFalse();
            assertThat(executionService.submit(caller, command(code, "local-stable")).id()).isEqualTo(execution.id());
            org.mockito.Mockito.doAnswer(invocation -> context(invocation.getArgument(2), invocation.getArgument(1)).withSessionId(null))
                    .when(executionContexts).reload(any(), any(), any(), any());
            var result = execute(execution);
            assertThat(result.succeeded()).as(result.errorCode()).isTrue();
            assertThat(snapshots.getForViewer(caller, result.snapshotId()).snapshotResult().snapshot().reportVersionId())
                    .isEqualTo(nativeVersion.id());
            assertThat(routes.binding(caller,execution.routeBindingId())).isEqualTo(binding);
            org.mockito.Mockito.doReturn(new SecurityContext(caller.tenantContext(), caller.appContext(), caller.actor(), Set.of(), Set.of(),
                    List.of(), "revoked-worker")).when(executionContexts).reload(any(), any(), any(), any());
            assertThat(execute(denied).succeeded()).isFalse();
        }
    }

    @Test
    void nativePublicationPreservesSealsAndDraftsAndRestoresPreviousPublishedHeadInBothApps() {
        for (Long appId : List.of(1L, 2L)) {
            var fixture = install(appId, 93_000_000L + appId * 1000, "native_report");
            var caller = context(appId, 1L);
            long priorId = 93_100_000L + appId * 1000;
            transactions.executeWithoutResult(status -> {
                var priorPayload = new ReportDefinitionPayload(1, "Prior local report", List.of(), List.of(),
                        new ReportWorkbook(List.of()), List.of(), ReportPresentation.workbook(), ZoneId.of("UTC"), Locale.ROOT);
                var compilation = compiler.compileForPublication(caller, priorPayload);
                var now = Instant.now();
                var prior = ReportVersion.draft(priorId, appId, fixture.version().reportDefinitionId(), 2,
                        priorPayload, compilation.definitionContentDigest(), 1L, now)
                        .withValidation(compilation, 1L, now).publish(1L, now);
                versions.insert(prior);
                var stable = definitions.findByIdForUpdate(appId, prior.reportDefinitionId()).orElseThrow();
                definitions.updateNativeHead(stable.withInstalledState(stable.name(), stable.description(), priorId, true, null, 1L, now), stable.versionNo());
                stable = definitions.findById(appId, prior.reportDefinitionId()).orElseThrow();
                versions.insert(ReportVersion.draft(priorId + 1, appId, stable.id(), 3,
                        priorPayload, compilation.definitionContentDigest(), 1L, now));
                definitions.updateVersionPointers(stable.createDraft(priorId + 1, 1L, now), stable.versionNo());
            });
            var before = nativeReports.inspect(caller, fixture.version().reportDefinitionId());
            var originalSeal = versions.findInstalled(appId, fixture.installationId(), fixture.version().id()).orElseThrow();
            var applied = transactions.execute(status -> nativeReports.finalizeInstallation(caller, preparation(fixture),
                    fixture.version().id(), List.of(), before, io.saasforge.reporting.application.release.ReportPublicationDisposition.CURRENT, null, true));
            assertThat(applied.after().currentDraftVersionId()).isEqualTo(priorId + 1);
            assertThat(versions.findById(appId, priorId).orElseThrow().status())
                    .isEqualTo(io.saasforge.reporting.domain.definition.ReportVersionStatus.ARCHIVED);
            transactions.executeWithoutResult(status -> nativeReports.restore(caller, applied.after(), before));
            assertThat(definitions.findById(appId, before.definitionId()).orElseThrow().currentPublishedVersionId()).isEqualTo(priorId);
            assertThat(versions.findById(appId, priorId).orElseThrow().status())
                    .isEqualTo(io.saasforge.reporting.domain.definition.ReportVersionStatus.PUBLISHED);
            assertThat(versions.findInstalled(appId, fixture.installationId(), fixture.version().id())).contains(originalSeal);
            assertThat(versions.findById(appId == 1L ? 2L : 1L, applied.version().id())).isEmpty();
            assertThatThrownBy(() -> jdbc.update("update report_version set definition_json = '{}'::jsonb where app_id = ? and id = ?",
                    appId, priorId)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        }
    }

    @Test
    void installedGrayReportsExecuteInTheirOwnAppWithoutLocalPublicationAndKeepTheirBindingAfterPause() {
        Fixture appA = install(1L, 91_001_000L, "sealed_gray");
        Fixture appB = install(2L, 91_002_000L, "sealed_gray");
        assertThat(versions.findById(1L, appA.version().id())).isEmpty();
        assertThat(versions.findForRuntime(1L, appA.version().id())).get().extracting(ReportVersion::id).isEqualTo(appA.version().id());
        assertThat(versions.findForRuntime(2L, appB.version().id())).get().extracting(ReportVersion::id).isEqualTo(appB.version().id());
        assertThat(versions.findForRuntime(2L, appA.version().id())).isEmpty();
        assertThat(versions.findForRuntime(1L, appB.version().id())).isEmpty();
        assertThat(versions.findInstalled(2L, appA.installationId(), appA.version().id())).isEmpty();
        assertThatThrownBy(() -> executionService.submit(context(1L, 2L), command("sealed_gray", "outside-gray")))
                .isInstanceOfSatisfying(io.saasforge.reporting.application.common.ReportingRuntimeException.class,
                        failure -> assertThat(failure.getExternalCode()).isEqualTo("REPORT_RELEASE_UNAVAILABLE"));
        assertThatThrownBy(() -> executionService.submit(context(1L, 1L),
                new ReportExecutionApplicationService.SubmitReportCommand("sealed_gray", appA.version().id(),
                        Map.of(), "client-fixed-bypass", ReportTriggerType.API)))
                .isInstanceOfSatisfying(io.saasforge.reporting.application.common.ReportingRuntimeException.class,
                        failure -> assertThat(failure.getExternalCode()).isEqualTo("REPORT_INVALID_REQUEST"));

        ReportExecution executionA = executionService.submit(context(1L, 1L), command("sealed_gray", "same-key"));
        ReportExecution executionB = executionService.submit(context(2L, 1L), command("sealed_gray", "same-key"));
        assertThat(executionA.reportVersionId()).isEqualTo(appA.version().id());
        assertThat(executionB.reportVersionId()).isEqualTo(appB.version().id());
        var binding = routes.binding(context(1L,1L),executionA.routeBindingId());
        routes.pause(context(1L,1L),identity(context(1L,1L),"sealed_gray"),2L,"Pause new requests after submission");
        assertThatThrownBy(() -> executionService.submit(context(1L, 1L), command("sealed_gray", "after-pause")))
                .isInstanceOfSatisfying(io.saasforge.reporting.application.common.ReportingRuntimeException.class,
                        failure -> assertThat(failure.getExternalCode()).isEqualTo("REPORT_RELEASE_UNAVAILABLE"));

        var resultA = execute(executionA);
        var resultB = execute(executionB);
        assertThat(resultA.succeeded()).as(resultA.errorCode()).isTrue();
        assertThat(resultB.succeeded()).as(resultB.errorCode()).isTrue();
        for (Long appId : List.of(1L, 2L)) {
            org.mockito.Mockito.verify(notifications, org.mockito.Mockito.atLeastOnce()).createFromTrigger(
                    org.mockito.ArgumentMatchers.argThat(command -> command.context().appId().equals(appId)
                            && command.context().tenantId().equals(1L)
                            && command.context().appContext().equals(registeredApplications.requireAppContext(appId))
                            && command.triggerKey().code().equals("report.execution.succeeded")));
        }
        assertThat(routes.binding(context(1L,1L),executionA.routeBindingId())).isEqualTo(binding);
        assertThat(snapshots.getForViewer(context(1L, 1L), resultA.snapshotId()).snapshotResult().snapshot().reportVersionId())
                .isEqualTo(appA.version().id());
        assertThatThrownBy(() -> snapshots.getForViewer(context(2L, 1L), resultA.snapshotId()))
                .hasMessageContaining("REPORT_NOT_FOUND");
        for (Fixture fixture : List.of(appA, appB)) {
            var definition = definitions.findById(fixture.appId(), fixture.version().reportDefinitionId()).orElseThrow();
            assertThat(definition.enabled()).isFalse();
            assertThat(definition.currentPublishedVersionId()).isNull();
            assertThat(versions.findById(fixture.appId(), fixture.version().id())).isEmpty();
        }
    }

    @Test
    void cachedInstalledPlanStillRequiresCurrentInstallationAdmission() {
        Fixture fixture = install(1L, 91_003_000L, "sealed_cache");
        ReportExecution warm = executionService.submit(context(1L, 1L), command("sealed_cache", "warm"));
        assertThat(execute(warm).succeeded()).isTrue();
        assertThat(plans.get(new ReportPlanCacheKey(1L, fixture.version().id(), fixture.version().compiledPlanDigest())))
                .isPresent();
        ReportExecution queued = executionService.submit(context(1L, 1L), command("sealed_cache", "blocked"));
        jdbc.update("update metadata_release_set set state = 'REVOKED', revoked_at = now() where id = ?", fixture.setId());
        var result = execute(queued);
        assertThat(result.succeeded()).isFalse();
        assertThat(result.snapshotId()).isNull();
    }

    @Test
    void runtimeLookupRejectsMissingOrMismatchedInstallationSeal() {
        Fixture fixture = install(1L, 91_004_000L, "sealed_proof");
        var original = fixture.version();
        var compiled = compiler.compileForInstallation(context(1L, 1L), original.payload(), fixture.installationId());
        transactions.execute(status -> {
            var unsealed = ReportVersion.sealed(original.id() + 80, 1L, original.reportDefinitionId(), 2,
                    original.payload(), compiled.definitionContentDigest(), compiled, original.installedDigest(),
                    1L, Instant.now());
            versions.insertSealed(unsealed);
            assertThat(versions.findForRuntime(1L, unsealed.id())).isEmpty();
            var mismatched = ReportVersion.sealed(unsealed.id(), 1L, original.reportDefinitionId(), 2,
                    original.payload(), compiled.definitionContentDigest(), compiled, "e".repeat(64),
                    1L, unsealed.audit().sealedAt());
            versions.recordSeal(mismatched, new io.saasforge.metadata.installation.NativeInstallationReference(
                    fixture.installationId(), 1, "e".repeat(64)), "mismatched-seal",
                    new io.saasforge.reporting.application.release.ReportMetadataReleaseService.ParentContent(
                            definitions.findById(mismatched.appId(), mismatched.reportDefinitionId()).orElseThrow().code(), "Installed report", null, true));
            assertThat(versions.findForRuntime(1L, unsealed.id())).isEmpty();
            // The schema's deferred seal constraint rejects these records at commit as well.
            status.setRollbackOnly();
            return null;
        });
    }

    private ReportExecutionWorkerService.WorkerResult execute(ReportExecution execution) {
        return worker.execute(execution.sourceAppId(), execution.tenantId(), execution.id(), execution.asyncJobId(),
                execution.sourceAppId() == 1L ? "platform" : "sealed-app");
    }

    private io.saasforge.metadata.installation.NativeInstallationReference preparation(Fixture fixture) {
        String digest = jdbc.queryForObject(
                "select material_digest from report_version_seal where app_id=? and report_version_id=?",
                String.class, fixture.version().appId(), fixture.version().id());
        return new io.saasforge.metadata.installation.NativeInstallationReference(fixture.installationId(), 1, digest);
    }

    private Fixture install(long appId, long base, String code) {
        String digest = "%064x".formatted(base);
        long installationId = base + 1, setId = base + 2, definitionId = base + 3, versionId = base + 4;
        jdbc.update("""
                insert into metadata_release_bundle (id, app_id, schema_version, origin_bundle_key, bundle_digest,
                    root_count, artifact_count, payload_json, source_actor_type, source_actor_id, created_at)
                values (?, ?, 2, ?, ?, 1, 1, '{}'::jsonb, 'SYS_USER', 1, now())
                """, base, appId, "sealed:" + base, digest);
        jdbc.update("""
                insert into metadata_release_installation (id, app_id, bundle_id, operation_tenant_id, binding_set_digest, request_key,
                    content_digest, state, plan_revision, requested_by_type, requested_by_id, created_at, updated_at, version_no)
                values (?, ?, ?, 1, ?, ?, ?, 'INSTALLING', 1, 'SYS_USER', 1, now(), now(), 0)
                """, installationId, appId, base, digest, "sealed:" + base, digest);
        jdbc.update("""
                insert into metadata_release_set (id, app_id, installation_id, release_domain, set_digest, state,
                    created_by_type, created_by_id, created_at)
                values (?, ?, ?, 'REPORT', ?, 'READY', 'SYS_USER', 1, now())
                """, setId, appId, installationId, digest);
        var payload = new ReportDefinitionPayload(1, "Installed report", List.of(), List.of(),
                new ReportWorkbook(List.of()), List.of(), new ReportPresentation(ReportViewType.WORKBOOK, null),
                ZoneId.of("UTC"), Locale.ROOT);
        var compiled = compiler.compileForInstallation(context(appId, 1L), payload, installationId);
        assertThat(compiled.valid()).as(compiled.issues().toString()).isTrue();
        var version = ReportVersion.sealed(versionId, appId, definitionId, 1, payload,
                compiled.definitionContentDigest(), compiled, digest, 1L, Instant.now());
        var portable = new io.saasforge.metadatarelease.core.json.PortableArtifactJson();
        var sourceKey = new io.saasforge.metadatarelease.core.model.ArtifactKey("REPORT_VERSION", "APP", "source", null, code);
        String sourcePayload = portable.canonicalJson(java.util.Map.of(
                "parent", new io.saasforge.reporting.application.release.ReportMetadataReleaseService.ParentContent(code, "Installed report", null, true),
                "sourceRevision", 1, "portableDefinitionJson", new io.saasforge.reporting.application.compilation.ReportCanonicalJson().write(payload),
                "compilerContract", new io.saasforge.reporting.application.release.ReportMetadataReleaseService.CompilerContract(
                        compiled.plan().compilerVersion(), compiled.plan().schemaVersion()), "sourceDependencies", java.util.List.of()));
        String portableDigest = portable.artifactDigest(sourceKey, "REPORT", "1", 1, sourcePayload,
                java.util.List.of(), java.util.List.of(), java.util.List.of(), java.util.List.of());
        var source = new io.saasforge.metadatarelease.core.model.ArtifactRef(sourceKey, "REPORT", "1", portableDigest);
        var artifact = new io.saasforge.metadatarelease.core.model.PortableArtifact(source, 1, sourcePayload,
                java.util.List.of(), java.util.List.of(), java.util.List.of(), java.util.List.of());
        jdbc.update("""
                insert into metadata_release_artifact(id,app_id,bundle_id,resource_type,metadata_scope,source_app_code,
                    resource_code,origin_domain,source_version,portable_digest,schema_version,payload_json,created_at)
                values(?,?,?,'REPORT_VERSION','APP','source',?,'REPORT','1',?,1,?::jsonb,now())
                """, base + 8, appId, base, code, portableDigest, sourcePayload);
        var now = version.audit().createdAt();
        var material = io.saasforge.metadatarelease.core.model.InstallationMaterial.create(base + 9, appId, 1L,
                installationId, 1, artifact, new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP, appId, null),
                java.util.Map.of(), java.util.Map.of(), java.util.Map.of(), access(appId).actor(),
                new io.saasforge.metadatarelease.core.model.ReleaseActor(PrincipalType.SYSTEM, null, "test:report-preparation"), now);
        transactions.execute(status -> {
            definitions.insert(ReportDefinition.sealedTarget(definitionId, appId, code, "Installed report", null, 1L, version.audit().createdAt()));
            versions.insertSealed(version);
            versions.recordSeal(version, new io.saasforge.metadata.installation.NativeInstallationReference(
                    installationId, material.planRevision(), material.materialDigest()), code,
                    new io.saasforge.reporting.application.release.ReportMetadataReleaseService.ParentContent(code, "Installed report", null, true));
            return null;
        });
        var candidate = new io.saasforge.metadatarelease.core.model.NativeCandidateRef(material.id(), installationId, 1, source,
                material.owner(), material.materialDigest(), definitionId, versionId,
                new io.saasforge.metadata.installation.NativeMetadataRevision.Counter(version.versionNo()), version.installedDigest());
        var initial = new io.saasforge.metadatarelease.core.model.PreparedArtifact(material,
                io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE, candidate,
                java.util.Set.of(io.saasforge.metadatarelease.core.model.GateEvidence.Kind.VALIDATION), java.util.List.of(),
                new io.saasforge.metadatarelease.core.model.ValidationReport(java.util.List.of(), version.installedDigest()));
        var proof = new io.saasforge.metadatarelease.core.model.GateEvidence(base + 10,
                io.saasforge.metadatarelease.core.model.GateEvidence.Kind.VALIDATION, initial.subject(),
                io.saasforge.metadatarelease.core.model.GateEvidence.Outcome.PASSED, "test:owned-report-compilation",
                material.preparedBy(), now, now.plusSeconds(600), version.installedDigest());
        var prepared = new io.saasforge.metadatarelease.core.model.PreparedArtifact(material, initial.mode(), candidate,
                initial.requiredGates(), java.util.List.of(proof), initial.validation());
        var installed = new io.saasforge.metadatarelease.core.model.InstalledArtifact(prepared.reference());
        transactions.executeWithoutResult(status -> {
            installationMaterials.create(material, prepared.mode());
            installationMaterials.recordPreparation(prepared, material.preparedBy(), now);
            jdbc.update("""
                    insert into metadata_release_resource_mapping (id, app_id, portable_identity, resource_type, metadata_scope,
                        source_app_code, resource_code, origin_domain, source_version, portable_digest, materialization_digest,
                        local_resource_id, local_version_id, installed_digest, installed_at, execution_reference,
                        material_id, prepared_reference_json, reference_schema_version)
                    values (?, ?, ?, 'REPORT_VERSION', 'APP', 'source', ?, 'REPORT', '1', ?, ?, ?, ?, ?, now(),
                        'test:sealed', ?, ?::jsonb, 2)
                    """, base + 5, appId, source.versionIdentity(), code, portableDigest, material.materialDigest(),
                    definitionId, versionId, installed.installedDigest(), material.id(),
                    new io.saasforge.metadatarelease.adapter.json.InstallationMaterialJson().writeReference(prepared.reference()));
        });
        jdbc.update("""
                insert into metadata_release_step (id, app_id, installation_id, resource_type, resource_key, state, mapping_id)
                values (?, ?, ?, 'REPORT_VERSION', ?, 'SUCCEEDED', ?)
                """, base + 6, appId, installationId, source.versionIdentity(), base + 5);
        jdbc.update("""
                insert into metadata_release_set_member (id, app_id, release_set_id, mapping_id, resource_type,
                    portable_identity, portable_digest, local_resource_id, local_version_id, installed_digest, created_at)
                values (?, ?, ?, ?, 'REPORT_VERSION', ?, ?, ?, ?, ?, now())
                """, base + 7, appId, setId, base + 5, source.versionIdentity(), portableDigest, definitionId, versionId, installed.installedDigest());
        jdbc.update("update metadata_release_installation set state='READY' where app_id=? and id=?", appId, installationId);
        var reference=new RouteModels.VersionReference(RouteModels.Origin.PREPARED,version.id().toString(),prepared.reference());
        var condition=new RouteModels.Condition(RouteModels.Kind.PREDICATE,List.of(),"tenant",RouteModels.Operator.IN,List.of("1"));
        var saved=routes.save(context(appId,1L),identity(context(appId,1L),code),0,new RouteModels.Policy(null,"tenant","test-salt",null,List.of(new RouteModels.Rule("pilot",condition,List.of(new RouteModels.Candidate(reference,10000)))),null),"first prepared");
        var active=routes.activate(context(appId,1L),identity(context(appId,1L),code),saved.versionNo(),"activate");
        return new Fixture(appId,installationId,setId,active.id(),version);
    }

    private static ReportExecutionApplicationService.SubmitReportCommand command(String code, String key) {
        return new ReportExecutionApplicationService.SubmitReportCommand(code, null, Map.of(), key, ReportTriggerType.API);
    }

    private SecurityContext context(Long appId, Long tenantId) {
        return new SecurityContext(new TenantContext(tenantId, "tenant-" + tenantId, "ADMIN", "Tenant", 1L),
                registeredApplications.requireAppContext(appId),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1L, "Operator", "INTERNAL"), Set.of("SUPER_ADMIN"),
                ReportingPermissionCodes.all(), List.of(), "sealed-execution").withSessionId(77L);
    }

    private ReleaseAccess access(Long appId) {
        var context = context(appId, 1L);
        return new ReleaseAccess(appId, context.appCode(), 1L, new ReleaseActor(PrincipalType.SYS_USER, 1L, null), context);
    }

    private static MetadataIdentity identity(SecurityContext c,String code){return new MetadataIdentity(MetadataScope.APP,c.appId(),"REPORT_VERSION",code);}
    private record Fixture(Long appId, Long installationId, Long setId, Long routePolicyId, ReportVersion version) { }
}
