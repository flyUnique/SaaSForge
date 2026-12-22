package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.template.WorkflowTemplateInstallationService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@org.springframework.boot.autoconfigure.ImportAutoConfiguration({
        io.saasforge.app.metadatarelease.config.WorkflowReleaseServicesConfiguration.class,
        io.saasforge.app.metadatarelease.config.WorkflowSourceConfiguration.class,
        io.saasforge.app.metadatarelease.config.WorkflowContributorConfiguration.class})
class WorkflowOwnedApplicationPostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired io.saasforge.workflow.port.WorkflowTemplateRepository repository;
    @Autowired io.saasforge.workflow.core.template.WorkflowTemplateManagementService management;
    @Autowired io.saasforge.workflow.core.graph.WorkflowCompiledPayloadCodec codec;
    @Autowired io.saasforge.workflow.core.template.WorkflowTemplateTransitionValidator recorder;
    @Autowired io.saasforge.workflow.port.WorkflowInstanceRepository instances;
    @Autowired io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort authority;
    @Autowired NativeInstallationJournal journal;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired io.saasforge.iam.application.IamAuthenticationService authentication;
    @Autowired io.saasforge.metadatarelease.port.ReleasePromotionRepository receptions;
    @Autowired WorkflowTemplateInstallationService installationService;
    @Autowired io.saasforge.app.metadatarelease.adapter.WorkflowPortableArtifactExporter sourceExporter;
    @Autowired io.saasforge.app.metadatarelease.adapter.WorkflowMetadataContributor applicationContributor;

    @ParameterizedTest @ValueSource(longs = {1L, 2L})
    void bothReleaseProtocolsUseActualCandidatesAndRoundTripCompleteNativePublications(long app) {
        var caller = access(app);
        var owner = new NativeMetadataOwner(MetadataScope.APP, app, null);
        String code = "workflow_protocol_" + IdWorker.getId();
        var author = definition(app, null, code);
        transactions.executeWithoutResult(status -> repository.insert(author));
        var tx = new TransactionTemplate(transactionManager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        var service = installationService;
        var sourcePreparation = service.prepare(caller.securityContext(), owner,
                new NativeInstallationReference(IdWorker.getId(), 1, "c".repeat(64)), WorkflowTemplateInstallationService.Content.of(author), access(caller.securityContext().appId()).requireExecutionFence());
        var original = tx.execute(status -> service.publish(caller.securityContext(), sourcePreparation, service.inspect(caller.securityContext(), owner, code)));
        var portableJson = new io.saasforge.metadatarelease.core.json.PortableArtifactJson();
        var exporter = sourceExporter;
        var contributor = applicationContributor;
        var key = new io.saasforge.metadatarelease.core.model.ArtifactKey("WORKFLOW_TEMPLATE", "APP", caller.appCode(), null, code);
        var artifact = exporter.export(caller, new io.saasforge.metadatarelease.core.model.ExportRequest(key, original.published().id(), "workflow-native-source"));
        assertThat(artifact.payloadJson()).doesNotContain("compiledPayload", "publishedAt", "contentHash", "appId", "tenantId");
        assertThat(artifact.payloadJson()).contains("\"maxNodeExecutions\":100");
        assertThat(exporter.exportDependency(caller, artifact.ref())).isEqualTo(artifact);
        assertThatThrownBy(() -> exporter.export(caller,
                new io.saasforge.metadatarelease.core.model.ExportRequest(key, 8L, "workflow-native-source"))).isInstanceOf(RuntimeException.class);
        var roots = List.of(artifact.ref()); var artifacts = List.of(artifact); String bundleKey = "workflow-" + IdWorker.getId();
        var bundle = new io.saasforge.metadatarelease.core.model.ReleaseBundle(2, bundleKey, roots, artifacts,
                portableJson.digestValue(Map.of("schemaVersion", 2, "originBundleKey", bundleKey, "roots", roots, "artifacts", artifacts)));
        var receipt = tx.execute(status -> receptions.receive(caller, receptions.resolveOrigin(caller, "workflow-native-source"), bundle, bundleKey, "native workflow protocol"));
        jdbc.update("update metadata_release_installation set state='INSTALLING',plan_revision=1,version_no=version_no+1 where app_id=? and id=?", app, receipt.installationId());
        var material = io.saasforge.metadatarelease.core.model.InstallationMaterial.create(IdWorker.getId(), app, caller.operationTenantId(),
                receipt.installationId(), 1, artifact, owner, Map.of(), Map.of(), Map.of(), caller.actor(), caller.actor(), java.time.Instant.now());
        tx.executeWithoutResult(status -> installationMaterials.create(material, contributor.descriptor().preparationMode()));
        var scope = new io.saasforge.metadatarelease.core.model.InstallScope(caller, receipt.installationId(), 1);
        var prepared = contributor.prepare(scope, new io.saasforge.metadatarelease.core.model.InstallInput(material, java.util.Optional.empty()));
        assertThat(prepared.validation().valid()).isTrue();
        assertThat(prepared.candidate().versionId()).isNotEqualTo(original.published().id());
        assertThat(prepared.candidate().revision()).isEqualTo(new io.saasforge.metadata.installation.NativeMetadataRevision.Counter(1));
        tx.executeWithoutResult(status -> installationMaterials.recordPreparation(prepared, caller.actor(), java.time.Instant.now()));
        assertThat(contributor.verify(scope, prepared).valid()).isTrue();
        var plan = contributor.preview(caller, receipt.installationId(), prepared, Map.of());
        assertThat(plan.findings()).isEmpty();
        var applied = tx.execute(status -> contributor.apply(caller, receipt.installationId(), plan, contributor.lockHead(caller, plan), MetadataPreviousItemsFixture.unrelated(caller)));
        var view = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(
                io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.APPLY, Map.of(artifact.ref(), plan), Map.of(),
                Map.of(artifact.ref(), applied.nativeVersion()), Map.of(plan.key(), applied.after()));
        assertThat(contributor.validateFinalState(caller, view).valid()).isTrue();
        assertThat(service.describePublication(caller.securityContext(), owner, code, applied.nativeVersion().versionId()).content())
                .isEqualTo(WorkflowTemplateInstallationService.Content.of(author));
        assertThat(repository.findExactByVersion(app, null, code, 7)).contains(author);
        var revert = contributor.previewRevert(caller, applied, applied.after(), Map.of(), java.util.Map.of());
        var restored = tx.execute(status -> contributor.revert(caller, receipt.installationId(), revert, contributor.lockRevertHead(caller, revert), MetadataPreviousItemsFixture.unrelated(caller)));
        var restorationView = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(
                io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.REVERT, Map.of(), Map.of(artifact.ref(), revert),
                Map.of(artifact.ref(), restored.nativeVersion()), Map.of(plan.key(), restored.after()));
        assertThat(contributor.validateFinalState(caller, restorationView).valid()).isTrue();
        assertThat(repository.findCurrentPublished(app, 1L, code).orElseThrow().id()).isEqualTo(original.published().id());
        assertThatThrownBy(() -> contributor.revalidateRevert(caller, receipt.installationId(), revert, java.util.Map.of())).isInstanceOf(RuntimeException.class);
    }

    @ParameterizedTest @ValueSource(longs = {1L, 2L})
    void realNativeCandidatesPublicationAndQualifiedRestorationRemainOwnedAndPreserveAuthorDrafts(long app) {
        for (Long tenant : new Long[]{null, 1L}) {
            var original = context(app);
            var owner = new NativeMetadataOwner(tenant == null ? MetadataScope.APP : MetadataScope.TENANT, app, tenant);
            String code = "owned_workflow_" + IdWorker.getId();
            var author = definition(app, tenant, code);
            transactions.executeWithoutResult(status -> repository.insert(author));
            var tx = new TransactionTemplate(transactionManager);
            tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
            var service = new WorkflowTemplateInstallationService(repository, management, authority, journal, codec, recorder, instances,
                    new io.saasforge.workflow.adapter.transaction.SpringWorkflowTemplateLifecycleTransactionGuard(),
                    new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher(), java.time.Clock.systemUTC(), tx);
            var reference = new NativeInstallationReference(IdWorker.getId(), 1, "b".repeat(64));
            var content = WorkflowTemplateInstallationService.Content.of(author);
            var before = service.inspect(original, owner, code);
            var prepared = service.prepare(original, owner, reference, content, access(original.appId()).requireExecutionFence());
            assertTemplateAudit(prepared.targetId(), 1L, 1L, 1L);
            var authorScope = tenant == null ? io.saasforge.metadata.MetadataScope.APP
                    : io.saasforge.metadata.MetadataScope.TENANT;
            assertThat(management.listVersions(original, code, authorScope)).extracting(io.saasforge.workflow.core.template.WorkflowTemplateVersionItem::version)
                    .containsExactly(7);
            assertThat(management.page(original, new io.saasforge.workflow.core.template.WorkflowTemplateCatalogQuery(authorScope, 1, 20, code, null, null)).items())
                    .singleElement().satisfies(item -> assertThat(item.latestVersion()).isEqualTo(7));
            assertThat(service.describePreparation(original, owner, reference, code).targetId()).isEqualTo(prepared.targetId());
            assertThat(service.preparationCounter(original, prepared)).isEqualTo(1);
            assertThat(repository.findCurrentPublished(app, 1L, code)).isEmpty();
            assertThat(repository.findExactByVersion(app, tenant, code, 7)).contains(author);
            assertThat(service.prepare(original, owner, reference, content, access(original.appId()).requireExecutionFence()).targetId()).isEqualTo(prepared.targetId());
            var changedContent = new WorkflowTemplateInstallationService.Content(content.flowCode(), content.flowName(), content.serviceScope(),
                    content.nodes(), content.templateConfig(), new WorkflowGraphDefinition(content.graphDefinition().edges(),
                            Map.of("maxNodeExecutions", 101), content.graphDefinition().designerPayload()), content.description());
            assertThatThrownBy(() -> service.prepare(original, owner, reference, changedContent, access(original.appId()).requireExecutionFence()))
                    .isInstanceOf(io.saasforge.error.ApplicationException.class)
                    .hasMessage("Exact workflow installation state changed");
            var baseline = service.inspect(original, owner, code);
            assertThat(baseline.projection()).isEqualTo(before.projection());
            var applied = tx.execute(status -> service.publish(original, prepared, baseline));
            assertTemplateAudit(prepared.targetId(), 1L, 1L, 2L);
            assertThat(service.describePublication(original, owner, code, prepared.targetId()).rowVersion()).isEqualTo(2);
            assertThat(service.export(original, owner, code, 8)).isEqualTo(content);
            assertThat(repository.findCurrentPublished(app, 1L, code)).contains(applied.published());
            assertThat(repository.findCurrentPublished(app == 1 ? 2L : 1L, 1L, code)).isEmpty();
            assertThat(repository.findExactByVersion(app, tenant, code, 7)).contains(author);
            var fact = journal.findInstallation(new NativeInstallationJournal.Key("WORKFLOW_TEMPLATE", owner, code), reference, prepared.targetId()).orElseThrow();
            assertThat(fact.afterStateDigest()).isEqualTo(service.stateDigest(applied.after()));
            assertThat(jdbc.queryForObject("select actor_id from metadata_native_installation_action where native_version_id=? and action='INSTALL'", Long.class, prepared.targetId())).isEqualTo(1L);
            assertThatThrownBy(() -> transactions.executeWithoutResult(status -> jdbc.update("delete from metadata_native_installation_action where native_version_id=?", prepared.targetId())))
                    .isInstanceOf(RuntimeException.class);
            var restored = tx.execute(status -> service.restore(original, prepared, prepared.targetId(), applied.after(), before.projection()));
            assertTemplateAudit(prepared.targetId(), 1L, 1L, 3L);
            assertThat(restored.projection()).isEqualTo(before.projection());
            assertThat(repository.findCurrentPublished(app, 1L, code)).isEmpty();
            assertThat(repository.findExactByVersion(app, tenant, code, 7)).contains(author);
            assertThat(repository.findExactByVersion(app, tenant, code, 8).orElseThrow().status()).isEqualTo(WorkflowTemplateStatus.ARCHIVED);
            assertThatThrownBy(() -> tx.execute(status -> service.restore(original, prepared, prepared.targetId(), restored, before.projection())))
                    .isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> service.inspect(context(app == 1 ? 2L : 1L), owner, code)).isInstanceOf(RuntimeException.class);
        }
    }

    private void assertTemplateAudit(Long id, Long creator, Long editor, long counter) {
        assertThat(jdbc.queryForList("""
                select column_name from information_schema.columns where table_schema='public' and table_name='workflow_template'
                    and column_name in ('created_by_type','created_by_id','updated_by_type','updated_by_id') order by column_name
                """, String.class)).containsExactly("created_by_id", "created_by_type", "updated_by_id", "updated_by_type");
        assertThat(jdbc.queryForMap("""
                select created_by_type,created_by_id,updated_by_type,updated_by_id,version_no from workflow_template where id=?
                """, id)).containsEntry("created_by_type", "SYS_USER").containsEntry("created_by_id", creator).containsEntry("updated_by_type", "SYS_USER")
                .containsEntry("updated_by_id", editor)
                .containsEntry("version_no", counter);
    }

    private WorkflowTemplate definition(long app, Long tenant, String code) {
        var start = new WorkflowNodeTemplate("start", "Start", WorkflowNodeType.START, WorkflowOwnerType.PLATFORM, "", 0, true, Map.of(), Map.of(), Map.of(), Map.of());
        var end = new WorkflowNodeTemplate("end", "End", WorkflowNodeType.END, WorkflowOwnerType.PLATFORM, "", 10, true, Map.of(), Map.of(), Map.of(), Map.of());
        return new WorkflowTemplate(IdWorker.getId(), app, tenant, code, "Owned workflow", WorkflowFlowMode.GRAPH, 7, WorkflowTemplateStatus.DRAFT,
                "generic", List.of(start, end), Map.of("nested", Map.of("retained", true)),
                new WorkflowGraphDefinition(List.of(new WorkflowGraphEdge("done", "start", "done", "end", Map.of())), Map.of("maxNodeExecutions", 100), Map.of("layout", "retained")),
                Map.of(), null, "Complete source description", null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowOwnedApplicationPostgresTest"), java.time.Instant.EPOCH));
    }
}
