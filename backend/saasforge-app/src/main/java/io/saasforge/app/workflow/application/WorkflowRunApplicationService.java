package io.saasforge.app.workflow.application;

import io.saasforge.agent.application.security.AgentRunIdentitySnapshotFactory;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthority;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthorityRepository;
import io.saasforge.app.web.exception.ResourceNotFoundException;
import io.saasforge.security.SecurityContext;
import io.saasforge.workflow.core.BizRef;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstancePage;
import io.saasforge.workflow.core.WorkflowInstancePageQuery;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.form.WorkflowFormAction;
import io.saasforge.workflow.core.form.WorkflowFormActionPolicy;
import io.saasforge.workflow.core.form.WorkflowFormContext;
import io.saasforge.workflow.core.form.WorkflowFormDataValidator;
import io.saasforge.workflow.core.form.WorkflowFormSaveResult;
import io.saasforge.workflow.core.form.WorkflowFormSchema;
import io.saasforge.workflow.core.form.WorkflowFormSchemaCodec;
import io.saasforge.workflow.core.form.WorkflowFormSchemaValidator;
import io.saasforge.workflow.core.runtime.AcceptWorkflowAttemptResultCommand;
import io.saasforge.workflow.core.runtime.DecideWorkflowApprovalCommand;
import io.saasforge.workflow.core.runtime.GetGraphFormCommand;
import io.saasforge.workflow.core.runtime.GraphWorkflowEngine;
import io.saasforge.workflow.core.runtime.GraphWorkflowFormView;
import io.saasforge.workflow.core.runtime.SaveGraphFormDraftCommand;
import io.saasforge.workflow.core.runtime.StartGraphWorkflowCommand;
import io.saasforge.workflow.core.runtime.SubmitGraphFormCommand;
import io.saasforge.workflow.core.runtime.ValidateGraphFormSubmissionCommand;
import io.saasforge.workflow.core.runtime.WorkflowApprovalDecision;
import io.saasforge.workflow.core.runtime.WorkflowApprovalTask;
import io.saasforge.workflow.core.runtime.WorkflowBranchSnapshot;
import io.saasforge.workflow.core.runtime.WorkflowJoinSnapshot;
import io.saasforge.workflow.core.runtime.WorkflowNodeAttempt;
import io.saasforge.workflow.core.runtime.WorkflowNodeRun;
import io.saasforge.workflow.core.runtime.WorkflowRunEvent;
import io.saasforge.workflow.core.runtime.WorkflowSignalService;
import io.saasforge.workflow.core.runtime.WorkflowToken;
import io.saasforge.workflow.core.signal.WorkflowSignalMessage;
import io.saasforge.workflow.core.signal.WorkflowSignalSubscription;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.port.form.WorkflowFormHandler;
import io.saasforge.workflow.port.form.WorkflowFormHandlerRegistry;
import io.saasforge.workflow.port.graph.WorkflowGraphRunRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

@Service
public class WorkflowRunApplicationService {

    private final GraphWorkflowEngine graphWorkflowEngine;
    private final WorkflowSignalService signalService;
    private final WorkflowInstanceRepository instanceRepository;
    private final WorkflowGraphRunRepository graphRepository;
    private final WorkflowFormHandlerRegistry formHandlerRegistry;
    private final WorkflowFormSchemaValidator formSchemaValidator;
    private final WorkflowFormDataValidator formDataValidator;
    private final WorkflowGraphExecutionScheduler graphExecutionScheduler;
    private final AgentRunIdentitySnapshotFactory identitySnapshotFactory;
    private final WorkflowRunExecutionAuthorityRepository executionAuthorities;
    private final Clock clock;

