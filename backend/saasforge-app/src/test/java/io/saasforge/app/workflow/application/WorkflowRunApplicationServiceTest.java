package io.saasforge.app.workflow.application;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.agent.application.security.AgentRunIdentitySnapshotFactory;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthority;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthorityRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import io.saasforge.workflow.adapter.registry.DefaultWorkflowFormHandlerRegistry;
import io.saasforge.workflow.core.BizRef;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstancePage;
import io.saasforge.workflow.core.WorkflowInstancePageQuery;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.form.WorkflowFormAction;
import io.saasforge.workflow.core.form.WorkflowFormContext;
import io.saasforge.workflow.core.form.WorkflowFormContract;
import io.saasforge.workflow.core.form.WorkflowFormDataValidator;
import io.saasforge.workflow.core.form.WorkflowFormField;
import io.saasforge.workflow.core.form.WorkflowFormFieldType;
import io.saasforge.workflow.core.form.WorkflowFormSaveResult;
import io.saasforge.workflow.core.form.WorkflowFormSchema;
import io.saasforge.workflow.core.form.WorkflowFormSchemaCodec;
import io.saasforge.workflow.core.form.WorkflowFormSchemaValidator;
import io.saasforge.workflow.core.form.WorkflowFormSensitivity;
import io.saasforge.workflow.core.form.WorkflowFormStorage;
import io.saasforge.workflow.core.graph.WorkflowGraphCompiler;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.runtime.ExecuteReadyGraphNodesCommand;
import io.saasforge.workflow.core.runtime.GraphWorkflowEngine;
import io.saasforge.workflow.core.runtime.WorkflowApprovalDecision;
import io.saasforge.workflow.core.runtime.WorkflowApprovalPolicy;
import io.saasforge.workflow.core.runtime.WorkflowApprovalTask;
import io.saasforge.workflow.core.runtime.WorkflowApprovalTaskStatus;
import io.saasforge.workflow.core.runtime.WorkflowApprovalNodeExecutorResolver;
import io.saasforge.workflow.core.runtime.WorkflowBranchSnapshot;
import io.saasforge.workflow.core.runtime.WorkflowJoinSnapshot;
import io.saasforge.workflow.core.runtime.WorkflowJoinArrival;
import io.saasforge.workflow.core.runtime.WorkflowNodeAttempt;
import io.saasforge.workflow.core.runtime.WorkflowNodeAttemptStatus;
import io.saasforge.workflow.core.runtime.WorkflowNodeExecutionResult;
import io.saasforge.workflow.core.runtime.WorkflowNodeRun;
import io.saasforge.workflow.core.runtime.WorkflowNodeRunStatus;
import io.saasforge.workflow.core.runtime.WorkflowRunEvent;
import io.saasforge.workflow.core.runtime.WorkflowSignalService;
import io.saasforge.workflow.core.signal.WorkflowSignalMessage;
import io.saasforge.workflow.core.signal.WorkflowSignalSubscription;
import io.saasforge.workflow.core.runtime.WorkflowToken;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import io.saasforge.workflow.port.form.WorkflowFormHandler;
import io.saasforge.workflow.port.form.WorkflowFormHandlerRegistry;
import io.saasforge.workflow.port.graph.WorkflowGraphRunRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowRunApplicationServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-08-26T02:00:00Z"), ZoneOffset.UTC);

    @Test
    void graphFormCommandsRequireExplicitNonNegativeVersion() {
        for (Integer version : new Integer[] {null, -1}) {
            assertThatThrownBy(() -> new SaveWorkflowRunFormDraftCommand(securityContext(),
                    4L, 5L, Map.of(), "revision", version)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new SubmitWorkflowRunFormCommand(securityContext(),
                    4L, 5L, Map.of(), List.of("ok"), version)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new io.saasforge.app.workflow.web.WorkflowRunController.SaveWorkflowRunFormDraftRequest(
                    Map.of(), "revision", version)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new io.saasforge.app.workflow.web.WorkflowRunController.SubmitWorkflowRunFormRequest(
                    Map.of(), List.of("ok"), version)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void graphFormReadAndDraftAuthorizeWithBusinessHandler() {
        CapturingWorkflowFormHandler handler = new CapturingWorkflowFormHandler();
        TestWorkflowTemplateRepository templates = new TestWorkflowTemplateRepository();
        TestWorkflowInstanceRepository instances = new TestWorkflowInstanceRepository();
        TestWorkflowGraphRunRepository graphs = new TestWorkflowGraphRunRepository();
        templates.insert(graphTemplate());
        try (AnnotationConfigApplicationContext beans = applicationContext(templates, instances, graphs,
                handler, new CapturingWorkflowGraphExecutionScheduler())) {
            WorkflowRunApplicationService service = beans.getBean(WorkflowRunApplicationService.class);
            WorkflowInstance run = service.start(new StartWorkflowRunCommand(securityContext(),
                    "company_profile_flow", Map.of()));
            Long nodeId = graphs.findReadyNodeRuns(2L, run.instanceId()).getFirst().id();
            handler.initialFormData = Map.of("companyName", "Initial business value", "internalSecret", "hidden");
            var view = service.getForm(securityContext(), run.instanceId(), nodeId);
            assertThat(view.draftPayload()).containsEntry("companyName", "Initial business value")
                    .doesNotContainKey("internalSecret");
            assertThatThrownBy(() -> service.saveFormDraft(new SaveWorkflowRunFormDraftCommand(securityContext(),
                    run.instanceId(), nodeId, Map.of("unknownField", "bad"), "invalid-revision", view.versionNo())))
                    .isInstanceOf(io.saasforge.workflow.core.form.WorkflowFormException.class);
            service.saveFormDraft(new SaveWorkflowRunFormDraftCommand(securityContext(), run.instanceId(),
                    nodeId, Map.of("companyName", "Draft"), "revision-1", view.versionNo()));
            assertThat(handler.authorizedActions).contains(WorkflowFormAction.VIEW, WorkflowFormAction.SAVE_DRAFT);
            assertThatThrownBy(() -> service.saveFormDraft(new SaveWorkflowRunFormDraftCommand(securityContext(),
                    run.instanceId(), nodeId, Map.of("companyName", "stale"), "stale-revision", view.versionNo())))
                    .isInstanceOf(io.saasforge.error.ApplicationException.class);
            assertThatThrownBy(() -> service.submitForm(new SubmitWorkflowRunFormCommand(securityContext(),
                    run.instanceId(), nodeId, Map.of("companyName", "stale"), List.of("ok"), view.versionNo())))
                    .isInstanceOf(io.saasforge.error.ApplicationException.class)
                    .hasMessage("The workflow form changed; reload before saving");
            assertThat(handler.submittedData).isEmpty();
            assertThat(service.getForm(securityContext(), run.instanceId(), nodeId).draftPayload())
                    .containsEntry("companyName", "Draft");
        }
    }

    @Test
    void formConfiguredWithoutSubmitRejectsDirectSubmitBeforeBusinessSave() {
        var handler = new CapturingWorkflowFormHandler();
        var templates = new TestWorkflowTemplateRepository();
        var instances = new TestWorkflowInstanceRepository();
        var graphs = new TestWorkflowGraphRunRepository();
        templates.insert(graphTemplate(Map.of("actions", List.of("save_draft"))));
        try (var beans = applicationContext(templates, instances, graphs, handler, new CapturingWorkflowGraphExecutionScheduler())) {
            var service = beans.getBean(WorkflowRunApplicationService.class);
            var run = service.start(new StartWorkflowRunCommand(securityContext(), "company_profile_flow", Map.of()));
            Long nodeId = graphs.findReadyNodeRuns(2L, run.instanceId()).getFirst().id();
            assertThatThrownBy(() -> service.submitForm(new SubmitWorkflowRunFormCommand(securityContext(),
                    run.instanceId(), nodeId, Map.of("companyName", "Forbidden"), List.of("ok"), 0)))
                    .isInstanceOf(io.saasforge.error.ApplicationException.class);
            assertThat(handler.submittedData).isEmpty();
            assertThat(graphs.findNodeRunForUpdate(2L, nodeId).orElseThrow().status()).isEqualTo(WorkflowNodeRunStatus.READY);
        }
    }

    @ParameterizedTest
    @EnumSource(value = WorkflowFormAction.class, names = {"SAVE_DRAFT", "SUBMIT"})
    void missingFormActionsAllowAuthorizedViewAndRejectEveryWrite(WorkflowFormAction action) {
        var handler = new CapturingWorkflowFormHandler();
        var templates = new TestWorkflowTemplateRepository();
        var instances = new TestWorkflowInstanceRepository();
        var graphs = new TestWorkflowGraphRunRepository();
        templates.insert(graphTemplate(Map.of()));
        try (var beans = applicationContext(templates, instances, graphs, handler,
                new CapturingWorkflowGraphExecutionScheduler())) {
            var service = beans.getBean(WorkflowRunApplicationService.class);
            var run = service.start(new StartWorkflowRunCommand(securityContext(), "company_profile_flow", Map.of()));
            Long nodeId = graphs.findReadyNodeRuns(2L, run.instanceId()).getFirst().id();
            service.getForm(securityContext(), run.instanceId(), nodeId);
            assertThat(handler.authorizedActions).containsExactly(WorkflowFormAction.VIEW);

            assertThatThrownBy(() -> {
                if (action == WorkflowFormAction.SAVE_DRAFT) {
                    service.saveFormDraft(new SaveWorkflowRunFormDraftCommand(securityContext(),
                            run.instanceId(), nodeId, Map.of("companyName", "Forbidden"), "revision-forbidden", 0));
                } else {
                    service.submitForm(new SubmitWorkflowRunFormCommand(securityContext(),
                            run.instanceId(), nodeId, Map.of("companyName", "Forbidden"), List.of("ok"), 0));
                }
            }).isInstanceOf(io.saasforge.error.ApplicationException.class)
                    .hasMessage("The workflow form does not allow this action");
            assertThat(handler.authorizedActions).containsExactly(WorkflowFormAction.VIEW);
            assertThat(handler.submittedData).isEmpty();
            assertThat(graphs.findNodeRunForUpdate(2L, nodeId).orElseThrow().status())
                    .isEqualTo(WorkflowNodeRunStatus.READY);
        }
    }

    @Test
    void nodeDetailTokensMatchExactTargetActivationAcrossLoopIterations() {
        var graphs = new TestWorkflowGraphRunRepository();
        WorkflowNodeRun selected = new WorkflowNodeRun(9001L, 2L, 8001L, "profile_form", WorkflowNodeType.FORM,
                "profile_form:loop/1", 1, "loop/1", null, null, WorkflowNodeRunStatus.READY,
                Map.of(), Map.of(), List.of(), Map.of(), Map.of(), null, null, null,
                null, null, CLOCK.instant(), null, null, CLOCK.instant(), CLOCK.instant(), 0);
        graphs.insertNodeRun(selected);
        for (int iteration = 1; iteration <= 2; iteration++) {
            graphs.insertToken(new WorkflowToken(9100L + iteration, 2L, 8001L,
                    "token:600:enter:ok:profile_form:loop/" + iteration, 600L, "loop", "ok", "profile_form",
                    null, null, 0, "root", "CONSUMED", Map.of("iteration", iteration), CLOCK.instant(), CLOCK.instant()));
        }
        assertThat(graphs.findNodeTokens(2L, 8001L, selected, 100)).extracting(WorkflowToken::id).containsExactly(9101L);
    }

    @Test
    void startDeclaresRequiredReadCommittedWriteBoundaryWithoutSuspendingCallers() throws Exception {
        var attributes = new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource()
                .getTransactionAttribute(WorkflowRunApplicationService.class.getMethod("start", StartWorkflowRunCommand.class),
                        WorkflowRunApplicationService.class);
        assertThat(attributes).isNotNull();
        assertThat(attributes.getIsolationLevel()).isEqualTo(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
        assertThat(attributes.getPropagationBehavior()).isEqualTo(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRED);
        assertThat(attributes.isReadOnly()).isFalse();
    }

    @Test
    void submitGraphFormUsesRegisteredBusinessHandlerOutputRefs() {
        CapturingWorkflowFormHandler handler = new CapturingWorkflowFormHandler();
        CapturingWorkflowGraphExecutionScheduler scheduler = new CapturingWorkflowGraphExecutionScheduler();
        TestWorkflowTemplateRepository templateRepository = new TestWorkflowTemplateRepository();
        TestWorkflowInstanceRepository instanceRepository = new TestWorkflowInstanceRepository();
        TestWorkflowGraphRunRepository graphRepository = new TestWorkflowGraphRunRepository();
        templateRepository.insert(graphTemplate());

        try (AnnotationConfigApplicationContext context = applicationContext(
                templateRepository,
                instanceRepository,
                graphRepository,
                handler,
                scheduler
        )) {
            WorkflowRunApplicationService service = context.getBean(WorkflowRunApplicationService.class);
            WorkflowInstance run = service.start(new StartWorkflowRunCommand(
                    securityContext(),
                    "company_profile_flow",
                    Map.of("orderRef", "ORDER-1001")
            ));
            WorkflowNodeRun formRun = graphRepository.findReadyNodeRuns(2L, run.instanceId()).getFirst();

            service.submitForm(new SubmitWorkflowRunFormCommand(
                    securityContext(),
                    run.instanceId(),
                    formRun.id(),
                    Map.of("companyName", "Platform Console Limited"),
                    List.of("ok")
            , formRun.versionNo()));

            WorkflowNodeRun submitted = graphRepository.findNodeRunForUpdate(2L, formRun.id()).orElseThrow();
            assertThat(submitted.outputRefs())
                    .containsEntry("profileId", "PROFILE-1001")
                    .containsEntry("status", "SUBMITTED")
                    .containsEntry("bizRef", Map.of("bizType", "company_profile", "bizId", "PROFILE-1001"))
                    .doesNotContainKey("companyName");
            assertThat(handler.submittedData).isEqualTo(Map.of("companyName", "Platform Console Limited"));
            assertThat(handler.submittedContext.nodeRun().id()).isEqualTo(formRun.id());
            assertThat(handler.submittedContext.nodeRun().tenantId()).isEqualTo(run.tenantId());
            assertThat(handler.submittedContext.node().nodeRunId()).isEqualTo(formRun.id());
            assertThat(service.getForm(securityContext(), run.instanceId(), formRun.id()).draftPayload())
                    .containsEntry("companyName", "Platform Console Limited");
            assertThat(handler.submittedContext.securityContext().appId()).isEqualTo(1L);
            assertThat(handler.submittedContext.securityContext().tenantId()).isEqualTo(2L);
            assertThat(handler.submittedContext.securityContext().actor().actorType())
                    .isEqualTo(PrincipalType.SYS_USER);
            assertThat(handler.submittedContext.securityContext().actor().actorId()).isEqualTo(1001L);
            assertThat(handler.submittedContext.instance().instanceId()).isEqualTo(run.instanceId());
            assertThat(handler.submittedContext.node().nodeKey()).isEqualTo("profile_form");
            assertThat(handler.submittedContext.schema().formCode()).isEqualTo("company_profile");
            assertThat(scheduler.commands)
                    .extracting(ScheduleWorkflowGraphExecutionCommand::triggerReason)
                    .containsExactly("STARTED", "FORM_SUBMITTED");
            assertThat(scheduler.commands.getLast())
                    .satisfies(command -> {
                        assertThat(command.tenantId()).isEqualTo(2L);
                        assertThat(command.sourceAppId()).isEqualTo(1L);
                        assertThat(command.workflowInstanceId()).isEqualTo(run.instanceId());
                        assertThat(command.requestedByType()).isEqualTo(PrincipalType.SYS_USER);
                        assertThat(command.requestedById()).isEqualTo(1001L);
                    });
        }
    }

    @Test
    void startSchedulesReadyNodeExecutionUsingTrustedScopeAndRequester() {
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("note", null);
        CapturingWorkflowFormHandler handler = new CapturingWorkflowFormHandler();
        CapturingWorkflowGraphExecutionScheduler scheduler = new CapturingWorkflowGraphExecutionScheduler();
        TestWorkflowTemplateRepository templateRepository = new TestWorkflowTemplateRepository();
        TestWorkflowInstanceRepository instanceRepository = new TestWorkflowInstanceRepository();
        TestWorkflowGraphRunRepository graphRepository = new TestWorkflowGraphRunRepository();
        templateRepository.insert(graphTemplate());

        try (AnnotationConfigApplicationContext context = applicationContext(
                templateRepository,
                instanceRepository,
                graphRepository,
                handler,
                scheduler
        )) {
            WorkflowRunApplicationService service = context.getBean(WorkflowRunApplicationService.class);
            WorkflowInstance run = service.start(new StartWorkflowRunCommand(
                    securityContext(),
                    "company_profile_flow",
                    Map.of("orderRef", "ORDER-1001", "nested", nested)
            ));

            assertThat(graphRepository.findReadyNodeRuns(2L, run.instanceId())).singleElement()
                    .satisfies(node -> assertThat(node.inputRefs().get("nested")).isEqualTo(nested));
            assertThat(graphRepository.findTokens(2L, run.instanceId())).singleElement()
                    .satisfies(token -> assertThat(token.payloadRefs().get("nested")).isEqualTo(nested));

            CapturingWorkflowRunExecutionAuthorityRepository authorities = context.getBean(
                    CapturingWorkflowRunExecutionAuthorityRepository.class
            );
            assertThat(authorities.find(2L, 1L, run.instanceId()))
                    .get()
                    .satisfies(authority -> {
                        assertThat(authority.identitySnapshot().principalType()).isEqualTo(PrincipalType.SYS_USER);
                        assertThat(authority.identitySnapshot().principalId()).isEqualTo(1001L);
                        assertThat(authority.identitySnapshot().sessionId()).isEqualTo(4001L);
                        assertThat(authority.identitySnapshot().traceId()).isEqualTo("trace-workflow-run");
                    });
            assertThat(scheduler.authorityPresentWhenScheduled).isTrue();

            assertThat(scheduler.commands)
                    .singleElement()
                    .satisfies(command -> {
                        assertThat(command.tenantId()).isEqualTo(2L);
                        assertThat(command.sourceAppId()).isEqualTo(1L);
                        assertThat(command.workflowInstanceId()).isEqualTo(run.instanceId());
                        assertThat(command.triggerReason()).isEqualTo("STARTED");
                        assertThat(command.triggerKey()).isEqualTo("start:" + run.instanceId() + ":0");
                        assertThat(command.requestedByType()).isEqualTo(PrincipalType.SYS_USER);
                        assertThat(command.requestedById()).isEqualTo(1001L);
                    });
        }
    }

    @Test
    void acceptingAttemptResultSchedulesReadyNodeExecutionUsingRunScope() {
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("note", null);
        CapturingWorkflowFormHandler handler = new CapturingWorkflowFormHandler();
        CapturingWorkflowGraphExecutionScheduler scheduler = new CapturingWorkflowGraphExecutionScheduler();
        TestWorkflowTemplateRepository templateRepository = new TestWorkflowTemplateRepository();
        TestWorkflowInstanceRepository instanceRepository = new TestWorkflowInstanceRepository();
        TestWorkflowGraphRunRepository graphRepository = new TestWorkflowGraphRunRepository();
        templateRepository.insert(toolTemplate());

        try (AnnotationConfigApplicationContext context = applicationContext(
                templateRepository,
                instanceRepository,
                graphRepository,
                handler,
                scheduler
        )) {
            WorkflowRunApplicationService service = context.getBean(WorkflowRunApplicationService.class);
            WorkflowInstance run = service.start(new StartWorkflowRunCommand(
                    securityContext(),
                    "tool_flow",
                    Map.of("sourceRef", "input:1001")
            ));
            WorkflowNodeAttempt attempt = graphRepository.createAttemptForReadyNode(2L, run.instanceId(), "fetch_data");

            service.acceptAttemptResult(new AcceptWorkflowRunAttemptResultCommand(
                    securityContext(),
                    run.instanceId(),
                    attempt.id(),
                    new WorkflowNodeExecutionResult.Succeeded(
                            Map.of("artifactRef", "file:1001", "nested", nested),
                            List.of("ok"),
                            Map.of("tokens", 128)
                    )
            ));

            assertThat(graphRepository.findAttemptForUpdate(2L, attempt.id()).orElseThrow().result().get("nested")).isEqualTo(nested);
            assertThat(graphRepository.findAttemptForUpdate(2L, attempt.id()).orElseThrow().result()).doesNotContainKey("outputRefs");
            assertThat(graphRepository.findNodeRunForUpdate(2L, attempt.nodeRunId()).orElseThrow().outputRefs().get("nested")).isEqualTo(nested);
            assertThat(graphRepository.findReadyNodeRuns(2L, run.instanceId())).singleElement()
                    .satisfies(node -> assertThat(node.inputRefs().get("nested")).isEqualTo(nested));
            assertThat(graphRepository.findTokens(2L, run.instanceId())).filteredOn(token -> "normalize_data".equals(token.targetNodeKey()))
                    .singleElement().satisfies(token -> assertThat(token.payloadRefs().get("nested")).isEqualTo(nested));
            assertThat(scheduler.commands)
                    .extracting(ScheduleWorkflowGraphExecutionCommand::triggerReason)
                    .containsExactly("STARTED", "ATTEMPT_RESULT_ACCEPTED");
            assertThat(scheduler.commands.getLast())
                    .satisfies(command -> {
                        assertThat(command.tenantId()).isEqualTo(2L);
                        assertThat(command.sourceAppId()).isEqualTo(1L);
                        assertThat(command.workflowInstanceId()).isEqualTo(run.instanceId());
                        assertThat(command.triggerKey()).isEqualTo("attempt:" + attempt.id());
                        assertThat(command.requestedByType()).isEqualTo(PrincipalType.SYS_USER);
                        assertThat(command.requestedById()).isEqualTo(1001L);
                    });
        }
    }

    @Test
    void approvalDecisionUsesTrustedActorAndSchedulesGraphExecution() {
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("note", null);
        CapturingWorkflowFormHandler handler = new CapturingWorkflowFormHandler();
        CapturingWorkflowGraphExecutionScheduler scheduler = new CapturingWorkflowGraphExecutionScheduler();
        TestWorkflowTemplateRepository templateRepository = new TestWorkflowTemplateRepository();
        TestWorkflowInstanceRepository instanceRepository = new TestWorkflowInstanceRepository();
        TestWorkflowGraphRunRepository graphRepository = new TestWorkflowGraphRunRepository();
        templateRepository.insert(approvalTemplate());

        try (AnnotationConfigApplicationContext context = applicationContext(
                templateRepository,
                instanceRepository,
                graphRepository,
                handler,
                scheduler
        )) {
            WorkflowRunApplicationService service = context.getBean(WorkflowRunApplicationService.class);
            WorkflowInstance run = service.start(new StartWorkflowRunCommand(
                    securityContext(),
                    "approval_flow",
                    Map.of("orderRef", "ORDER-1001")
            ));
            GraphWorkflowEngine graphWorkflowEngine = context.getBean(GraphWorkflowEngine.class);
            graphWorkflowEngine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(2L, run.instanceId(), 5));
            WorkflowNodeRun approvalRun = graphRepository.findNodeRuns(2L, run.instanceId()).stream()
                    .filter(nodeRun -> nodeRun.nodeKey().equals("approval"))
                    .findFirst()
                    .orElseThrow();

            WorkflowRunRuntime beforeDecision = service.getRuntimeSummary(securityContext(), run.instanceId());
            assertThat(beforeDecision.allowedApprovalActions().values()).contains(List.of("approved", "rejected"));
            SecurityContext noncandidate = new SecurityContext(securityContext().tenantContext(), securityContext().appContext(),
                    new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1002L, "Other", "INTERNAL"), Set.of(),
                    Set.of("workflow:run:approval-decide"), securityContext().dataScopes(), "trace-other");
            assertThat(service.getRuntimeSummary(noncandidate, run.instanceId()).allowedApprovalActions().values())
                    .allMatch(List::isEmpty);

            SecurityContext reader = new SecurityContext(securityContext().tenantContext(), securityContext().appContext(),
                    securityContext().actor(), Set.of(), Set.of(), securityContext().dataScopes(), "trace-reader");
            assertThat(service.getRuntimeSummary(reader, run.instanceId()).allowedApprovalActions().values()).allMatch(List::isEmpty);
            assertThatThrownBy(() -> service.decideApproval(new DecideWorkflowRunApprovalCommand(reader, run.instanceId(),
                    approvalRun.id(), Map.of(), List.of("approved"), "forbidden"))).isInstanceOf(SecurityException.class);

            service.decideApproval(new DecideWorkflowRunApprovalCommand(
                    securityContext(),
                    run.instanceId(),
                    approvalRun.id(),
                    Map.of("decision", "APPROVE", "decidedById", "client-supplied", "nested", nested),
                    List.of("approved"),
                    "approval-9001-1"
            ));

            WorkflowNodeRun decided = graphRepository.findNodeRunForUpdate(2L, approvalRun.id()).orElseThrow();
            assertThat(decided.status()).isEqualTo(WorkflowNodeRunStatus.SUCCEEDED);
            assertThat(decided.outputRefs().get("nested")).isEqualTo(nested);
            assertThat(graphRepository.findAttempts(2L, run.instanceId())).singleElement()
                    .satisfies(attempt -> assertThat(attempt.result().get("nested")).isEqualTo(nested));
            assertThat(graphRepository.findTokens(2L, run.instanceId())).filteredOn(token -> "sync_data".equals(token.targetNodeKey()))
                    .singleElement().satisfies(token -> assertThat(token.payloadRefs().get("nested")).isEqualTo(nested));
            assertThat(graphRepository.findReadyNodeRuns(2L, run.instanceId())).singleElement()
                    .satisfies(node -> assertThat(node.inputRefs().get("nested")).isEqualTo(nested));
            assertThat(decided.outputRefs())
                    .containsEntry("decision", "approved")
                    .containsEntry("decidedByType", "SYS_USER")
                    .containsEntry("decidedById", "1001")
                    .containsEntry("decidedAt", CLOCK.instant().toString());
            WorkflowApprovalTask approvalTask = graphRepository.findApprovalTasks(2L, run.instanceId()).getFirst();
            assertThat(approvalTask.candidateKeys()).containsExactly("SYS_USER:1001");
            assertThat(graphRepository.findApprovalDecisions(2L, approvalTask.id()))
                    .singleElement()
                    .satisfies(decision -> {
                        assertThat(decision.deciderType()).isEqualTo("SYS_USER");
                        assertThat(decision.deciderId()).isEqualTo("1001");
                    });
            assertThat(scheduler.commands)
                    .extracting(ScheduleWorkflowGraphExecutionCommand::triggerReason)
                    .containsExactly("STARTED", "APPROVAL_DECIDED");
            assertThat(scheduler.commands.getLast())
                    .satisfies(command -> {
                        assertThat(command.tenantId()).isEqualTo(2L);
                        assertThat(command.sourceAppId()).isEqualTo(1L);
                        assertThat(command.workflowInstanceId()).isEqualTo(run.instanceId());
                        assertThat(command.triggerKey()).isEqualTo(
                                "approval:" + approvalRun.id() + ":approval-9001-1"
                        );
                        assertThat(command.requestedByType()).isEqualTo(PrincipalType.SYS_USER);
                        assertThat(command.requestedById()).isEqualTo(1001L);
                    });
        }
    }

    @Test
    void runtimeSnapshotUsesTrustedScopeAndIncludesGraphFactsSummary() {
        CapturingWorkflowFormHandler handler = new CapturingWorkflowFormHandler();
        CapturingWorkflowGraphExecutionScheduler scheduler = new CapturingWorkflowGraphExecutionScheduler();
        TestWorkflowTemplateRepository templateRepository = new TestWorkflowTemplateRepository();
        TestWorkflowInstanceRepository instanceRepository = new TestWorkflowInstanceRepository();
        TestWorkflowGraphRunRepository graphRepository = new TestWorkflowGraphRunRepository();
        templateRepository.insert(toolTemplate());

        try (AnnotationConfigApplicationContext context = applicationContext(
                templateRepository,
                instanceRepository,
                graphRepository,
                handler,
                scheduler
        )) {
            WorkflowRunApplicationService service = context.getBean(WorkflowRunApplicationService.class);
            WorkflowInstance run = service.start(new StartWorkflowRunCommand(
                    securityContext(),
                    "tool_flow",
                    Map.of("sourceRef", "input:1001")
            ));
            WorkflowNodeAttempt attempt = graphRepository.createAttemptForReadyNode(2L, run.instanceId(), "fetch_data");
            graphRepository.insertSignalSubscription(new WorkflowSignalSubscription(
                    9301L,
                    1L,
                    2L,
                    run.instanceId(),
                    attempt.nodeRunId(),
                    "payment.confirmed",
                    "PAY-1001",
                    "ok",
                    "WAITING",
                    null,
                    CLOCK.instant(),
                    null,
                    CLOCK.instant(),
                    0
            ));
            graphRepository.insertApprovalTask(new WorkflowApprovalTask(
                    9401L,
                    2L,
                    run.instanceId(),
                    attempt.nodeRunId(),
                    attempt.id(),
                    WorkflowApprovalTaskStatus.ACTIVE,
                    WorkflowApprovalPolicy.Mode.ALL_APPROVE,
                    2,
                    List.of("SYS_USER:1001", "SYS_USER:1002"),
                    Map.of("mode", "ALL"),
                    Map.of("userIds", List.of("1001", "1002")),
                    Map.of("actions", List.of("approved", "rejected")),
                    CLOCK.instant().plusSeconds(3600),
                    CLOCK.instant(),
                    null,
                    CLOCK.instant(),
                    0
            ));
            graphRepository.insertApprovalDecision(new WorkflowApprovalDecision(
                    9501L,
                    2L,
                    run.instanceId(),
                    9401L,
                    attempt.nodeRunId(),
                    attempt.id(),
                    "SYS_USER",
                    "1001",
                    "approve",
                    Map.of("decision", "approve"),
                    List.of("approved"),
                    CLOCK.instant(),
                    CLOCK.instant()
            ));
            graphRepository.insertJoinSnapshot(new WorkflowJoinSnapshot(
                    9601L,
                    2L,
                    run.instanceId(),
                    "merge",
                    "merge:0",
                    "ALL",
                    2,
                    List.of("left->merge", "right->merge"),
                    CLOCK.instant()
            ));
            graphRepository.insertBranchSnapshot(new WorkflowBranchSnapshot(
                    9701L,
                    2L,
                    run.instanceId(),
                    "route:0",
                    attempt.nodeRunId(),
                    "route",
                    List.of("route->left"),
                    List.of("left_review"),
                    CLOCK.instant()
            ));

            WorkflowRunRuntime runtime = service.getRuntime(securityContext(), run.instanceId());

            assertThat(runtime.run().instanceId()).isEqualTo(run.instanceId());
            assertThat(runtime.nodeRuns()).extracting(WorkflowNodeRun::workflowInstanceId).containsOnly(run.instanceId());
            assertThat(runtime.attempts()).extracting(WorkflowNodeAttempt::id).containsExactly(attempt.id());
            assertThat(runtime.tokens()).extracting(WorkflowToken::workflowInstanceId).containsOnly(run.instanceId());
            assertThat(runtime.signalSubscriptions())
                    .extracting(WorkflowSignalSubscription::signalType)
                    .containsExactly("payment.confirmed");
            assertThat(runtime.events()).extracting(WorkflowRunEvent::workflowInstanceId).containsOnly(run.instanceId());
            assertThat(runtime.approvalTasks())
                    .extracting(WorkflowApprovalTask::id)
                    .containsExactly(9401L);
            assertThat(runtime.approvalDecisions())
                    .extracting(WorkflowApprovalDecision::approvalTaskId)
                    .containsExactly(9401L);
            assertThat(runtime.joinSnapshots())
                    .extracting(WorkflowJoinSnapshot::joinActivationKey)
                    .containsExactly("merge:0");
            assertThat(runtime.branchSnapshots())
                    .extracting(WorkflowBranchSnapshot::branchActivationKey)
                    .containsExactly("route:0");
            assertThat(runtime.summary().nodeRunStatusCounts()).containsEntry("RUNNING", 1L);
            assertThat(runtime.summary().attemptStatusCounts()).containsEntry("RUNNING", 1L);
            assertThat(runtime.summary().tokenStatusCounts()).containsEntry("CONSUMED", 1L);
            assertThat(runtime.summary().signalSubscriptionStatusCounts()).containsEntry("WAITING", 1L);
            assertThat(runtime.summary().hasRunningNode()).isTrue();
            WorkflowRunRuntime summary = service.getRuntimeSummary(securityContext(), run.instanceId());
            assertThat(summary.attempts()).isEmpty();
            assertThat(summary.events()).isEmpty();
            assertThat(summary.nodeRuns()).isNotEmpty();
            graphRepository.appendEvent(run.tenantId(), run.instanceId(),
                    graphRepository.nextEventSequence(run.tenantId(), run.instanceId()), "QUERY_BOUNDARY", Map.of(), CLOCK.instant());
            var first = service.eventsPage(securityContext(), run.instanceId(), 0L, 2);
            var second = service.eventsPage(securityContext(), run.instanceId(), first.nextSequence(), 2);
            assertThat(first.events()).extracting(WorkflowRunEvent::sequence).containsExactly(1L, 2L);
            assertThat(second.events()).first().extracting(WorkflowRunEvent::sequence).isEqualTo(3L);
            assertThat(summary.summary().attemptStatusCounts()).containsEntry("RUNNING", 1L);
            assertThat(second.events()).allMatch(event -> event.sequence() > first.nextSequence());
            assertThat(service.nodeDetail(securityContext(), run.instanceId(), attempt.nodeRunId()).attempts())
                    .extracting(WorkflowNodeAttempt::id).containsExactly(attempt.id());
            assertThat(service.nodeDetail(securityContext(), run.instanceId(), attempt.nodeRunId()).branchSnapshots())
                    .extracting(WorkflowBranchSnapshot::id).containsExactly(9701L);
        }
    }

    @Test
    void pageRunsUsesTrustedScopeAndFilters() {
        CapturingWorkflowFormHandler handler = new CapturingWorkflowFormHandler();
        CapturingWorkflowGraphExecutionScheduler scheduler = new CapturingWorkflowGraphExecutionScheduler();
        TestWorkflowTemplateRepository templateRepository = new TestWorkflowTemplateRepository();
        TestWorkflowInstanceRepository instanceRepository = new TestWorkflowInstanceRepository();
        TestWorkflowGraphRunRepository graphRepository = new TestWorkflowGraphRunRepository();
        WorkflowInstance selectedRun = workflowInstance(8101L, 2L, 1L, "agent_onboarding", WorkflowInstanceStatus.ACTIVE);
        instanceRepository.pageResult = new WorkflowInstancePage(List.of(selectedRun), 1);

        try (AnnotationConfigApplicationContext context = applicationContext(
                templateRepository,
                instanceRepository,
                graphRepository,
                handler,
                scheduler
        )) {
            WorkflowRunApplicationService service = context.getBean(WorkflowRunApplicationService.class);

            WorkflowInstancePage page = service.page(securityContext(), new WorkflowRunPageQuery(
                    "agent_onboarding",
                    WorkflowInstanceStatus.ACTIVE,
                    Instant.parse("2026-08-26T00:00:00Z"),
                    Instant.parse("2026-08-27T00:00:00Z"),
                    2,
                    10
            ));

            assertThat(page.items()).containsExactly(selectedRun);
            assertThat(instanceRepository.lastPageQuery).satisfies(query -> {
                assertThat(query.sourceAppId()).isEqualTo(1L);
                assertThat(query.tenantId()).isEqualTo(2L);
                assertThat(query.flowCode()).isEqualTo("agent_onboarding");
                assertThat(query.status()).isEqualTo(WorkflowInstanceStatus.ACTIVE);
                assertThat(query.createdFrom()).isEqualTo(Instant.parse("2026-08-26T00:00:00Z"));
                assertThat(query.createdTo()).isEqualTo(Instant.parse("2026-08-27T00:00:00Z"));
                assertThat(query.pageNo()).isEqualTo(2);
                assertThat(query.pageSize()).isEqualTo(10);
            });
        }
    }

    @Test
    void listAndGetAttemptsUseTrustedScope() {
        CapturingWorkflowFormHandler handler = new CapturingWorkflowFormHandler();
        CapturingWorkflowGraphExecutionScheduler scheduler = new CapturingWorkflowGraphExecutionScheduler();
        TestWorkflowTemplateRepository templateRepository = new TestWorkflowTemplateRepository();
        TestWorkflowInstanceRepository instanceRepository = new TestWorkflowInstanceRepository();
        TestWorkflowGraphRunRepository graphRepository = new TestWorkflowGraphRunRepository();
        templateRepository.insert(toolTemplate());

        try (AnnotationConfigApplicationContext context = applicationContext(
                templateRepository,
                instanceRepository,
                graphRepository,
                handler,
                scheduler
        )) {
            WorkflowRunApplicationService service = context.getBean(WorkflowRunApplicationService.class);
            WorkflowInstance run = service.start(new StartWorkflowRunCommand(
                    securityContext(),
                    "tool_flow",
                    Map.of("sourceRef", "input:1001")
            ));
            WorkflowNodeAttempt attempt = graphRepository.createAttemptForReadyNode(2L, run.instanceId(), "fetch_data");

            assertThat(service.listAttempts(securityContext(), run.instanceId()))
                    .extracting(WorkflowNodeAttempt::id)
                    .containsExactly(attempt.id());
            assertThat(service.getAttempt(securityContext(), run.instanceId(), attempt.id()).inputDigest())
                    .isEqualTo(attempt.inputDigest());
        }
    }

    @Test
    void manualDispatchSchedulesGraphExecutionUsingTrustedRequesterAndIdempotencyKey() {
        CapturingWorkflowFormHandler handler = new CapturingWorkflowFormHandler();
        CapturingWorkflowGraphExecutionScheduler scheduler = new CapturingWorkflowGraphExecutionScheduler();
        TestWorkflowTemplateRepository templateRepository = new TestWorkflowTemplateRepository();
        TestWorkflowInstanceRepository instanceRepository = new TestWorkflowInstanceRepository();
        TestWorkflowGraphRunRepository graphRepository = new TestWorkflowGraphRunRepository();
        templateRepository.insert(graphTemplate());

        try (AnnotationConfigApplicationContext context = applicationContext(
                templateRepository,
                instanceRepository,
                graphRepository,
                handler,
                scheduler
        )) {
            WorkflowRunApplicationService service = context.getBean(WorkflowRunApplicationService.class);
            WorkflowInstance run = service.start(new StartWorkflowRunCommand(
                    securityContext(),
                    "company_profile_flow",
                    Map.of("orderRef", "ORDER-1001")
            ));

            WorkflowInstance dispatched = service.dispatch(new DispatchWorkflowRunCommand(
                    securityContext(),
                    run.instanceId(),
                    "manual-retry-1"
            ));

            assertThat(dispatched.instanceId()).isEqualTo(run.instanceId());
            assertThat(scheduler.commands)
                    .extracting(ScheduleWorkflowGraphExecutionCommand::triggerReason)
                    .containsExactly("STARTED", "MANUAL_DISPATCH");
            assertThat(scheduler.commands.getLast())
                    .satisfies(command -> {
                        assertThat(command.tenantId()).isEqualTo(2L);
                        assertThat(command.sourceAppId()).isEqualTo(1L);
                        assertThat(command.workflowInstanceId()).isEqualTo(run.instanceId());
                        assertThat(command.triggerKey()).isEqualTo("manual:manual-retry-1");
                        assertThat(command.requestedByType()).isEqualTo(PrincipalType.SYS_USER);
                        assertThat(command.requestedById()).isEqualTo(1001L);
            });
        }
    }

    private static WorkflowInstance workflowInstance(
            Long runId,
            Long tenantId,
            Long sourceAppId,
            String flowCode,
            WorkflowInstanceStatus status
    ) {
        return new WorkflowInstance(tenantId, sourceAppId, runId, flowCode, WorkflowFlowMode.GRAPH, 1, status, CLOCK.instant(), null, null, CLOCK.instant(), CLOCK.instant(), 0L, 1L, "sha256:" + "a".repeat(64));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("ordinaryAppCommands")
    void appCommandsDefaultNullMapsButKeepOrdinaryShallowCopy(
            String name, Function<Map<String, Object>, Map<String, Object>> construct
    ) {
        Map<String, Object> empty = construct.apply(null);
        assertThat(empty).isEmpty();
        assertThatThrownBy(() -> empty.put("blocked", true)).isInstanceOf(UnsupportedOperationException.class);
        for (String key : new String[]{null, "note"}) {
            Map<String, Object> invalid = new LinkedHashMap<>();
            invalid.put(key, key == null ? "value" : null);
            assertThatThrownBy(() -> construct.apply(invalid)).isInstanceOf(NullPointerException.class);
        }
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("note", null);
        List<Object> items = new ArrayList<>();
        items.add(null);
        Object pojo = new Object();
        Map<String, Object> cycle = new LinkedHashMap<>();
        cycle.put("self", cycle);
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("nested", nested);
        raw.put("items", items);
        raw.put("pojo", pojo);
        raw.put("cycle", cycle);
        Map<String, Object> refs = construct.apply(raw);
        assertThat(refs.get("nested")).isEqualTo(nested);
        assertThat(refs.get("items")).isSameAs(items);
        assertThat(refs.get("pojo")).isSameAs(pojo);
        assertThat(refs.get("cycle")).isSameAs(cycle);
        raw.put("late", true);
        nested.put("later", 2);
        assertThat(refs.containsKey("late")).isFalse();
        assertThat(((Map<?, ?>) refs.get("nested")).get("later")).isEqualTo(2);
        assertThatThrownBy(() -> refs.put("blocked", true)).isInstanceOf(UnsupportedOperationException.class);
    }

    static Stream<Object[]> ordinaryAppCommands() {
        Function<Map<String, Object>, Map<String, Object>> start = refs -> new StartWorkflowRunCommand(securityContext(), "flow", refs).inputRefs();
        Function<Map<String, Object>, Map<String, Object>> form = refs -> new SubmitWorkflowRunFormCommand(securityContext(), 4L, 5L, refs, List.of("ok"), 0).data();
        Function<Map<String, Object>, Map<String, Object>> approval = refs -> new DecideWorkflowRunApprovalCommand(securityContext(), 4L, 5L, refs, List.of("approved"), "decision-1").outputRefs();
        Function<Map<String, Object>, Map<String, Object>> signal = refs -> new ReceiveWorkflowSignalCommand(securityContext(), 4L, "signal", "correlation", "message", refs, CLOCK.instant()).payload();
        return Stream.of(new Object[]{"start", start}, new Object[]{"form", form}, new Object[]{"approval", approval}, new Object[]{"signal", signal});
    }

    @Test
    void appAcceptCommandRetainsAlreadyValidatedResult() {
        WorkflowNodeExecutionResult.Succeeded result = new WorkflowNodeExecutionResult.Succeeded(Map.of(), List.of("ok"), Map.of());
        assertThat(new AcceptWorkflowRunAttemptResultCommand(securityContext(), 4L, 6L, result).result()).isSameAs(result);
        assertThatThrownBy(() -> new AcceptWorkflowRunAttemptResultCommand(securityContext(), 4L, 6L, null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void handlerSummaryPreservesNestedRefsAndBusinessRefOverwrite() {
        CapturingWorkflowFormHandler handler = new CapturingWorkflowFormHandler();
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("note", null);
        handler.responseSummary = Map.of("nested", nested, "bizRef", "wrong");
        CapturingWorkflowGraphExecutionScheduler scheduler = new CapturingWorkflowGraphExecutionScheduler();
        TestWorkflowTemplateRepository templates = new TestWorkflowTemplateRepository();
        TestWorkflowInstanceRepository instances = new TestWorkflowInstanceRepository();
        TestWorkflowGraphRunRepository graph = new TestWorkflowGraphRunRepository();
        templates.insert(graphTemplate());
        try (AnnotationConfigApplicationContext context = applicationContext(templates, instances, graph, handler, scheduler)) {
            WorkflowRunApplicationService service = context.getBean(WorkflowRunApplicationService.class);
            WorkflowInstance run = service.start(new StartWorkflowRunCommand(securityContext(), "company_profile_flow", Map.of()));
            WorkflowNodeRun form = graph.findReadyNodeRuns(2L, run.instanceId()).getFirst();
            service.submitForm(new SubmitWorkflowRunFormCommand(securityContext(), run.instanceId(), form.id(),
                    Map.of("companyName", "Platform Console Limited"), List.of("ok"), form.versionNo()));
            WorkflowNodeRun saved = graph.findNodeRunForUpdate(2L, form.id()).orElseThrow();
            assertThat(saved.status()).isEqualTo(WorkflowNodeRunStatus.SUCCEEDED);
            assertThat(saved.outputRefs()).containsEntry("bizRef", Map.of("bizType", "company_profile", "bizId", "PROFILE-1001"));
            assertThat(saved.outputRefs().get("nested")).isEqualTo(nested);
            assertThat(graph.findTokens(2L, run.instanceId())).filteredOn(token -> "sync_data".equals(token.targetNodeKey()))
                    .singleElement().satisfies(token -> assertThat(token.payloadRefs().get("nested")).isEqualTo(nested));
            assertThat(graph.findReadyNodeRuns(2L, run.instanceId())).singleElement().satisfies(node -> {
                assertThat(node.nodeKey()).isEqualTo("sync_data");
                assertThat(node.inputRefs().get("nested")).isEqualTo(nested);
            });
            assertThat(handler.submittedData).isEqualTo(Map.of("companyName", "Platform Console Limited"));
            assertThat(handler.submittedContext.nodeRun().id()).isEqualTo(form.id());
            assertThat(handler.submittedContext.nodeRun().tenantId()).isEqualTo(run.tenantId());
            assertThat(handler.submittedContext.node().nodeRunId()).isEqualTo(form.id());
            assertThat(handler.submittedContext.securityContext().actor().actorId()).isEqualTo(1001L);
            assertThat(handler.submittedContext.schema().formCode()).isEqualTo("company_profile");
            assertThat(scheduler.commands).extracting(ScheduleWorkflowGraphExecutionCommand::triggerReason).containsExactly("STARTED", "FORM_SUBMITTED");
        }
    }

    @Test
    void handlerNullSummaryEntryFailsInsideHandlerBeforeWorkflowSubmission() {
        CapturingWorkflowFormHandler handler = new CapturingWorkflowFormHandler();
        handler.responseSummary = new LinkedHashMap<>();
        handler.responseSummary.put("note", null);
        CapturingWorkflowGraphExecutionScheduler scheduler = new CapturingWorkflowGraphExecutionScheduler();
        TestWorkflowTemplateRepository templates = new TestWorkflowTemplateRepository();
        TestWorkflowInstanceRepository instances = new TestWorkflowInstanceRepository();
        TestWorkflowGraphRunRepository graph = new TestWorkflowGraphRunRepository();
        templates.insert(graphTemplate());
        try (AnnotationConfigApplicationContext context = applicationContext(templates, instances, graph, handler, scheduler)) {
            WorkflowRunApplicationService service = context.getBean(WorkflowRunApplicationService.class);
            WorkflowInstance run = service.start(new StartWorkflowRunCommand(securityContext(), "company_profile_flow", Map.of()));
            WorkflowNodeRun form = graph.findReadyNodeRuns(2L, run.instanceId()).getFirst();
            assertThatThrownBy(() -> service.submitForm(new SubmitWorkflowRunFormCommand(securityContext(), run.instanceId(), form.id(),
                    Map.of("companyName", "Platform Console Limited"), List.of("ok"), form.versionNo()))).isInstanceOf(NullPointerException.class);
            assertThat(handler.submittedData).isEqualTo(Map.of("companyName", "Platform Console Limited"));
            assertThat(handler.submittedContext.nodeRun().id()).isEqualTo(form.id());
            assertThat(handler.submittedContext.nodeRun().tenantId()).isEqualTo(run.tenantId());
            assertThat(handler.submittedContext.node().nodeRunId()).isEqualTo(form.id());
            assertThat(handler.submittedContext).isNotNull();
            assertThat(graph.findNodeRunForUpdate(2L, form.id()).orElseThrow()).isSameAs(form);
            assertThat(graph.findTokens(2L, run.instanceId())).noneMatch(token -> "sync_data".equals(token.targetNodeKey()));
            assertThat(graph.findReadyNodeRuns(2L, run.instanceId())).extracting(WorkflowNodeRun::nodeKey).containsExactly("profile_form");
            assertThat(scheduler.commands).extracting(ScheduleWorkflowGraphExecutionCommand::triggerReason).containsExactly("STARTED");
        }
    }

    @Test
    void appSignalPreservesNestedPayloadAndSchedulesAfterConsume() {
        CapturingWorkflowFormHandler handler = new CapturingWorkflowFormHandler();
        CapturingWorkflowGraphExecutionScheduler scheduler = new CapturingWorkflowGraphExecutionScheduler();
        TestWorkflowTemplateRepository templates = new TestWorkflowTemplateRepository();
        TestWorkflowInstanceRepository instances = new TestWorkflowInstanceRepository();
        TestWorkflowGraphRunRepository graph = new TestWorkflowGraphRunRepository();
        templates.insert(toolTemplate());
        try (AnnotationConfigApplicationContext context = applicationContext(templates, instances, graph, handler, scheduler)) {
            WorkflowRunApplicationService service = context.getBean(WorkflowRunApplicationService.class);
            WorkflowInstance run = service.start(new StartWorkflowRunCommand(securityContext(), "tool_flow", Map.of()));
            WorkflowNodeAttempt attempt = graph.createAttemptForReadyNode(2L, run.instanceId(), "fetch_data");
            service.acceptAttemptResult(new AcceptWorkflowRunAttemptResultCommand(securityContext(), run.instanceId(), attempt.id(),
                    new WorkflowNodeExecutionResult.WaitingSignal("tool.completed", "tool-1", Map.of(), CLOCK.instant().plusSeconds(60))));
            Map<String, Object> nested = new LinkedHashMap<>();
            nested.put("note", null);
            Map<String, Object> raw = new LinkedHashMap<>();
            raw.put("nested", nested);
            ReceiveWorkflowSignalCommand command = new ReceiveWorkflowSignalCommand(securityContext(), run.instanceId(),
                    "tool.completed", "tool-1", "message-1", raw, CLOCK.instant());
            service.receiveSignal(command);
            raw.put("late", true);
            WorkflowSignalMessage message = graph.findSignalMessageForUpdate(2L, "tool.completed", "tool-1", "message-1").orElseThrow();
            assertThat(message.sourceAppId()).isEqualTo(1L);
            assertThat(message.payload().get("nested")).isEqualTo(nested);
            assertThat(message.payload()).doesNotContainKey("late");
            WorkflowNodeRun saved = graph.findNodeRunForUpdate(2L, attempt.nodeRunId()).orElseThrow();
            assertThat(saved.status()).isEqualTo(WorkflowNodeRunStatus.SUCCEEDED);
            assertThat(saved.outputRefs().get("nested")).isEqualTo(nested);
            assertThat(graph.findReadyNodeRuns(2L, run.instanceId())).singleElement().satisfies(node -> {
                assertThat(node.nodeKey()).isEqualTo("normalize_data");
                assertThat(node.inputRefs().get("nested")).isEqualTo(nested);
            });
            assertThat(graph.findTokens(2L, run.instanceId())).filteredOn(token -> "normalize_data".equals(token.targetNodeKey()))
                    .singleElement().satisfies(token -> assertThat(token.payloadRefs().get("nested")).isEqualTo(nested));
            assertThat(graph.findSignalSubscriptionForUpdate(2L, "tool.completed", "tool-1").orElseThrow().consumed()).isTrue();
            assertThat(scheduler.commands).extracting(ScheduleWorkflowGraphExecutionCommand::triggerReason)
                    .containsExactly("STARTED", "ATTEMPT_RESULT_ACCEPTED", "SIGNAL_CONSUMED");
            assertThat(scheduler.commands.getLast()).satisfies(scheduled -> {
                assertThat(scheduled.tenantId()).isEqualTo(2L);
                assertThat(scheduled.sourceAppId()).isEqualTo(1L);
                assertThat(scheduled.workflowInstanceId()).isEqualTo(run.instanceId());
                assertThat(scheduled.requestedById()).isEqualTo(1001L);
                assertThat(scheduled.requestedByType()).isEqualTo(PrincipalType.SYS_USER);
            });
            int eventCount = graph.findEvents(2L, run.instanceId()).size();
            service.receiveSignal(command);
            assertThat(graph.findNodeRunForUpdate(2L, attempt.nodeRunId()).orElseThrow()).isSameAs(saved);
            assertThat(graph.findEvents(2L, run.instanceId())).hasSize(eventCount);
            assertThat(graph.findReadyNodeRuns(2L, run.instanceId())).hasSize(1);
        }
    }

    private static AnnotationConfigApplicationContext applicationContext(
            TestWorkflowTemplateRepository templateRepository,
            TestWorkflowInstanceRepository instanceRepository,
            TestWorkflowGraphRunRepository graphRepository,
            CapturingWorkflowFormHandler handler,
            CapturingWorkflowGraphExecutionScheduler scheduler
    ) {
        AtomicLong idSequence = new AtomicLong(8000L);
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.registerBean(Clock.class, () -> CLOCK);
        context.registerBean(WorkflowTemplateRepository.class, () -> templateRepository);
        context.registerBean(WorkflowInstanceRepository.class, () -> instanceRepository);
        context.registerBean(WorkflowGraphRunRepository.class, () -> graphRepository);
        context.registerBean(WorkflowFormHandler.class, () -> handler);
        context.registerBean(WorkflowFormHandlerRegistry.class,
                () -> new DefaultWorkflowFormHandlerRegistry(List.of(handler)));
        context.registerBean(WorkflowFormSchemaValidator.class, WorkflowFormSchemaValidator::new);
        context.registerBean(WorkflowFormDataValidator.class, WorkflowFormDataValidator::new);
        context.registerBean(WorkflowGraphExecutionScheduler.class, () -> scheduler);
        CapturingWorkflowRunExecutionAuthorityRepository authorityRepository =
                new CapturingWorkflowRunExecutionAuthorityRepository();
        scheduler.authorityRepository = authorityRepository;
        context.registerBean(
                CapturingWorkflowRunExecutionAuthorityRepository.class,
                () -> authorityRepository
        );
        context.registerBean(AgentRunIdentitySnapshotFactory.class, AgentRunIdentitySnapshotFactory::new);
        context.registerBean(GraphWorkflowEngine.class, () -> new GraphWorkflowEngine(templateRepository,
                instanceRepository,
                graphRepository,
                new WorkflowApprovalNodeExecutorResolver(CLOCK),
                io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver.staticSnapshot(),
                io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier.noop(),
                io.saasforge.workflow.core.runtime.WorkflowLoopReducerRegistry.empty(),
                idSequence::incrementAndGet,
                CLOCK,
                new io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseLoader(templateRepository, releaseCodec(), new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher()),
                io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct(),
                io.saasforge.workflow.core.runtime.WorkflowNativeConditionEvaluator.unavailable()));
        context.registerBean(WorkflowSignalService.class, () -> new WorkflowSignalService(instanceRepository, graphRepository, context.getBean(GraphWorkflowEngine.class), CLOCK, io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct()));
        context.registerBean(WorkflowRunApplicationService.class);
        context.refresh();
        return context;
    }

    private static io.saasforge.workflow.core.graph.WorkflowCompiledPayloadCodec releaseCodec() {
        return new io.saasforge.workflow.adapter.json.JacksonWorkflowCompiledPayloadCodec(new tools.jackson.databind.json.JsonMapper(),
                new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher());
    }

    private static WorkflowTemplate published(WorkflowTemplate template) {
        var hasher = new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher();
        var graph = new WorkflowGraphCompiler().compile(template);
        var edges = template.graphDefinition().edges().stream().sorted(Comparator.comparing(WorkflowGraphEdge::edgeKey)).toList();
        Map<String, io.saasforge.workflow.core.graph.WorkflowEdgeInputMapping> mappings = new LinkedHashMap<>();
        edges.forEach(edge -> mappings.put(edge.edgeKey(), io.saasforge.workflow.core.graph.WorkflowEdgeInputMapping.passthrough()));
        String digest = hasher.graphDigest(Map.of("startNodeKey", graph.startNodeKey(), "endNodeKeys", graph.endNodeKeys(),
                "edges", edges.stream().map(edge -> Map.of("edgeKey", edge.edgeKey(), "sourceNodeKey", edge.sourceNodeKey(),
                        "sourcePort", edge.sourcePort(), "targetNodeKey", edge.targetNodeKey())).toList()));
        String authoring = hasher.authoringDigest(template);
        var raw = new io.saasforge.workflow.core.graph.WorkflowCompiledWire(hasher).write(
                new io.saasforge.workflow.core.graph.WorkflowCompiledExecutionSnapshot(digest, graph.startNodeKey(),
                        graph.endNodeKeys(), edges, Map.of(), mappings, authoring));
        String hash = hasher.releaseHash(authoring, raw);
        return new WorkflowTemplate(template.id(),
                template.appId(),
                template.tenantId(),
                template.flowCode(),
                template.flowName(),
                template.flowMode(),
                template.version(),
                template.status(),
                template.serviceScope(),
                template.nodes(),
                template.templateConfig(),
                template.graphDefinition(),
                releaseCodec().encode(new io.saasforge.workflow.core.graph.CompiledWorkflowRelease(raw, hash)),
                hash,
                template.description(),
                template.publishedAt(), template.audit());
    }

    private static WorkflowTemplate graphTemplate() {
        return graphTemplate(Map.of("actions", List.of("save_draft", "submit")));
    }

    private static WorkflowTemplate graphTemplate(Map<String, Object> actions) {
        WorkflowFormSchema schema = formSchema();
        return published(new WorkflowTemplate(9001L,
                1L,
                2L,
                "company_profile_flow",
                "company_profile_flow",
                WorkflowFlowMode.GRAPH,
                1,
                WorkflowTemplateStatus.PUBLISHED,
                null,
                List.of(
                        node("start", WorkflowNodeType.START, 10, Map.of(), Map.of()),
                        node(
                                "profile_form",
                                WorkflowNodeType.FORM,
                                20,
                                Map.of("form", WorkflowFormSchemaCodec.encode(schema)),
                                actions
                        ),
                        node("sync_data", WorkflowNodeType.TOOL, 30, Map.of(), Map.of()),
                        node("end", WorkflowNodeType.END, 40, Map.of(), Map.of())
                ),
                Map.of(),
                new WorkflowGraphDefinition(
                        List.of(
                                edge("start_to_profile", "start", "ok", "profile_form"),
                                edge("profile_to_sync", "profile_form", "ok", "sync_data"),
                                edge("sync_to_end", "sync_data", "ok", "end")
                        ),
                        Map.of(),
                        Map.of()
                ),
                Map.of(),
                null,
                null,
                Instant.parse("2026-08-26T01:00:00Z"), io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowRunApplicationServiceTest"), java.time.Instant.EPOCH)));
    }

    private static WorkflowTemplate toolTemplate() {
        return published(new WorkflowTemplate(9001L,
                1L,
                2L,
                "tool_flow",
                "tool_flow",
                WorkflowFlowMode.GRAPH,
                1,
                WorkflowTemplateStatus.PUBLISHED,
                null,
                List.of(
                        node("start", WorkflowNodeType.START, 10, Map.of(), Map.of()),
                        node("fetch_data", WorkflowNodeType.TOOL, 20, Map.of(), Map.of()),
                        node("normalize_data", WorkflowNodeType.TOOL, 30, Map.of(), Map.of()),
                        node("end", WorkflowNodeType.END, 40, Map.of(), Map.of())
                ),
                Map.of(),
                new WorkflowGraphDefinition(
                        List.of(
                                edge("start_to_fetch", "start", "ok", "fetch_data"),
                                edge("fetch_to_normalize", "fetch_data", "ok", "normalize_data"),
                                edge("normalize_to_end", "normalize_data", "ok", "end")
                        ),
                        Map.of(),
                        Map.of()
                ),
                Map.of(),
                null,
                null,
                Instant.parse("2026-08-26T01:00:00Z"), io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowRunApplicationServiceTest"), java.time.Instant.EPOCH)));
    }

    private static WorkflowTemplate approvalTemplate() {
        return published(new WorkflowTemplate(9001L,
                1L,
                2L,
                "approval_flow",
                "approval_flow",
                WorkflowFlowMode.GRAPH,
                1,
                WorkflowTemplateStatus.PUBLISHED,
                null,
                List.of(
                        node("start", WorkflowNodeType.START, 10, Map.of(), Map.of()),
                        node(
                                "approval",
                                WorkflowNodeType.APPROVAL,
                                20,
                                Map.of(
                                        "policy", Map.of("mode", "FIRST_DECISION"),
                                        "assigneePolicy", Map.of("userIds", List.of("1001")),
                                        "deadline", Map.of("mode", "RELATIVE", "seconds", 3600)
                                ),
                                Map.of()
                        ),
                        node("sync_data", WorkflowNodeType.TOOL, 30, Map.of(), Map.of()),
                        node("end", WorkflowNodeType.END, 40, Map.of("end", Map.of("mode", "PASS_THROUGH")), Map.of()),
                        node("rejected", WorkflowNodeType.END, 50, Map.of("end", Map.of("mode", "PASS_THROUGH")), Map.of())
                ),
                Map.of(),
                new WorkflowGraphDefinition(
                        List.of(
                                edge("start_to_approval", "start", "ok", "approval"),
                                edge("approval_to_sync", "approval", "approved", "sync_data"),
                                edge("approval_to_rejected", "approval", "rejected", "rejected"),
                                edge("sync_to_end", "sync_data", "ok", "end")
                        ),
                        Map.of(),
                        Map.of()
                ),
                Map.of(),
                null,
                null,
                Instant.parse("2026-08-26T01:00:00Z"), io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowRunApplicationServiceTest"), java.time.Instant.EPOCH)));
    }

    private static WorkflowNodeTemplate node(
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

    private static WorkflowGraphEdge edge(String edgeKey, String sourceNodeKey, String sourcePort, String targetNodeKey) {
        return new WorkflowGraphEdge(edgeKey, sourceNodeKey, sourcePort, targetNodeKey, Map.of());
    }

    private static WorkflowFormSchema formSchema() {
        return new WorkflowFormSchema(
                "company_profile",
                1,
                List.of(new WorkflowFormField(
                        "companyName",
                        WorkflowFormFieldType.TEXT,
                        WorkflowFormStorage.CORE,
                        "Company name",
                        true,
                        WorkflowFormSensitivity.NORMAL,
                        1,
                        100,
                        null,
                        null,
                        null,
                        null,
                        null,
                        List.of(),
                        null,
                        List.of(),
                        List.of()
                ))
        );
    }

    private static WorkflowFormContract formContract() {
        return new WorkflowFormContract(
                "company_profile",
                1,
                1,
                Map.of("companyName", WorkflowFormFieldType.TEXT),
                Set.of("companyName"),
                Map.of("companyName", Set.of(WorkflowFormSensitivity.NORMAL)),
                false,
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of()
        );
    }

    private static SecurityContext securityContext() {
        return new SecurityContext(
                new TenantContext(2L, "tenant-2", "PLATFORM", "Tenant 2", 1L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of("ADMIN"),
                Set.of("workflow:run:start", "workflow:run:form-submit", "workflow:run:form-save-draft", "workflow:run:approval-decide"),
                List.of(new SecurityDataScope("workflow:run", DataScopeType.ALL, null)),
                2001L,
                Set.of(2001L),
                Set.of(3001L),
                "trace-workflow-run"
        ).withSessionId(4001L);
    }

    private static final class CapturingWorkflowFormHandler implements WorkflowFormHandler {

        private final List<WorkflowFormAction> authorizedActions = new ArrayList<>();
        private Map<String, Object> initialFormData = Map.of();
        private WorkflowFormContext submittedContext;
        private Map<String, Object> submittedData = Map.of();
        private Map<String, Object> responseSummary = Map.of("profileId", "PROFILE-1001", "status", "SUBMITTED");

        @Override
        public String formCode() {
            return "company_profile";
        }

        @Override
        public WorkflowFormContract contract() {
            return formContract();
        }

        @Override
        public void authorize(WorkflowFormContext context, WorkflowFormAction action) {
            Objects.requireNonNull(context, "context must not be null");
            Objects.requireNonNull(action, "action must not be null");
            authorizedActions.add(action);
        }

        @Override
        public WorkflowFormSchema schemaFor(WorkflowFormContext context, WorkflowFormAction action) {
            return context.schema();
        }

        @Override
        public Map<String, Object> initialData(WorkflowFormContext context) {
            return initialFormData;
        }

        @Override
        public Map<String, Object> load(WorkflowFormContext context, BizRef bizRef) {
            return submittedData;
        }

        @Override
        public WorkflowFormSaveResult validateAndSave(WorkflowFormContext context, Map<String, Object> data) {
            submittedContext = context;
            submittedData = Map.copyOf(data);
            return new WorkflowFormSaveResult(
                    new BizRef("company_profile", "PROFILE-1001"),
                    responseSummary
            );
        }
    }

    private static final class CapturingWorkflowGraphExecutionScheduler implements WorkflowGraphExecutionScheduler {

        private final List<ScheduleWorkflowGraphExecutionCommand> commands = new ArrayList<>();
        private CapturingWorkflowRunExecutionAuthorityRepository authorityRepository;
        private boolean authorityPresentWhenScheduled;

        @Override
        public void schedule(ScheduleWorkflowGraphExecutionCommand command) {
            authorityPresentWhenScheduled = authorityRepository != null
                    && authorityRepository.find(
                            command.tenantId(),
                            command.sourceAppId(),
                            command.workflowInstanceId()
                    ).isPresent();
            commands.add(command);
        }
    }

    private static final class CapturingWorkflowRunExecutionAuthorityRepository
            implements WorkflowRunExecutionAuthorityRepository {

        private final List<WorkflowRunExecutionAuthority> authorities = new ArrayList<>();

        @Override
        public void insert(WorkflowRunExecutionAuthority authority) {
            authorities.add(authority);
        }

        @Override
        public Optional<WorkflowRunExecutionAuthority> find(
                Long tenantId,
                Long sourceAppId,
                Long workflowInstanceId
        ) {
            return authorities.stream()
                    .filter(authority -> authority.tenantId().equals(tenantId))
                    .filter(authority -> authority.sourceAppId().equals(sourceAppId))
                    .filter(authority -> authority.workflowInstanceId().equals(workflowInstanceId))
                    .findFirst();
        }
    }

    private static final class TestWorkflowTemplateRepository implements WorkflowTemplateRepository {
        @Override public java.util.List<HistoryRevision> pageExactHistory(Long appId, Long tenant, String code, int offset, int limit) { throw new UnsupportedOperationException("History tested in PostgreSQL"); }
        @Override public long countExactHistory(Long appId, Long tenant, String code) { throw new UnsupportedOperationException("History tested in PostgreSQL"); }
        @Override public java.util.Optional<HistoryRevision> findExactHistory(Long appId, Long tenant, String code, Long id) { throw new UnsupportedOperationException("History tested in PostgreSQL"); }
        @Override public java.util.Optional<io.saasforge.workflow.core.WorkflowTemplate> findExactLatest(Long appId, Long tenant, String code, boolean published) { throw new UnsupportedOperationException("History tested in PostgreSQL"); }

        @Override
        public synchronized void insert(WorkflowTemplate template) {
            if (templates.stream().anyMatch(existing -> Objects.equals(existing.appId(), template.appId())
                    && Objects.equals(existing.tenantId(), template.tenantId())
                    && existing.flowCode().equals(template.flowCode()) && existing.version() == template.version())) {
                throw new org.springframework.dao.DuplicateKeyException("workflow template identity already exists");
            }
            templates.add(template);
        }
        @Override
        public java.util.Optional<io.saasforge.workflow.core.WorkflowTemplate> findExactByVersion(Long appId, Long ownerTenantId, String flowCode, int version) {
            throw new AssertionError("Unused test capability: WorkflowTemplateRepository.findExactByVersion");
        }
        @Override
        public java.util.Optional<io.saasforge.workflow.core.template.LockedWorkflowTemplateRevision> findExactByVersionForUpdate(
            Long appId, Long ownerTenantId, String flowCode, int version
    ) {
            throw new AssertionError("Unused test capability: WorkflowTemplateRepository.findExactByVersionForUpdate");
        }
        @Override
        public boolean publishExact(io.saasforge.workflow.core.template.LockedWorkflowTemplateRevision expected, io.saasforge.workflow.core.template.WorkflowTemplatePublicationFields publication) {
            throw new AssertionError("Unused test capability: WorkflowTemplateRepository.publishExact");
        }
        @Override
        public boolean publishSealedExact(io.saasforge.workflow.core.template.LockedWorkflowTemplateRevision expected, io.saasforge.workflow.core.template.WorkflowTemplatePublicationFields publication) {
            throw new AssertionError("Unused test capability: WorkflowTemplateRepository.publishSealedExact");
        }
        @Override
        public boolean compileSealedExact(io.saasforge.workflow.core.template.LockedWorkflowTemplateRevision expected, io.saasforge.workflow.core.template.WorkflowTemplateCompilationFields compilation) {
            throw new AssertionError("Unused test capability: WorkflowTemplateRepository.compileSealedExact");
        }
        @Override
        public boolean archiveExact(io.saasforge.workflow.core.template.LockedWorkflowTemplateRevision expected, io.saasforge.workflow.core.template.WorkflowTemplateModification modification) {
            throw new AssertionError("Unused test capability: WorkflowTemplateRepository.archiveExact");
        }
        @Override
        public io.saasforge.workflow.core.template.WorkflowTemplateCatalogPage page(Long appId, Long tenantId, io.saasforge.workflow.core.template.WorkflowTemplateCatalogQuery query) {
            throw new AssertionError("Unused test capability: WorkflowTemplateRepository.page");
        }
        @Override
        public java.util.List<io.saasforge.workflow.core.template.WorkflowTemplateVersionItem> listVersions(Long appId, Long tenantId, String flowCode) {
            throw new AssertionError("Unused test capability: WorkflowTemplateRepository.listVersions");
        }










        private final List<WorkflowTemplate> templates = new ArrayList<>();

        @Override
        public synchronized void save(WorkflowTemplate template) {
            templates.removeIf(existing -> Objects.equals(existing.appId(), template.appId())
                    && Objects.equals(existing.tenantId(), template.tenantId())
                    && existing.flowCode().equals(template.flowCode())
                    && existing.version() == template.version());
            templates.add(template.id() != null ? template : new WorkflowTemplate((long) templates.size() + 50000,
                template.appId(),
                template.tenantId(),
                template.flowCode(),
                template.flowName(),
                template.flowMode(),
                template.version(),
                template.status(),
                template.serviceScope(),
                template.nodes(),
                template.templateConfig(),
                template.graphDefinition(),
                template.compiledPayload(),
                template.contentHash(),
                template.description(),
                template.publishedAt(), template.audit()));
        }

        @Override
        public Optional<WorkflowTemplate> findCurrentPublishedForStart(Long appId, Long tenantId, String flowCode) {
            return findCurrentPublished(appId, tenantId, flowCode);
        }

        @Override
        public Optional<WorkflowTemplate> findByIdForRuntime(Long appId, Long tenantId, Long templateId) {
            return templates.stream().filter(template -> template.id().equals(templateId) && template.appId().equals(appId)
                    && (template.tenantId() == null || template.tenantId().equals(tenantId))).findFirst();
        }

        @Override
        public synchronized Optional<WorkflowTemplate> findCurrentPublished(
                Long appId,
                Long tenantId,
                String flowCode
        ) {
            return templates.stream()
                    .filter(template -> template.appId().equals(appId))
                    .filter(template -> template.flowCode().equals(flowCode))
                    .filter(template -> template.tenantId() == null || template.tenantId().equals(tenantId))
                    .filter(template -> template.status() == WorkflowTemplateStatus.PUBLISHED)
                    .max(Comparator
                            .comparing((WorkflowTemplate template) ->
                                    template.tenantId() != null && template.tenantId().equals(tenantId))
                            .thenComparingInt(WorkflowTemplate::version));
        }

        @Override
        public synchronized Optional<WorkflowTemplate> findByVersion(
                Long appId,
                Long tenantId,
                String flowCode,
                int version
        ) {
            return templates.stream()
                    .filter(template -> template.appId().equals(appId))
                    .filter(template -> Objects.equals(template.tenantId(), tenantId))
                    .filter(template -> template.flowCode().equals(flowCode))
                    .filter(template -> template.version() == version)
                    .findFirst();
        }

        @Override
        public Optional<WorkflowTemplate> findByVersionForUpdate(
                Long appId,
                Long tenantId,
                String flowCode,
                int version
        ) {
            return findByVersion(appId, tenantId, flowCode, version);
        }

        @Override
        public synchronized Optional<WorkflowTemplate> findLatestTenantVersion(
                Long appId,
                Long tenantId,
                String flowCode
        ) {
            return templates.stream()
                    .filter(template -> template.appId().equals(appId))
                    .filter(template -> Objects.equals(template.tenantId(), tenantId))
                    .filter(template -> template.flowCode().equals(flowCode))
                    .max(Comparator.comparingInt(WorkflowTemplate::version));
        }
    }

    private static final class TestWorkflowInstanceRepository implements WorkflowInstanceRepository {
        @Override
        public boolean existsActiveByTemplate(Long sourceAppId, Long tenantId, String flowCode, int flowVersion) {
            throw new AssertionError("Unused test capability: WorkflowInstanceRepository.existsActiveByTemplate");
        }
        @Override
        public boolean existsActiveByAppTemplate(Long sourceAppId, String flowCode, int flowVersion) {
            throw new AssertionError("Unused test capability: WorkflowInstanceRepository.existsActiveByAppTemplate");
        }





        private final Map<Long, WorkflowInstance> instances = new LinkedHashMap<>();
        private WorkflowInstancePageQuery lastPageQuery;
        private WorkflowInstancePage pageResult = new WorkflowInstancePage(List.of(), 0);

        @Override
        public synchronized void save(WorkflowInstance instance) {
            instances.put(instance.instanceId(), instance);
        }

        @Override
        public synchronized Optional<WorkflowInstance> findById(Long instanceId) {
            return Optional.ofNullable(instances.get(instanceId));
        }

        @Override
        public synchronized Optional<WorkflowInstance> findById(Long tenantId, Long instanceId) {
            return Optional.ofNullable(instances.get(instanceId))
                    .filter(instance -> instance.tenantId().equals(tenantId));
        }

        @Override
        public synchronized Optional<WorkflowInstance> findByIdForUpdate(Long tenantId, Long instanceId) {
            return findById(tenantId, instanceId);
        }

        @Override
        public synchronized WorkflowInstancePage page(WorkflowInstancePageQuery query) {
            lastPageQuery = query;
            return pageResult;
        }
    }

    private static final class TestWorkflowGraphRunRepository implements WorkflowGraphRunRepository {
        @Override
        public java.util.List<io.saasforge.workflow.core.runtime.WorkflowNodeRun> findDueRetryNodeRuns(
            Long tenantId,
            Long instanceId,
            java.time.Instant dueAt,
            int limit
    ) {
            throw new AssertionError("Unused test capability: WorkflowGraphRunRepository.findDueRetryNodeRuns");
        }
        @Override
        public java.util.Optional<io.saasforge.workflow.core.runtime.WorkflowJoinSnapshot> findJoinSnapshotForUpdate(
            Long tenantId,
            Long instanceId,
            String joinActivationKey
    ) {
            throw new AssertionError("Unused test capability: WorkflowGraphRunRepository.findJoinSnapshotForUpdate");
        }
        @Override
        public java.util.List<io.saasforge.workflow.core.runtime.WorkflowApprovalTask> findDueApprovalTasks(
            Long tenantId,
            Long instanceId,
            java.time.Instant now,
            int limit
    ) {
            throw new AssertionError("Unused test capability: WorkflowGraphRunRepository.findDueApprovalTasks");
        }
        @Override
        public void updateToken(io.saasforge.workflow.core.runtime.WorkflowToken token) {
            throw new AssertionError("Unused test capability: WorkflowGraphRunRepository.updateToken");
        }










        private final Map<Long, WorkflowNodeRun> nodeRuns = new LinkedHashMap<>();
        private final Map<Long, WorkflowNodeAttempt> attempts = new LinkedHashMap<>();
        private final Map<Long, WorkflowToken> tokens = new LinkedHashMap<>();
        private final Map<Long, WorkflowSignalSubscription> signalSubscriptions = new LinkedHashMap<>();
        private final Map<List<Object>, WorkflowSignalMessage> signalMessages = new LinkedHashMap<>();
        private final Map<Long, WorkflowApprovalTask> approvalTasks = new LinkedHashMap<>();
        private final Map<Long, WorkflowApprovalDecision> approvalDecisions = new LinkedHashMap<>();
        private final Map<Long, WorkflowJoinSnapshot> joinSnapshots = new LinkedHashMap<>();
        private final Map<Long, WorkflowBranchSnapshot> branchSnapshots = new LinkedHashMap<>();
        private final Map<String, Long> eventSequences = new LinkedHashMap<>();
        private final List<WorkflowRunEvent> events = new ArrayList<>();

        @Override
        public synchronized Optional<WorkflowNodeRun> findNodeRunForUpdate(Long tenantId, Long nodeRunId) {
            return Optional.ofNullable(nodeRuns.get(nodeRunId))
                    .filter(nodeRun -> nodeRun.tenantId().equals(tenantId));
        }

        @Override
        public Optional<WorkflowNodeAttempt> findAttemptForUpdate(Long tenantId, Long attemptId) {
            return Optional.ofNullable(attempts.get(attemptId))
                    .filter(attempt -> attempt.tenantId().equals(tenantId));
        }

        @Override
        public Optional<WorkflowSignalMessage> findSignalMessageForUpdate(
                Long tenantId,
                String signalType,
                String correlationKey,
                String messageId
        ) {
            return Optional.ofNullable(signalMessages.get(List.of(tenantId, signalType, correlationKey, messageId)));
        }

        @Override
        public Optional<WorkflowSignalSubscription> findSignalSubscription(Long tenantId, String signalType, String correlationKey) {
            return findSignalSubscriptionForUpdate(tenantId, signalType, correlationKey);
        }

        @Override
        public Optional<WorkflowSignalSubscription> findSignalSubscriptionForUpdate(
                Long tenantId,
                String signalType,
                String correlationKey
        ) {
            return signalSubscriptions.values().stream()
                    .filter(subscription -> subscription.tenantId().equals(tenantId))
                    .filter(subscription -> subscription.signalType().equals(signalType))
                    .filter(subscription -> subscription.correlationKey().equals(correlationKey))
                    .findFirst();
        }

        @Override
        public synchronized List<WorkflowNodeRun> findNodeRuns(Long tenantId, Long instanceId) {
            return nodeRuns.values().stream()
                    .filter(nodeRun -> nodeRun.tenantId().equals(tenantId))
                    .filter(nodeRun -> nodeRun.workflowInstanceId().equals(instanceId))
                    .sorted(Comparator.comparing(WorkflowNodeRun::id))
                    .toList();
        }

        @Override
        public synchronized List<WorkflowNodeRun> findReadyNodeRuns(Long tenantId, Long instanceId) {
            return findNodeRuns(tenantId, instanceId).stream()
                    .filter(nodeRun -> nodeRun.status() == WorkflowNodeRunStatus.READY)
                    .sorted(Comparator
                            .comparing(WorkflowNodeRun::readyAt, Comparator.nullsLast(Comparator.naturalOrder()))
                            .thenComparing(WorkflowNodeRun::id))
                    .toList();
        }

        @Override
        public synchronized List<WorkflowNodeAttempt> findAttempts(Long tenantId, Long instanceId) {
            return attempts.values().stream()
                    .filter(attempt -> attempt.tenantId().equals(tenantId))
                    .filter(attempt -> attempt.workflowInstanceId().equals(instanceId))
                    .sorted(Comparator.comparing(WorkflowNodeAttempt::nodeRunId)
                            .thenComparing(WorkflowNodeAttempt::attemptNo)
                            .thenComparing(WorkflowNodeAttempt::id))
                    .toList();
        }

        @Override
        public synchronized List<WorkflowToken> findTokens(Long tenantId, Long instanceId) {
            return tokens.values().stream()
                    .filter(token -> token.tenantId().equals(tenantId))
                    .filter(token -> token.workflowInstanceId().equals(instanceId))
                    .sorted(Comparator.comparing(WorkflowToken::createdAt)
                            .thenComparing(WorkflowToken::id))
                    .toList();
        }

        @Override
        public synchronized List<WorkflowSignalSubscription> findSignalSubscriptions(Long tenantId, Long instanceId) {
            return signalSubscriptions.values().stream()
                    .filter(subscription -> subscription.tenantId().equals(tenantId))
                    .filter(subscription -> subscription.workflowInstanceId().equals(instanceId))
                    .sorted(Comparator.comparing(WorkflowSignalSubscription::createdAt)
                            .thenComparing(WorkflowSignalSubscription::id))
                    .toList();
        }

        @Override
        public List<WorkflowSignalMessage> findInboxMessages(
                Long tenantId,
                String signalType,
                String correlationKey
        ) {
            return List.of();
        }

        @Override
        public List<WorkflowSignalMessage> findConsumedSignals(Long tenantId, Long instanceId) {
            return List.of();
        }

        @Override
        public List<WorkflowJoinArrival> findJoinArrivals(Long tenantId, Long instanceId, String joinActivationKey) {
            return List.of();
        }

        @Override
        public synchronized List<WorkflowJoinSnapshot> findJoinSnapshots(Long tenantId, Long instanceId) {
            return joinSnapshots.values().stream()
                    .filter(snapshot -> snapshot.tenantId().equals(tenantId))
                    .filter(snapshot -> snapshot.workflowInstanceId().equals(instanceId))
                    .sorted(Comparator.comparing(WorkflowJoinSnapshot::frozenAt)
                            .thenComparing(WorkflowJoinSnapshot::id))
                    .toList();
        }

        @Override
        public synchronized List<WorkflowBranchSnapshot> findBranchSnapshots(Long tenantId, Long instanceId) {
            return branchSnapshots.values().stream()
                    .filter(snapshot -> snapshot.tenantId().equals(tenantId))
                    .filter(snapshot -> snapshot.workflowInstanceId().equals(instanceId))
                    .sorted(Comparator.comparing(WorkflowBranchSnapshot::createdAt)
                            .thenComparing(WorkflowBranchSnapshot::id))
                    .toList();
        }

        @Override
        public synchronized Optional<WorkflowApprovalTask> findApprovalTaskForUpdate(Long tenantId, Long nodeRunId) {
            return approvalTasks.values().stream()
                    .filter(task -> task.tenantId().equals(tenantId))
                    .filter(task -> task.nodeRunId().equals(nodeRunId))
                    .findFirst();
        }

        @Override
        public synchronized List<WorkflowApprovalTask> findApprovalTasks(Long tenantId, Long instanceId) {
            return approvalTasks.values().stream()
                    .filter(task -> task.tenantId().equals(tenantId))
                    .filter(task -> task.workflowInstanceId().equals(instanceId))
                    .sorted(Comparator.comparing(WorkflowApprovalTask::createdAt)
                            .thenComparing(WorkflowApprovalTask::id))
                    .toList();
        }

        @Override
        public synchronized Optional<WorkflowApprovalDecision> findApprovalDecisionByActor(
                Long tenantId,
                Long approvalTaskId,
                String deciderType,
                String deciderId
        ) {
            return approvalDecisions.values().stream()
                    .filter(decision -> decision.tenantId().equals(tenantId))
                    .filter(decision -> decision.approvalTaskId().equals(approvalTaskId))
                    .filter(decision -> decision.deciderType().equals(deciderType))
                    .filter(decision -> decision.deciderId().equals(deciderId))
                    .findFirst();
        }

        @Override
        public synchronized List<WorkflowApprovalDecision> findApprovalDecisions(Long tenantId, Long approvalTaskId) {
            return approvalDecisions.values().stream()
                    .filter(decision -> decision.tenantId().equals(tenantId))
                    .filter(decision -> decision.approvalTaskId().equals(approvalTaskId))
                    .sorted(Comparator.comparing(WorkflowApprovalDecision::decidedAt)
                            .thenComparing(WorkflowApprovalDecision::id))
                    .toList();
        }

        @Override
        public synchronized List<WorkflowRunEvent> findEvents(Long tenantId, Long instanceId) {
            return events.stream()
                    .filter(event -> event.tenantId().equals(tenantId))
                    .filter(event -> event.workflowInstanceId().equals(instanceId))
                    .sorted(Comparator.comparingLong(WorkflowRunEvent::sequence))
                    .toList();
        }

        @Override
        public synchronized void insertNodeRun(WorkflowNodeRun nodeRun) {
            nodeRuns.put(nodeRun.id(), nodeRun);
        }

        @Override
        public void insertAttempt(WorkflowNodeAttempt attempt) {
            attempts.put(attempt.id(), attempt);
        }

        @Override
        public synchronized void insertBranchSnapshot(WorkflowBranchSnapshot snapshot) {
            branchSnapshots.put(snapshot.id(), snapshot);
        }

        @Override
        public synchronized void updateNodeRun(WorkflowNodeRun nodeRun) {
            nodeRuns.put(nodeRun.id(), nodeRun);
        }

        @Override
        public void updateAttempt(WorkflowNodeAttempt attempt) {
            attempts.put(attempt.id(), attempt);
        }

        @Override
        public synchronized int nextAttemptNo(Long tenantId, Long nodeRunId) {
            return attempts.values().stream()
                    .filter(attempt -> attempt.tenantId().equals(tenantId))
                    .filter(attempt -> attempt.nodeRunId().equals(nodeRunId))
                    .mapToInt(WorkflowNodeAttempt::attemptNo)
                    .max()
                    .orElse(0) + 1;
        }

        private synchronized WorkflowNodeAttempt createAttemptForReadyNode(
                Long tenantId,
                Long instanceId,
                String nodeKey
        ) {
            WorkflowNodeRun nodeRun = findReadyNodeRuns(tenantId, instanceId).stream()
                    .filter(candidate -> candidate.nodeKey().equals(nodeKey))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException("Ready node run not found: " + nodeKey));
            int attemptNo = nextAttemptNo(tenantId, nodeRun.id());
            WorkflowNodeAttempt attempt = new WorkflowNodeAttempt(
                    900_000L + attempts.size() + 1L,
                    tenantId,
                    instanceId,
                    nodeRun.id(),
                    attemptNo,
                    WorkflowNodeAttemptStatus.RUNNING,
                    nodeRun.nodeType().name(),
                    nodeRun.nodeKey(),
                    "input:" + nodeRun.id(),
                    "attempt:" + nodeRun.id() + ":" + attemptNo,
                    null,
                    null,
                    1L,
                    CLOCK.instant().plusSeconds(60),
                    CLOCK.instant(),
                    null,
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    nodeRun.readyAt() == null ? CLOCK.instant() : nodeRun.readyAt(),
                    nodeRun.readyAt() == null ? CLOCK.instant() : nodeRun.readyAt(),
                    0
            );
            insertAttempt(attempt);
            updateNodeRun(new WorkflowNodeRun(
                    nodeRun.id(),
                    nodeRun.tenantId(),
                    nodeRun.workflowInstanceId(),
                    nodeRun.nodeKey(),
                    nodeRun.nodeType(),
                    nodeRun.activationKey(),
                    nodeRun.iterationNo(),
                    nodeRun.iterationPath(),
                    nodeRun.branchGroupKey(),
                    nodeRun.joinEpoch(),
                    WorkflowNodeRunStatus.RUNNING,
                    nodeRun.inputRefs(),
                    nodeRun.outputRefs(),
                    nodeRun.selectedPorts(),
                    nodeRun.error(),
                    nodeRun.draftPayload(),
                    nodeRun.draftClientRevision(),
                    nodeRun.draftSavedByType(),
                    nodeRun.draftSavedById(),
                    nodeRun.draftSavedAt(),
                    nodeRun.deadlineAt(),
                    nodeRun.readyAt(),
                    nodeRun.readyAt() == null ? CLOCK.instant() : nodeRun.readyAt(),
                    null,
                    nodeRun.createdAt(),
                    nodeRun.readyAt() == null ? CLOCK.instant() : nodeRun.readyAt(),
                    nodeRun.versionNo()
            ));
            return attempt;
        }

        @Override
        public synchronized void insertToken(WorkflowToken token) {
            tokens.put(token.id(), token);
        }

        @Override
        public void recordJoinArrival(WorkflowJoinArrival arrival) {
            throw new UnsupportedOperationException("join arrivals are not used by this test");
        }

        @Override
        public synchronized void insertJoinSnapshot(WorkflowJoinSnapshot snapshot) {
            joinSnapshots.put(snapshot.id(), snapshot);
        }

        @Override
        public synchronized void insertApprovalTask(WorkflowApprovalTask task) {
            approvalTasks.put(task.id(), task);
        }

        @Override
        public synchronized void updateApprovalTask(WorkflowApprovalTask task) {
            approvalTasks.put(task.id(), task);
        }

        @Override
        public synchronized void insertApprovalDecision(WorkflowApprovalDecision decision) {
            approvalDecisions.put(decision.id(), decision);
        }

        @Override
        public void saveSignalMessageIfAbsent(WorkflowSignalMessage message, Instant receivedAt) {
            signalMessages.putIfAbsent(List.of(message.tenantId(), message.signalType(), message.correlationKey(), message.messageId()), message);
        }

        @Override
        public void insertSignalSubscription(WorkflowSignalSubscription subscription) {
            signalSubscriptions.put(subscription.id(), subscription);
        }

        @Override
        public void updateSignalSubscription(WorkflowSignalSubscription subscription) {
            signalSubscriptions.put(subscription.id(), subscription);
        }

        @Override
        public synchronized long nextEventSequence(Long tenantId, Long instanceId) {
            return eventSequences.getOrDefault(eventKey(tenantId, instanceId), 0L) + 1L;
        }

        @Override
        public synchronized void appendEvent(
                Long tenantId,
                Long instanceId,
                long sequence,
                String eventType,
                Map<String, Object> payload,
                Instant occurredAt
        ) {
            eventSequences.put(eventKey(tenantId, instanceId), sequence);
            events.add(new WorkflowRunEvent(
                    tenantId,
                    instanceId,
                    sequence,
                    eventType,
                    Map.copyOf(payload),
                    occurredAt
            ));
        }

        private static String eventKey(Long tenantId, Long instanceId) {
            return tenantId + ":" + instanceId;
        }
    }
}
