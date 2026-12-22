package io.saasforge.workflow.autoconfigure;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.form.WorkflowFormContract;
import io.saasforge.workflow.core.graph.WorkflowGraphCompiler;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.runtime.StartGraphWorkflowCommand;
import io.saasforge.workflow.core.runtime.GraphWorkflowEngine;
import io.saasforge.workflow.core.runtime.WorkflowApprovalNodeExecutorResolver;
import io.saasforge.workflow.core.runtime.WorkflowLoopReducerRegistry;
import io.saasforge.workflow.core.runtime.WorkflowSignalService;
import io.saasforge.workflow.core.template.WorkflowTemplateManagementService;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.port.WorkflowRuntimeTransactions;
import io.saasforge.workflow.core.template.WorkflowTemplateTransitionValidator;
import io.saasforge.workflow.port.WorkflowTemplateManagementUseCase;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import io.saasforge.workflow.port.form.WorkflowFormHandler;
import io.saasforge.workflow.port.form.WorkflowFormHandlerRegistry;
import io.saasforge.workflow.port.approval.WorkflowApprovalCandidateQuery;
import io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver;
import io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier;
import io.saasforge.workflow.port.graph.WorkflowGraphRunRepository;
import io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowGraphRunRepository;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowTemplateRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WorkflowRuntimeAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(WorkflowRuntimeAutoConfiguration.class))
            .withBean(WorkflowTemplateRepository.class, () -> mock(WorkflowTemplateRepository.class))
            .withBean(WorkflowInstanceRepository.class, () -> mock(WorkflowInstanceRepository.class))
            .withBean(WorkflowTemplateTransitionValidator.class, () -> mock(WorkflowTemplateTransitionValidator.class));

    @Test
    void productionGraphRuntimeUsesSpringTransactionsAndPublishedReleaseLoader() {
        contextRunner.withBean(WorkflowGraphRunRepository.class, () -> mock(WorkflowGraphRunRepository.class))
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseLoader.class);
                    assertThat(context.getBean(WorkflowRuntimeTransactions.class))
                            .isInstanceOf(io.saasforge.workflow.adapter.transaction.SpringWorkflowRuntimeTransactions.class);
                    assertThat(context).hasSingleBean(GraphWorkflowEngine.class);
                });
    }

    @Test
    void registersWorkflowEngineWhenRepositoriesExist() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(WorkflowGraphCompiler.class);
            assertThat(context).hasSingleBean(WorkflowTemplateManagementService.class);
        });
    }

    @Test
    void registersGraphRuntimeBeansWhenGraphRepositoryExists() {
        contextRunner
                .withBean(WorkflowGraphRunRepository.class, () -> mock(WorkflowGraphRunRepository.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(WorkflowGraphCompiler.class);
                    assertThat(context).hasSingleBean(GraphWorkflowEngine.class);
                    assertThat(context).hasSingleBean(WorkflowSignalService.class);
                });
    }

    @Test
    void registersGraphRuntimeBeansWithExecutorResolver() {
        contextRunner
                .withBean(WorkflowGraphRunRepository.class, () -> mock(WorkflowGraphRunRepository.class))
                .withBean("testNodeExecutorResolver", WorkflowNodeExecutorResolver.class, WorkflowNodeExecutorResolver::empty)
                .run(context -> assertThat(context).hasSingleBean(GraphWorkflowEngine.class));
    }

    @Test
    void registersDefaultApprovalNodeExecutorResolver() {
        contextRunner
                .withBean(WorkflowGraphRunRepository.class, () -> mock(WorkflowGraphRunRepository.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(WorkflowApprovalNodeExecutorResolver.class);
                    WorkflowNodeExecutorResolver resolver = context.getBean(WorkflowApprovalNodeExecutorResolver.class);
                    assertThat(resolver.resolve(templateNode("approval", WorkflowNodeType.APPROVAL))).isPresent();
                    assertThat(resolver.resolve(templateNode("tool", WorkflowNodeType.TOOL))).isEmpty();
                });
    }

    @Test
    void registersDefaultApprovalPorts() {
        contextRunner
                .withBean(WorkflowGraphRunRepository.class, () -> mock(WorkflowGraphRunRepository.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(WorkflowApprovalCandidateResolver.class);
                    assertThat(context).hasSingleBean(WorkflowApprovalTaskNotifier.class);
                    WorkflowApprovalCandidateResolver resolver = context.getBean(WorkflowApprovalCandidateResolver.class);
                    assertThat(resolver.resolve(new WorkflowApprovalCandidateQuery(
                            1L,
                            2L,
                            3L,
                            4L,
                            5L,
                            Map.of(),
                            List.of("SYS_USER:1001"),
                            Map.of()
                    )).candidateKeys()).containsExactly("SYS_USER:1001");
                });
    }

    @Test
    void registersDefaultLoopReducerRegistry() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(WorkflowLoopReducerRegistry.class);
            assertThat(context.getBean(WorkflowLoopReducerRegistry.class).find("missing")).isEmpty();
        });
    }

    @Test
    void graphRuntimeRejectsUncompiledControlsBeforeCreatingAnInstance() {
        graphRuntimeContextRunner()
                .withBean(WorkflowRuntimeTransactions.class, WorkflowRuntimeTransactions::direct)
                .run(context -> {
                    context.getBean(InMemoryWorkflowTemplateRepository.class).insert(legacyConditionGraphTemplate());
                    org.assertj.core.api.Assertions.assertThatThrownBy(() -> context.getBean(GraphWorkflowEngine.class).start(
                            new StartGraphWorkflowCommand(1L, 2L, "legacy_condition_flow", Map.of("riskLevel", "high"))))
                            .isInstanceOf(io.saasforge.workflow.core.runtime.WorkflowRuntimeException.class)
                            .extracting(failure -> ((io.saasforge.workflow.core.runtime.WorkflowRuntimeException) failure).errorCode())
                            .isEqualTo("WORKFLOW_TEMPLATE_RELEASE_INVALID");
                });
    }

    @Test
    void backsOffWhenApprovalPortsAlreadyExist() {
        WorkflowApprovalCandidateResolver customResolver = query -> query.snapshotCandidateKeys().isEmpty()
                ? new io.saasforge.workflow.port.approval.WorkflowApprovalCandidateSet(List.of("ROLE:OPS"))
                : new io.saasforge.workflow.port.approval.WorkflowApprovalCandidateSet(query.snapshotCandidateKeys());
        WorkflowApprovalTaskNotifier customNotifier = WorkflowApprovalTaskNotifier.noop();

        contextRunner
                .withBean(WorkflowGraphRunRepository.class, () -> mock(WorkflowGraphRunRepository.class))
                .withBean(WorkflowApprovalCandidateResolver.class, () -> customResolver)
                .withBean(WorkflowApprovalTaskNotifier.class, () -> customNotifier)
                .run(context -> {
                    assertThat(context.getBean(WorkflowApprovalCandidateResolver.class)).isSameAs(customResolver);
                    assertThat(context.getBean(WorkflowApprovalTaskNotifier.class)).isSameAs(customNotifier);
                });
    }



    @Test
    void registersEmptyHandlerRegistryAndTransactionalUseCase() {
        contextRunner
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(WorkflowFormHandlerRegistry.class);
                    assertThat(context).hasSingleBean(WorkflowTemplateManagementUseCase.class);
                });
    }

    @Test
    void collectsBusinessHandlersByFormCode() {
        contextRunner
                .withBean("testFormHandler", WorkflowFormHandler.class, () -> handler("test_form"))
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .run(context -> assertThat(
                        context.getBean(WorkflowFormHandlerRegistry.class).require("test_form")
                ).isNotNull());
    }

    @Test
    void duplicateHandlerCodesFailStartup() {
        contextRunner
                .withBean("firstFormHandler", WorkflowFormHandler.class, () -> handler("test_form"))
                .withBean("secondFormHandler", WorkflowFormHandler.class, () -> handler("test_form"))
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void backsOffWhenFormRuntimeBeansAlreadyExist() {
        WorkflowFormHandlerRegistry customRegistry = mock(WorkflowFormHandlerRegistry.class);

        contextRunner
                .withBean(WorkflowFormHandlerRegistry.class, () -> customRegistry)
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .run(context -> {
                    assertThat(context.getBean(WorkflowFormHandlerRegistry.class)).isSameAs(customRegistry);
                });
    }

    private WorkflowFormHandler handler(String formCode) {
        WorkflowFormHandler handler = mock(WorkflowFormHandler.class);
        WorkflowFormContract contract = new WorkflowFormContract(
                formCode,
                1,
                1,
                Map.of(),
                Set.of(),
                Map.of(),
                true,
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of()
        );
        when(handler.formCode()).thenReturn(formCode);
        when(handler.contract()).thenReturn(contract);
        return handler;
    }

    private WorkflowNodeTemplate templateNode(String nodeKey, WorkflowNodeType nodeType) {
        return new WorkflowNodeTemplate(
                nodeKey,
                nodeKey,
                nodeType,
                WorkflowOwnerType.PLATFORM,
                nodeKey,
                10,
                true,
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of()
        );
    }

    private ApplicationContextRunner graphRuntimeContextRunner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(WorkflowRuntimeAutoConfiguration.class))
                .withBean(WorkflowTemplateRepository.class, InMemoryWorkflowTemplateRepository::new)
                .withBean(WorkflowInstanceRepository.class, InMemoryWorkflowInstanceRepository::new)
                .withBean(WorkflowGraphRunRepository.class, InMemoryWorkflowGraphRunRepository::new)
                .withBean(WorkflowTemplateTransitionValidator.class, () -> mock(WorkflowTemplateTransitionValidator.class));
    }

    private WorkflowTemplate legacyConditionGraphTemplate() {
        return new WorkflowTemplate(null, 1L, 2L, "legacy_condition_flow", "Legacy condition flow", WorkflowFlowMode.GRAPH, 1, io.saasforge.workflow.core.WorkflowTemplateStatus.PUBLISHED, null, List.of(
                        templateNode("start", WorkflowNodeType.START),
                        templateNode("legacy_condition", WorkflowNodeType.CONDITION),
                        templateNode("manual_end", WorkflowNodeType.END),
                        templateNode("automatic_end", WorkflowNodeType.END)
                ), Map.of(), new WorkflowGraphDefinition(List.of(
                        new WorkflowGraphEdge("start_condition", "start", "ok", "legacy_condition", Map.of()),
                        new WorkflowGraphEdge(
                                "condition_manual",
                                "legacy_condition",
                                "manual_review",
                                "manual_end",
                                Map.of()
                        ),
                        new WorkflowGraphEdge(
                                "condition_automatic",
                                "legacy_condition",
                                "automatic_review",
                                "automatic_end",
                                Map.of()
                        )
                ), Map.of(), Map.of()), Map.of(), null, null, null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowRuntimeAutoConfigurationTest"), java.time.Instant.EPOCH));
    }
}