    public WorkflowRunApplicationService(
            GraphWorkflowEngine graphWorkflowEngine,
            WorkflowSignalService signalService,
            WorkflowInstanceRepository instanceRepository,
            WorkflowGraphRunRepository graphRepository,
            WorkflowFormHandlerRegistry formHandlerRegistry,
            WorkflowFormSchemaValidator formSchemaValidator,
            WorkflowFormDataValidator formDataValidator,
            WorkflowGraphExecutionScheduler graphExecutionScheduler,
            AgentRunIdentitySnapshotFactory identitySnapshotFactory,
            WorkflowRunExecutionAuthorityRepository executionAuthorities,
            Clock clock
    ) {
        this.graphWorkflowEngine = Objects.requireNonNull(graphWorkflowEngine, "graphWorkflowEngine must not be null");
        this.signalService = Objects.requireNonNull(signalService, "signalService must not be null");
        this.instanceRepository = Objects.requireNonNull(instanceRepository, "instanceRepository must not be null");
        this.graphRepository = Objects.requireNonNull(graphRepository, "graphRepository must not be null");
        this.formHandlerRegistry = Objects.requireNonNull(formHandlerRegistry, "formHandlerRegistry must not be null");
        this.formSchemaValidator = Objects.requireNonNull(formSchemaValidator, "formSchemaValidator must not be null");
        this.formDataValidator = Objects.requireNonNull(formDataValidator, "formDataValidator must not be null");
        this.graphExecutionScheduler = Objects.requireNonNull(
                graphExecutionScheduler,
                "graphExecutionScheduler must not be null"
        );
        this.identitySnapshotFactory = Objects.requireNonNull(
                identitySnapshotFactory,
                "identitySnapshotFactory must not be null"
        );
        this.executionAuthorities = Objects.requireNonNull(
                executionAuthorities,
                "executionAuthorities must not be null"
        );
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public WorkflowInstance start(StartWorkflowRunCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        return start(command.context(), command.flowCode(), command.inputRefs(), null, null);
    }

    // Manual admission owns the surrounding transaction and the per-request lock.
    WorkflowInstance start(SecurityContext caller, String flowCode, Map<String, Object> input,
            StartGraphWorkflowCommand.Publication publication, WorkflowRunExecutionAuthority.ManualStart manualStart) {
        if ((publication == null) != (manualStart == null)) {
            throw new IllegalArgumentException("Manual workflow start requires both publication and request binding");
        }
        SecurityContext context = requireScopedContext(caller);
        AgentRunIdentitySnapshot identitySnapshot = identitySnapshotFactory.snapshot(context);
        WorkflowInstance run = graphWorkflowEngine.start(new StartGraphWorkflowCommand(
                context.appId(),
                context.tenantId(),
                flowCode,
                input,
                publication
        ));
        executionAuthorities.insert(new WorkflowRunExecutionAuthority(
                run.tenantId(),
                run.sourceAppId(),
                run.instanceId(),
                identitySnapshot,
                clock.instant(),
                manualStart
        ));
        scheduleGraphExecution(context, run, "STARTED", "start:" + run.instanceId() + ":" + run.versionNo());
        return run;
    }

    @Transactional(readOnly = true)
    public WorkflowInstance get(SecurityContext context, Long runId) {
        SecurityContext scoped = requireScopedContext(context);
        Long requiredRunId = Objects.requireNonNull(runId, "runId must not be null");
        return instanceRepository.findById(scoped.appId(), scoped.tenantId(), requiredRunId)
                .orElseThrow(() -> new ResourceNotFoundException("workflow run not found: " + requiredRunId));
    }

    @Transactional(readOnly = true)
    public WorkflowInstancePage page(SecurityContext context, WorkflowRunPageQuery query) {
        SecurityContext scoped = requireScopedContext(context);
        WorkflowRunPageQuery requiredQuery = Objects.requireNonNull(query, "query must not be null");
        return instanceRepository.page(new WorkflowInstancePageQuery(
                scoped.appId(),
                scoped.tenantId(),
                requiredQuery.flowCode(),
                requiredQuery.status(),
                requiredQuery.createdFrom(),
                requiredQuery.createdTo(),
                requiredQuery.pageNo(),
                requiredQuery.pageSize()
        ));
    }

    @Transactional(readOnly = true)
    public List<WorkflowNodeRun> listNodes(SecurityContext context, Long runId) {
        WorkflowInstance run = get(context, runId);
        return graphRepository.findNodeRuns(run.tenantId(), run.instanceId());
    }

    @Transactional(readOnly = true)
    public List<WorkflowNodeAttempt> listAttempts(SecurityContext context, Long runId) {
        WorkflowInstance run = get(context, runId);
        return graphRepository.findAttempts(run.tenantId(), run.instanceId());
    }

    @Transactional(readOnly = true)
    public WorkflowNodeAttempt getAttempt(SecurityContext context, Long runId, Long attemptId) {
        WorkflowInstance run = get(context, runId);
        Long requiredAttemptId = Objects.requireNonNull(attemptId, "attemptId must not be null");
        return graphRepository.findAttempts(run.tenantId(), run.instanceId()).stream()
                .filter(attempt -> attempt.id().equals(requiredAttemptId))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException(
                        "workflow attempt not found: " + requiredAttemptId
                ));
    }

