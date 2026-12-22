package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevisionRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.release.ExchangeCandidateBindings;
import io.saasforge.dataexchange.application.release.ExchangeInstallationPreparationService;
import io.saasforge.dataexchange.application.release.ExchangeInstallationApprovalService;
import io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer;
import io.saasforge.dataexchange.application.release.ExchangeCandidateReview;
import io.saasforge.dataexchange.application.port.ExchangeInstallationWorkbookSource;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.port.ImportHandler;
import io.saasforge.dataexchange.application.release.ExchangePortableContent;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.dataexchange.domain.common.ExchangeJsonCanonicalizer;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceTenantGrant;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ImportCommitMode;
import io.saasforge.dataexchange.domain.template.ImportExecutionMode;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.junit.jupiter.api.io.TempDir;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Import(ExchangeInstallationPreparationPostgresTest.WorkbookFixtureConfiguration.class)
class ExchangeInstallationPreparationPostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired ExchangeInstallationPreparationService preparations;
    @Autowired DataSourceConfigurationRevisionRepository revisions;
    @Autowired ExchangeTemplateRepository templates;
    @Autowired ExchangeInstallationCandidateRepository candidates;
    @Autowired ExchangeInstallationApprovalService approvals;
    @Autowired ExchangeInstallationFinalizer finalizer;
    @Autowired io.saasforge.metadatarelease.port.ReleasePromotionRepository promotions;
    @Autowired io.saasforge.metadatarelease.core.ReleaseAttachmentService attachments;
    @Autowired io.saasforge.app.metadatarelease.adapter.ExchangeInstallationWorkbookAdapter workbookInputs;
    @Autowired io.saasforge.dataexchange.application.release.ExchangeInstallationService nativeExports;
    @Autowired io.saasforge.iam.application.IamAuthenticationService sourceAuthentication;
    @Autowired io.saasforge.file.application.FileApplicationService nativeFiles;
    @TempDir Path temporary;

    @TestConfiguration
    static class WorkbookFixtureConfiguration {
        @Bean ImportHandler nativeWorkbookFixtureHandler() {
            var handler = org.mockito.Mockito.mock(ImportHandler.class);
            org.mockito.Mockito.when(handler.handlerCode()).thenReturn("workbook_native_fixture");
            org.mockito.Mockito.when(handler.contractVersion()).thenReturn("native-fixture-v1");
            org.mockito.Mockito.when(handler.supportedCommitModes()).thenReturn(Set.of(ImportCommitMode.ATOMIC));
            return handler;
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void strictWorkbookUsesRealFileRowsAndFrozenStampAndPublicationChecksTheExactActiveBindingWithoutStorageIo(long appId) throws Exception {
        var objects = new java.util.concurrent.ConcurrentHashMap<String, Path>();
        org.mockito.Mockito.doAnswer(call -> {
            var request = call.getArgument(0, io.saasforge.file.port.PutObjectRequest.class);
            var path = Files.createTempFile(temporary, "native-object-", ".xlsx");
            try (var stream = request.inputStream()) { Files.copy(stream, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
            objects.put(request.objectKey(), path);
            return null;
        }).when(storage).putObject(org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.when(storage.createPresignedAccess(org.mockito.ArgumentMatchers.any())).thenAnswer(call -> {
            var request = call.getArgument(0, io.saasforge.file.port.PresignedAccessRequest.class);
            return new io.saasforge.file.port.PresignedAccessResponse(objects.get(request.objectKey()).toUri(), "GET", Map.of(), request.expiresAt());
        });
        org.mockito.Mockito.when(storage.openObjectBounded(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyInt()))
                .thenAnswer(call -> Files.newInputStream(objects.get(call.getArgument(0, String.class))));
        byte[] bytes;
        try (var workbook = new XSSFWorkbook(); var output = new java.io.ByteArrayOutputStream()) {
            var headers = workbook.createSheet("Records").createRow(1);
            headers.createCell(0).setCellValue("Name"); headers.createCell(1).setCellValue("Email");
            workbook.write(output); bytes = output.toByteArray();
        }
        var caller = context(appId);
        for (var owner : List.of(new NativeMetadataOwner(MetadataScope.APP, appId, null), new NativeMetadataOwner(MetadataScope.TENANT, appId, 1L))) {
            var attachment = new io.saasforge.metadatarelease.core.model.PortableAttachment("workbook", "SOURCE_WORKBOOK", "records.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes.length,
                    io.saasforge.common.crypto.Sha256Digests.bytes(bytes));
            var portableJson = new io.saasforge.metadatarelease.core.json.PortableArtifactJson();
            var key = new io.saasforge.metadatarelease.core.model.ArtifactKey("EXCHANGE_TEMPLATE", owner.scope().name(), caller.appCode(),
                    owner.tenantId() == null ? null : caller.tenantContext().tenantCode(), "WORKBOOK_" + IdWorker.getId());
            var content = new ExchangePortableContent.Template(new ExchangePortableContent.Parent(key.resourceCode(), false),
                    19, ExchangeDirection.IMPORT, ExchangeConfigSource.ONLINE, ExchangeProcessingMode.STRICT_TEMPLATE, "workbook", null,
                    "workbook_native_fixture", ImportCommitMode.ATOMIC, ImportExecutionMode.REQUIRE_CONFIRMATION,
                    "{\"sheetName\":\"Records\",\"headers\":[\"Name\",\"Email\"],\"headerRowNumber\":2,\"maxColumns\":10}", 1000, 37);
            String payload = portableJson.canonicalJson(content);
            String digest = portableJson.artifactDigest(key, "native-workbook-source", "19", 1, payload, List.of(), List.of(), List.of(), List.of(attachment));
            var artifact = new io.saasforge.metadatarelease.core.model.PortableArtifact(
                    new io.saasforge.metadatarelease.core.model.ArtifactRef(key, "native-workbook-source", "19", digest), 1,
                    payload, List.of(), List.of(), List.of(), List.of(attachment));
            var roots = List.of(artifact.ref());
            var bundleKey = "native-workbook-" + IdWorker.getId();
            var bundle = new io.saasforge.metadatarelease.core.model.ReleaseBundle(2, bundleKey, roots, List.of(artifact),
                    portableJson.digestValue(Map.of("schemaVersion", 2, "originBundleKey", bundleKey, "roots", roots, "artifacts", List.of(artifact))));
            var access = access(appId);
            var received = transactions.execute(status -> promotions.receive(access,
                    promotions.resolveOrigin(access, "native-workbook-source"), bundle, bundleKey, "native-file-fixture"));
            attachments.receive(access, received.installationId(), digest, "workbook", new java.io.ByteArrayInputStream(bytes));
            var file = attachments.materialize(access, received.installationId(), digest, "workbook", owner);
            var material = io.saasforge.metadatarelease.core.model.InstallationMaterial.create(IdWorker.getId(), appId, 1L,
                    received.installationId(), 4, artifact, owner, Map.of(), Map.of(), Map.of("workbook", file), access.actor(), access.actor(), java.time.Instant.now());
            var source = workbookInputs.source(access, material, "workbook");
            var installation = material.nativeReference();
            var candidate = preparations.prepareTemplate(caller, owner, installation, "template", content, null, source, access(caller.appId()).requireExecutionFence());
            assertThat(candidate.bindings().workbook().fileCode()).isNotEqualTo(source.descriptor().fileCode());
            assertThat(candidates.findWorkbookReservation(appId, source.descriptor().tenantId(), candidate.ref().versionId())).isEmpty();
            assertThatThrownBy(() -> jdbc.update("update exchange_installation_file_reservation set expires_at=expires_at+interval '1 second' where app_id=? and version_id=?",
                    appId, candidate.ref().versionId())).hasMessageContaining("EXCHANGE_INSTALLATION_FILE_RESERVATION_IMMUTABLE");
            assertThat(jdbc.queryForObject("select count(*) from file_binding where source_app_id=? and tenant_id=1 and biz_type='exchange_template_version'"
                    + " and biz_id=? and biz_role='EXCHANGE_TEMPLATE_SOURCE' and unbound_at is null", Long.class, appId, candidate.ref().versionId().toString())).isEqualTo(1);
            assertThat(preparations.prepareTemplate(caller, owner, installation, "template", content, null, source, access(caller.appId()).requireExecutionFence())).isEqualTo(candidate);
            approvals.submitCandidate(caller, candidate.ref(), candidate.subjectDigest());
            approvals.recordCandidateDecision(caller, candidate.ref(), candidate.subjectDigest(), new ExchangeInstallationApprovalService.DecisionRequest(
                    ExchangeCandidateReview.Outcome.APPROVED, true, "Verified native file and target stamp"));
            var head = finalizer.inspect(caller, candidate.ref());
            org.mockito.Mockito.clearInvocations(storage);
            finalizer.finalizeApprovedCandidate(caller, candidate.ref(), candidate.subjectDigest(), head, ExchangeInstallationFinalizer.Disposition.CURRENT, false);
            org.mockito.Mockito.verifyNoInteractions(storage);
            var exporter = new io.saasforge.app.metadatarelease.adapter.ExchangePortableArtifactExporter(nativeExports, portableJson, sourceAuthentication);
            var sourceKey = new io.saasforge.metadatarelease.core.model.ArtifactKey("EXCHANGE_TEMPLATE", owner.scope().name(), caller.appCode(),
                    owner.tenantId() == null ? null : caller.tenantContext().tenantCode(), key.resourceCode());
            var nativeArtifact = exporter.export(access, new io.saasforge.metadatarelease.core.model.ExportRequest(sourceKey, candidate.ref().versionId(), "target-env"));
            assertThat(nativeArtifact.capabilities()).hasSize(1);
            assertThat(nativeArtifact.attachments()).hasSize(1);
            var provider = new io.saasforge.app.metadatarelease.adapter.file.ExchangeTemplateSourceFileProvider(exporter);
            var sourceFiles = new io.saasforge.app.metadatarelease.adapter.file.ReleaseFileContentAdapter(nativeFiles, List.of(provider));
            var nativeDescriptor = sourceFiles.describeSource(access, nativeArtifact.ref(), "workbook");
            assertThat(nativeDescriptor.checksumSha256()).isEqualTo(candidate.bindings().workbook().checksumSha256());
            try (var input = sourceFiles.openSource(access, nativeArtifact.ref(), nativeDescriptor, 16 * 1024 * 1024)) {
                assertThat(io.saasforge.common.crypto.Sha256Digests.bytes(input.readAllBytes())).isEqualTo(nativeDescriptor.checksumSha256());
            }
            var foreignSource = foreignSourceAccess(appId);
            assertThat(foreignSource.securityContext().tenantId()).isNotEqualTo(source.descriptor().tenantId());
            assertThat(sourceFiles.describeSource(foreignSource, nativeArtifact.ref(), "workbook")).isEqualTo(nativeDescriptor);
            try (var input = sourceFiles.openSource(foreignSource, nativeArtifact.ref(), nativeDescriptor, 16 * 1024 * 1024)) {
                assertThat(io.saasforge.common.crypto.Sha256Digests.bytes(input.readAllBytes())).isEqualTo(nativeDescriptor.checksumSha256());
            }
            org.mockito.Mockito.clearInvocations(storage);
            jdbc.update("update file_binding set unbound_at=now(),unbound_by_type='SYS_USER',unbound_by_id=1"
                    + " where source_app_id=? and tenant_id=1 and biz_type='exchange_template_version' and biz_id=? and unbound_at is null",
                    appId, candidate.ref().versionId().toString());
            assertThatThrownBy(() -> finalizer.finalizeApprovedCandidate(caller, candidate.ref(), candidate.subjectDigest(), head,
                    ExchangeInstallationFinalizer.Disposition.CURRENT, false)).hasMessage("EXCHANGE_INSTALLATION_TARGET_BINDING_CHANGED");
            org.mockito.Mockito.verifyNoInteractions(storage);
        }
    }

    private io.saasforge.metadatarelease.core.model.ReleaseAccess foreignSourceAccess(long appId) {
        long tenantId = 970761L;
        jdbc.update("insert into sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at)"
                + " values(?,?,'Source Entry','ORGANIZATION','ACTIVE','SHARED_SCHEMA',now(),now()) on conflict do nothing", tenantId, "source-entry-" + tenantId);
        jdbc.update("insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at) values(?,1,?,'ACTIVE',now(),now()) on conflict do nothing",
                tenantId + 1_000_000L, tenantId);
        jdbc.update("insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)"
                + " values(?,?,?,'ACTIVE',now(),now(),now()) on conflict do nothing", tenantId + appId * 2_000_000L, tenantId, appId);
        long roleId = tenantId + 10_000_000L;
        jdbc.update("insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at)"
                + " values(?,?,'SUPER_ADMIN','Source Entry Administrator','INTERNAL','ACTIVE',now(),now()) on conflict do nothing", roleId, tenantId);
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values(?,?,1,?,now()) on conflict do nothing",
                tenantId + 11_000_000L, tenantId, roleId);
        for (var permissionId : jdbc.queryForList("select id from sys_permission where status='ACTIVE'", Long.class)) {
            jdbc.update("insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at) values(?,?,?,?,now()) on conflict do nothing",
                    IdWorker.getId(), tenantId, roleId, permissionId);
        }
        var original = sourceAuthentication.createSecurityContext(1L, tenantId, context(appId).appContext()).withSessionId(77L);
        return new io.saasforge.metadatarelease.core.model.ReleaseAccess(appId, original.appCode(), tenantId,
                new io.saasforge.metadatarelease.core.model.ReleaseActor(io.saasforge.security.PrincipalType.SYS_USER, 1L, null), original);
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void preparesCompleteSourceAndQueryWithExactRetryAndNoRuntimeOrAuthorChanges(long appId) {
        var caller = context(appId);
        for (var owner : List.of(new NativeMetadataOwner(MetadataScope.APP, appId, null), new NativeMetadataOwner(MetadataScope.TENANT, appId, 1L))) {
            var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
            var sourceId = IdWorker.getId();
            var versionId = IdWorker.getId();
            var scope = owner.scope().equals(MetadataScope.APP) ? MetadataScope.APP : MetadataScope.TENANT;
            var target = ExchangeDataSource.create(sourceId, appId, "NATIVE_CONFIGURATION_" + sourceId, scope, owner.tenantId(), now);
            var draft = ExchangeDataSourceVersion.draft(versionId, sourceId, 1, ExchangeConfigSource.ONLINE, "POSTGRESQL",
                    CredentialMode.CONFIG_REF, "saasforge.data-exchange.sources.current", "{}", "{}", TenantIsolationMode.TENANT_DEDICATED, 1L, now);
            var submitted = draft.submit(1L, now);
            var published = submitted.approve(90002L, now);
            transactions.executeWithoutResult(status -> {
                sources.saveDataSource(appId, target);
                sources.createVersion(appId, draft);
                assertThat(sources.transitionVersion(appId, submitted, ExchangeVersionStatus.DRAFT, draft.contentDigest())).isTrue();
                assertThat(sources.transitionVersion(appId, published, ExchangeVersionStatus.PENDING_REVIEW, draft.contentDigest())).isTrue();
                if (owner.scope().equals(MetadataScope.APP)) sources.saveGrant(new ExchangeDataSourceTenantGrant(IdWorker.getId(), sourceId, 1L, 1L, now));
            });
            var revisionId = configurations.capture(caller, versionId);
            var revision = revisions.find(appId, revisionId).orElseThrow();
            var targetBinding = new ExchangeCandidateBindings.DataSourceTarget(owner, sourceId, versionId, published.contentDigest(),
                    revisionId, revision.configurationIdentityDigest(), ExchangeContentDigest.sha256(
                            ExchangeJsonCanonicalizer.canonicalObject(revision.connectionSnapshotJson(), "connectionSnapshot")),
                    revision.currentReference(), null);
            var installation = new NativeInstallationReference(IdWorker.getId(), 3, "b".repeat(64));
            var queryInstallation = new NativeInstallationReference(installation.installationId(), installation.planRevision(), "c".repeat(64));
            var content = new ExchangePortableContent.DataSource(new ExchangePortableContent.Parent("INSTALLED_SOURCE_" + sourceId, false),
                    17, ExchangeConfigSource.ONLINE, "POSTGRESQL", TenantIsolationMode.TENANT_DEDICATED, "{}");
            var source = preparations.prepareDataSource(caller, owner, installation, "source", content, targetBinding, access(caller.appId()).requireExecutionFence());
            assertThat(source.status()).isEqualTo(ExchangeVersionStatus.SEALED);
            assertThatThrownBy(() -> jdbc.update("update exchange_installation_input set input_json='{}'::jsonb where app_id=? and version_id=?",
                    appId, source.ref().versionId())).hasMessageContaining("EXCHANGE_INSTALLATION_INPUT_IMMUTABLE");
            assertThatThrownBy(() -> jdbc.update("delete from exchange_installation_input where app_id=? and version_id=?",
                    appId, source.ref().versionId())).hasMessageContaining("EXCHANGE_INSTALLATION_INPUT_IMMUTABLE");
            assertThat(source.bindings().dataSource().configurationRevisionId()).isNotEqualTo(revisionId);
            assertThat(source.ref().versionId()).isNotEqualTo(versionId);
            assertThat(preparations.prepareDataSource(caller, owner, installation, "source", content, targetBinding, access(caller.appId()).requireExecutionFence())).isEqualTo(source);
            var queryContent = new ExchangePortableContent.Query(new ExchangePortableContent.Parent("INSTALLED_QUERY_" + sourceId, false),
                    13, ExchangeConfigSource.ONLINE, "select cast(3 as integer) as count", QueryDataScope.PLATFORM, "{}",
                    "[{\"name\":\"count\",\"type\":\"integer\",\"sensitive\":true}]", null,
                    new ExchangePortableContent.Reference("EXCHANGE_DATA_SOURCE", owner.scope().name(), owner.tenantId() == null ? null : "internal",
                            content.parent().resourceCode(), content.sourceRevision()), 117, 23);
            var query = preparations.prepareQuery(caller, owner, queryInstallation, "query", queryContent, source.bindings().dataSource(), access(caller.appId()).requireExecutionFence());
            assertThat(query.status()).isEqualTo(ExchangeVersionStatus.SEALED);
            assertThat(query.bindings().dataSource()).isEqualTo(source.bindings().dataSource());
            assertThat(preparations.prepareQuery(caller, owner, queryInstallation, "query", queryContent, source.bindings().dataSource(), access(caller.appId()).requireExecutionFence())).isEqualTo(query);
            var templateInstallation = new NativeInstallationReference(installation.installationId(), installation.planRevision(), "d".repeat(64));
            var templateContent = new ExchangePortableContent.Template(new ExchangePortableContent.Parent("INSTALLED_TEMPLATE_" + sourceId, false),
                    19, ExchangeDirection.EXPORT, ExchangeConfigSource.ONLINE, ExchangeProcessingMode.DIRECT_WRITE, null,
                    new ExchangePortableContent.Reference("EXCHANGE_QUERY_VERSION", owner.scope().name(), owner.tenantId() == null ? null : "internal",
                            queryContent.parent().resourceCode(), queryContent.sourceRevision()), null, null, null, "{}", 1117, 37);
            var queryTarget = new ExchangeCandidateBindings.QueryTarget(owner, query.ref().resourceId(), query.ref().versionId(),
                    query.contentDigest(), query.bindingDigest(), query.ref());
            var template = preparations.prepareTemplate(caller, owner, templateInstallation, "template", templateContent, queryTarget, null, access(caller.appId()).requireExecutionFence());
            assertThat(template.status()).isEqualTo(ExchangeVersionStatus.SEALED);
            assertThat(template.bindings().query()).isEqualTo(queryTarget);
            assertThat(preparations.prepareTemplate(caller, owner, templateInstallation, "template", templateContent, queryTarget, null, access(caller.appId()).requireExecutionFence())).isEqualTo(template);
            assertThat(templates.findOwnedByCode(owner, templateContent.parent().resourceCode()).orElseThrow().currentPublishedVersionId()).isNull();
            assertThat(sources.findOwnedByCode(owner, content.parent().resourceCode()).orElseThrow().currentPublishedVersionId()).isNull();
            assertThat(queries.findOwnedByCode(owner, queryContent.parent().resourceCode()).orElseThrow().currentPublishedVersionId()).isNull();
            assertThat(sources.findForAcquisition(appId, sourceId)).contains(target);
            var invalidRetry = new ExchangePortableContent.DataSource(content.parent(), content.sourceRevision(), content.source(),
                    content.databaseType(), TenantIsolationMode.DATABASE_POLICY, content.resourcePolicyJson());
            assertThatThrownBy(() -> preparations.prepareDataSource(caller, owner, installation, "source", invalidRetry, targetBinding, access(caller.appId()).requireExecutionFence()))
                    .hasMessage("EXCHANGE_INSTALLATION_RETRY_INPUT_CHANGED");
            assertThatThrownBy(() -> transactions.executeWithoutResult(status -> preparations.prepareQuery(caller, owner, queryInstallation,
                    "query", queryContent, source.bindings().dataSource(), access(caller.appId()).requireExecutionFence()))).hasMessage("EXCHANGE_INSTALLATION_PREPARATION_IN_TRANSACTION");
        }
    }
}
