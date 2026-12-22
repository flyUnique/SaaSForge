package io.saasforge.app.metadatarelease;

import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.runtime.GraphWorkflowEngine;
import io.saasforge.workflow.core.runtime.StartGraphWorkflowCommand;
import io.saasforge.workflow.core.template.CreateWorkflowTemplateDraftCommand;
import io.saasforge.workflow.core.template.WorkflowTemplateAudit;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.port.WorkflowTemplateManagementUseCase;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Executes the destination's own compiler and graph engine after real HTTP promotion. */
@Testcontainers
class TwoEnvironmentWorkflowNativeAcceptanceTest {
    @Container static final PostgreSQLContainer SOURCE = new PostgreSQLContainer("postgres:16-alpine");
    @Container static final PostgreSQLContainer TARGET = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void exactAppAndTenantTemplatesExecuteAndRestoreAcrossIndependentEnvironments() {
        try (var fixture = new TwoEnvironmentMetadataReleaseFixture(SOURCE, TARGET)) {
            for (int app : List.of(0, 1)) for (var scope : List.of(MetadataScope.APP, MetadataScope.TENANT)) {
                long sourceApp = app == 0 ? fixture.source.appId : fixture.source.otherAppId;
                long targetApp = app == 0 ? fixture.target.appId : fixture.target.otherAppId;
                var caller = fixture.source.caller(sourceApp, fixture.source.tenantA);
                String code = "native-workflow-" + scope.name().toLowerCase(java.util.Locale.ROOT);
                var management = fixture.source.bean(WorkflowTemplateManagementUseCase.class);
                var nodes = List.of(node("start", WorkflowNodeType.START), node("end", WorkflowNodeType.END));
                var graph = new WorkflowGraphDefinition(List.of(new WorkflowGraphEdge("done", "start", "done", "end", Map.of())),
                        Map.of("maxNodeExecutions", 100), Map.of());
                WorkflowTemplate draft = management.createDraft(new CreateWorkflowTemplateDraftCommand(caller, scope, code,
                        "Native workflow", WorkflowFlowMode.GRAPH, nodes, graph));
                var preparation = management.preparePublish(caller, code, draft.version(), scope);
                var published = management.publish(caller, code, draft.version(), scope, preparation.authoringDigest(), preparation.revisionDigest());
                String tenantCode = scope == MetadataScope.TENANT ? caller.tenantContext().tenantCode() : null;
                var promoted = fixture.promote(List.of(new ExportRequest(new ArtifactKey("WORKFLOW_TEMPLATE", scope.name(), caller.appCode(), tenantCode, code),
                        published.id(), "workflow")), "workflow-native:" + app + ":" + scope, sourceApp, targetApp);
                Long installation = fixture.bindAll(promoted, sourceApp, targetApp);
                assertThat(fixture.target.prepare(installation, targetApp)).isEqualTo(InstallationState.READY);
                var applied = fixture.target.apply(installation, "workflow-native-apply:" + app + ":" + scope, targetApp);
                Long nativeId = applied.items().getFirst().nativeVersion().versionId();
                var repository = fixture.target.bean(WorkflowTemplateRepository.class);
                var selected = repository.findCurrentPublished(targetApp, fixture.target.tenantA, code).orElseThrow();
                assertThat(selected.id()).isEqualTo(nativeId).isNotEqualTo(published.id());
                assertThat(selected.tenantId()).isEqualTo(scope == MetadataScope.TENANT ? fixture.target.tenantA : null);
                assertThat(selected.contentHash()).isNotBlank();
                var instance = fixture.target.bean(GraphWorkflowEngine.class).start(new StartGraphWorkflowCommand(targetApp,
                        fixture.target.tenantA, code, Map.of()));
                assertThat(instance.templateId()).isEqualTo(nativeId);
                assertThat(instance.status()).isEqualTo(WorkflowInstanceStatus.COMPLETED);
                fixture.target.restore(applied, "workflow-native-restore:" + app + ":" + scope, targetApp);
                assertThat(repository.findCurrentPublished(targetApp, fixture.target.tenantA, code)).isEmpty();
                assertThat(repository.findByIdForRuntime(targetApp, fixture.target.tenantA, nativeId)).get()
                        .satisfies(row -> assertThat(row.status()).isEqualTo(WorkflowTemplateStatus.ARCHIVED));
                assertThat(fixture.target.bean(WorkflowInstanceRepository.class).findById(targetApp, fixture.target.tenantA, instance.instanceId()))
                        .get().satisfies(row -> { assertThat(row.templateId()).isEqualTo(nativeId); assertThat(row.status()).isEqualTo(WorkflowInstanceStatus.COMPLETED); });
                assertThatThrownBy(() -> fixture.target.bean(GraphWorkflowEngine.class).start(new StartGraphWorkflowCommand(targetApp,
                        fixture.target.tenantA, code, Map.of()))).isInstanceOf(RuntimeException.class);
                assertThat(fixture.source.bean(WorkflowTemplateRepository.class).findCurrentPublished(sourceApp, fixture.source.tenantA, code))
                        .get().satisfies(row -> assertThat(row.id()).isEqualTo(published.id()));
            }
        }
    }

    private static WorkflowNodeTemplate node(String key, WorkflowNodeType type) {
        return new WorkflowNodeTemplate(key, key, type, WorkflowOwnerType.PLATFORM, "", 0, true,
                Map.of(), Map.of(), Map.of(), Map.of());
    }
}