    @Transactional(readOnly = true)
    public WorkflowRunRuntime getRuntime(SecurityContext context, Long runId) {
        WorkflowInstance run = get(context, runId);
        List<WorkflowNodeRun> nodeRuns = graphRepository.findNodeRuns(run.tenantId(), run.instanceId());
        List<WorkflowNodeAttempt> attempts = graphRepository.findAttempts(run.tenantId(), run.instanceId());
        List<WorkflowToken> tokens = graphRepository.findTokens(run.tenantId(), run.instanceId());
        List<WorkflowSignalSubscription> signalSubscriptions = graphRepository.findSignalSubscriptions(
                run.tenantId(),
                run.instanceId()
        );
        List<WorkflowRunEvent> events = graphRepository.findEvents(run.tenantId(), run.instanceId());
        List<WorkflowApprovalTask> approvalTasks = graphRepository.findApprovalTasks(run.tenantId(), run.instanceId());
        List<WorkflowApprovalDecision> approvalDecisions = graphRepository.findApprovalDecisionsForTasks(
                run.tenantId(), approvalTasks.stream().map(WorkflowApprovalTask::id).toList());
        List<WorkflowJoinSnapshot> joinSnapshots = graphRepository.findJoinSnapshots(run.tenantId(), run.instanceId());
        List<WorkflowBranchSnapshot> branchSnapshots = graphRepository.findBranchSnapshots(
                run.tenantId(),
                run.instanceId()
        );
        return WorkflowRunRuntime.from(
                run,
                nodeRuns,
                attempts,
                tokens,
                signalSubscriptions,
                events,
                approvalTasks,
                approvalDecisions,
                joinSnapshots,
                branchSnapshots
        ).withActions(approvalActions(context, run, nodeRuns, approvalTasks, approvalDecisions), false);
    }

    @Transactional(readOnly = true)
    public io.saasforge.workflow.core.WorkflowTemplate getTemplate(SecurityContext context, Long runId) {
        WorkflowInstance run = get(context, runId);
        return graphWorkflowEngine.templateForRun(run.tenantId(), run.instanceId());
    }

    @Transactional(readOnly = true)
    public WorkflowRunRuntime getRuntimeSummary(SecurityContext context, Long runId) {
        WorkflowInstance run = get(context, runId);
        List<WorkflowNodeRun> fetched = graphRepository.findNodeRunsForSummary(run.tenantId(), runId, 201);
        List<WorkflowNodeRun> nodes = fetched.stream().limit(200).toList();
        List<WorkflowApprovalTask> tasks = graphRepository.findApprovalTasksForNodes(run.tenantId(), runId,
                nodes.stream().map(WorkflowNodeRun::id).toList());
        List<WorkflowApprovalDecision> decisions = graphRepository.findApprovalDecisionsForActor(run.tenantId(),
                tasks.stream().map(WorkflowApprovalTask::id).toList(), context.actor().actorType().name(),
                String.valueOf(context.actor().actorId()));
        return WorkflowRunRuntime.from(run, nodes, List.of(), List.of(), List.of(), List.of(),
                tasks, List.of(), List.of()).withActions(approvalActions(context, run, nodes, tasks, decisions), fetched.size() > 200)
                .withCounts(graphRepository.runtimeStatusCounts(run.tenantId(), runId),
                        graphRepository.findNextWakeupAt(run.tenantId(), runId).orElse(null));
    }

    @Transactional(readOnly = true)
    public EventsPage eventsPage(SecurityContext context, Long runId, long afterSequence, int limit) {
        if (afterSequence < 0 || limit < 1 || limit > 200) {
            throw new IllegalArgumentException("afterSequence must be nonnegative and limit between 1 and 200");
        }
        WorkflowInstance run = get(context, runId);
        List<WorkflowRunEvent> fetched = graphRepository.findEventsAfter(run.tenantId(), runId, afterSequence, limit + 1);
        List<WorkflowRunEvent> page = fetched.stream().limit(limit).toList();
        return new EventsPage(page, page.isEmpty() ? afterSequence : page.getLast().sequence(), fetched.size() > limit);
    }

