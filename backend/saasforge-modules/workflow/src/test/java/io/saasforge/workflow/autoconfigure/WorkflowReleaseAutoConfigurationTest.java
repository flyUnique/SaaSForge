package io.saasforge.workflow.autoconfigure;

import io.saasforge.workflow.core.WorkflowFlowMode;

import io.saasforge.error.ApplicationException;
import io.saasforge.expression.port.ExpressionCompiler;
import io.saasforge.expression.port.ExpressionProviderDescriptorResolver;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowTemplateRepository;
import io.saasforge.workflow.adapter.transaction.WorkflowReleaseTransactionFixtures.RecordingTransactionManager;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.condition.WorkflowConditionCompilerTest;
import io.saasforge.workflow.core.graph.WorkflowNodeDataContract;
import io.saasforge.workflow.core.template.CreateWorkflowTemplateDraftCommand;
import io.saasforge.workflow.core.template.WorkflowTemplateChangeAction;
import io.saasforge.workflow.core.template.WorkflowTemplateManagementService;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.workflow.core.template.WorkflowValidationFixtures;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.core.template.WorkflowTemplateTransitionValidator;
import io.saasforge.workflow.port.WorkflowTemplateCompilationGuard;
import io.saasforge.workflow.port.WorkflowTemplateLifecycleTransactionGuard;
import io.saasforge.workflow.port.WorkflowTemplateManagementUseCase;
import io.saasforge.workflow.port.WorkflowTemplateReleaseFinalizer;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import io.saasforge.workflow.port.graph.WorkflowNodeDataContractProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static io.saasforge.workflow.core.template.WorkflowReleaseFixtures.CLOCK;
import static io.saasforge.workflow.core.template.WorkflowReleaseFixtures.context;
import static io.saasforge.workflow.core.template.WorkflowReleaseFixtures.linearGraph;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class WorkflowReleaseAutoConfigurationTest {
    private final InMemoryWorkflowTemplateRepository repository = spy(new InMemoryWorkflowTemplateRepository());
    private final RecordingTransactionManager transactions = new RecordingTransactionManager();
    private final WorkflowTemplateTransitionValidator recorder = mock(WorkflowTemplateTransitionValidator.class);
    private final ApplicationContextRunner base = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(WorkflowRuntimeAutoConfiguration.class))
            .withUserConfiguration(TransactionConfiguration.class)
            .withBean(WorkflowTemplateRepository.class, () -> repository)
            .withBean(WorkflowInstanceRepository.class, InMemoryWorkflowInstanceRepository::new)
            .withBean(Clock.class, () -> CLOCK);

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void directServiceAndUsecaseCompileOutsideTransactionAndFinalizeThroughSameProxy(boolean useCase) {
        var events = new ArrayList<String>();
        var expressions = new WorkflowValidationFixtures.RecordingExpressions() {
            @Override public io.saasforge.expression.model.PublishedExpressionPlan compile(io.saasforge.expression.model.ExpressionCompileRequest request) {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                events.add("compile");
                return super.compile(request);
            }
        };
        var draft = WorkflowValidationFixtures.nativeGraph(22L, 31L, 501L);
        repository.insert(draft);
        doAnswer(invocation -> { assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue(); events.add("lock"); return invocation.callRealMethod(); })
                .when(repository).findExactByVersionForUpdate(22L, 31L, "actual-flow", 7);
        doAnswer(invocation -> { assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue(); events.add("CAS"); return invocation.callRealMethod(); })
                .when(repository).publishExact(any(), any());
        doAnswer(invocation -> { assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue(); events.add("audit"); return null; })
                .when(recorder).verify(any(), any(), any(), any());
        full().withBean(ExpressionCompiler.class, () -> expressions)
                .withBean(ExpressionProviderDescriptorResolver.class, () -> coordinates -> WorkflowConditionCompilerTest.DESCRIPTOR)
                .withBean(WorkflowNodeDataContractProvider.class, () -> request -> Optional.of(new WorkflowNodeDataContract(WorkflowValidationFixtures.SCHEMA, Map.of())))
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed().hasSingleBean(WorkflowTemplateReleaseFinalizer.class);
                    assertThat(AopUtils.isAopProxy(ctx.getBean(WorkflowTemplateReleaseFinalizer.class))).isTrue();
                    var result = useCase ? ctx.getBean(WorkflowTemplateManagementUseCase.class).publish(context(), "actual-flow", 7, io.saasforge.metadata.MetadataScope.TENANT, new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().authoringDigest(draft), new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().revisionDigest(draft))
                            : ctx.getBean(WorkflowTemplateManagementService.class).publish(context(), "actual-flow", 7, io.saasforge.metadata.MetadataScope.TENANT, new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().authoringDigest(draft), new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().revisionDigest(draft));
                    assertThat(result.status()).isEqualTo(WorkflowTemplateStatus.PUBLISHED);
                    assertThat(result.compiledPayload()).containsKeys("release", "schemaVersion");
                    assertThat(events).containsExactly("compile", "lock", "CAS", "audit");
                    assertThat(transactions.begins).isEqualTo(1);
                    assertThat(transactions.commits).isEqualTo(1);
                    assertThat(expressions.ordinary).hasSize(1);
                    assertThat(expressions.validation).isEmpty();
                });
    }

    @Test
    void everyServiceAndUsecaseCompilationEntryRejectsAmbientBeforeAnyReadOrCapability() {
        full().run(ctx -> {
            var service = ctx.getBean(WorkflowTemplateManagementService.class);
            var useCase = ctx.getBean(WorkflowTemplateManagementUseCase.class);
            var snapshot = linearGraph(22L, 31L, 501L);
            var command = new CreateWorkflowTemplateDraftCommand(context(), io.saasforge.metadata.MetadataScope.TENANT, "seq", "Seq", WorkflowFlowMode.GRAPH, snapshot.nodes(), io.saasforge.workflow.core.graph.WorkflowGraphDefinition.empty());
            for (Runnable action : List.<Runnable>of(() -> service.publish(context(), "actual-flow", 7, io.saasforge.metadata.MetadataScope.TENANT, new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().authoringDigest(snapshot), new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().revisionDigest(snapshot)),
                    () -> useCase.publish(context(), "actual-flow", 7, io.saasforge.metadata.MetadataScope.TENANT, new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().authoringDigest(snapshot), new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().revisionDigest(snapshot)), () -> service.preparePublish(context(), "actual-flow", 7, io.saasforge.metadata.MetadataScope.TENANT),
                    () -> useCase.preparePublish(context(), "actual-flow", 7, io.saasforge.metadata.MetadataScope.TENANT), () -> service.validateDraft(context(), snapshot),
                    () -> useCase.validateDraft(context(), snapshot), () -> service.validateDraft(command), () -> useCase.validateDraft(command))) {
                new TransactionTemplate(transactions).execute(status -> {
                    assertThatThrownBy(action::run).isInstanceOfSatisfying(ApplicationException.class, e -> {
                        assertThat(e.errorType()).isEqualTo(io.saasforge.error.ErrorType.CONFLICT);
                        assertThat(e.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_COMPILATION_TRANSACTION_ACTIVE");
                        assertThat(e.getMessage()).isEqualTo("Workflow template compilation must run outside a transaction");
                        assertThat(e.getCause()).isNull();
                    });
                    return null;
                });
            }
            verifyNoInteractions(repository, recorder);
        });
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3})
    void missingInfrastructureKeepsValidationAndGuardButPublicationFailsClosed(int mask) {
        var snapshot = linearGraph(22L, 31L, 501L);
        var runner = base;
        if ((mask & 1) != 0) { runner = runner.withBean(PlatformTransactionManager.class, () -> transactions); }
        if ((mask & 2) != 0) { runner = runner.withBean(WorkflowTemplateTransitionValidator.class, () -> recorder); }
        repository.insert(linearGraph(22L, 31L, 501L));
        runner.run(ctx -> {
            assertThat(ctx).hasNotFailed().hasSingleBean(WorkflowTemplateCompilationGuard.class).hasSingleBean(WorkflowTemplateLifecycleTransactionGuard.class);
            var service = ctx.getBean(WorkflowTemplateManagementService.class);
            assertThat(service.validateDraft(context(), linearGraph(22L, 31L, 501L)).valid()).isTrue();
            assertThat(service.validateDraft(context(), WorkflowValidationFixtures.graph(22L, 31L, null, List.of(), Map.of())).valid()).isTrue();
            if (mask == 3) {
                assertThat(service.publish(context(), "actual-flow", 7, io.saasforge.metadata.MetadataScope.TENANT, new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().authoringDigest(snapshot), new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().revisionDigest(snapshot)).status()).isEqualTo(WorkflowTemplateStatus.PUBLISHED);
            } else {
                assertThat(ctx).doesNotHaveBean(WorkflowTemplateReleaseFinalizer.class);
                assertThatThrownBy(() -> service.publish(context(), "actual-flow", 7, io.saasforge.metadata.MetadataScope.TENANT, new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().authoringDigest(snapshot), new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().revisionDigest(snapshot))).isInstanceOfSatisfying(ApplicationException.class,
                        e -> assertThat(e.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_RELEASE_UNAVAILABLE"));
                assertThatThrownBy(() -> service.archive(context(), "actual-flow", 7, io.saasforge.metadata.MetadataScope.TENANT)).isInstanceOfSatisfying(ApplicationException.class,
                        e -> assertThat(e.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_RELEASE_UNAVAILABLE"));
                assertThat(repository.findExactByVersion(22L, 31L, "actual-flow", 7).orElseThrow().status()).isEqualTo(WorkflowTemplateStatus.DRAFT);
            }
        });
    }

    @Test
    void customGuardsAndFinalizerAreRespectedWithoutInfrastructureOrCycle() {
        var guard = mock(WorkflowTemplateCompilationGuard.class);
        var lifecycle = mock(WorkflowTemplateLifecycleTransactionGuard.class);
        var custom = mock(WorkflowTemplateReleaseFinalizer.class);
        var template = linearGraph(22L, 31L, 501L);
        repository.insert(template);
        when(custom.publish(any(), any())).thenReturn(template);
        base.withBean(WorkflowTemplateCompilationGuard.class, () -> guard).withBean(WorkflowTemplateLifecycleTransactionGuard.class, () -> lifecycle)
                .withBean(WorkflowTemplateReleaseFinalizer.class, () -> custom).run(ctx -> {
                    assertThat(ctx).hasNotFailed().hasSingleBean(WorkflowTemplateReleaseFinalizer.class);
                    assertThat(ctx.getBean(WorkflowTemplateCompilationGuard.class)).isSameAs(guard);
                    assertThat(ctx.getBean(WorkflowTemplateLifecycleTransactionGuard.class)).isSameAs(lifecycle);
                    assertThat(ctx.getBean(WorkflowTemplateManagementService.class).publish(context(), "actual-flow", 7, io.saasforge.metadata.MetadataScope.TENANT, new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().authoringDigest(ctx.getBean(WorkflowTemplateManagementService.class).get(context(), "actual-flow", 7, io.saasforge.metadata.MetadataScope.TENANT)), new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().revisionDigest(ctx.getBean(WorkflowTemplateManagementService.class).get(context(), "actual-flow", 7, io.saasforge.metadata.MetadataScope.TENANT)))).isSameAs(template);
                    org.mockito.Mockito.verify(guard).requireNoActiveTransaction();
                    org.mockito.Mockito.verify(custom).publish(any(), any());
                });
    }

    @Test
    void draftActionsAreRecordedExactlyOnceWithPersistedIdInShortTransactions() {
        var actions = new ArrayList<WorkflowTemplateChangeAction>();
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            assertThat(invocation.getArgument(2, WorkflowTemplate.class).id()).isPositive();
            actions.add(invocation.getArgument(3));
            return null;
        }).when(recorder).verify(any(), any(), any(), any());
        full().run(ctx -> {
            var useCase = ctx.getBean(WorkflowTemplateManagementUseCase.class);
            var created = useCase.createDraft(new CreateWorkflowTemplateDraftCommand(context(), io.saasforge.metadata.MetadataScope.TENANT, "seq", "Seq", WorkflowFlowMode.GRAPH, linearGraph(22L, 31L, 501L).nodes(), linearGraph(22L, 31L, 501L).graphDefinition()));
            var edited = useCase.updateDraft(new io.saasforge.workflow.core.template.UpdateWorkflowTemplateDraftCommand(context(), io.saasforge.metadata.MetadataScope.TENANT, "seq", 1, "Edited", created.nodes(), created.graphDefinition(), new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().authoringDigest(created), new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().revisionDigest(created)));
            useCase.publish(context(), "seq", 1, io.saasforge.metadata.MetadataScope.TENANT, new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().authoringDigest(edited), new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().revisionDigest(edited));
            useCase.archive(context(), "seq", 1, MetadataScope.TENANT);
            assertThat(actions).containsExactly(WorkflowTemplateChangeAction.DRAFT_CREATED, WorkflowTemplateChangeAction.DRAFT_UPDATED,
                    WorkflowTemplateChangeAction.PUBLISHED, WorkflowTemplateChangeAction.ARCHIVED);
            assertThat(transactions.commits).isEqualTo(4);
        });
    }

    private ApplicationContextRunner full() {
        return base.withBean(PlatformTransactionManager.class, () -> transactions).withBean(WorkflowTemplateTransitionValidator.class, () -> recorder);
    }
    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    static class TransactionConfiguration { }
}
