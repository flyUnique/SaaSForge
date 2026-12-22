package io.saasforge.workflow.core.template;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowTemplateRepository;
import io.saasforge.workflow.adapter.registry.DefaultWorkflowFormHandlerRegistry;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.condition.WorkflowConditionCompilerTest;
import io.saasforge.workflow.core.condition.WorkflowConditionConfigCodec;
import io.saasforge.workflow.core.form.WorkflowFormSchemaValidator;
import io.saasforge.workflow.core.graph.WorkflowEdgeInputMappingCompiler;
import io.saasforge.workflow.core.graph.WorkflowGraphCompiler;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.graph.WorkflowGraphReleaseCompiler;
import io.saasforge.workflow.core.graph.WorkflowNodeDataContract;
import io.saasforge.workflow.core.graph.WorkflowNodeDataContractResolver;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowTemplateSnapshotTest {
    private static final Instant NOW = Instant.parse("2026-08-31T01:00:00Z");
    private final WorkflowTemplateContentHasher hasher = new WorkflowTemplateContentHasher();
    private final InMemoryWorkflowTemplateRepository repository = new InMemoryWorkflowTemplateRepository();
    private final WorkflowTemplateManagementService service = WorkflowReleaseFixtures.configured(repository,
            new DefaultWorkflowFormHandlerRegistry(List.of()), new WorkflowFormSchemaValidator(), Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void editPreservesFullIdentityAndMetadataButClearsStaleRelease() {
        var before = fixture(WorkflowTemplateStatus.DRAFT);
        repository.insert(before);
        var after = service.updateDraft(new UpdateWorkflowTemplateDraftCommand(context(), io.saasforge.metadata.MetadataScope.TENANT, "flow", 7, "Edited", before.nodes(), before.graphDefinition(), hasher.authoringDigest(before), hasher.revisionDigest(before)));
        assertThat(after).usingRecursiveComparison().ignoringFields("flowName", "compiledPayload", "contentHash", "publishedAt", "audit.updatedBy", "audit.updatedAt", "audit.versionNo").isEqualTo(before);
        assertThat(after.flowName()).isEqualTo("Edited");
        assertThat(after.compiledPayload()).isEmpty();
        assertThat(after.contentHash()).isNull();
        assertThat(after.publishedAt()).isNull();
        assertThat(repository.findByVersion(22L, 31L, "flow", 7)).contains(after);
    }

    @Test
    void publishInstallsReleaseAndPreservesCompleteAuthoringSnapshot() {
        var before = fixture(WorkflowTemplateStatus.DRAFT);
        repository.insert(before);
        var after = service.publish(context(), "flow", 7, io.saasforge.metadata.MetadataScope.TENANT, new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().authoringDigest(service.get(context(), "flow", 7, io.saasforge.metadata.MetadataScope.TENANT)), new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().revisionDigest(service.get(context(), "flow", 7, io.saasforge.metadata.MetadataScope.TENANT)));
        assertThat(after).usingRecursiveComparison().ignoringFields("status", "publishedAt", "compiledPayload", "contentHash", "audit.updatedBy", "audit.updatedAt", "audit.versionNo").isEqualTo(before);
        assertThat(after.compiledPayload()).containsKeys("schemaVersion", "graph", "conditions", "edgeInputMappings", "release");
        assertThat(after.contentHash()).startsWith("sha256:").isNotEqualTo(before.contentHash());
        assertThat(after.status()).isEqualTo(WorkflowTemplateStatus.PUBLISHED);
        assertThat(after.publishedAt()).isEqualTo(NOW);
    }

    @Test
    void nativeSnapshotLifecycleUsesInstalledPipelineAndKeepsFullMetadataWithInstalledRelease() {
        var expressions = new WorkflowValidationFixtures.RecordingExpressions();
        var hasher = new WorkflowTemplateContentHasher();
        var topology = new WorkflowGraphCompiler();
        var contracts = new WorkflowNodeDataContractResolver(List.of(request -> Optional.of(
                new WorkflowNodeDataContract(WorkflowValidationFixtures.SCHEMA, Map.of()))));
        var release = new WorkflowGraphReleaseCompiler(topology, new WorkflowConditionConfigCodec(),
                WorkflowConditionCompilerTest.compiler(c -> WorkflowConditionCompilerTest.DESCRIPTOR, expressions),
                new WorkflowEdgeInputMappingCompiler(contracts), contracts, hasher);
        var nativeService = WorkflowReleaseFixtures.configured(repository, new io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository(),
                new DefaultWorkflowFormHandlerRegistry(List.of()), new WorkflowFormSchemaValidator(), topology, release, hasher,
                Clock.fixed(NOW, ZoneOffset.UTC));
        var before = WorkflowValidationFixtures.nativeGraph(22L, 31L, 9001L);
        repository.insert(before);
        var edited = nativeService.updateDraft(new UpdateWorkflowTemplateDraftCommand(context(), io.saasforge.metadata.MetadataScope.TENANT, before.flowCode(), 7, "Edited", before.nodes(), before.graphDefinition(), hasher.authoringDigest(before), hasher.revisionDigest(before)));
        assertThat(edited).usingRecursiveComparison().ignoringFields("flowName", "audit.updatedBy", "audit.updatedAt", "audit.versionNo").isEqualTo(before);
        assertThat(expressions.ordinary).isEmpty();
        assertThat(expressions.validation).isEmpty();
        assertThat(nativeService.validateDraft(context(), edited).valid()).isTrue();
        assertThat(expressions.validation).hasSize(1);
        var published = nativeService.publish(context(), before.flowCode(), 7, MetadataScope.TENANT, hasher.authoringDigest(edited), hasher.revisionDigest(edited));
        assertThat(published).usingRecursiveComparison().ignoringFields("status", "publishedAt", "compiledPayload", "contentHash", "audit.updatedBy", "audit.updatedAt", "audit.versionNo").isEqualTo(edited);
        assertThat(published.compiledPayload()).containsKeys("conditions", "release", "schemaVersion");
        assertThat(published.contentHash()).startsWith("sha256:");
        assertThat(published.publishedAt()).isEqualTo(NOW);
        assertThat(expressions.ordinary).hasSize(1);
        var archived = nativeService.archive(context(), before.flowCode(), 7, io.saasforge.metadata.MetadataScope.TENANT);
        assertThat(archived).usingRecursiveComparison().ignoringFields("status", "audit.updatedBy", "audit.updatedAt", "audit.versionNo").isEqualTo(published);
        assertThat(archived.status()).isEqualTo(WorkflowTemplateStatus.ARCHIVED);
    }

    @Test
    void archiveOnlyChangesStateAndRetainsFullNestedSnapshot() {
        var before = fixture(WorkflowTemplateStatus.PUBLISHED);
        repository.insert(before);
        var after = service.archive(context(), "flow", 7, io.saasforge.metadata.MetadataScope.TENANT);
        assertThat(after).usingRecursiveComparison().ignoringFields("status", "audit.updatedBy", "audit.updatedAt", "audit.versionNo").isEqualTo(before);
        assertThat(after.status()).isEqualTo(WorkflowTemplateStatus.ARCHIVED);
    }

    @Test
    void incompleteGraphCanSaveWithoutSemanticValidation() {
        var graph = new CreateWorkflowTemplateDraftCommand(context(), io.saasforge.metadata.MetadataScope.TENANT, "draft", "Draft", WorkflowFlowMode.GRAPH,
                List.of(), WorkflowGraphDefinition.empty());
        var captured = new java.util.concurrent.atomic.AtomicReference<WorkflowTemplate>();
        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> captured.set(service.createDraft(graph)))).isNull();
        var saved = captured.get();
        assertThat(saved.id()).isPositive();
        assertThat(saved.nodes()).isEmpty();
        assertThat(saved.appId()).isEqualTo(22L);
        assertThat(saved.tenantId()).isEqualTo(31L);
        assertThat(saved.templateConfig()).isEmpty();
        assertThat(saved.serviceScope()).isNull();
        assertThat(saved.description()).isNull();
        assertThat(repository.findByVersion(22L, 31L, "draft", 1).orElseThrow().id()).isPositive();
        assertThat(service.validateDraft(graph).valid()).isFalse();

    }

    @Test
    void graphDraftSaveStillRejectsNonJsonAndExcessiveDepthWithoutWriting() {
        Map<String, Object> deep = Map.of("end", true);
        for (int index = 0; index < 70; index++) { deep = Map.of("nested", deep); }
        for (Object invalid : List.of(new Object(), Double.NaN, deep)) {
            var node = new WorkflowNodeTemplate("gate", "Gate", WorkflowNodeType.CONDITION, WorkflowOwnerType.PLATFORM, "", 0, true,
                    Map.of(), Map.of(), Map.of("condition", Map.of("schemaVersion", 1), "invalid", invalid), Map.of());
            var command = new CreateWorkflowTemplateDraftCommand(context(), io.saasforge.metadata.MetadataScope.TENANT, "unsafe", "Unsafe", WorkflowFlowMode.GRAPH, List.of(node), WorkflowGraphDefinition.empty());
            assertThatThrownBy(() -> service.createDraft(command)).isInstanceOf(io.saasforge.error.ApplicationException.class)
                    .hasMessage("Workflow draft JSON is invalid");
            assertThat(repository.findLatestTenantVersion(22L, 31L, "unsafe")).isEmpty();
        }
    }

    @Test
    void incompleteGraphSaveDoesNotRelaxExistingFormActionAndSchemaContracts() {
        var invalidSchema = new WorkflowNodeTemplate("form", "Form", WorkflowNodeType.FORM, WorkflowOwnerType.PLATFORM, "", 0, true,
                Map.of(), Map.of(), Map.of("form", Map.of("formCode", "broken")), Map.of());
        var invalidAction = new WorkflowNodeTemplate("form", "Form", WorkflowNodeType.FORM, WorkflowOwnerType.PLATFORM, "", 0, true,
                Map.of(), Map.of("actions", "not-an-array"), Map.of(), Map.of());
        var draft = service.createDraft(new CreateWorkflowTemplateDraftCommand(context(), io.saasforge.metadata.MetadataScope.TENANT, "edit", "Draft", WorkflowFlowMode.GRAPH,
                List.of(), WorkflowGraphDefinition.empty()));
        for (var node : List.of(invalidSchema, invalidAction)) {
            assertThatThrownBy(() -> service.createDraft(new CreateWorkflowTemplateDraftCommand(context(), io.saasforge.metadata.MetadataScope.TENANT, "invalid-form", "Draft",
                    WorkflowFlowMode.GRAPH, List.of(node), WorkflowGraphDefinition.empty())))
                    .hasMessage("Workflow draft form configuration is invalid");
            assertThatThrownBy(() -> service.updateDraft(new UpdateWorkflowTemplateDraftCommand(context(), io.saasforge.metadata.MetadataScope.TENANT, "edit", 1, "Edited", List.of(node), WorkflowGraphDefinition.empty(), hasher.authoringDigest(draft), hasher.revisionDigest(draft))))
                    .hasMessage("Workflow draft form configuration is invalid");
            assertThat(repository.findLatestTenantVersion(22L, 31L, "invalid-form")).isEmpty();
            assertThat(repository.findByVersion(22L, 31L, "edit", 1).orElseThrow().nodes()).isEmpty();
        }
    }

    @Test
    void incompleteConditionAndConnectionEditsSaveUnchangedWithoutSemanticChecks() {
        var gate = new WorkflowNodeTemplate("gate", "Gate", WorkflowNodeType.CONDITION, WorkflowOwnerType.PLATFORM, "", 0, true,
                Map.of(), Map.of(), Map.of("condition", Map.of("schemaVersion", 1, "rules", List.of(Map.of("ruleKey", "draft")))), Map.of());
        var graph = new WorkflowGraphDefinition(List.of(new WorkflowGraphEdge("draft-edge", "gate", "unfinished", "not-yet-added", Map.of())), Map.of(), Map.of());
        var draft = service.createDraft(new CreateWorkflowTemplateDraftCommand(context(), io.saasforge.metadata.MetadataScope.TENANT, "incomplete", "Draft", WorkflowFlowMode.GRAPH, List.of(gate), graph));
        var updated = service.updateDraft(new UpdateWorkflowTemplateDraftCommand(context(), io.saasforge.metadata.MetadataScope.TENANT, "incomplete", 1, "Draft 2", draft.nodes(), draft.graphDefinition(), hasher.authoringDigest(draft), hasher.revisionDigest(draft)));
        assertThat(updated.nodes()).containsExactly(gate);
        assertThat(updated.graphDefinition()).isEqualTo(graph);
        assertThat(service.validateDraft(context(), updated).valid()).isFalse();
    }

    private static WorkflowTemplate fixture(WorkflowTemplateStatus state) {
        var nodes = List.of(node("start", WorkflowNodeType.START, 10), node("end", WorkflowNodeType.END, 20));
        return new WorkflowTemplate(9001L, 22L, 31L, "flow", "Flow", WorkflowFlowMode.GRAPH, 7, state,
                "scope", nodes, Map.of("nested", Map.of("values", List.of(1, true))),
                new WorkflowGraphDefinition(List.of(new WorkflowGraphEdge("edge", "start", "done", "end", Map.of())),
                        Map.of("maxNodes", 20), Map.of("positions", List.of(Map.of("x", 10)))),
                Map.of("previous", Map.of("release", "kept")), "previous-hash", "Description", NOW.minusSeconds(10), io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowTemplateSnapshotTest"), java.time.Instant.EPOCH));
    }

    private static WorkflowNodeTemplate node(String key, WorkflowNodeType type, int order) {
        return new WorkflowNodeTemplate(key, key, type, WorkflowOwnerType.PLATFORM, "", order, true,
                Map.of(), Map.of(), Map.of("metadata", List.of("kept")), Map.of("nested", Map.of("x", 1)));
    }

    static SecurityContext context() {
        return new SecurityContext(new TenantContext(31L, "tenant", "Tenant", "ACTIVE", 1), new AppContext(22L, "test", "Test", 1),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 77L, "tester", "INTERNAL"), Set.of(), Set.of(), List.of(), null);
    }
}