    @Transactional(readOnly = true)
    public NodeDetail nodeDetail(SecurityContext context, Long runId, Long nodeRunId) {
        WorkflowInstance run = get(context, runId);
        WorkflowNodeRun node = graphRepository.findNodeRun(run.tenantId(), runId, nodeRunId)
                .orElseThrow(() -> new ResourceNotFoundException("workflow node run not found: " + nodeRunId));
        List<WorkflowApprovalTask> tasks = graphRepository.findApprovalTasksForNodes(run.tenantId(), runId, List.of(nodeRunId));
        List<WorkflowApprovalDecision> decisions = graphRepository.findApprovalDecisionsForTasks(run.tenantId(),
                tasks.stream().map(WorkflowApprovalTask::id).toList(), 101);
        List<WorkflowNodeAttempt> attempts = graphRepository.findNodeAttempts(run.tenantId(), runId, nodeRunId, 101);
        List<WorkflowToken> tokens = graphRepository.findNodeTokens(run.tenantId(), runId, node, 101);
        return new NodeDetail(node, attempts.stream().limit(100).toList(), tokens.stream().limit(100).toList(),
                tasks, decisions.stream().limit(100).toList(), approvalActions(context, run, List.of(node), tasks,
                        graphRepository.findApprovalDecisionsForActor(run.tenantId(), tasks.stream().map(WorkflowApprovalTask::id).toList(),
                                context.actor().actorType().name(), String.valueOf(context.actor().actorId()))),
                attempts.size() > 100, tokens.size() > 100, decisions.size() > 100,
                graphRepository.findNodeJoinSnapshots(run.tenantId(), runId, node),
                graphRepository.findNodeBranchSnapshots(run.tenantId(), runId, nodeRunId));
    }

    public record EventsPage(List<WorkflowRunEvent> events, long nextSequence, boolean hasMore) { }

    public record NodeDetail(WorkflowNodeRun nodeRun, List<WorkflowNodeAttempt> attempts, List<WorkflowToken> tokens,
                             List<WorkflowApprovalTask> approvalTasks, List<WorkflowApprovalDecision> approvalDecisions,
                             Map<Long, List<String>> allowedApprovalActions, boolean attemptsTruncated, boolean tokensTruncated, boolean approvalDecisionsTruncated,
                             List<WorkflowJoinSnapshot> joinSnapshots, List<WorkflowBranchSnapshot> branchSnapshots) { }

    private Map<Long, List<String>> approvalActions(SecurityContext context, WorkflowInstance run,
            List<WorkflowNodeRun> nodeRuns, List<WorkflowApprovalTask> tasks, List<WorkflowApprovalDecision> decisions) {
        Map<Long, List<String>> actions = new LinkedHashMap<>();
        if (tasks.isEmpty()) { return Map.of(); }
        var template = graphWorkflowEngine.templateForRun(run.tenantId(), run.instanceId());
        Map<Long, WorkflowNodeRun> nodes = nodeRuns.stream().collect(java.util.stream.Collectors.toMap(WorkflowNodeRun::id, node -> node));
        List<String> actorKeys = approvalDecisionActorKeys(context);
        for (WorkflowApprovalTask task : tasks) {
            WorkflowNodeRun node = nodes.get(task.nodeRunId());
            boolean allowed = node != null && node.status() == io.saasforge.workflow.core.runtime.WorkflowNodeRunStatus.WAITING_APPROVAL
                    && run.status() == WorkflowInstanceStatus.ACTIVE
                    && task.status() == io.saasforge.workflow.core.runtime.WorkflowApprovalTaskStatus.ACTIVE
                    && task.deadlineAt().isAfter(clock.instant())
                    && context.hasPermission("workflow:run:approval-decide")
                    && new io.saasforge.workflow.port.approval.WorkflowApprovalCandidateSet(task.candidateKeys()).allowsAny(actorKeys)
                    && decisions.stream().noneMatch(decision -> decision.approvalTaskId().equals(task.id())
                        && decision.deciderType().equals(context.actor().actorType().name())
                        && decision.deciderId().equals(String.valueOf(context.actor().actorId())));
            List<String> ports = allowed ? io.saasforge.workflow.core.runtime.WorkflowApprovalConfig.DECISION_PORTS.stream()
                    .filter(port -> template.graphDefinition().edges().stream().anyMatch(edge ->
                            edge.sourceNodeKey().equals(node.nodeKey()) && edge.sourcePort().equals(port))).toList() : List.of();
            actions.put(task.id(), ports);
        }
        return Map.copyOf(actions);
    }

