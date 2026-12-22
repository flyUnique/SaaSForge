package io.saasforge.workflow.core.template;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.workflow.adapter.registry.DefaultWorkflowFormHandlerRegistry;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.form.WorkflowFormSchemaValidator;
import io.saasforge.workflow.core.graph.WorkflowGraphCompiler;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.port.WorkflowTemplateReleaseFinalizer;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import io.saasforge.workflow.port.graph.WorkflowGraphCapabilityValidator;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WorkflowGraphCapabilityValidationTest {
    @Test
    void validationAndPublishRequireTheSameApplicationCapabilityChecks() {
        var context = WorkflowReleaseFixtures.context();
        var repository = mock(WorkflowTemplateRepository.class);
        var graph = graph(context);
        var error = new WorkflowTemplateValidationResult.Error("WORKFLOW_TOOL_APPROVAL_UNAVAILABLE", "Independent tool approval is unavailable", "end", null, "capabilityCode");
        var service = new WorkflowTemplateManagementService(repository,
                new io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository(),
                new DefaultWorkflowFormHandlerRegistry(List.of()),
                new WorkflowFormSchemaValidator(),
                new WorkflowGraphCompiler(),
                WorkflowReleaseFixtures.compiler(),
                new WorkflowTemplateContentHasher(),
                WorkflowReleaseFixtures.CLOCK,
                () -> { },
                WorkflowTemplateReleaseFinalizer.unavailable(),
                List.of(ordinaryValidator(error)));
        when(repository.findExactByVersion(context.appId(), context.tenantId(), "flow", 1)).thenReturn(Optional.of(graph));
        assertThat(service.validateDraft(context, graph).errors()).contains(error);
        assertThatThrownBy(() -> service.preparePublish(context, "flow", 1, io.saasforge.metadata.MetadataScope.TENANT))
                .isInstanceOfSatisfying(WorkflowTemplateValidationException.class, failure -> assertThat(failure.errors()).contains(error));
    }
    @Test
    void runtimeAutoConfigurationInjectsApplicationCapabilityValidators() {
        var error = new WorkflowTemplateValidationResult.Error("APP_CAPABILITY_UNAVAILABLE", "Unavailable", "end", null, "config");
        new org.springframework.boot.test.context.runner.ApplicationContextRunner()
                .withConfiguration(org.springframework.boot.autoconfigure.AutoConfigurations.of(io.saasforge.workflow.autoconfigure.WorkflowRuntimeAutoConfiguration.class))
                .withBean(WorkflowTemplateRepository.class, () -> mock(WorkflowTemplateRepository.class))
                .withBean(WorkflowInstanceRepository.class, io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository::new)
                .withBean(io.saasforge.workflow.core.template.WorkflowTemplateTransitionValidator.class, () -> mock(io.saasforge.workflow.core.template.WorkflowTemplateTransitionValidator.class))
                .withBean(WorkflowGraphCapabilityValidator.class, () -> ordinaryValidator(error))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var service = context.getBean(WorkflowTemplateManagementService.class);
                    assertThat(service.validateDraft(WorkflowReleaseFixtures.context(), graph(WorkflowReleaseFixtures.context())).errors()).contains(error);
                });
    }

    @Test
    void installationCompilationPassesOriginalCallerAndExplicitOwnerToEveryValidator() {
        var repository = mock(WorkflowTemplateRepository.class);
        var observed = new ArrayList<NativeMetadataOwner>();
        var original = WorkflowReleaseFixtures.context();
        var validator = new WorkflowGraphCapabilityValidator() {
            @Override public List<WorkflowTemplateValidationResult.Error> validate(SecurityContext context, WorkflowTemplate template) {
                throw new AssertionError("Installation must use its explicit owner validation entry point");
            }
            @Override public List<WorkflowTemplateValidationResult.Error> validateInstallation(SecurityContext context,
                    NativeMetadataOwner owner, WorkflowTemplate template) {
                assertThat(context).isSameAs(original);
                assertThat(template.appId()).isEqualTo(owner.appId());
                assertThat(template.tenantId()).isEqualTo(owner.tenantId());
                observed.add(owner);
                return List.of();
            }
        };
        var service = new WorkflowTemplateManagementService(repository,
                new io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository(),
                new DefaultWorkflowFormHandlerRegistry(List.of()), new WorkflowFormSchemaValidator(), new WorkflowGraphCompiler(),
                WorkflowReleaseFixtures.compiler(), new WorkflowTemplateContentHasher(), WorkflowReleaseFixtures.CLOCK,
                () -> { }, WorkflowTemplateReleaseFinalizer.unavailable(), List.of(validator, validator));
        for (Long tenant : new Long[] {201L, null}) {
            var owner = new NativeMetadataOwner(tenant == null ? MetadataScope.APP : MetadataScope.TENANT, original.appId(), tenant);
            var draft = graph(original);
            var sealed = new WorkflowTemplate(draft.id(), owner.appId(), tenant, draft.flowCode(), draft.flowName(), draft.flowMode(),
                    draft.version(), WorkflowTemplateStatus.SEALED, draft.serviceScope(), draft.nodes(), draft.templateConfig(),
                    draft.graphDefinition(), Map.of(), null, draft.description(), null, draft.audit());
            when(repository.findExactByVersion(owner.appId(), tenant, "flow", 1)).thenReturn(Optional.of(sealed));
            service.compileInstallationContent(original, owner, sealed);
            assertThat(observed.subList(observed.size() - 2, observed.size())).containsExactly(owner, owner);
            if (tenant != null) assertThatThrownBy(() -> service.validateDraft(original, sealed))
                    .hasMessageContaining("trusted context");
        }
        assertThat(observed).hasSize(4);
    }

    private static WorkflowGraphCapabilityValidator ordinaryValidator(WorkflowTemplateValidationResult.Error error) {
        return new WorkflowGraphCapabilityValidator() {
            @Override public List<WorkflowTemplateValidationResult.Error> validate(SecurityContext context, WorkflowTemplate template) {
                assertThat(context.appId()).isEqualTo(template.appId());
                return List.of(error);
            }
            @Override public List<WorkflowTemplateValidationResult.Error> validateInstallation(SecurityContext context,
                    NativeMetadataOwner owner, WorkflowTemplate template) {
                throw new AssertionError("Ordinary authoring test must not use installation validation");
            }
        };
    }

    private static WorkflowTemplate graph(io.saasforge.security.SecurityContext context) {
        return new WorkflowTemplate(100L, context.appId(), context.tenantId(), "flow", "Flow", WorkflowFlowMode.GRAPH, 1,
                WorkflowTemplateStatus.DRAFT, null, List.of(
                WorkflowValidationFixtures.node("start", 0, WorkflowNodeType.START, Map.of()),
                WorkflowValidationFixtures.node("end", 1, WorkflowNodeType.END, Map.of())), Map.of(),
                new WorkflowGraphDefinition(List.of(new WorkflowGraphEdge("edge", "start", "ok", "end", Map.of())), Map.of(), Map.of()),
                Map.of(), null, null, null, WorkflowTemplateAudit.created(MetadataMaintenanceActor.from(context), WorkflowReleaseFixtures.CLOCK.instant()));
    }

}
