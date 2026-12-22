package io.saasforge.workflow.core.runtime;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowGraphRunRepository;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowTemplateRepository;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.graph.WorkflowGraphCompiler;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GraphWorkflowEngineTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-08-25T10:00:00Z"), ZoneOffset.UTC);
    private InMemoryWorkflowTemplateRepository templateRepository;
    private InMemoryWorkflowInstanceRepository instanceRepository;
    private InMemoryWorkflowGraphRunRepository graphRepository;
    private AtomicLong idSequence;

    @BeforeEach
    void setUp() {
        templateRepository = new InMemoryWorkflowTemplateRepository();
        instanceRepository = new InMemoryWorkflowInstanceRepository();
        graphRepository = new InMemoryWorkflowGraphRunRepository();
        idSequence = new AtomicLong(8000L);
    }

    @Test
    void nativeCompiledConditionsCannotFallThroughToLegacyEvaluator() {
        WorkflowTemplate published = WorkflowPublishedReleaseFixtures.compiled(WorkflowPublishedReleaseFixtures.nativeTemplate(1), true);
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(published));
        WorkflowGraphCompiler compiler = new WorkflowGraphCompiler();
        GraphWorkflowEngine engine = new GraphWorkflowEngine(templateRepository,
                instanceRepository,
                graphRepository,
                io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver.empty(),
                io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver.staticSnapshot(),
                io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier.noop(),
                WorkflowLoopReducerRegistry.empty(),
                idSequence::incrementAndGet,
                clock,
                new WorkflowPublishedReleaseLoader(templateRepository,
                WorkflowPublishedReleaseFixtures.CODEC,
                WorkflowPublishedReleaseFixtures.HASHER),
                io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct(),
                WorkflowNativeConditionEvaluator.unavailable());
        assertThatThrownBy(() -> engine.start(new StartGraphWorkflowCommand(11L, 101L, "flow", Map.of())))
                .isInstanceOf(WorkflowRuntimeException.class)
                .satisfies(failure -> assertThat(((WorkflowRuntimeException) failure).errorCode())
                        .isEqualTo("WORKFLOW_NATIVE_CONDITION_UNAVAILABLE"));
    }

    @Test
    void compiledRunBindsHashAndUsesExactSharedReleaseAfterTenantDraftAppears() {
        WorkflowTemplate published = WorkflowNativeRuntimeTestSupport.published(WorkflowPublishedReleaseFixtures.nodes(WorkflowPublishedReleaseFixtures.legacy(), List.of(
                WorkflowPublishedReleaseFixtures.node("start", WorkflowNodeType.START, Map.of()),
                WorkflowPublishedReleaseFixtures.node("gate", WorkflowNodeType.JOIN, Map.of()),
                WorkflowPublishedReleaseFixtures.node("end", WorkflowNodeType.END, Map.of()))));
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(published));
        WorkflowGraphCompiler compiler = new WorkflowGraphCompiler();
        GraphWorkflowEngine engine = new GraphWorkflowEngine(templateRepository,
                instanceRepository,
                graphRepository,
                io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver.empty(),
                io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver.staticSnapshot(),
                io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier.noop(),
                WorkflowLoopReducerRegistry.empty(),
                idSequence::incrementAndGet,
                clock,
                new WorkflowPublishedReleaseLoader(templateRepository,
                WorkflowPublishedReleaseFixtures.CODEC,
                WorkflowPublishedReleaseFixtures.HASHER),
                io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct(),
                WorkflowNativeConditionEvaluator.unavailable());
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(11L, 101L, "flow", Map.of()));
        assertThat(instance.templateId()).isEqualTo(published.id());
        assertThat(instance.expectedContentHash()).isEqualTo(published.contentHash());
        WorkflowTemplate shadow = WorkflowPublishedReleaseFixtures.identity(published, 9002L, 11L, 101L, "flow", 3,
                WorkflowFlowMode.GRAPH, WorkflowTemplateStatus.DRAFT);
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(shadow));
        assertThat(engine.templateForRun(101L, instance.instanceId()).id()).isEqualTo(published.id());
    }

    @ParameterizedTest
    @ValueSource(strings = {"COMPLETED", "CANCELLED"})
    void terminalRunCanReadItsArchivedReleaseWithoutWeakeningExecutionValidation(String status) {
        WorkflowTemplate published = WorkflowPublishedReleaseFixtures.compiled(WorkflowPublishedReleaseFixtures.nativeTemplate(1), true);
        WorkflowTemplate archived = WorkflowPublishedReleaseFixtures.identity(published, published.id(), 11L, null,
                "flow", 3, WorkflowFlowMode.GRAPH, WorkflowTemplateStatus.ARCHIVED);
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(archived));
        WorkflowGraphCompiler compiler = new WorkflowGraphCompiler();
        WorkflowPublishedReleaseLoader loader = new WorkflowPublishedReleaseLoader(templateRepository,
                WorkflowPublishedReleaseFixtures.CODEC,
                WorkflowPublishedReleaseFixtures.HASHER);
        GraphWorkflowEngine engine = new GraphWorkflowEngine(templateRepository,
                instanceRepository,
                graphRepository,
                io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver.empty(),
                io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver.staticSnapshot(),
                io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier.noop(),
                WorkflowLoopReducerRegistry.empty(),
                idSequence::incrementAndGet,
                clock,
                loader,
                io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct(),
                WorkflowNativeConditionEvaluator.unavailable());
        WorkflowInstance terminal = new WorkflowInstance(101L, 11L, 7001L, "flow", WorkflowFlowMode.GRAPH, 3, WorkflowInstanceStatus.valueOf(status), null, null, null, null, null, 0, published.id(), published.contentHash());
        instanceRepository.save(terminal);
        WorkflowTemplate read = engine.templateForRun(101L, terminal.instanceId());
        assertThat(read.id()).isEqualTo(published.id());
        assertThat(read.contentHash()).isEqualTo(published.contentHash());
        assertThat(read.status()).isEqualTo(WorkflowTemplateStatus.ARCHIVED);
        assertThatThrownBy(() -> loader.loadForInstance(terminal)).isInstanceOf(WorkflowRuntimeException.class);

        WorkflowInstance active = new WorkflowInstance(101L, 11L, 7002L, "flow", WorkflowFlowMode.GRAPH, 3, WorkflowInstanceStatus.ACTIVE, null, null, null, null, null, 0, published.id(), published.contentHash());
        instanceRepository.save(active);
        assertThatThrownBy(() -> engine.templateForRun(101L, active.instanceId())).isInstanceOf(WorkflowRuntimeException.class);
        for (long appId : new long[]{11L, 12L}) {
            WorkflowInstance invalid = new WorkflowInstance(101L, appId, 7100L + appId, "flow", WorkflowFlowMode.GRAPH, 3, WorkflowInstanceStatus.valueOf(status), null, null, null, null, null, 0, published.id(), appId == 11L ? WorkflowPublishedReleaseFixtures.OTHER_HASH : published.contentHash());
            instanceRepository.save(invalid);
            assertThatThrownBy(() -> engine.templateForRun(101L, invalid.instanceId())).isInstanceOf(WorkflowRuntimeException.class);
        }
        assertThatThrownBy(() -> engine.templateForRun(102L, terminal.instanceId())).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void completedFormMetadataRemainsReadableAfterItsBoundTemplateIsArchived() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithStartFormEnd()));
        GraphWorkflowEngine engine = graphEngine();
        WorkflowInstance started = engine.start(new StartGraphWorkflowCommand(1L, 2L, "agent_onboarding", Map.of()));
        WorkflowNodeRun form = graphRepository.findReadyNodeRuns(2L, started.instanceId()).getFirst();
        engine.submitForm(new SubmitGraphFormCommand(2L, started.instanceId(), form.id(),
                Map.of("bizRef", Map.of("bizType", "company_profile", "bizId", "1001")), List.of("ok")));
        WorkflowTemplate published = engine.templateForRun(2L, started.instanceId());
        templateRepository.archiveExact(templateRepository.findExactByVersionForUpdate(1L, published.tenantId(), published.flowCode(), published.version()).orElseThrow(),
                new io.saasforge.workflow.core.template.WorkflowTemplateModification(
                        new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), clock.instant()));

        GraphWorkflowFormView view = engine.getForm(new GetGraphFormCommand(2L, started.instanceId(), form.id()));
        assertThat(view.formConfig()).containsEntry("formCode", "company_profile").containsEntry("schemaVersion", 1);
        assertThat(view.status()).isEqualTo(WorkflowNodeRunStatus.SUCCEEDED);
        assertThat(view.nodeRunId()).isEqualTo(form.id());
        assertThatThrownBy(() -> engine.submitForm(new SubmitGraphFormCommand(2L, started.instanceId(), form.id(),
                Map.of(), List.of("ok")))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void cancelledRunRejectsFormSubmission() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithStartFormEnd()));
        GraphWorkflowEngine engine = graphEngine();
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(1L, 2L, "agent_onboarding", Map.of()));
        WorkflowNodeRun form = graphRepository.findReadyNodeRuns(2L, instance.instanceId()).getFirst();
        instance.cancel(clock.instant());
        instanceRepository.save(instance);
        assertThatThrownBy(() -> engine.submitForm(new SubmitGraphFormCommand(2L, instance.instanceId(),
                form.id(), Map.of(), List.of("ok")))).isInstanceOf(IllegalStateException.class);
        assertThat(instanceRepository.findById(2L, instance.instanceId()).orElseThrow().status())
                .isEqualTo(WorkflowInstanceStatus.CANCELLED);
    }

    @Test
    void newRunBindsTheActualPublishedTemplateIdentity() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithStartFormEnd()));
        WorkflowInstance instance = graphEngine().start(new StartGraphWorkflowCommand(1L, 2L, "agent_onboarding", Map.of()));
        assertThat(instance.templateId()).isEqualTo(templateRepository.findCurrentPublished(1L, 2L, "agent_onboarding")
                .orElseThrow().id());
    }

    @Test
    void publicationIsCheckedAgainstTheLockedReleaseBeforeAllocatingAnInstance() {
        var release = WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithStartFormEnd());
        templateRepository.insert(release);
        var engine = graphEngine();
        long before = idSequence.get();
        for (var stale : List.of(
                new StartGraphWorkflowCommand.Publication(release.id() + 1, release.version(), release.contentHash()),
                new StartGraphWorkflowCommand.Publication(release.id(), release.version() + 1, release.contentHash()),
                new StartGraphWorkflowCommand.Publication(release.id(), release.version(), "different"))) {
            assertThatThrownBy(() -> engine.start(
                    new StartGraphWorkflowCommand(1L, 2L, "agent_onboarding", Map.of(), stale)))
                    .isInstanceOfSatisfying(WorkflowRuntimeException.class,
                            failure -> assertThat(failure.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_BINDING_INVALID"));
            assertThat(idSequence.get()).isEqualTo(before);
        }
    }

    @Test
    void startsGraphRunAndCreatesFirstReadyNodeAfterStart() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithStartFormEnd()));
        GraphWorkflowEngine engine = graphEngine();

        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(1L, 2L, "agent_onboarding", Map.of()));

        assertThat(instance.flowMode()).isEqualTo(WorkflowFlowMode.GRAPH);
        assertThat(graphRepository.findReadyNodeRuns(2L, instance.instanceId()))
                .extracting(WorkflowNodeRun::nodeKey)
                .containsExactly("profile_form");
    }

    @Test
    void completionOfRehydratedBoundRunPreservesOriginalBindingAndAllHeaderFacts() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithStartFormEnd()));
        WorkflowInstance started = graphEngine().start(new StartGraphWorkflowCommand(1L, 2L, "agent_onboarding", Map.of()));
        WorkflowNodeRun form = graphRepository.findReadyNodeRuns(2L, started.instanceId()).getFirst();
        String hash = started.expectedContentHash();
        // Reconstruct a previously bound persisted header; do not backfill the original repository row.
        WorkflowInstance bound = new WorkflowInstance(started.tenantId(), started.sourceAppId(), started.instanceId(), started.flowCode(), started.flowMode(), started.flowVersion(), started.status(), started.startedAt(), started.completedAt(), started.cancelledAt(), started.createdAt(), started.updatedAt(), 9, started.templateId(), hash);
        instanceRepository = new InMemoryWorkflowInstanceRepository();
        instanceRepository.save(bound);
        graphEngine().submitForm(new SubmitGraphFormCommand(2L, bound.instanceId(), form.id(), Map.of(), List.of("ok")));

        WorkflowInstance completed = instanceRepository.findById(2L, bound.instanceId()).orElseThrow();
        assertThat(completed.templateId()).isEqualTo(started.templateId());
        assertThat(completed.expectedContentHash()).isEqualTo(hash);
        assertThat(completed.tenantId()).isEqualTo(2L);
        assertThat(completed.sourceAppId()).isEqualTo(1L);
        assertThat(completed.instanceId()).isEqualTo(started.instanceId());
        assertThat(completed.flowCode()).isEqualTo(started.flowCode());
        assertThat(completed.flowMode()).isEqualTo(started.flowMode());
        assertThat(completed.flowVersion()).isEqualTo(started.flowVersion());
        assertThat(completed.startedAt()).isEqualTo(started.startedAt());
        assertThat(completed.createdAt()).isEqualTo(started.createdAt());
        assertThat(completed.cancelledAt()).isEqualTo(started.cancelledAt());
        assertThat(completed.status()).isEqualTo(WorkflowInstanceStatus.COMPLETED);
        assertThat(completed.completedAt()).isEqualTo(clock.instant());
        assertThat(completed.updatedAt()).isEqualTo(clock.instant());
        assertThat(completed.versionNo()).isEqualTo(10);
    }

    @Test
    void startSupportsDesignerDefaultSuccessPort() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithStartSuccessPort()));
        GraphWorkflowEngine engine = graphEngine();

        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(
                1L,
                2L,
                "designer_success_flow",
                Map.of()
        ));

        assertThat(graphRepository.findReadyNodeRuns(2L, instance.instanceId()))
                .extracting(WorkflowNodeRun::nodeKey)
                .containsExactly("profile_form");

        WorkflowNodeRun formRun = graphRepository.findReadyNodeRuns(2L, instance.instanceId()).getFirst();
        engine.submitForm(new SubmitGraphFormCommand(
                2L,
                instance.instanceId(),
                formRun.id(),
                Map.of("companyName", "Platform Console Limited"),
                List.of("success")
        ));
        assertThat(instanceRepository.findById(2L, instance.instanceId()).orElseThrow().status())
                .isEqualTo(WorkflowInstanceStatus.COMPLETED);
    }

    @Test
    void startReportsMissingPublishedTemplateAsApplicationError() {
        GraphWorkflowEngine engine = graphEngine();

        assertThatThrownBy(() -> engine.start(new StartGraphWorkflowCommand(1L, 2L, "missing_flow", Map.of())))
                .isInstanceOf(ApplicationException.class)
                .satisfies(exception -> {
                    ApplicationException applicationException = (ApplicationException) exception;
                    assertThat(applicationException.errorType()).isEqualTo(ErrorType.NOT_FOUND);
                    assertThat(applicationException.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_NOT_FOUND");
                    assertThat(applicationException.getMessage())
                            .isEqualTo("Published workflow template was not found for missing_flow");
                });
    }


    @Test
    void submitFormNodeRunCompletesRunAndAdvancesDownstream() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithStartFormEnd()));
        GraphWorkflowEngine engine = graphEngine();
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(1L, 2L, "agent_onboarding", Map.of()));
        WorkflowNodeRun formRun = graphRepository.findReadyNodeRuns(2L, instance.instanceId()).getFirst();

        engine.submitForm(new SubmitGraphFormCommand(
                2L,
                instance.instanceId(),
                formRun.id(),
                Map.of("companyName", "Platform Console Limited"),
                List.of("ok")
        ));

        assertThat(graphRepository.findNodeRunForUpdate(2L, formRun.id()).orElseThrow())
                .satisfies(nodeRun -> {
                    assertThat(nodeRun.status()).isEqualTo(WorkflowNodeRunStatus.SUCCEEDED);
                    assertThat(nodeRun.outputRefs()).containsEntry("companyName", "Platform Console Limited");
                    assertThat(nodeRun.selectedPorts()).containsExactly("ok");
                });
        assertThat(instanceRepository.findById(2L, instance.instanceId()).orElseThrow().status())
                .isEqualTo(WorkflowInstanceStatus.COMPLETED);
    }

    @Test
    void saveFormDraftKeepsDraftOutOfOutputRefsAndExposesFormContract() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithStartFormEnd()));
        GraphWorkflowEngine engine = graphEngine();
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(1L, 2L, "agent_onboarding", Map.of()));
        WorkflowNodeRun formRun = graphRepository.findReadyNodeRuns(2L, instance.instanceId()).getFirst();

        engine.saveFormDraft(new SaveGraphFormDraftCommand(
                2L,
                instance.instanceId(),
                formRun.id(),
                Map.of("companyName", "Platform Console Draft"),
                "12",
                "SYS_USER",
                "1001"
        ));

        WorkflowNodeRun saved = graphRepository.findNodeRunForUpdate(2L, formRun.id()).orElseThrow();
        assertThat(saved.status()).isEqualTo(WorkflowNodeRunStatus.READY);
        assertThat(saved.outputRefs()).isEmpty();
        assertThat(saved.draftPayload()).containsEntry("companyName", "Platform Console Draft");
        assertThat(saved.draftClientRevision()).isEqualTo("12");
        assertThat(saved.draftSavedByType()).isEqualTo("SYS_USER");
        assertThat(saved.draftSavedById()).isEqualTo("1001");

        GraphWorkflowFormView view = engine.getForm(new GetGraphFormCommand(2L, instance.instanceId(), formRun.id()));
        assertThat(view.viewCode()).isEqualTo("profile_form");
        assertThat(view.actionSchema()).containsEntry("actions", List.of("save_draft", "submit"));
        assertThat(view.formConfig()).containsEntry("formCode", "company_profile");
        assertThat(view.draftPayload()).containsEntry("companyName", "Platform Console Draft");
    }

    @Test
    void conditionActivatesOnlySelectedPublishedPort() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithCondition()));
        GraphWorkflowEngine engine = graphEngineWithCondition((nodeKey, inputRefs, ports) -> List.of("approved"));

        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(1L, 2L, "approval_flow", Map.of()));
        engine.advanceControls(2L, instance.instanceId(), 20);

        assertThat(graphRepository.findReadyNodeRuns(2L, instance.instanceId()))
                .extracting(WorkflowNodeRun::nodeKey)
                .containsExactly("approved_form");
        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId()))
                .extracting(WorkflowNodeRun::nodeKey)
                .doesNotContain("rejected_form");
    }

    @Test
    void compiledConditionReceivesExactNodeInputAndPublishedPorts() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithCondition()));
        AtomicReference<String> evaluatedNodeKey = new AtomicReference<>();
        AtomicReference<Map<String, Object>> evaluatedInputRefs = new AtomicReference<>();
        AtomicReference<List<String>> publishedPorts = new AtomicReference<>();
        GraphWorkflowEngine engine = graphEngineWithCondition((nodeKey, inputRefs, ports) -> {
            evaluatedNodeKey.set(nodeKey);
            evaluatedInputRefs.set(inputRefs);
            publishedPorts.set(ports);
            return List.of("rejected");
        });

        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(
                1L,
                2L,
                "approval_flow",
                Map.of("riskLevel", "high", "submissionId", "S-1001")
        ));

        assertThat(evaluatedNodeKey.get()).isEqualTo("approval_decision");
        assertThat(evaluatedInputRefs.get()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "riskLevel", "high",
                "submissionId", "S-1001"
        ));
        assertThat(publishedPorts.get()).containsExactly("approved", "rejected");
        assertThat(graphRepository.findReadyNodeRuns(2L, instance.instanceId()))
                .extracting(WorkflowNodeRun::nodeKey)
                .containsExactly("rejected_form");
    }

    @Test
    void emptyCompiledDecisionFailsInsteadOfSilentlyCompletingControl() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithCondition()));
        GraphWorkflowEngine engine = graphEngineWithCondition((nodeKey, inputRefs, ports) -> List.of());
        assertThatThrownBy(() -> engine.start(new StartGraphWorkflowCommand(1L, 2L, "approval_flow", Map.of())))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("no published exit");
    }

    @Test
    void forkActivatesAllPublishedBranches() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithForkJoin()));
        GraphWorkflowEngine engine = graphEngine();

        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(1L, 2L, "parallel_review", Map.of()));

        assertThat(graphRepository.findReadyNodeRuns(2L, instance.instanceId()))
                .extracting(WorkflowNodeRun::nodeKey)
                .containsExactlyInAnyOrder("legal_review", "finance_review");
    }

    @Test
    void joinWaitsForAllForkBranchesBeforeActivatingDownstream() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithForkJoin()));
        GraphWorkflowEngine engine = graphEngine();
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(1L, 2L, "parallel_review", Map.of()));
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("note", null);

        WorkflowNodeAttempt legalAttempt = graphRepository.createAttemptForReadyNode(
                2L,
                instance.instanceId(),
                "legal_review"
        );
        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(
                2L,
                instance.instanceId(),
                legalAttempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(Map.of("legal", "approved", "nested", nested), List.of("ok"), Map.of())
        ));

        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId()))
                .extracting(WorkflowNodeRun::nodeKey)
                .doesNotContain("join_reviews", "end");
        assertThat(instanceRepository.findById(2L, instance.instanceId()).orElseThrow().status())
                .isEqualTo(WorkflowInstanceStatus.ACTIVE);

        WorkflowNodeAttempt financeAttempt = graphRepository.createAttemptForReadyNode(
                2L,
                instance.instanceId(),
                "finance_review"
        );
        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(
                2L,
                instance.instanceId(),
                financeAttempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(Map.of("finance", "approved", "nested", nested), List.of("ok"), Map.of())
        ));

        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId()))
                .filteredOn(nodeRun -> nodeRun.nodeKey().equals("join_reviews"))
                .singleElement()
                .extracting(WorkflowNodeRun::status)
                .isEqualTo(WorkflowNodeRunStatus.SUCCEEDED);
        WorkflowNodeRun join = graphRepository.findNodeRuns(2L, instance.instanceId()).stream()
                .filter(run -> run.nodeKey().equals("join_reviews")).findFirst().orElseThrow();
        assertThat(graphRepository.findJoinArrivals(2L, instance.instanceId(), join.activationKey()))
                .hasSize(2).allSatisfy(arrival -> assertThat(arrival.payloadRefs().get("nested")).isEqualTo(nested));
        assertThat(graphRepository.findTokens(2L, instance.instanceId()))
                .filteredOn(token -> "join_reviews".equals(token.targetNodeKey())).hasSize(2)
                .allSatisfy(token -> assertThat(token.payloadRefs().get("nested")).isEqualTo(nested));
        assertThat(join.outputRefs()).containsOnlyKeys("arrivedEdges", "joinMode", "requiredArrivals", "frozenExpectedEdges", "frozenAt");
        assertThat(instanceRepository.findById(2L, instance.instanceId()).orElseThrow().status())
                .isEqualTo(WorkflowInstanceStatus.COMPLETED);
    }

    @Test
    void joinAllUsesDynamicBranchSnapshotForSelectedConditionBranch() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithConditionalJoin(Map.of("joinMode", "ALL"))));
        GraphWorkflowEngine engine = graphEngineWithCondition((nodeKey, inputRefs, ports) -> {
            if (nodeKey.equals("route_review")) {
                return List.of("legal");
            }
            return ports;
        });
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(1L, 2L, "conditional_parallel_review", Map.of()));

        assertThat(graphRepository.findReadyNodeRuns(2L, instance.instanceId()))
                .extracting(WorkflowNodeRun::nodeKey)
                .containsExactly("legal_review");
        assertThat(graphRepository.findBranchSnapshots(2L, instance.instanceId()))
                .singleElement()
                .satisfies(snapshot -> {
                    assertThat(snapshot.branchActivationKey()).isEqualTo("route_review:root");
                    assertThat(snapshot.sourceNodeKey()).isEqualTo("route_review");
                    assertThat(snapshot.selectedEdgeKeys()).containsExactly("route_to_legal");
                    assertThat(snapshot.selectedTargetNodeKeys()).containsExactly("legal_review");
                });

        WorkflowNodeAttempt legalAttempt = graphRepository.createAttemptForReadyNode(
                2L,
                instance.instanceId(),
                "legal_review"
        );
        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(
                2L,
                instance.instanceId(),
                legalAttempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(Map.of("legal", "approved"), List.of("ok"), Map.of())
        ));

        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId()))
                .filteredOn(nodeRun -> nodeRun.nodeKey().equals("join_reviews"))
                .singleElement()
                .satisfies(nodeRun -> {
                    assertThat(nodeRun.status()).isEqualTo(WorkflowNodeRunStatus.SUCCEEDED);
                    assertThat(nodeRun.outputRefs())
                            .containsEntry("joinMode", "ALL")
                            .containsEntry("requiredArrivals", 1)
                            .containsEntry("arrivedEdges", List.of("legal_to_join"))
                            .containsEntry("frozenExpectedEdges", List.of("legal_to_join"));
                });
        assertThat(graphRepository.findJoinSnapshotForUpdate(2L, instance.instanceId(), "join_reviews:root"))
                .get()
                .extracting(WorkflowJoinSnapshot::expectedEdgeKeys)
                .isEqualTo(List.of("legal_to_join"));
        assertThat(instanceRepository.findById(2L, instance.instanceId()).orElseThrow().status())
                .isEqualTo(WorkflowInstanceStatus.COMPLETED);
    }

    @Test
    void joinAnyActivatesAfterFirstIncomingBranchArrives() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithForkJoin(Map.of("joinMode", "ANY"))));
        GraphWorkflowEngine engine = graphEngine();
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(1L, 2L, "parallel_review", Map.of()));

        WorkflowNodeAttempt legalAttempt = graphRepository.createAttemptForReadyNode(
                2L,
                instance.instanceId(),
                "legal_review"
        );
        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(
                2L,
                instance.instanceId(),
                legalAttempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(Map.of("legal", "approved"), List.of("ok"), Map.of())
        ));

        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId()))
                .filteredOn(nodeRun -> nodeRun.nodeKey().equals("join_reviews"))
                .singleElement()
                .satisfies(nodeRun -> {
                    assertThat(nodeRun.status()).isEqualTo(WorkflowNodeRunStatus.SUCCEEDED);
                    assertThat(nodeRun.outputRefs())
                            .containsEntry("joinMode", "ANY")
                            .containsEntry("requiredArrivals", 1)
                            .containsEntry("arrivedEdges", List.of("legal_to_join"));
                });
        WorkflowJoinSnapshot snapshot = graphRepository.findJoinSnapshotForUpdate(
                        2L,
                        instance.instanceId(),
                        "join_reviews:root"
                )
                .orElseThrow();
        assertThat(snapshot.joinMode()).isEqualTo("ANY");
        assertThat(snapshot.requiredArrivals()).isEqualTo(1);
        assertThat(snapshot.expectedEdgeKeys()).containsExactly("finance_to_join", "legal_to_join");
        assertThat(instanceRepository.findById(2L, instance.instanceId()).orElseThrow().status())
                .isEqualTo(WorkflowInstanceStatus.ACTIVE);
    }

    @Test
    void joinAnyRecordsLateArrivalsWithoutCreatingSecondJoinRun() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithForkJoin(Map.of("joinMode", "ANY"))));
        GraphWorkflowEngine engine = graphEngine();
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(1L, 2L, "parallel_review", Map.of()));
        WorkflowNodeAttempt legalAttempt = graphRepository.createAttemptForReadyNode(
                2L,
                instance.instanceId(),
                "legal_review"
        );
        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(
                2L,
                instance.instanceId(),
                legalAttempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(Map.of("legal", "approved"), List.of("ok"), Map.of())
        ));
        WorkflowNodeAttempt financeAttempt = graphRepository.createAttemptForReadyNode(
                2L,
                instance.instanceId(),
                "finance_review"
        );

        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(
                2L,
                instance.instanceId(),
                financeAttempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(Map.of("finance", "approved"), List.of("ok"), Map.of())
        ));

        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId()))
                .filteredOn(nodeRun -> nodeRun.nodeKey().equals("join_reviews"))
                .hasSize(1);
        assertThat(graphRepository.findJoinArrivals(2L, instance.instanceId(), "join_reviews:root"))
                .extracting(WorkflowJoinArrival::edgeKey)
                .containsExactlyInAnyOrder("legal_to_join", "finance_to_join");
        assertThat(graphRepository.findJoinSnapshotForUpdate(2L, instance.instanceId(), "join_reviews:root"))
                .get()
                .extracting(WorkflowJoinSnapshot::expectedEdgeKeys)
                .isEqualTo(List.of("finance_to_join", "legal_to_join"));
    }

    @Test
    void joinNOfWaitsUntilRequiredIncomingBranchCountArrives() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithThreeBranchJoin(Map.of(
                "joinMode",
                "N_OF",
                "requiredArrivals",
                2
        ))));
        GraphWorkflowEngine engine = graphEngine();
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(1L, 2L, "parallel_review", Map.of()));

        WorkflowNodeAttempt legalAttempt = graphRepository.createAttemptForReadyNode(
                2L,
                instance.instanceId(),
                "legal_review"
        );
        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(
                2L,
                instance.instanceId(),
                legalAttempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(Map.of("legal", "approved"), List.of("ok"), Map.of())
        ));

        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId()))
                .extracting(WorkflowNodeRun::nodeKey)
                .doesNotContain("join_reviews", "end");

        WorkflowNodeAttempt financeAttempt = graphRepository.createAttemptForReadyNode(
                2L,
                instance.instanceId(),
                "finance_review"
        );
        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(
                2L,
                instance.instanceId(),
                financeAttempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(Map.of("finance", "approved"), List.of("ok"), Map.of())
        ));

        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId()))
                .filteredOn(nodeRun -> nodeRun.nodeKey().equals("join_reviews"))
                .singleElement()
                .satisfies(nodeRun -> {
                    assertThat(nodeRun.status()).isEqualTo(WorkflowNodeRunStatus.SUCCEEDED);
                    assertThat(nodeRun.outputRefs())
                            .containsEntry("joinMode", "N_OF")
                            .containsEntry("requiredArrivals", 2)
                            .containsEntry("arrivedEdges", List.of("finance_to_join", "legal_to_join"));
                });
        assertThat(instanceRepository.findById(2L, instance.instanceId()).orElseThrow().status())
                .isEqualTo(WorkflowInstanceStatus.ACTIVE);
    }

    @Test
    void loopActivatesBodyUntilConditionSelectsDone() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithLoop(2)));
        AtomicReference<List<String>> firstLoopPorts = new AtomicReference<>();
        AtomicReference<Map<String, Object>> firstLoopInputRefs = new AtomicReference<>();
        GraphWorkflowEngine engine = graphEngineWithCondition((nodeKey, inputRefs, ports) -> {
            if (!nodeKey.equals("repeat_loop")) {
                return ports;
            }
            firstLoopPorts.compareAndSet(null, ports);
            firstLoopInputRefs.compareAndSet(null, inputRefs);
            int count = ((Number) inputRefs.getOrDefault("count", 0)).intValue();
            return count < 2 ? List.of("body") : List.of("done");
        });

        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(
                1L,
                2L,
                "repeat_review",
                Map.of("count", 0)
        ));

        assertThat(graphRepository.findReadyNodeRuns(2L, instance.instanceId()))
                .singleElement()
                .satisfies(nodeRun -> {
                    assertThat(nodeRun.nodeKey()).isEqualTo("repeat_task");
                    assertThat(nodeRun.iterationNo()).isEqualTo(1);
                });

        WorkflowNodeAttempt firstAttempt = graphRepository.createAttemptForReadyNode(
                2L,
                instance.instanceId(),
                "repeat_task"
        );
        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(
                2L,
                instance.instanceId(),
                firstAttempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(Map.of("count", 1), List.of("ok"), Map.of())
        ));

        assertThat(graphRepository.findReadyNodeRuns(2L, instance.instanceId()))
                .singleElement()
                .satisfies(nodeRun -> {
                    assertThat(nodeRun.nodeKey()).isEqualTo("repeat_task");
                    assertThat(nodeRun.iterationNo()).isEqualTo(2);
                });

        WorkflowNodeAttempt secondAttempt = graphRepository.createAttemptForReadyNode(
                2L,
                instance.instanceId(),
                "repeat_task"
        );
        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(
                2L,
                instance.instanceId(),
                secondAttempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(Map.of("count", 2), List.of("ok"), Map.of())
        ));

        assertThat(instanceRepository.findById(2L, instance.instanceId()).orElseThrow().status())
                .isEqualTo(WorkflowInstanceStatus.COMPLETED);
        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId()))
                .filteredOn(nodeRun -> nodeRun.nodeKey().equals("repeat_loop"))
                .extracting(WorkflowNodeRun::iterationNo)
                .containsExactly(0, 1, 2);
        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId()))
                .filteredOn(nodeRun -> nodeRun.nodeKey().equals("repeat_task"))
                .extracting(WorkflowNodeRun::iterationNo)
                .containsExactly(1, 2);
        assertThat(firstLoopPorts.get()).containsExactly("body", "done");
        assertThat(firstLoopInputRefs.get()).containsEntry("count", java.math.BigDecimal.ZERO);
    }

    @Test
    void nestedLoopsUseIterationPathToIsolateInnerAndOuterScopes() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithNestedLoops()));
        GraphWorkflowEngine engine = graphEngineWithCondition((nodeKey, inputRefs, ports) -> {
            if (nodeKey.equals("outer_loop")) {
                int outerCount = ((Number) inputRefs.getOrDefault("outerCount", 0)).intValue();
                return outerCount < 2 ? List.of("body") : List.of("done");
            }
            if (nodeKey.equals("inner_loop")) {
                int innerCount = ((Number) inputRefs.getOrDefault("innerCount", 0)).intValue();
                return innerCount < 2 ? List.of("body") : List.of("done");
            }
            return ports;
        });

        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(
                1L,
                2L,
                "nested_repeat_review",
                Map.of("outerCount", 0)
        ));

        WorkflowNodeRun firstResetRun = graphRepository.findReadyNodeRuns(2L, instance.instanceId()).getFirst();
        assertThat(firstResetRun.nodeKey()).isEqualTo("reset_inner");
        assertThat(firstResetRun.iterationNo()).isEqualTo(1);
        assertThat(firstResetRun.iterationPath()).isEqualTo("outer_loop/1");
        acceptReadyNode("reset_inner", Map.of("outerCount", 0, "innerCount", 0));
        acceptReadyNode("inner_task", Map.of("outerCount", 0, "innerCount", 1));
        acceptReadyNode("inner_task", Map.of("outerCount", 0, "innerCount", 2));
        acceptReadyNode("outer_task", Map.of("outerCount", 1));

        WorkflowNodeRun secondResetRun = graphRepository.findReadyNodeRuns(2L, instance.instanceId()).getFirst();
        assertThat(secondResetRun.nodeKey()).isEqualTo("reset_inner");
        assertThat(secondResetRun.iterationNo()).isEqualTo(2);
        assertThat(secondResetRun.iterationPath()).isEqualTo("outer_loop/2");
        acceptReadyNode("reset_inner", Map.of("outerCount", 1, "innerCount", 1));
        acceptReadyNode("inner_task", Map.of("outerCount", 1, "innerCount", 2));
        acceptReadyNode("outer_task", Map.of("outerCount", 2));

        assertThat(instanceRepository.findById(2L, instance.instanceId()).orElseThrow().status())
                .isEqualTo(WorkflowInstanceStatus.COMPLETED);
        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId()))
                .filteredOn(nodeRun -> nodeRun.nodeKey().equals("reset_inner"))
                .extracting(WorkflowNodeRun::iterationPath)
                .containsExactly("outer_loop/1", "outer_loop/2");
        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId()))
                .filteredOn(nodeRun -> nodeRun.nodeKey().equals("inner_task"))
                .extracting(WorkflowNodeRun::iterationPath)
                .containsExactly(
                        "outer_loop/1/inner_loop/1",
                        "outer_loop/1/inner_loop/2",
                        "outer_loop/2/inner_loop/1"
                );
        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId()))
                .filteredOn(nodeRun -> nodeRun.nodeKey().equals("outer_loop"))
                .extracting(WorkflowNodeRun::iterationPath)
                .containsExactly("root", "outer_loop/1", "outer_loop/2");
    }

    @Test
    void loopCollectOutputStrategyPublishesOrderedIterationOutputsOnDone() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithLoop(Map.of(
                "maxIterations",
                2,
                "outputStrategy",
                "COLLECT"
        ))));
        GraphWorkflowEngine engine = graphEngineWithCondition((nodeKey, inputRefs, ports) -> {
            if (!nodeKey.equals("repeat_loop")) {
                return ports;
            }
            int count = ((Number) inputRefs.getOrDefault("count", 0)).intValue();
            return count < 2 ? List.of("body") : List.of("done");
        });
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(
                1L,
                2L,
                "repeat_review",
                Map.of("count", 0)
        ));
        WorkflowNodeAttempt firstAttempt = graphRepository.createAttemptForReadyNode(
                2L,
                instance.instanceId(),
                "repeat_task"
        );
        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(
                2L,
                instance.instanceId(),
                firstAttempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(Map.of("count", 1), List.of("ok"), Map.of())
        ));
        WorkflowNodeAttempt secondAttempt = graphRepository.createAttemptForReadyNode(
                2L,
                instance.instanceId(),
                "repeat_task"
        );
        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(
                2L,
                instance.instanceId(),
                secondAttempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(Map.of("count", 2), List.of("ok"), Map.of())
        ));

        WorkflowNodeRun endRun = graphRepository.findNodeRuns(2L, instance.instanceId()).stream()
                .filter(nodeRun -> nodeRun.nodeKey().equals("end"))
                .findFirst()
                .orElseThrow();

        assertThat(endRun.inputRefs())
                .containsEntry("loopOutputStrategy", "COLLECT")
                .containsEntry("loopNodeKey", "repeat_loop");
        assertThat(endRun.inputRefs().get("iterations")).isEqualTo(List.of(
                Map.of(
                        "iterationNo",
                        1,
                        "nodeOutputs",
                        List.of(Map.of("nodeKey", "repeat_task", "outputRefs", Map.of("count", 1)))
                ),
                Map.of(
                        "iterationNo",
                        2,
                        "nodeOutputs",
                        List.of(Map.of("nodeKey", "repeat_task", "outputRefs", Map.of("count", 2)))
                )
        ));
    }

    @Test
    void loopReduceOutputStrategyUsesRegisteredReducer() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithLoop(Map.of(
                "maxIterations",
                2,
                "outputStrategy",
                "REDUCE",
                "reducerKey",
                "count-iterations",
                "reducerConfig",
                Map.of("decisionKey", "approved")
        ))));
        WorkflowLoopReducerRegistry reducerRegistry = WorkflowLoopReducerRegistry.from(Map.of("count-iterations",
                TestWorkflowLoopReducers.declared("count-iterations", context -> {
                    assertThat(context.tenantId()).isEqualTo(2L);
                    assertThat(context.workflowInstanceId()).isEqualTo(8001L);
                    assertThat(context.loopNodeKey()).isEqualTo("repeat_loop");
                    assertThat(context.reducerKey()).isEqualTo("count-iterations");
                    assertThat(context.reducerConfig()).containsEntry("decisionKey", "approved");
                    assertThat(context.iterations())
                            .extracting(WorkflowLoopIterationOutput::iterationNo)
                            .containsExactly(1, 2);
                    assertThat(context.iterations().getFirst().nodeOutputs())
                            .containsEntry("repeat_task", Map.of("count", 1, "approved", true));
                    assertThat(context.iterations().getLast().nodeOutputs())
                            .containsEntry("repeat_task", Map.of("count", 2, "approved", true));
                    assertThat(context.reducedAt()).isEqualTo(clock.instant());
                    return Map.of("approvedCount", context.iterations().size());
                })));
        GraphWorkflowEngine engine = graphEngineWithConditionAndReducers((nodeKey, inputRefs, ports) -> {
            if (!nodeKey.equals("repeat_loop")) {
                return ports;
            }
            int count = ((Number) inputRefs.getOrDefault("count", 0)).intValue();
            return count < 2 ? List.of("body") : List.of("done");
        }, reducerRegistry);
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(
                1L,
                2L,
                "repeat_review",
                Map.of("count", 0)
        ));
        WorkflowNodeAttempt firstAttempt = graphRepository.createAttemptForReadyNode(
                2L,
                instance.instanceId(),
                "repeat_task"
        );
        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(
                2L,
                instance.instanceId(),
                firstAttempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(
                        Map.of("count", 1, "approved", true),
                        List.of("ok"),
                        Map.of()
                )
        ));
        WorkflowNodeAttempt secondAttempt = graphRepository.createAttemptForReadyNode(
                2L,
                instance.instanceId(),
                "repeat_task"
        );
        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(
                2L,
                instance.instanceId(),
                secondAttempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(
                        Map.of("count", 2, "approved", true),
                        List.of("ok"),
                        Map.of()
                )
        ));

        WorkflowNodeRun endRun = graphRepository.findNodeRuns(2L, instance.instanceId()).stream()
                .filter(nodeRun -> nodeRun.nodeKey().equals("end"))
                .findFirst()
                .orElseThrow();
        assertThat(endRun.inputRefs())
                .containsEntry("loopOutputStrategy", "REDUCE")
                .containsEntry("loopNodeKey", "repeat_loop")
                .containsEntry("reducerKey", "count-iterations")
                .containsEntry("iterationCount", 2)
                .containsEntry("reducedAt", clock.instant().toString())
                .containsEntry("approvedCount", 2);
    }

    @Test
    void loopRejectsBodyTransitionAfterMaxIterations() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithLoop(1)));
        GraphWorkflowEngine engine = graphEngineWithCondition((nodeKey, inputRefs, ports) -> {
            if (!nodeKey.equals("repeat_loop")) {
                return ports;
            }
            return List.of("body");
        });
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(
                1L,
                2L,
                "repeat_review",
                Map.of("count", 0)
        ));
        WorkflowNodeAttempt attempt = graphRepository.createAttemptForReadyNode(
                2L,
                instance.instanceId(),
                "repeat_task"
        );

        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(
                2L,
                instance.instanceId(),
                attempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(Map.of("count", 1), List.of("ok"), Map.of())
        ));
        assertThat(graphRepository.findNodeRuns(2L, 8001L)).anySatisfy(run -> {
            assertThat(run.status()).isEqualTo(WorkflowNodeRunStatus.FAILED);
            assertThat(run.error()).containsEntry("errorCode", "WORKFLOW_LOOP_BUDGET_EXCEEDED");
        });
        assertThat(engine.nextExecutionAt(1L, 2L, 8001L)).isEmpty();
    }

    @Test
    void loopRejectsBodyTransitionAfterMaxNodeExecutions() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithLoop(Map.of(
                "maxIterations",
                10,
                "maxNodeExecutions",
                2
        ))));
        GraphWorkflowEngine engine = graphEngineWithCondition((nodeKey, inputRefs, ports) -> {
            if (!nodeKey.equals("repeat_loop")) {
                return ports;
            }
            return List.of("body");
        });
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(
                1L,
                2L,
                "repeat_review",
                Map.of("count", 0)
        ));
        WorkflowNodeAttempt attempt = graphRepository.createAttemptForReadyNode(
                2L,
                instance.instanceId(),
                "repeat_task"
        );

        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(
                2L,
                instance.instanceId(),
                attempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(Map.of("count", 1), List.of("ok"), Map.of())
        ));
        assertThat(graphRepository.findNodeRuns(2L, 8001L)).anySatisfy(run -> {
            assertThat(run.status()).isEqualTo(WorkflowNodeRunStatus.FAILED);
            assertThat(run.error()).containsEntry("errorCode", "WORKFLOW_LOOP_BUDGET_EXCEEDED");
        });
        assertThat(engine.nextExecutionAt(1L, 2L, 8001L)).isEmpty();
    }

    @Test
    void loopMaxNodeExecutionsDoesNotPersistNodeRunBeyondLimit() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithLoop(Map.of(
                "maxIterations",
                10,
                "maxNodeExecutions",
                3
        ))));
        GraphWorkflowEngine engine = graphEngineWithCondition((nodeKey, inputRefs, ports) -> {
            if (!nodeKey.equals("repeat_loop")) {
                return ports;
            }
            return List.of("body");
        });
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(
                1L,
                2L,
                "repeat_review",
                Map.of("count", 0)
        ));
        WorkflowNodeAttempt firstAttempt = graphRepository.createAttemptForReadyNode(
                2L,
                instance.instanceId(),
                "repeat_task"
        );
        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(
                2L,
                instance.instanceId(),
                firstAttempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(Map.of("count", 1), List.of("ok"), Map.of())
        ));
        WorkflowNodeAttempt secondAttempt = graphRepository.createAttemptForReadyNode(
                2L,
                instance.instanceId(),
                "repeat_task"
        );

        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(
                2L,
                instance.instanceId(),
                secondAttempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(Map.of("count", 2), List.of("ok"), Map.of())
        ));
        assertThat(graphRepository.findNodeRuns(2L, 8001L)).anySatisfy(run -> {
            assertThat(run.status()).isEqualTo(WorkflowNodeRunStatus.FAILED);
            assertThat(run.error()).containsEntry("errorCode", "WORKFLOW_LOOP_BUDGET_EXCEEDED");
        });
        assertThat(engine.nextExecutionAt(1L, 2L, 8001L)).isEmpty();
        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId()))
                .filteredOn(nodeRun -> nodeRun.iterationNo() > 0)
                .filteredOn(nodeRun -> nodeRun.nodeKey().equals("repeat_loop")
                        || nodeRun.nodeKey().equals("repeat_task"))
                .hasSize(3);
    }

    @Test
    void loopMaxNodeExecutionsCountsSamePassForkBranches() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithLoopFork(Map.of(
                "maxIterations",
                10,
                "maxNodeExecutions",
                2
        ))));
        GraphWorkflowEngine engine = graphEngineWithCondition((nodeKey, inputRefs, ports) -> {
            if (!nodeKey.equals("repeat_loop")) {
                return ports;
            }
            return List.of("body");
        });

        engine.start(new StartGraphWorkflowCommand(
                1L,
                2L,
                "repeat_fork_review",
                Map.of("count", 0)
        ));
        assertThat(graphRepository.findNodeRuns(2L, 8001L)).anySatisfy(run -> {
            assertThat(run.status()).isEqualTo(WorkflowNodeRunStatus.FAILED);
            assertThat(run.error()).containsEntry("errorCode", "WORKFLOW_LOOP_BUDGET_EXCEEDED");
        });
        assertThat(engine.nextExecutionAt(1L, 2L, 8001L)).isEmpty();
        WorkflowInstance instance = instanceRepository.findById(2L, 8001L).orElseThrow();
        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId()))
                .filteredOn(nodeRun -> nodeRun.iterationNo() > 0)
                .filteredOn(nodeRun -> nodeRun.nodeKey().equals("repeat_loop")
                        || nodeRun.nodeKey().equals("fork_tasks")
                        || nodeRun.nodeKey().equals("branch_a")
                        || nodeRun.nodeKey().equals("branch_b"))
                .hasSize(2);
    }

    @Test
    void loopRejectsBodyTransitionAfterMaxElapsedTimeSeconds() {
        MutableClock mutableClock = new MutableClock(Instant.parse("2026-08-25T10:00:00Z"));
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithLoop(Map.of(
                "maxIterations",
                10,
                "maxElapsedTimeSeconds",
                30
        ))));
        GraphWorkflowEngine engine = graphEngineWithConditionAndClock((nodeKey, inputRefs, ports) -> {
            if (!nodeKey.equals("repeat_loop")) {
                return ports;
            }
            return List.of("body");
        }, mutableClock);
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(
                1L,
                2L,
                "repeat_review",
                Map.of("count", 0)
        ));
        mutableClock.advance(Duration.ofSeconds(31));
        WorkflowNodeAttempt attempt = graphRepository.createAttemptForReadyNode(
                2L,
                instance.instanceId(),
                "repeat_task"
        );

        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(
                2L,
                instance.instanceId(),
                attempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(Map.of("count", 1), List.of("ok"), Map.of())
        ));
        assertThat(graphRepository.findNodeRuns(2L, 8001L)).anySatisfy(run -> {
            assertThat(run.status()).isEqualTo(WorkflowNodeRunStatus.FAILED);
            assertThat(run.error()).containsEntry("errorCode", "WORKFLOW_LOOP_BUDGET_EXCEEDED");
        });
        assertThat(engine.nextExecutionAt(1L, 2L, 8001L)).isEmpty();
    }

    @Test
    void compiledConditionRejectsNonJsonCyclicInputInsteadOfInvokingLegacyLogic() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithCondition()));
        Map<String, Object> cycle = new LinkedHashMap<>();
        cycle.put("self", cycle);
        GraphWorkflowEngine engine = graphEngineWithCondition((nodeKey, refs, ports) -> {
            throw new AssertionError("Invalid expression input must be rejected before evaluation");
        });
        assertThatThrownBy(() -> engine.start(new StartGraphWorkflowCommand(1L, 2L, "approval_flow", Map.of("cycle", cycle))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(graphRepository.findNodeRuns(2L, 8001L)).extracting(WorkflowNodeRun::nodeKey)
                .doesNotContain("approved_form", "rejected_form");
    }

    @Test
    void legacyFormSubmissionRetainsNestedRefsWithoutChangingDraftBehavior() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithStartFormEnd()));
        GraphWorkflowEngine engine = graphEngine();
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("note", null);
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(1L, 2L, "agent_onboarding", Map.of("nested", nested)));
        WorkflowNodeRun form = graphRepository.findReadyNodeRuns(2L, instance.instanceId()).getFirst();
        engine.saveFormDraft(new SaveGraphFormDraftCommand(2L, instance.instanceId(), form.id(),
                Map.of("companyName", "Draft"), "12", "SYS_USER", "1001"));
        GraphWorkflowFormView view = engine.getForm(new GetGraphFormCommand(2L, instance.instanceId(), form.id()));
        assertThat(view.inputRefs().get("nested")).isEqualTo(nested);
        assertThat(view.draftPayload()).containsEntry("companyName", "Draft");
        assertThat(view.formConfig()).containsEntry("formCode", "company_profile");
        WorkflowNodeRun before = graphRepository.findNodeRunForUpdate(2L, form.id()).orElseThrow();
        Map<String, Object> invalid = new LinkedHashMap<>();
        invalid.put("note", new Object());
        assertThatThrownBy(() -> engine.submitForm(new SubmitGraphFormCommand(2L, instance.instanceId(), form.id(), invalid, List.of("ok"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(graphRepository.findNodeRunForUpdate(2L, form.id()).orElseThrow()).isSameAs(before);
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("summary", nested);
        engine.submitForm(new SubmitGraphFormCommand(2L, instance.instanceId(), form.id(), output, List.of("ok")));
        output.put("late", true);
        WorkflowNodeRun saved = graphRepository.findNodeRunForUpdate(2L, form.id()).orElseThrow();
        assertThat(saved.status()).isEqualTo(WorkflowNodeRunStatus.SUCCEEDED);
        assertThat(saved.inputRefs().get("nested")).isEqualTo(nested);
        assertThat(saved.outputRefs()).containsOnlyKeys("summary");
        assertThat(saved.outputRefs().get("summary")).isEqualTo(nested);
        assertThat(saved.draftPayload()).isEmpty();
        assertThat(saved.draftClientRevision()).isNull();
        assertThat(graphRepository.findTokens(2L, instance.instanceId())).filteredOn(token -> "end".equals(token.targetNodeKey()))
                .singleElement().satisfies(token -> assertThat(token.payloadRefs().get("summary")).isEqualTo(nested));
        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId())).filteredOn(run -> run.nodeKey().equals("end"))
                .singleElement().satisfies(run -> assertThat(run.inputRefs().get("summary")).isEqualTo(nested));
        assertThat(instanceRepository.findById(2L, instance.instanceId()).orElseThrow().status()).isEqualTo(WorkflowInstanceStatus.COMPLETED);
    }

    @Test
    void declaredReducerReceivesIterationRefsAndKeepsRuntimeMetadata() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithLoop(Map.of("maxIterations", 2, "outputStrategy", "REDUCE", "reducerKey", "count-iterations"))));
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("note", null);
        WorkflowLoopReducerRegistry reducers = WorkflowLoopReducerRegistry.from(Map.of("count-iterations",
                TestWorkflowLoopReducers.declared("count-iterations", context -> {
            assertThat(context.iterations()).extracting(WorkflowLoopIterationOutput::iterationNo).containsExactly(1, 2);
            assertThat(context.iterations()).allSatisfy(iteration -> {
                assertThat(iteration.nodeOutputs().get("repeat_task").get("nested")).isEqualTo(nested);
                assertThatThrownBy(() -> iteration.nodeOutputs().get("repeat_task").put("blocked", true))
                        .isInstanceOf(UnsupportedOperationException.class);
            });
            return Map.of("summary", nested, "loopOutputStrategy", "wrong", "loopNodeKey", "wrong",
                    "reducerKey", "wrong", "iterationCount", -1, "reducedAt", "wrong");
        })));
        GraphWorkflowEngine engine = graphEngineWithConditionAndReducers((nodeKey, refs, ports) ->
                ((Number) refs.getOrDefault("count", 0)).intValue() < 2 ? List.of("body") : List.of("done"), reducers);
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(1L, 2L, "repeat_review", Map.of("count", 0)));
        for (int count = 1; count <= 2; count++) {
            WorkflowNodeAttempt attempt = graphRepository.createAttemptForReadyNode(2L, instance.instanceId(), "repeat_task");
            engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(2L, instance.instanceId(), attempt.id(),
                    new WorkflowNodeExecutionResult.Succeeded(Map.of("count", count, "nested", nested), List.of("ok"), Map.of())));
        }
        WorkflowNodeRun end = graphRepository.findNodeRuns(2L, instance.instanceId()).stream()
                .filter(run -> run.nodeKey().equals("end")).findFirst().orElseThrow();
        assertThat(end.inputRefs()).containsEntry("loopOutputStrategy", "REDUCE").containsEntry("loopNodeKey", "repeat_loop")
                .containsEntry("reducerKey", "count-iterations").containsEntry("iterationCount", 2)
                .containsEntry("reducedAt", clock.instant().toString());
        assertThat(end.inputRefs().get("summary")).isEqualTo(nested);
        // LOOP tokens retain the source carry, while the done target receives the aggregate.
        assertThat(graphRepository.findTokens(2L, instance.instanceId())).filteredOn(token -> "end".equals(token.targetNodeKey()))
                .singleElement().satisfies(token -> {
                    assertThat(token.payloadRefs()).containsEntry("count", 2).doesNotContainKey("summary");
                    assertThat(token.payloadRefs().get("nested")).isEqualTo(nested);
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"null-map", "root-null", "overwritten-null"})
    void reducerRequiresObjectButPermitsNullableValues(String invalidKind) {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(publishedGraphTemplateWithLoop(Map.of("maxIterations", 1, "outputStrategy", "REDUCE", "reducerKey", "count-iterations"))));
        WorkflowLoopReducerRegistry reducers = WorkflowLoopReducerRegistry.from(Map.of("count-iterations",
                TestWorkflowLoopReducers.declared("count-iterations", context -> {
            if (invalidKind.equals("null-map")) {
                return null;
            }
            Map<String, Object> invalid = new LinkedHashMap<>();
            invalid.put(invalidKind.equals("overwritten-null") ? "loopOutputStrategy" : "note", null);
            return invalid;
        })));
        GraphWorkflowEngine engine = graphEngineWithConditionAndReducers((nodeKey, refs, ports) ->
                ((Number) refs.getOrDefault("count", 0)).intValue() == 0 ? List.of("body") : List.of("done"), reducers);
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(1L, 2L, "repeat_review", Map.of("count", 0)));
        WorkflowNodeAttempt attempt = graphRepository.createAttemptForReadyNode(2L, instance.instanceId(), "repeat_task");
        var command = new AcceptWorkflowAttemptResultCommand(2L, instance.instanceId(), attempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(Map.of("count", 1), List.of("ok"), Map.of()));
        if (invalidKind.equals("null-map")) {
            assertThatThrownBy(() -> engine.acceptAttemptResult(command)).isInstanceOf(NullPointerException.class);
            assertThat(graphRepository.findNodeRuns(2L, instance.instanceId())).extracting(WorkflowNodeRun::nodeKey).doesNotContain("end");
        } else {
            engine.acceptAttemptResult(command);
            assertThat(graphRepository.findNodeRuns(2L, instance.instanceId())).filteredOn(run -> run.nodeKey().equals("end"))
                    .singleElement().satisfies(run -> {
                        assertThat(run.inputRefs()).containsEntry("loopOutputStrategy", "REDUCE");
                        if (invalidKind.equals("root-null")) { assertThat(run.inputRefs()).containsEntry("note", null); }
                    });
        }

    }

    private GraphWorkflowEngine graphEngine() {
        return graphEngineWithCondition((nodeKey, inputRefs, ports) -> ports);
    }

    private GraphWorkflowEngine graphEngineWithCondition(TestWorkflowPortSelector conditionEvaluator) {
        return graphEngineWithConditionAndClock(conditionEvaluator, clock);
    }

    private GraphWorkflowEngine graphEngineWithConditionAndClock(TestWorkflowPortSelector conditionEvaluator, Clock graphClock) {
        return graphEngineWithConditionClockAndReducers(conditionEvaluator, graphClock, WorkflowLoopReducerRegistry.empty());
    }

    private GraphWorkflowEngine graphEngineWithConditionAndReducers(
            TestWorkflowPortSelector conditionEvaluator,
            WorkflowLoopReducerRegistry reducerRegistry
    ) {
        return graphEngineWithConditionClockAndReducers(conditionEvaluator, clock, reducerRegistry);
    }

    private GraphWorkflowEngine graphEngineWithConditionClockAndReducers(
            TestWorkflowPortSelector conditionEvaluator,
            Clock graphClock,
            WorkflowLoopReducerRegistry reducerRegistry
    ) {
        var compiler = new WorkflowGraphCompiler(reducerRegistry);
        return new GraphWorkflowEngine(templateRepository,
                instanceRepository,
                graphRepository,
                io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver.empty(),
                io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver.staticSnapshot(),
                io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier.noop(),
                reducerRegistry,
                idSequence::incrementAndGet,
                graphClock,
                new WorkflowPublishedReleaseLoader(templateRepository,
                WorkflowPublishedReleaseFixtures.CODEC,
                WorkflowPublishedReleaseFixtures.HASHER),
                io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct(),
                WorkflowNativeRuntimeTestSupport.evaluator(templateRepository, conditionEvaluator));
    }

    private WorkflowTemplate publishedGraphTemplateWithStartFormEnd() {
        return graphTemplate(
                "agent_onboarding",
                List.of(
                        node("start", WorkflowNodeType.START, 10),
                        node(
                                "profile_form",
                                WorkflowNodeType.FORM,
                                20,
                                Map.of("form", Map.of("formCode", "company_profile", "schemaVersion", 1)),
                                Map.of("actions", List.of("save_draft", "submit"))
                        ),
                        node("end", WorkflowNodeType.END, 30)
                ),
                List.of(
                        edge("start_to_profile", "start", "ok", "profile_form"),
                        edge("profile_to_end", "profile_form", "ok", "end")
                )
        );
    }

    private WorkflowTemplate publishedGraphTemplateWithStartSuccessPort() {
        return graphTemplate(
                "designer_success_flow",
                List.of(
                        node("start", WorkflowNodeType.START, 10),
                        node(
                                "profile_form",
                                WorkflowNodeType.FORM,
                                20,
                                Map.of("form", Map.of("formCode", "company_profile", "schemaVersion", 1)),
                                Map.of("actions", List.of("save_draft", "submit"))
                        ),
                        node("end", WorkflowNodeType.END, 30)
                ),
                List.of(
                        edge("start_to_profile", "start", "success", "profile_form"),
                        edge("profile_to_end", "profile_form", "success", "end")
                )
        );
    }

    private WorkflowTemplate publishedGraphTemplateWithCondition() {
        return graphTemplate(
                "approval_flow",
                List.of(
                        node("start", WorkflowNodeType.START, 10),
                        node("approval_decision", WorkflowNodeType.CONDITION, 20),
                        node("approved_form", WorkflowNodeType.FORM, 30),
                        node("rejected_form", WorkflowNodeType.FORM, 40),
                        node("approved_end", WorkflowNodeType.END, 50),
                        node("rejected_end", WorkflowNodeType.END, 60)
                ),
                List.of(
                        edge("start_to_decision", "start", "ok", "approval_decision"),
                        edge("decision_to_approved", "approval_decision", "approved", "approved_form"),
                        edge("decision_to_rejected", "approval_decision", "rejected", "rejected_form"),
                        edge("approved_to_end", "approved_form", "ok", "approved_end"),
                        edge("rejected_to_end", "rejected_form", "ok", "rejected_end")
                )
        );
    }

    private WorkflowTemplate publishedGraphTemplateWithForkJoin() {
        return publishedGraphTemplateWithForkJoin(Map.of());
    }

    private WorkflowTemplate publishedGraphTemplateWithForkJoin(Map<String, Object> joinConfig) {
        return graphTemplate(
                "parallel_review",
                List.of(
                        node("start", WorkflowNodeType.START, 10),
                        node("fork_reviews", WorkflowNodeType.FORK, 20),
                        node("legal_review", WorkflowNodeType.TOOL, 30),
                        node("finance_review", WorkflowNodeType.TOOL, 40),
                        node("join_reviews", WorkflowNodeType.JOIN, 50, joinConfig),
                        node("end", WorkflowNodeType.END, 60)
                ),
                List.of(
                        edge("start_to_fork", "start", "ok", "fork_reviews"),
                        edge("fork_to_legal", "fork_reviews", "legal", "legal_review"),
                        edge("fork_to_finance", "fork_reviews", "finance", "finance_review"),
                        edge("legal_to_join", "legal_review", "ok", "join_reviews"),
                        edge("finance_to_join", "finance_review", "ok", "join_reviews"),
                        edge("join_to_end", "join_reviews", "ok", "end")
                )
        );
    }

    private WorkflowTemplate publishedGraphTemplateWithThreeBranchJoin(Map<String, Object> joinConfig) {
        return graphTemplate(
                "parallel_review",
                List.of(
                        node("start", WorkflowNodeType.START, 10),
                        node("fork_reviews", WorkflowNodeType.FORK, 20),
                        node("legal_review", WorkflowNodeType.TOOL, 30),
                        node("finance_review", WorkflowNodeType.TOOL, 40),
                        node("tax_review", WorkflowNodeType.TOOL, 50),
                        node("join_reviews", WorkflowNodeType.JOIN, 60, joinConfig),
                        node("end", WorkflowNodeType.END, 70)
                ),
                List.of(
                        edge("start_to_fork", "start", "ok", "fork_reviews"),
                        edge("fork_to_legal", "fork_reviews", "legal", "legal_review"),
                        edge("fork_to_finance", "fork_reviews", "finance", "finance_review"),
                        edge("fork_to_tax", "fork_reviews", "tax", "tax_review"),
                        edge("legal_to_join", "legal_review", "ok", "join_reviews"),
                        edge("finance_to_join", "finance_review", "ok", "join_reviews"),
                        edge("tax_to_join", "tax_review", "ok", "join_reviews"),
                        edge("join_to_end", "join_reviews", "ok", "end")
                )
        );
    }

    private WorkflowTemplate publishedGraphTemplateWithConditionalJoin(Map<String, Object> joinConfig) {
        return graphTemplate(
                "conditional_parallel_review",
                List.of(
                        node("start", WorkflowNodeType.START, 10),
                        node("route_review", WorkflowNodeType.CONDITION, 20),
                        node("legal_review", WorkflowNodeType.TOOL, 30),
                        node("finance_review", WorkflowNodeType.TOOL, 40),
                        node("join_reviews", WorkflowNodeType.JOIN, 50, joinConfig),
                        node("end", WorkflowNodeType.END, 60)
                ),
                List.of(
                        edge("start_to_route", "start", "ok", "route_review"),
                        edge("route_to_legal", "route_review", "legal", "legal_review"),
                        edge("route_to_finance", "route_review", "finance", "finance_review"),
                        edge("legal_to_join", "legal_review", "ok", "join_reviews"),
                        edge("finance_to_join", "finance_review", "ok", "join_reviews"),
                        edge("join_to_end", "join_reviews", "ok", "end")
                )
        );
    }

    private WorkflowTemplate publishedGraphTemplateWithLoop(int maxIterations) {
        return publishedGraphTemplateWithLoop(Map.of("maxIterations", maxIterations));
    }

    private WorkflowTemplate publishedGraphTemplateWithLoop(Map<String, Object> loopConfig) {
        return graphTemplate(
                "repeat_review",
                List.of(
                        node("start", WorkflowNodeType.START, 10),
                        node("repeat_loop", WorkflowNodeType.LOOP, 20, loopConfig),
                        node("repeat_task", WorkflowNodeType.TOOL, 30),
                        node("end", WorkflowNodeType.END, 40)
                ),
                List.of(
                        edge("start_to_loop", "start", "ok", "repeat_loop"),
                        edge("loop_to_task", "repeat_loop", "body", "repeat_task"),
                        edge("task_to_loop", "repeat_task", "ok", "repeat_loop"),
                        edge("loop_to_end", "repeat_loop", "done", "end")
                )
        );
    }

    private WorkflowTemplate publishedGraphTemplateWithLoopFork(Map<String, Object> loopConfig) {
        return graphTemplate(
                "repeat_fork_review",
                List.of(
                        node("start", WorkflowNodeType.START, 10),
                        node("repeat_loop", WorkflowNodeType.LOOP, 20, loopConfig),
                        node("fork_tasks", WorkflowNodeType.FORK, 30),
                        node("branch_a", WorkflowNodeType.TOOL, 40),
                        node("branch_b", WorkflowNodeType.TOOL, 50),
                        node("end", WorkflowNodeType.END, 60)
                ),
                List.of(
                        edge("start_to_loop", "start", "ok", "repeat_loop"),
                        edge("loop_to_fork", "repeat_loop", "body", "fork_tasks"),
                        edge("fork_to_branch_a", "fork_tasks", "a", "branch_a"),
                        edge("fork_to_branch_b", "fork_tasks", "b", "branch_b"),
                        edge("branch_a_to_loop", "branch_a", "ok", "repeat_loop"),
                        edge("branch_b_to_loop", "branch_b", "ok", "repeat_loop"),
                        edge("loop_to_end", "repeat_loop", "done", "end")
                )
        );
    }

    private WorkflowTemplate publishedGraphTemplateWithNestedLoops() {
        return graphTemplate(
                "nested_repeat_review",
                List.of(
                        node("start", WorkflowNodeType.START, 10),
                        node("outer_loop", WorkflowNodeType.LOOP, 20, Map.of("maxIterations", 2)),
                        node("reset_inner", WorkflowNodeType.TOOL, 30),
                        node("inner_loop", WorkflowNodeType.LOOP, 40, Map.of("maxIterations", 2)),
                        node("inner_task", WorkflowNodeType.TOOL, 50),
                        node("outer_task", WorkflowNodeType.TOOL, 60),
                        node("end", WorkflowNodeType.END, 70)
                ),
                List.of(
                        edge("start_to_outer", "start", "ok", "outer_loop"),
                        edge("outer_to_reset", "outer_loop", "body", "reset_inner"),
                        edge("reset_to_inner", "reset_inner", "ok", "inner_loop"),
                        edge("inner_to_task", "inner_loop", "body", "inner_task"),
                        edge("inner_task_to_inner", "inner_task", "ok", "inner_loop"),
                        edge("inner_to_outer_task", "inner_loop", "done", "outer_task"),
                        edge("outer_task_to_outer", "outer_task", "ok", "outer_loop"),
                        edge("outer_to_end", "outer_loop", "done", "end")
                )
        );
    }

    private void acceptReadyNode(String nodeKey, Map<String, Object> outputRefs) {
        WorkflowNodeAttempt attempt = graphRepository.createAttemptForReadyNode(2L, 8001L, nodeKey);
        graphEngineWithCondition((candidateNodeKey, inputRefs, ports) -> {
            if (candidateNodeKey.equals("outer_loop")) {
                int outerCount = ((Number) inputRefs.getOrDefault("outerCount", 0)).intValue();
                return outerCount < 2 ? List.of("body") : List.of("done");
            }
            if (candidateNodeKey.equals("inner_loop")) {
                int innerCount = ((Number) inputRefs.getOrDefault("innerCount", 0)).intValue();
                return innerCount < 2 ? List.of("body") : List.of("done");
            }
            return ports;
        }).acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(
                2L,
                8001L,
                attempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(outputRefs, List.of("ok"), Map.of())
        ));
    }

    private WorkflowTemplate graphTemplate(
            String flowCode,
            List<WorkflowNodeTemplate> nodes,
            List<WorkflowGraphEdge> edges
    ) {
        return WorkflowNativeRuntimeTestSupport.published(new WorkflowTemplate(null, 1L, 2L, flowCode, flowCode, WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.PUBLISHED, null, nodes, Map.of(), new WorkflowGraphDefinition(edges, Map.of(), Map.of()), Map.of(), null, null, Instant.parse("2026-08-25T09:00:00Z"), io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:GraphWorkflowEngineTest"), java.time.Instant.EPOCH)));
    }

    private WorkflowTemplate publishedSequentialTemplate() {
        return new WorkflowTemplate(null, 1L, 2L, "sequential_flow", "Sequential Flow", WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.PUBLISHED, null, List.of(
                        node("start", WorkflowNodeType.START, 10),
                        node("end", WorkflowNodeType.END, 20)
                ), Map.of(), WorkflowGraphDefinition.empty(), Map.of(), null, null, Instant.parse("2026-08-25T09:00:00Z"), io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:GraphWorkflowEngineTest"), java.time.Instant.EPOCH));
    }

    private WorkflowNodeTemplate node(String nodeKey, WorkflowNodeType nodeType, int sortNo) {
        return node(nodeKey, nodeType, sortNo, Map.of());
    }

    private WorkflowNodeTemplate node(
            String nodeKey,
            WorkflowNodeType nodeType,
            int sortNo,
            Map<String, Object> config
    ) {
        return node(nodeKey, nodeType, sortNo, config, Map.of());
    }

    private WorkflowNodeTemplate node(
            String nodeKey,
            WorkflowNodeType nodeType,
            int sortNo,
            Map<String, Object> config,
            Map<String, Object> actionSchema
    ) {
        return new WorkflowNodeTemplate(
                nodeKey,
                nodeKey,
                nodeType,
                WorkflowOwnerType.PLATFORM,
                nodeKey,
                sortNo,
                true,
                Map.of(),
                actionSchema,
                config,
                Map.of()
        );
    }

    private WorkflowGraphEdge edge(String edgeKey, String sourceNodeKey, String sourcePort, String targetNodeKey) {
        return new WorkflowGraphEdge(edgeKey, sourceNodeKey, sourcePort, targetNodeKey, Map.of());
    }

    private static final class MutableClock extends Clock {

        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return Clock.fixed(instant, zone);
        }

        @Override
        public Instant instant() {
            return instant;
        }

        private void advance(Duration duration) {
            instant = instant.plus(duration);
        }
    }
}