    @Transactional(readOnly = true)
    public GraphWorkflowFormView getForm(SecurityContext context, Long runId, Long nodeRunId) {
        SecurityContext scoped = requireScopedContext(context);
        WorkflowInstance run = get(scoped, runId);
        GraphWorkflowFormView view = graphWorkflowEngine.getForm(new GetGraphFormCommand(
                run.tenantId(), run.instanceId(), nodeRunId));
        Optional<FormAccess> access = authorizeGraphForm(scoped, run, view, WorkflowFormAction.VIEW);
        List<String> actions = new java.util.ArrayList<>(List.of("VIEW"));
        if (run.status() == WorkflowInstanceStatus.ACTIVE
                && view.status() == io.saasforge.workflow.core.runtime.WorkflowNodeRunStatus.READY) {
            for (WorkflowFormAction action : WorkflowFormActionPolicy.configuredActions(view.actionSchema())) {
                String permission = action == WorkflowFormAction.SAVE_DRAFT
                        ? "workflow:run:form-save-draft" : "workflow:run:form-submit";
                if (!scoped.hasPermission(permission)) { continue; }
                try {
                    authorizeGraphForm(scoped, run, view, action);
                    actions.add(action.name());
                } catch (io.saasforge.error.ApplicationException denied) {
                    if (denied.errorType() != io.saasforge.error.ErrorType.FORBIDDEN) { throw denied; }
                }
            }
        }
        Map<String, Object> actionSchema = new LinkedHashMap<>(view.actionSchema());
        actionSchema.put("allowedActions", List.copyOf(actions));
        actionSchema.put("allowedPorts", graphWorkflowEngine.templateForRun(run.tenantId(), run.instanceId())
                .graphDefinition().edges().stream().filter(edge -> edge.sourceNodeKey().equals(view.nodeKey()))
                .map(io.saasforge.workflow.core.graph.WorkflowGraphEdge::sourcePort).distinct().toList());
        GraphWorkflowFormView actionable = WorkflowGraphFormProjection.withActions(view, actionSchema);
        if (access.isEmpty()) { return actionable; }
        FormAccess authorized = access.orElseThrow();
        BizRef bizRef = bizRefFromInputRefs(authorized.context().nodeRun().outputRefs());
        if (bizRef == null) { bizRef = bizRefFromInputRefs(authorized.context().nodeRun().inputRefs()); }
        Map<String, Object> data = new LinkedHashMap<>(Objects.requireNonNull(bizRef == null
                ? authorized.handler().initialData(authorized.context())
                : authorized.handler().load(authorized.context(), bizRef), "handler form data must not be null"));
        data.putAll(view.draftPayload());
        return WorkflowGraphFormProjection.visible(actionable, authorized.schema(), data);
    }

    @Transactional
    public GraphWorkflowFormView saveFormDraft(SaveWorkflowRunFormDraftCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        SecurityContext context = requireScopedContext(command.context());
        WorkflowInstance run = lockFormRun(context, command.runId(), command.nodeRunId(), command.expectedVersionNo());
        GraphWorkflowFormView view = graphWorkflowEngine.getForm(new GetGraphFormCommand(
                run.tenantId(), run.instanceId(), command.nodeRunId()));
        authorizeGraphForm(context, run, view, WorkflowFormAction.SAVE_DRAFT)
                .ifPresent(access -> formDataValidator.validateForDraft(access.schema(), command.data()));
        WorkflowNodeRun saved = graphWorkflowEngine.saveFormDraft(new SaveGraphFormDraftCommand(
                run.tenantId(),
                run.instanceId(),
                command.nodeRunId(),
                command.data(),
                command.clientRevision(),
                context.actor().actorType().name(),
                String.valueOf(context.actor().actorId())
        ));
        return getForm(context, run.instanceId(), saved.id());
    }

    @Transactional
    public WorkflowInstance submitForm(SubmitWorkflowRunFormCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        SecurityContext context = requireScopedContext(command.context());
        WorkflowInstance run = lockFormRun(context, command.runId(), command.nodeRunId(), command.expectedVersionNo());
        Map<String, Object> outputRefs = graphFormOutputRefs(context, run, command);
        WorkflowInstance submitted = graphWorkflowEngine.submitForm(new SubmitGraphFormCommand(
                run.tenantId(),
                run.instanceId(),
                command.nodeRunId(),
                outputRefs,
                command.selectedPorts()
        ));
        scheduleGraphExecution(
                context,
                submitted,
                "FORM_SUBMITTED",
                "form:" + command.nodeRunId() + ":" + submitted.versionNo()
        );
        return submitted;
    }

