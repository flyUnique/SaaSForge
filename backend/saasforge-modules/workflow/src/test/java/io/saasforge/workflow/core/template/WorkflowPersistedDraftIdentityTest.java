package io.saasforge.workflow.core.template;

import io.saasforge.workflow.core.WorkflowFlowMode;

import io.saasforge.error.ApplicationException;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowTemplateRepository;
import io.saasforge.workflow.adapter.registry.DefaultWorkflowFormHandlerRegistry;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.form.WorkflowFormSchemaValidator;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static io.saasforge.workflow.core.template.WorkflowReleaseFixtures.CLOCK;
import static io.saasforge.workflow.core.template.WorkflowReleaseFixtures.context;
import static io.saasforge.workflow.core.template.WorkflowReleaseFixtures.linearGraph;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WorkflowPersistedDraftIdentityTest {
    @Test
    void draftWritesRejectInvalidActorBeforeRepositoryWork() {
        var repository = mock(WorkflowTemplateRepository.class);
        assertThatThrownBy(() -> context(22L, 31L, io.saasforge.security.PrincipalType.SYSTEM, 0L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service(repository).createDraft(new CreateWorkflowTemplateDraftCommand(context(22L, 31L, io.saasforge.security.PrincipalType.SYSTEM, 0L), io.saasforge.metadata.MetadataScope.TENANT, "draft", "Draft", WorkflowFlowMode.GRAPH, command().nodes(), io.saasforge.workflow.core.graph.WorkflowGraphDefinition.empty())))
                .isInstanceOf(IllegalArgumentException.class);
        org.mockito.Mockito.verifyNoInteractions(repository);
    }

    @Test
    void draftCreationReturnsActualAssignedIdentityThroughOneExactRead() {
        var repository = spy(new InMemoryWorkflowTemplateRepository());
        var service = service(repository);
        var result = service.createDraft(command());
        assertThat(result.id()).isPositive();
        var ordered = inOrder(repository);
        ordered.verify(repository).findExactLatest(22L, 31L, "draft", false);
        ordered.verify(repository).insert(any());
        ordered.verify(repository).findExactByVersion(22L, 31L, "draft", 1);
        verify(repository, never()).save(any());
        verify(repository, never()).findByVersion(22L, 31L, "draft", 1);
        assertThat(repository.findExactByVersion(22L, 31L, "draft", 1)).contains(result);
    }

    @Test
    void absentOrWrongPersistedIdentityFailsWithoutReinsertOrVisibleFallback() {
        for (Optional<WorkflowTemplate> read : List.of(Optional.<WorkflowTemplate>empty(), Optional.of(linearGraph(11L, 31L, 501L)),
                Optional.of(linearGraph(22L, 31L, null)))) {
            var repository = mock(WorkflowTemplateRepository.class);
            when(repository.findExactByVersion(22L, 31L, "draft", 1)).thenReturn(read);
            assertThatThrownBy(() -> service(repository).createDraft(command())).isInstanceOf(ApplicationException.class);
            verify(repository).insert(any());
            verify(repository, never()).save(any());
            verify(repository, never()).findByVersion(22L, 31L, "draft", 1);
        }
    }

    private WorkflowTemplateManagementService service(WorkflowTemplateRepository repository) {
        return new WorkflowTemplateManagementService(repository,
                new io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository(),
                new DefaultWorkflowFormHandlerRegistry(List.of()),
                new WorkflowFormSchemaValidator(),
                new io.saasforge.workflow.core.graph.WorkflowGraphCompiler(),
                io.saasforge.workflow.core.template.WorkflowReleaseFixtures.compiler(),
                new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher(),
                CLOCK,
                io.saasforge.workflow.port.WorkflowTemplateCompilationGuard.unavailable(),
                io.saasforge.workflow.port.WorkflowTemplateReleaseFinalizer.unavailable(),
                java.util.List.of());
    }
    private CreateWorkflowTemplateDraftCommand command() {
        return new CreateWorkflowTemplateDraftCommand(context(), io.saasforge.metadata.MetadataScope.TENANT, "draft", "Draft", WorkflowFlowMode.GRAPH, linearGraph(22L, 31L, 501L).nodes(), io.saasforge.workflow.core.graph.WorkflowGraphDefinition.empty());
    }
}