    @Transactional(readOnly = true)
    public List<WorkflowRunEvent> listEvents(SecurityContext context, Long runId) {
        WorkflowInstance run = get(context, runId);
        return graphRepository.findEvents(run.tenantId(), run.instanceId());
    }

    @Transactional
    public WorkflowInstance receiveSignal(ReceiveWorkflowSignalCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        SecurityContext context = requireScopedContext(command.context());
        WorkflowInstance run = get(context, command.runId());
        if (graphRepository.findSignalSubscriptions(run.tenantId(), run.instanceId()).stream().anyMatch(subscription ->
                subscription.owned() && subscription.signalType().equals(command.signalType())
                        && subscription.correlationKey().equals(command.correlationKey()))) {
            throw new IllegalArgumentException("Owned workflow signals require a registered execution");
        }
        Instant occurredAt = command.occurredAt() == null ? clock.instant() : command.occurredAt();
        WorkflowSignalMessage message = new WorkflowSignalMessage(
                context.appId(),
                context.tenantId(),
                command.signalType(),
                command.correlationKey(),
                command.messageId(),
                command.payload(),
                occurredAt
        );
        signalService.receiveSignal(message);
        WorkflowInstance consumed = signalService.consumeSignal(
                run.tenantId(),
                run.instanceId(),
                command.signalType(),
                command.correlationKey(),
                command.messageId()
        );
        scheduleGraphExecution(
                context,
                consumed,
                "SIGNAL_CONSUMED",
                "signal:" + command.signalType() + ":" + command.correlationKey() + ":" + command.messageId()
        );
        return consumed;
    }

    @Transactional
    public WorkflowInstance acceptAttemptResult(AcceptWorkflowRunAttemptResultCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        SecurityContext context = requireScopedContext(command.context());
        WorkflowInstance run = get(context, command.runId());
        var attempt = getAttempt(context, run.instanceId(), command.attemptId());
        if ("HTTP".equals(attempt.executorType())) {
            throw new IllegalArgumentException("Workflow attempt requires its registered execution owner");
        }
        WorkflowInstance updated = graphWorkflowEngine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(
                run.tenantId(),
                run.instanceId(),
                command.attemptId(),
                command.result()
        ));
        scheduleGraphExecution(
                context,
                updated,
                "ATTEMPT_RESULT_ACCEPTED",
                "attempt:" + command.attemptId()
        );
        return updated;
    }

    @Transactional
    public WorkflowInstance decideApproval(DecideWorkflowRunApprovalCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        SecurityContext context = requireScopedContext(command.context());
        if (!context.hasPermission("workflow:run:approval-decide")) {
            throw new SecurityException("Workflow approval permission is required");
        }
        WorkflowInstance run = get(context, command.runId());
        WorkflowInstance updated = graphWorkflowEngine.decideApproval(new DecideWorkflowApprovalCommand(
                run.tenantId(),
                run.instanceId(),
                command.nodeRunId(),
                approvalDecisionOutputRefs(context, command.outputRefs()),
                command.selectedPorts(),
                approvalDecisionActorKeys(context)
        ));
        scheduleGraphExecution(
                context,
                updated,
                "APPROVAL_DECIDED",
                "approval:" + command.nodeRunId() + ":" + command.idempotencyKey()
        );
        return updated;
    }

    @Transactional
    public WorkflowInstance cancel(SecurityContext context, Long runId) {
        SecurityContext scoped = requireScopedContext(context);
        get(scoped, runId);
        return graphWorkflowEngine.cancel(scoped.appId(), scoped.tenantId(), runId,
                scoped.actor().actorType().name(), String.valueOf(scoped.actor().actorId()));
    }

    @Transactional
    public WorkflowInstance dispatch(DispatchWorkflowRunCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        SecurityContext context = requireScopedContext(command.context());
        String idempotencyKey = requireText(command.idempotencyKey(), "idempotencyKey");
        WorkflowInstance run = get(context, command.runId());
        scheduleGraphExecution(context, run, "MANUAL_DISPATCH", "manual:" + idempotencyKey);
        return run;
    }

    private WorkflowInstance lockFormRun(SecurityContext context, Long runId, Long nodeRunId, int expectedVersion) {
        WorkflowInstance run = instanceRepository.findByIdForUpdate(context.appId(), context.tenantId(), runId)
                .orElseThrow(() -> new ResourceNotFoundException("workflow run not found: " + runId));
        WorkflowNodeRun node = graphRepository.findNodeRunForUpdate(run.tenantId(), nodeRunId)
                .filter(value -> value.workflowInstanceId().equals(runId))
                .orElseThrow(() -> new ResourceNotFoundException("workflow node run not found: " + nodeRunId));
        if (node.versionNo() != expectedVersion) {
            throw new io.saasforge.error.ApplicationException(io.saasforge.error.ErrorType.CONFLICT,
                    "WORKFLOW_FORM_REVISION_CONFLICT", "The workflow form changed; reload before saving");
        }
        return run;
    }

    private Optional<FormAccess> authorizeGraphForm(SecurityContext context, WorkflowInstance run,
                                    GraphWorkflowFormView view, WorkflowFormAction action) {
        if (action != WorkflowFormAction.VIEW) { requireConfiguredFormAction(view, action); }
        Optional<String> code = formCode(view.formConfig());
        if (code.isEmpty() || "GENERIC".equals(view.formConfig().get("mode"))) {
            return Optional.empty();
        }
        WorkflowFormHandler handler = formHandlerRegistry.find(code.orElseThrow())
                .orElseThrow(() -> new IllegalStateException("workflow form handler is not registered: " + code.orElseThrow()));
        WorkflowFormSchema schema = WorkflowFormSchemaCodec.decodeFromNodeConfig(Map.of("form", view.formConfig()))
                .orElseThrow(() -> new IllegalStateException("Graph FORM config.form is not configured"));
        formSchemaValidator.validate(schema, handler.contract());
        WorkflowFormContext formContext = formContextFor(context, run, view, schema);
        handler.authorize(formContext, action);
        WorkflowFormSchema projected = Objects.requireNonNull(handler.schemaFor(formContext, action), "handler schema required");
        formSchemaValidator.validateSubset(schema, projected);
        return Optional.of(new FormAccess(handler, formContext, projected));
    }

    private static void requireConfiguredFormAction(GraphWorkflowFormView view, WorkflowFormAction action) {
        if (!WorkflowFormActionPolicy.configuredActions(view.actionSchema()).contains(action)) {
            throw new io.saasforge.error.ApplicationException(io.saasforge.error.ErrorType.FORBIDDEN,
                    "WORKFLOW_FORM_ACTION_NOT_ALLOWED", "The workflow form does not allow this action");
        }
    }

    private record FormAccess(WorkflowFormHandler handler, WorkflowFormContext context, WorkflowFormSchema schema) { }

    private Map<String, Object> graphFormOutputRefs(
            SecurityContext context,
            WorkflowInstance run,
            SubmitWorkflowRunFormCommand command
    ) {
        GraphWorkflowFormView formView = graphWorkflowEngine.validateFormSubmission(
                new ValidateGraphFormSubmissionCommand(
                        run.tenantId(),
                        run.instanceId(),
                        command.nodeRunId(),
                        command.selectedPorts()
                )
        );
        requireConfiguredFormAction(formView, WorkflowFormAction.SUBMIT);
        Optional<String> configuredFormCode = formCode(formView.formConfig());
        if (configuredFormCode.isEmpty()) {
            return command.data();
        }
        Optional<WorkflowFormHandler> handler = formHandlerRegistry.find(configuredFormCode.orElseThrow());
        if (handler.isEmpty()) {
            if ("GENERIC".equals(formView.formConfig().get("mode"))) {
                return command.data();
            }
            throw new IllegalStateException("workflow form handler is not registered: " + configuredFormCode.orElseThrow());
        }
        WorkflowFormSchema schema = WorkflowFormSchemaCodec.decodeFromNodeConfig(Map.of("form", formView.formConfig()))
                .orElseThrow(() -> new IllegalStateException("Graph FORM config.form is not configured"));
        WorkflowFormHandler workflowFormHandler = handler.orElseThrow();
        formSchemaValidator.validate(schema, workflowFormHandler.contract());
        WorkflowFormContext formContext = formContextFor(context, run, formView, schema);
        workflowFormHandler.authorize(formContext, WorkflowFormAction.SUBMIT);
        WorkflowFormSchema writableSchema = Objects.requireNonNull(
                workflowFormHandler.schemaFor(formContext, WorkflowFormAction.SUBMIT),
                "handler writable schema must not be null"
        );
        formSchemaValidator.validateSubset(schema, writableSchema);
        formDataValidator.validateForSubmit(writableSchema, command.data());
        WorkflowFormSaveResult saved = Objects.requireNonNull(
                workflowFormHandler.validateAndSave(formContext, Map.copyOf(command.data())),
                "handler save result must not be null"
        );
        return outputRefs(saved);
    }

    private Map<String, Object> approvalDecisionOutputRefs(
            SecurityContext context,
            Map<String, Object> decisionOutputRefs
    ) {
        Map<String, Object> outputRefs = new LinkedHashMap<>(decisionOutputRefs);
        outputRefs.put("decidedByType", context.actor().actorType().name());
        outputRefs.put("decidedById", String.valueOf(context.actor().actorId()));
        outputRefs.put("decidedAt", clock.instant().toString());
        return Map.copyOf(outputRefs);
    }

    private List<String> approvalDecisionActorKeys(SecurityContext context) {
        LinkedHashSet<String> keys = new LinkedHashSet<>();
        keys.add(context.actor().actorType().name() + ":" + context.actor().actorId());
        context.roleCodes().forEach(roleCode -> keys.add("ROLE:" + roleCode));
        context.orgIds().forEach(orgId -> keys.add("ORG:" + orgId));
        return List.copyOf(keys);
    }

    private void scheduleGraphExecution(
            SecurityContext context,
            WorkflowInstance run,
            String triggerReason,
            String triggerKey
    ) {
        if (run.status() != WorkflowInstanceStatus.ACTIVE) {
            return;
        }
        graphExecutionScheduler.schedule(new ScheduleWorkflowGraphExecutionCommand(
                run.tenantId(),
                run.sourceAppId(),
                run.instanceId(),
                triggerReason,
                triggerKey,
                context.actor().actorType(),
                context.actor().actorId()
        ));
    }


    private WorkflowFormContext formContextFor(SecurityContext context, WorkflowInstance run,
            GraphWorkflowFormView view, WorkflowFormSchema schema) {
        WorkflowNodeRun nodeRun = graphRepository.findNodeRun(run.tenantId(), run.instanceId(), view.nodeRunId())
                .orElseThrow(() -> new IllegalStateException("Graph form node run was not found"));
        return new WorkflowFormContext(context, run, view, nodeRun, schema);
    }

    private static Optional<String> formCode(Map<String, Object> formConfig) {
        Object value = formConfig.get("formCode");
        if (value instanceof String text && !text.isBlank()) {
            return Optional.of(text.trim());
        }
        return Optional.empty();
    }

    private static BizRef bizRefFromInputRefs(Map<String, Object> inputRefs) {
        Object nestedBizRef = inputRefs.get("bizRef");
        if (nestedBizRef instanceof Map<?, ?> rawMap) {
            String bizType = text(rawMap.get("bizType"));
            String bizId = text(rawMap.get("bizId"));
            if (bizType != null && bizId != null) {
                return new BizRef(bizType, bizId);
            }
        }
        String bizType = text(inputRefs.get("bizType"));
        String bizId = text(inputRefs.get("bizId"));
        return bizType == null || bizId == null ? null : new BizRef(bizType, bizId);
    }

    private static Map<String, Object> outputRefs(WorkflowFormSaveResult saved) {
        Map<String, Object> outputRefs = new LinkedHashMap<>(saved.responseSummary());
        outputRefs.put("bizRef", Map.of(
                "bizType", saved.bizRef().bizType(),
                "bizId", saved.bizRef().bizId()
        ));
        return Map.copyOf(outputRefs);
    }

    private static String text(Object value) {
        if (!(value instanceof String text) || text.isBlank()) {
            return null;
        }
        return text.trim();
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value.trim();
    }

    private static SecurityContext requireScopedContext(SecurityContext context) {
        SecurityContext scoped = Objects.requireNonNull(context, "context must not be null");
        if (scoped.appId() == null || scoped.appId() <= 0) {
            throw new IllegalStateException("SecurityContext appId must be trusted and non-empty");
        }
        if (scoped.tenantId() == null || scoped.tenantId() <= 0) {
            throw new IllegalStateException("SecurityContext tenantId must be trusted and non-empty");
        }
        return scoped;
    }
}
