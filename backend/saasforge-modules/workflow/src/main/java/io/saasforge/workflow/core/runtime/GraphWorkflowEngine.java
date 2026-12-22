package io.saasforge.workflow.core.runtime;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.persistence.DatabaseTimestampPrecision;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.graph.CompiledWorkflowGraph;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.graph.WorkflowJoinConfig;
import io.saasforge.workflow.core.graph.WorkflowLoopConfig;
import io.saasforge.workflow.core.graph.WorkflowLoopOutputConfig;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.signal.WorkflowSignalSubscription;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.port.WorkflowRuntimeTransactions;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import io.saasforge.workflow.port.approval.WorkflowApprovalCandidateQuery;
import io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver;
import io.saasforge.workflow.port.approval.WorkflowApprovalCandidateSet;
import io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotification;
import io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier;
import io.saasforge.workflow.port.graph.WorkflowOwnedSignalWait;
import io.saasforge.workflow.port.graph.WorkflowGraphRunRepository;
import io.saasforge.workflow.port.graph.WorkflowNodeExecutor;
import io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public final class GraphWorkflowEngine {

    private static final int START_MAX_CONTROL_STEPS = 100;
    private static final String TOKEN_CONSUMED = "CONSUMED";
    private static final String TOKEN_PENDING = "PENDING";
    private static final String TOKEN_CANCELLED = "CANCELLED";
    private static final String DEFAULT_SUCCESS_PORT = "success";
    private static final String LOOP_BODY_PORT = "body";

    private final WorkflowTemplateRepository templateRepository;
    private final WorkflowInstanceRepository instanceRepository;
    private final WorkflowGraphRunRepository graphRepository;
    private final WorkflowNativeConditionEvaluator nativeConditionEvaluator;
    private final WorkflowNodeExecutorResolver executorResolver;
    private final WorkflowApprovalCandidateResolver approvalCandidateResolver;
    private final WorkflowApprovalTaskNotifier approvalTaskNotifier;
    private final WorkflowLoopReducerRegistry loopReducerRegistry;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final WorkflowPublishedReleaseLoader releaseLoader;
    private final WorkflowRuntimeTransactions transactions;
    private final Map<WorkflowNodeType, WorkflowOwnedSignalWait> ownedWaits;

    public GraphWorkflowEngine(WorkflowTemplateRepository templateRepository,
            WorkflowInstanceRepository instanceRepository, WorkflowGraphRunRepository graphRepository,
            WorkflowNodeExecutorResolver executorResolver, WorkflowApprovalCandidateResolver approvalCandidateResolver,
            WorkflowApprovalTaskNotifier approvalTaskNotifier, WorkflowLoopReducerRegistry loopReducerRegistry,
            Supplier<Long> idSupplier, Clock clock, WorkflowPublishedReleaseLoader releaseLoader,
            WorkflowRuntimeTransactions transactions, WorkflowNativeConditionEvaluator nativeConditionEvaluator) {
        this(templateRepository, instanceRepository, graphRepository, executorResolver, approvalCandidateResolver,
                approvalTaskNotifier, loopReducerRegistry, idSupplier, clock, releaseLoader, transactions,
                nativeConditionEvaluator, List.of());
    }

    public GraphWorkflowEngine(WorkflowTemplateRepository templateRepository,
            WorkflowInstanceRepository instanceRepository, WorkflowGraphRunRepository graphRepository,
            WorkflowNodeExecutorResolver executorResolver, WorkflowApprovalCandidateResolver approvalCandidateResolver,
            WorkflowApprovalTaskNotifier approvalTaskNotifier, WorkflowLoopReducerRegistry loopReducerRegistry,
            Supplier<Long> idSupplier, Clock clock, WorkflowPublishedReleaseLoader releaseLoader,
            WorkflowRuntimeTransactions transactions, WorkflowNativeConditionEvaluator nativeConditionEvaluator,
            List<WorkflowOwnedSignalWait> ownedWaits) {
        this.ownedWaits = ownedWaits.stream().collect(Collectors.toUnmodifiableMap(
                WorkflowOwnedSignalWait::nodeType, wait -> wait));
        this.nativeConditionEvaluator = Objects.requireNonNull(nativeConditionEvaluator, "nativeConditionEvaluator");
        this.releaseLoader = Objects.requireNonNull(releaseLoader, "releaseLoader");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.templateRepository = Objects.requireNonNull(templateRepository, "templateRepository must not be null");
        this.instanceRepository = Objects.requireNonNull(instanceRepository, "instanceRepository must not be null");
        this.graphRepository = Objects.requireNonNull(graphRepository, "graphRepository must not be null");

        this.executorResolver = Objects.requireNonNull(executorResolver, "executorResolver must not be null");
        this.approvalCandidateResolver = Objects.requireNonNull(
                approvalCandidateResolver,
                "approvalCandidateResolver must not be null"
        );
        this.approvalTaskNotifier = Objects.requireNonNull(
                approvalTaskNotifier,
                "approvalTaskNotifier must not be null"
        );
        this.loopReducerRegistry = Objects.requireNonNull(loopReducerRegistry, "loopReducerRegistry must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public WorkflowInstance start(StartGraphWorkflowCommand command) {
        return transactions.required(() -> startInTransaction(command));
    }

    private WorkflowInstance startInTransaction(StartGraphWorkflowCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        Instant now = clock.instant();
        WorkflowTemplate template = templateRepository.findCurrentPublishedForStart(
                        command.sourceAppId(),
                        command.tenantId(),
                        command.flowCode()
                )
                .orElseThrow(() -> WorkflowRuntimeException.publishedTemplateNotFound(command.flowCode()));
        if (command.expectedPublication() != null) {
            command.expectedPublication().requireMatch(template);
        }
        if (template.flowMode() != WorkflowFlowMode.GRAPH) {
            throw WorkflowRuntimeException.modeNotSupported(template.flowMode());
        }
        WorkflowPublishedReleaseLoader.ValidatedRelease release = releaseLoader.loadSelectedForStart(
                template, command.sourceAppId(), command.tenantId(), command.flowCode());
        CompiledWorkflowGraph graph = executableGraph(release);
        Map<String, WorkflowNodeTemplate> nodesByKey = indexNodes(template);
        Long instanceId = idSupplier.get();
        WorkflowInstance instance = new WorkflowInstance(command.tenantId(), command.sourceAppId(), instanceId, template.flowCode(), WorkflowFlowMode.GRAPH, template.version(), WorkflowInstanceStatus.ACTIVE, now, null, null, now, now, 0, template.id(), release.contentHash());
        instanceRepository.save(instance);
        WorkflowNodeRun startNodeRun = createNodeRun(
                instance,
                nodesByKey.get(graph.startNodeKey()),
                command.inputRefs(),
                command.inputRefs(),
                defaultSuccessPortsFor(graph.startNodeKey(), graph),
                now
        );
        graphRepository.insertNodeRun(startNodeRun);
        appendEvent(instance, "NODE_SUCCEEDED", Map.of("nodeKey", startNodeRun.nodeKey()), now);
        advanceControls(command.tenantId(), instanceId, START_MAX_CONTROL_STEPS);
        return instanceRepository.findById(command.tenantId(), instanceId)
                .orElse(instance);
    }

    public WorkflowInstance acceptAttemptResult(AcceptWorkflowAttemptResultCommand command) {
        return transactions.required(() -> acceptAttemptResultInTransaction(command));
    }

    private WorkflowInstance acceptAttemptResultInTransaction(AcceptWorkflowAttemptResultCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        WorkflowInstance instance = instanceRepository.findByIdForUpdate(command.tenantId(), command.workflowInstanceId())
                .orElseThrow(() -> new IllegalStateException(
                        "Workflow instance not found: " + command.workflowInstanceId()
                ));
        WorkflowNodeAttempt attempt = graphRepository.findAttemptForUpdate(command.tenantId(), command.attemptId())
                .orElseThrow(() -> new IllegalStateException("Workflow node attempt not found: " + command.attemptId()));
        if (!attempt.workflowInstanceId().equals(command.workflowInstanceId())) {
            throw new IllegalStateException("Workflow node attempt does not belong to instance");
        }
        if (instance.status() != WorkflowInstanceStatus.ACTIVE) {
            appendEvent(instance, "NODE_ATTEMPT_LATE", Map.of("attemptId", attempt.id()), clock.instant());
            return instance;
        }
        if (isAcceptedTerminal(attempt.status())) {
            if (attempt.status() == WorkflowNodeAttemptStatus.UNKNOWN || attempt.status() == WorkflowNodeAttemptStatus.CANCELLED) {
                appendEvent(instance, "NODE_ATTEMPT_LATE", Map.of("attemptId", attempt.id()), clock.instant());
            }
            return instance;
        }
        WorkflowNodeRun nodeRun = graphRepository.findNodeRunForUpdate(command.tenantId(), attempt.nodeRunId())
                .orElseThrow(() -> new IllegalStateException("Workflow node run not found: " + attempt.nodeRunId()));
        if (!nodeRun.workflowInstanceId().equals(command.workflowInstanceId())) {
            throw new IllegalStateException("Workflow node run does not belong to instance");
        }

        Optional<WorkflowNodeAttempt> latest = graphRepository.findAttempts(instance.tenantId(), instance.instanceId())
                .stream().filter(candidate -> candidate.nodeRunId().equals(nodeRun.id()))
                .max(Comparator.comparingInt(WorkflowNodeAttempt::attemptNo).thenComparing(WorkflowNodeAttempt::id));
        if (latest.isPresent() && !latest.orElseThrow().id().equals(attempt.id())
                || isNodeTerminal(nodeRun.status()) || nodeRun.status() == WorkflowNodeRunStatus.RECONCILIATION_REQUIRED) {
            appendEvent(instance, "NODE_ATTEMPT_LATE", Map.of("attemptId", attempt.id()), clock.instant());
            return instance;
        }
        var signal = command.result() instanceof WorkflowNodeExecutionResult.WaitingSignal waiting ? waiting : null;
        var owner = signal == null ? null : ownedWaits.get(nodeRun.nodeType());
        if (owner != null && !owner.signalType().equals(signal.signalType())) {
            throw new IllegalStateException("Workflow owned wait requires its registered executor");
        }
        Instant now = clock.instant();
        if (owner == null && (attempt.status() == WorkflowNodeAttemptStatus.RUNNING || attempt.leaseUntil() != null)
                && !attempt.recoveryAt().isAfter(now)) {
            reconcileAttempt(instance, nodeRun, attempt, now);
            return instance;
        }
        WorkflowTemplate template = findTemplateForInstance(instance);
        CompiledWorkflowGraph graph = executableGraph(releaseLoader.loadForInstance(instance));
        WorkflowOwnedSignalWait.Admission admission = null;
        if (owner != null && attempt.recoveryAt().isAfter(now)) {
            admission = owner.prepare(instance, nodeRun, attempt, indexNodes(template).get(nodeRun.nodeKey()));
        }
        now = clock.instant();
        AcceptedResult acceptedResult;
        if (owner != null && !attempt.recoveryAt().isAfter(now)) {
            var refusal = owner.expired();
            acceptedResult = mapOwnedSignalFailure(nodeRun, graph, false, refusal.safeCode(), refusal.output());
            signal = null;
        } else {
            if (admission != null) {
                Instant deadline = DatabaseTimestampPrecision.microseconds(now.plus(admission.budget()));
                signal = new WorkflowNodeExecutionResult.WaitingSignal(signal.signalType(), signal.correlationKey(),
                        signal.inputSchema(), deadline);
            }
            acceptedResult = mapResult(nodeRun, signal != null ? signal : command.result(), graph);
        }
        if (command.result() instanceof WorkflowNodeExecutionResult.WaitingApproval waitingApproval) {
            try {
                ensureApprovalTask(instance, nodeRun, attempt, waitingApproval, now);
            } catch (InvalidApprovalCandidates invalid) {
                acceptedResult = mapResult(nodeRun, new WorkflowNodeExecutionResult.TerminalFailure(
                        "WORKFLOW_APPROVAL_CANDIDATES_INVALID", "Approval candidates cannot satisfy the configured policy"), graph);
            }
        }
        var acceptedAttempt = updateAttempt(attempt, acceptedResult, now);
        var acceptedRun = updateNodeRun(nodeRun, acceptedResult, now);
        graphRepository.updateAttempt(acceptedAttempt);
        graphRepository.updateNodeRun(acceptedRun);
        if (signal != null) {
            WorkflowSignalSubscription subscription = new WorkflowSignalSubscription(
                    idSupplier.get(),
                    instance.sourceAppId(),
                    instance.tenantId(),
                    instance.instanceId(),
                    nodeRun.id(),
                    signal.signalType(),
                    signal.correlationKey(),
                    successPortForSignal(nodeRun, graph),
                    "WAITING",
                    null,
                    now,
                    null,
                    now,
                    0,
                    admission != null
            );
            graphRepository.insertSignalSubscription(subscription);
            if (admission != null) {
                var refusal = admission.reservation().accept(subscription, signal.deadline()).orElse(null);
                if (refusal != null) {
                    now = clock.instant();
                    acceptedResult = mapOwnedSignalFailure(nodeRun, graph, false, refusal.safeCode(), refusal.output());
                    graphRepository.updateAttempt(updateAttempt(acceptedAttempt, acceptedResult, now));
                    graphRepository.updateNodeRun(updateNodeRun(acceptedRun, acceptedResult, now));
                    closeSubscription(subscription, "TIMED_OUT", now);
                }
            }
        }
        appendEvent(
                instance,
                "NODE_ATTEMPT_ACCEPTED",
                Map.of("nodeKey", nodeRun.nodeKey(), "attemptId", attempt.id(), "status", acceptedResult.nodeStatus().name()),
                now
        );
        if (!acceptedResult.selectedPorts().isEmpty()) {
            advanceControls(command.tenantId(), command.workflowInstanceId(), START_MAX_CONTROL_STEPS);
        }
        return instanceRepository.findById(command.tenantId(), command.workflowInstanceId())
                .orElse(instance);
    }

    public WorkflowInstance decideApproval(DecideWorkflowApprovalCommand command) {
        return transactions.required(() -> decideApprovalInTransaction(command));
    }

    private WorkflowInstance decideApprovalInTransaction(DecideWorkflowApprovalCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        WorkflowInstance instance = instanceRepository.findByIdForUpdate(command.tenantId(), command.workflowInstanceId())
                .orElseThrow(() -> new IllegalStateException(
                        "Workflow instance not found: " + command.workflowInstanceId()
                ));
        if (instance.status() != WorkflowInstanceStatus.ACTIVE) {
            throw new IllegalStateException("Workflow instance is not active: " + command.workflowInstanceId());
        }
        WorkflowNodeRun nodeRun = graphRepository.findNodeRunForUpdate(command.tenantId(), command.nodeRunId())
                .orElseThrow(() -> new IllegalStateException("Workflow node run not found: " + command.nodeRunId()));
        requireNodeRunBelongsToInstance(nodeRun, command.workflowInstanceId());
        if (nodeRun.nodeType() != WorkflowNodeType.APPROVAL) {
            throw new IllegalStateException("Graph APPROVAL node run required: " + nodeRun.nodeKey());
        }
        if (nodeRun.status() != WorkflowNodeRunStatus.WAITING_APPROVAL) {
            throw new IllegalStateException("Graph APPROVAL node run is not waiting: " + nodeRun.nodeKey());
        }
        WorkflowTemplate template = findTemplateForInstance(instance);
        CompiledWorkflowGraph graph = executableGraph(releaseLoader.loadForInstance(instance));
        WorkflowApprovalPolicy.requireDecisionPorts(command.selectedPorts());
        requireSelectedPortsPublished(nodeRun.nodeKey(), command.selectedPorts(), graph);
        WorkflowNodeAttempt attempt = latestWaitingApprovalAttempt(command.tenantId(), instance.instanceId(), nodeRun.id());
        Instant now = clock.instant();
        WorkflowApprovalTask task = findOrCreateApprovalTask(instance, nodeRun, attempt, now);
        if (task.status() != WorkflowApprovalTaskStatus.ACTIVE || !task.deadlineAt().isAfter(now)) {
            throw new IllegalStateException("Workflow approval task is expired or not open");
        }
        ApprovalActor actor = approvalActor(command.outputRefs(), nodeRun);
        WorkflowApprovalPolicy.requireCandidateAllowed(
                task,
                approvalActorCandidateKeys(actor, command.deciderCandidateKeys())
        );
        WorkflowApprovalDecision decision = new WorkflowApprovalDecision(
                idSupplier.get(),
                instance.tenantId(),
                instance.instanceId(),
                task.id(),
                nodeRun.id(),
                attempt.id(),
                actor.deciderType(),
                actor.deciderId(),
                WorkflowApprovalPolicy.decisionValue(command.selectedPorts()),
                command.outputRefs(),
                command.selectedPorts(),
                approvalDecidedAt(command.outputRefs(), now),
                now
        );
        if (graphRepository.findApprovalDecisionByActor(
                instance.tenantId(),
                task.id(),
                decision.deciderType(),
                decision.deciderId()
        ).isPresent()) {
            throw new IllegalStateException("Approval actor has already decided");
        }
        graphRepository.insertApprovalDecision(decision);
        List<WorkflowApprovalDecision> decisions = graphRepository.findApprovalDecisions(instance.tenantId(), task.id());
        if (!WorkflowApprovalPolicy.completed(task, decisions)) {
            appendEvent(
                    instance,
                    "APPROVAL_DECISION_RECORDED",
                    Map.of(
                            "nodeKey", nodeRun.nodeKey(),
                            "nodeRunId", nodeRun.id(),
                            "attemptId", attempt.id(),
                            "approvalTaskId", task.id(),
                            "decisionCount", decisions.size(),
                            "requiredApprovals", task.requiredApprovals()
                    ),
                    now
            );
            return instanceRepository.findById(command.tenantId(), command.workflowInstanceId())
                    .orElse(instance);
        }
        List<String> outcomePorts = WorkflowApprovalPolicy.outcome(task, decisions).selectedPorts();
        WorkflowApprovalTask completedTask = task.complete(now);
        graphRepository.updateApprovalTask(completedTask);
        Map<String, Object> approvalOutputRefs = approvalOutputRefs(command.outputRefs(), completedTask, decisions);
        AcceptedResult acceptedResult = new AcceptedResult(
                WorkflowNodeAttemptStatus.SUCCEEDED,
                WorkflowNodeRunStatus.SUCCEEDED,
                approvalOutputRefs,
                approvalOutputRefs,
                Map.of(),
                Map.of(),
                outcomePorts
        );
        graphRepository.updateAttempt(updateAttempt(attempt, acceptedResult, now));
        graphRepository.updateNodeRun(updateNodeRun(nodeRun, acceptedResult, now));
        appendEvent(
                instance,
                "APPROVAL_DECIDED",
                Map.of(
                        "nodeKey", nodeRun.nodeKey(),
                        "nodeRunId", nodeRun.id(),
                        "attemptId", attempt.id(),
                        "approvalTaskId", completedTask.id(),
                        "decisionCount", decisions.size(),
                        "selectedPorts", outcomePorts
                ),
                now
        );
        advanceControls(command.tenantId(), command.workflowInstanceId(), START_MAX_CONTROL_STEPS);
        approvalTaskNotifier.onApprovalTaskCompleted(approvalTaskNotification(instance, nodeRun, completedTask));
        return instanceRepository.findById(command.tenantId(), command.workflowInstanceId())
                .orElse(instance);
    }

    private WorkflowApprovalTask ensureApprovalTask(
            WorkflowInstance instance,
            WorkflowNodeRun nodeRun,
            WorkflowNodeAttempt attempt,
            WorkflowNodeExecutionResult.WaitingApproval waitingApproval,
            Instant now
    ) {
        return graphRepository.findApprovalTaskForUpdate(instance.tenantId(), nodeRun.id())
                .orElseGet(() -> {
                    WorkflowApprovalPolicy.Settings settings = WorkflowApprovalPolicy.resolve(
                            waitingApproval.policy(),
                            waitingApproval.assigneePolicy()
                    );
                    Long approvalTaskId = idSupplier.get();
                    List<String> candidateKeys = resolveApprovalCandidateKeys(
                            instance,
                            nodeRun,
                            approvalTaskId,
                            settings,
                            waitingApproval
                    );
                    try {
                        settings = WorkflowApprovalPolicy.resolveCandidates(waitingApproval.policy(), candidateKeys);
                        candidateKeys = settings.candidateKeys();
                    } catch (IllegalArgumentException | IllegalStateException invalid) {
                        throw new InvalidApprovalCandidates(invalid);
                    }
                    WorkflowApprovalTask task = new WorkflowApprovalTask(
                            approvalTaskId,
                            instance.tenantId(),
                            instance.instanceId(),
                            nodeRun.id(),
                            attempt.id(),
                            WorkflowApprovalTaskStatus.ACTIVE,
                            settings.mode(),
                            settings.requiredApprovals(),
                            candidateKeys,
                            waitingApproval.policy(),
                            waitingApproval.assigneePolicy(),
                            waitingApproval.decisionSchema(),
                            waitingApproval.deadline(),
                            now,
                            null,
                            now,
                            0
                    );
                    graphRepository.insertApprovalTask(task);
                    appendEvent(
                            instance,
                            "APPROVAL_TASK_CREATED",
                            Map.of(
                                    "nodeKey", nodeRun.nodeKey(),
                                    "nodeRunId", nodeRun.id(),
                                    "attemptId", attempt.id(),
                                    "approvalTaskId", task.id(),
                                    "policyMode", task.policyMode().name(),
                                    "requiredApprovals", task.requiredApprovals()
                            ),
                            now
                    );
                    approvalTaskNotifier.onApprovalTaskCreated(approvalTaskNotification(instance, nodeRun, task));
                    return task;
                });
    }

    private List<String> resolveApprovalCandidateKeys(
            WorkflowInstance instance,
            WorkflowNodeRun nodeRun,
            Long approvalTaskId,
            WorkflowApprovalPolicy.Settings settings,
            WorkflowNodeExecutionResult.WaitingApproval waitingApproval
    ) {
        WorkflowApprovalCandidateSet candidateSet = Objects.requireNonNull(
                approvalCandidateResolver.resolve(new WorkflowApprovalCandidateQuery(
                        instance.sourceAppId(),
                        instance.tenantId(),
                        instance.instanceId(),
                        nodeRun.id(),
                        approvalTaskId,
                        waitingApproval.assigneePolicy(),
                        settings.candidateKeys(),
                        nodeRun.inputRefs()
                )),
                "approval candidate resolver result must not be null"
        );
        return candidateSet.candidateKeys();
    }

    private static final class InvalidApprovalCandidates extends RuntimeException {
        private InvalidApprovalCandidates(RuntimeException cause) { super(cause); }
    }

    private WorkflowApprovalTask findOrCreateApprovalTask(
            WorkflowInstance instance,
            WorkflowNodeRun nodeRun,
            WorkflowNodeAttempt attempt,
            Instant now
    ) {
        return graphRepository.findApprovalTaskForUpdate(instance.tenantId(), nodeRun.id())
                .orElseGet(() -> ensureApprovalTask(
                        instance,
                        nodeRun,
                        attempt,
                        waitingApprovalFromAttempt(attempt),
                        now
                ));
    }

    private WorkflowNodeExecutionResult.WaitingApproval waitingApprovalFromAttempt(WorkflowNodeAttempt attempt) {
        Map<String, Object> result = attempt.result();
        return new WorkflowNodeExecutionResult.WaitingApproval(
                mapValue(result.get("policy"), "policy"),
                mapValue(result.get("assigneePolicy"), "assigneePolicy"),
                mapValue(result.get("decisionSchema"), "decisionSchema"),
                instantValue(result.get("deadline"), "deadline")
        );
    }

    private Map<String, Object> approvalOutputRefs(
            Map<String, Object> decisionOutputRefs,
            WorkflowApprovalTask task,
            List<WorkflowApprovalDecision> decisions
    ) {
        Map<String, Object> outputRefs = new LinkedHashMap<>(decisionOutputRefs);
        outputRefs.put("decision", WorkflowApprovalPolicy.outcome(task, decisions).selectedPorts().getFirst());
        outputRefs.put("approvalTaskId", String.valueOf(task.id()));
        outputRefs.put("approvalPolicyMode", task.policyMode().name());
        outputRefs.put("approvalRequiredApprovals", task.requiredApprovals());
        outputRefs.put("approvalCandidateCount", task.candidateKeys().size());
        outputRefs.put("approvalDecisionCount", decisions.size());
        return WorkflowRuntimeContracts.copyMap(outputRefs, "outputRefs");
    }

    private ApprovalActor approvalActor(Map<String, Object> outputRefs, WorkflowNodeRun nodeRun) {
        return new ApprovalActor(
                WorkflowRuntimeContracts.requireText(textValue(outputRefs.get("decidedByType"), null), "decidedByType"),
                WorkflowRuntimeContracts.requireText(textValue(outputRefs.get("decidedById"), null), "decidedById")
        );
    }

    private List<String> approvalActorCandidateKeys(ApprovalActor actor, List<String> deciderCandidateKeys) {
        LinkedHashSet<String> keys = new LinkedHashSet<>();
        keys.add(WorkflowApprovalPolicy.key(actor.deciderType(), actor.deciderId()));
        keys.addAll(deciderCandidateKeys);
        return List.copyOf(keys);
    }

    private AcceptedResult approvalTimeoutResult(
            WorkflowNodeRun nodeRun,
            WorkflowApprovalTask task,
            Optional<String> timeoutPort,
            CompiledWorkflowGraph graph
    ) {
        Map<String, Object> outputRefs = Map.of(
                "approvalTaskId", String.valueOf(task.id()),
                "approvalTaskStatus", WorkflowApprovalTaskStatus.TIMED_OUT.name()
        );
        if (timeoutPort.isPresent()) {
            List<String> selectedPorts = List.of(timeoutPort.orElseThrow());
            requireSelectedPortsPublished(nodeRun.nodeKey(), selectedPorts, graph);
            return new AcceptedResult(
                    WorkflowNodeAttemptStatus.TIMED_OUT,
                    WorkflowNodeRunStatus.SUCCEEDED,
                    outputRefs,
                    outputRefs,
                    Map.of(),
                    Map.of(),
                    selectedPorts
            );
        }
        Map<String, Object> error = Map.of(
                "errorCode", "APPROVAL_TIMEOUT",
                "safeSummary", "Approval task timed out",
                "approvalTaskId", String.valueOf(task.id())
        );
        return new AcceptedResult(
                WorkflowNodeAttemptStatus.TIMED_OUT,
                WorkflowNodeRunStatus.FAILED,
                outputRefs,
                Map.of(),
                Map.of(),
                error,
                List.of()
        );
    }

    private Optional<String> approvalTimeoutPort(WorkflowNodeTemplate node) {
        return Optional.ofNullable(textValue(node.config().get("timeoutPort"), null));
    }

    private WorkflowApprovalTaskNotification approvalTaskNotification(
            WorkflowInstance instance,
            WorkflowNodeRun nodeRun,
            WorkflowApprovalTask task
    ) {
        WorkflowNodeTemplate templateNode = indexNodes(findTemplateForInstance(instance)).get(nodeRun.nodeKey());
        String nodeName = templateNode == null ? nodeRun.nodeKey() : templateNode.nodeName();
        return new WorkflowApprovalTaskNotification(
                instance.sourceAppId(),
                instance.tenantId(),
                instance.instanceId(),
                instance.flowCode(),
                instance.flowVersion(),
                nodeRun.id(),
                nodeRun.nodeKey(),
                nodeName,
                task.id(),
                task.status(),
                task.candidateKeys(),
                task.assigneePolicy(),
                task.deadlineAt()
        );
    }

    private Instant approvalDecidedAt(Map<String, Object> outputRefs, Instant now) {
        Object value = outputRefs.get("decidedAt");
        if (value == null) {
            return now;
        }
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof String text && !text.isBlank()) {
            return Instant.parse(text.trim());
        }
        throw new IllegalStateException("APPROVAL decidedAt must be an ISO-8601 instant");
    }

    private String textValue(Object value, String defaultValue) {
        if (value instanceof String text && !text.isBlank()) {
            return text.trim();
        }
        if (value instanceof Number number) {
            return number.toString();
        }
        return defaultValue;
    }

    private Map<String, Object> mapValue(Object value, String name) {
        if (value == null) {
            return Map.of();
        }
        if (!(value instanceof Map<?, ?> rawMap)) {
            throw new IllegalStateException("APPROVAL attempt " + name + " must be an object");
        }
        Map<String, Object> copied = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : rawMap.entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw new IllegalStateException("APPROVAL attempt " + name + " key must be a string");
            }
            copied.put(key, entry.getValue());
        }
        return Map.copyOf(copied);
    }

    private Instant instantValue(Object value, String name) {
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof String text && !text.isBlank()) {
            return Instant.parse(text.trim());
        }
        throw new IllegalStateException("APPROVAL attempt " + name + " must be an ISO-8601 instant");
    }

    public GraphWorkflowFormView getForm(GetGraphFormCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        WorkflowInstance instance = instanceRepository.findById(command.tenantId(), command.workflowInstanceId())
                .orElseThrow(() -> new IllegalStateException(
                        "Workflow instance not found: " + command.workflowInstanceId()
                ));
        WorkflowNodeRun nodeRun = graphRepository.findNodeRuns(command.tenantId(), command.workflowInstanceId()).stream()
                .filter(candidate -> candidate.id().equals(command.nodeRunId()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Workflow node run not found: " + command.nodeRunId()));
        requireNodeRunBelongsToInstance(nodeRun, command.workflowInstanceId());
        WorkflowTemplate template = releaseLoader.loadForInstanceForRead(instance).template();
        WorkflowNodeTemplate formNode = requireFormTemplateNode(template, nodeRun);
        return formView(nodeRun, formNode);
    }

    public GraphWorkflowFormView validateFormSubmission(ValidateGraphFormSubmissionCommand command) {
        return transactions.required(() -> validateFormSubmissionInTransaction(command));
    }

    private GraphWorkflowFormView validateFormSubmissionInTransaction(ValidateGraphFormSubmissionCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        WorkflowInstance instance = instanceRepository.findByIdForUpdate(command.tenantId(), command.workflowInstanceId())
                .orElseThrow(() -> new IllegalStateException(
                        "Workflow instance not found: " + command.workflowInstanceId()
                ));
        requireActive(instance);
        WorkflowNodeRun nodeRun = graphRepository.findNodeRunForUpdate(command.tenantId(), command.nodeRunId())
                .orElseThrow(() -> new IllegalStateException("Workflow node run not found: " + command.nodeRunId()));
        requireNodeRunBelongsToInstance(nodeRun, command.workflowInstanceId());
        WorkflowTemplate template = findTemplateForInstance(instance);
        WorkflowNodeTemplate formNode = requireFormTemplateNode(template, nodeRun);
        requireReadyFormNodeRun(nodeRun);
        CompiledWorkflowGraph graph = executableGraph(releaseLoader.loadForInstance(instance));
        requireSelectedPortsPublished(nodeRun.nodeKey(), command.selectedPorts(), graph);
        return formView(nodeRun, formNode);
    }

    public WorkflowNodeRun saveFormDraft(SaveGraphFormDraftCommand command) {
        return transactions.required(() -> saveFormDraftInTransaction(command));
    }

    private WorkflowNodeRun saveFormDraftInTransaction(SaveGraphFormDraftCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        WorkflowInstance instance = instanceRepository.findByIdForUpdate(command.tenantId(), command.workflowInstanceId())
                .orElseThrow(() -> new IllegalStateException(
                        "Workflow instance not found: " + command.workflowInstanceId()
                ));
        requireActive(instance);
        WorkflowNodeRun nodeRun = graphRepository.findNodeRunForUpdate(command.tenantId(), command.nodeRunId())
                .orElseThrow(() -> new IllegalStateException("Workflow node run not found: " + command.nodeRunId()));
        requireNodeRunBelongsToInstance(nodeRun, command.workflowInstanceId());
        requireFormTemplateNode(findTemplateForInstance(instance), nodeRun);
        requireReadyFormNodeRun(nodeRun);

        Instant now = clock.instant();
        WorkflowNodeRun saved = new WorkflowNodeRun(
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
                nodeRun.status(),
                nodeRun.inputRefs(),
                nodeRun.outputRefs(),
                nodeRun.selectedPorts(),
                nodeRun.error(),
                command.draftPayload(),
                command.clientRevision(),
                command.savedByType(),
                command.savedById(),
                now,
                nodeRun.deadlineAt(),
                nodeRun.readyAt(),
                nodeRun.startedAt(),
                nodeRun.completedAt(),
                nodeRun.createdAt(),
                now,
                nodeRun.versionNo() + 1
        );
        graphRepository.updateNodeRun(saved);
        appendEvent(
                instance,
                "FORM_DRAFT_SAVED",
                Map.of("nodeKey", nodeRun.nodeKey(), "nodeRunId", nodeRun.id()),
                now
        );
        return saved;
    }

    public WorkflowInstance submitForm(SubmitGraphFormCommand command) {
        return transactions.required(() -> submitFormInTransaction(command));
    }

    private WorkflowInstance submitFormInTransaction(SubmitGraphFormCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        WorkflowInstance instance = instanceRepository.findByIdForUpdate(command.tenantId(), command.workflowInstanceId())
                .orElseThrow(() -> new IllegalStateException(
                        "Workflow instance not found: " + command.workflowInstanceId()
                ));
        requireActive(instance);
        WorkflowNodeRun nodeRun = graphRepository.findNodeRunForUpdate(command.tenantId(), command.nodeRunId())
                .orElseThrow(() -> new IllegalStateException("Workflow node run not found: " + command.nodeRunId()));
        requireNodeRunBelongsToInstance(nodeRun, command.workflowInstanceId());
        WorkflowTemplate template = findTemplateForInstance(instance);
        requireFormTemplateNode(template, nodeRun);
        requireReadyFormNodeRun(nodeRun);
        CompiledWorkflowGraph graph = executableGraph(releaseLoader.loadForInstance(instance));
        requireSelectedPortsPublished(nodeRun.nodeKey(), command.selectedPorts(), graph);
        Instant now = clock.instant();
        WorkflowNodeRun submitted = new WorkflowNodeRun(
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
                WorkflowNodeRunStatus.SUCCEEDED,
                nodeRun.inputRefs(),
                command.outputRefs(),
                command.selectedPorts(),
                Map.of(),
                Map.of(),
                null,
                null,
                null,
                null,
                nodeRun.deadlineAt(),
                nodeRun.readyAt(),
                nodeRun.startedAt() == null ? now : nodeRun.startedAt(),
                now,
                nodeRun.createdAt(),
                now,
                nodeRun.versionNo() + 1
        );
        graphRepository.updateNodeRun(submitted);
        appendNodeEvent(instance, submitted, now);
        if (!submitted.selectedPorts().isEmpty()) {
            advanceControls(command.tenantId(), command.workflowInstanceId(), START_MAX_CONTROL_STEPS);
        }
        return instanceRepository.findById(command.tenantId(), command.workflowInstanceId())
                .orElse(instance);
    }

    public int executeReadyNodes(ExecuteReadyGraphNodesCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        transactions.requireNoTransaction();
        advanceControls(command.tenantId(), command.workflowInstanceId(), START_MAX_CONTROL_STEPS);
        int executed = 0;
        while (executed < command.maxExecutions()) {
            Optional<ExecutionDispatch> dispatch = transactions.required(() -> prepareNextExecution(command));
            if (dispatch.isEmpty()) {
                return executed;
            }
            ExecutionDispatch execution = dispatch.orElseThrow();
            WorkflowNodeExecutionResult result;
            try {
                result = Objects.requireNonNull(
                        execution.executor().execute(execution.context()),
                        "workflow node executor result must not be null"
                );
            } catch (RuntimeException exception) {
                result = new WorkflowNodeExecutionResult.TerminalFailure(
                        "EXECUTOR_EXCEPTION",
                        safeExecutorFailureSummary(exception)
                );
            }
            acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(
                    command.tenantId(),
                    command.workflowInstanceId(),
                    execution.attempt().id(),
                    result
            ));
            executed += 1;
        }
        return executed;
    }

    public int rescheduleDueRetries(RescheduleDueGraphRetriesCommand command) {
        return transactions.required(() -> rescheduleDueRetriesInTransaction(command));
    }

    private int rescheduleDueRetriesInTransaction(RescheduleDueGraphRetriesCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        WorkflowInstance instance = instanceRepository.findByIdForUpdate(command.tenantId(), command.workflowInstanceId())
                .orElseThrow(() -> new IllegalStateException(
                        "Workflow instance not found: " + command.workflowInstanceId()
                ));
        if (instance.status() != WorkflowInstanceStatus.ACTIVE) {
            return 0;
        }
        Instant now = clock.instant();
        int rescheduled = 0;
        for (WorkflowNodeRun dueRun : graphRepository.findDueRetryNodeRuns(
                command.tenantId(),
                command.workflowInstanceId(),
                now,
                command.maxNodeRuns()
        )) {
            WorkflowNodeRun nodeRun = graphRepository.findNodeRunForUpdate(command.tenantId(), dueRun.id())
                    .orElseThrow(() -> new IllegalStateException("Workflow node run not found: " + dueRun.id()));
            if (nodeRun.status() != WorkflowNodeRunStatus.RETRY_SCHEDULED || !retryDue(nodeRun, now)) {
                continue;
            }
            WorkflowNodeRun ready = markRetryNodeRunReady(nodeRun, now);
            graphRepository.updateNodeRun(ready);
            appendEvent(
                    instance,
                    "NODE_RETRY_READY",
                    Map.of(
                            "nodeKey", ready.nodeKey(),
                            "nodeRunId", ready.id(),
                            "previousError", nodeRun.error()
                    ),
                    now
            );
            rescheduled += 1;
        }
        return rescheduled;
    }

    public int expireDueApprovals(ExpireDueWorkflowApprovalsCommand command) {
        return transactions.required(() -> expireDueApprovalsInTransaction(command));
    }

    private int expireDueApprovalsInTransaction(ExpireDueWorkflowApprovalsCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        WorkflowInstance instance = instanceRepository.findByIdForUpdate(command.tenantId(), command.workflowInstanceId())
                .orElseThrow(() -> new IllegalStateException(
                        "Workflow instance not found: " + command.workflowInstanceId()
                ));
        if (instance.status() != WorkflowInstanceStatus.ACTIVE) {
            return 0;
        }
        Instant now = clock.instant();
        WorkflowTemplate template = findTemplateForInstance(instance);
        CompiledWorkflowGraph graph = executableGraph(releaseLoader.loadForInstance(instance));
        Map<String, WorkflowNodeTemplate> nodesByKey = indexNodes(template);
        int expired = 0;
        for (WorkflowApprovalTask dueTask : graphRepository.findDueApprovalTasks(
                command.tenantId(),
                command.workflowInstanceId(),
                now,
                command.maxTasks()
        )) {
            WorkflowNodeRun nodeRun = graphRepository.findNodeRunForUpdate(command.tenantId(), dueTask.nodeRunId())
                    .orElseThrow(() -> new IllegalStateException(
                            "Workflow node run not found: " + dueTask.nodeRunId()
                    ));
            if (!nodeRun.workflowInstanceId().equals(command.workflowInstanceId())
                    || nodeRun.status() != WorkflowNodeRunStatus.WAITING_APPROVAL) {
                continue;
            }
            WorkflowApprovalTask task = graphRepository.findApprovalTaskForUpdate(command.tenantId(), nodeRun.id())
                    .orElseThrow(() -> new IllegalStateException(
                            "Workflow approval task not found for node run: " + nodeRun.id()
                    ));
            if (!task.id().equals(dueTask.id())
                    || task.status() != WorkflowApprovalTaskStatus.ACTIVE
                    || task.deadlineAt().isAfter(now)) {
                continue;
            }
            WorkflowNodeAttempt attempt = graphRepository.findAttemptForUpdate(command.tenantId(), task.attemptId())
                    .orElseThrow(() -> new IllegalStateException(
                            "Workflow node attempt not found: " + task.attemptId()
                    ));
            if (!attempt.workflowInstanceId().equals(command.workflowInstanceId())
                    || !attempt.nodeRunId().equals(nodeRun.id())
                    || attempt.status() != WorkflowNodeAttemptStatus.WAITING_APPROVAL) {
                continue;
            }
            WorkflowNodeTemplate node = nodesByKey.get(nodeRun.nodeKey());
            if (node == null) {
                throw new IllegalStateException("Workflow template node not found: " + nodeRun.nodeKey());
            }
            Optional<String> timeoutPort = approvalTimeoutPort(node);
            AcceptedResult acceptedResult = approvalTimeoutResult(nodeRun, task, timeoutPort, graph);
            WorkflowApprovalTask timedOutTask = task.timedOut(now);
            graphRepository.updateApprovalTask(timedOutTask);
            graphRepository.updateAttempt(updateAttempt(attempt, acceptedResult, now));
            graphRepository.updateNodeRun(updateNodeRun(nodeRun, acceptedResult, now));
            appendEvent(
                    instance,
                    "APPROVAL_TIMED_OUT",
                    Map.of(
                            "nodeKey", nodeRun.nodeKey(),
                            "nodeRunId", nodeRun.id(),
                            "attemptId", attempt.id(),
                            "approvalTaskId", timedOutTask.id(),
                            "selectedPorts", acceptedResult.selectedPorts()
                    ),
                    now
            );
            approvalTaskNotifier.onApprovalTaskTimedOut(approvalTaskNotification(instance, nodeRun, timedOutTask));
            if (!acceptedResult.selectedPorts().isEmpty()) {
                advanceControls(command.tenantId(), command.workflowInstanceId(), START_MAX_CONTROL_STEPS);
            }
            expired += 1;
        }
        return expired;
    }

    public void advanceControls(Long tenantId, Long instanceId, int maxSteps) {
        transactions.required(() -> {
            try { advanceControlsInTransaction(tenantId, instanceId, maxSteps); }
            catch (LoopBudgetExceeded failure) {
                WorkflowInstance instance = instanceRepository.findByIdForUpdate(tenantId, instanceId).orElseThrow();
                WorkflowNodeRun loop = graphRepository.findNodeRuns(tenantId, instanceId).stream()
                        .filter(run -> run.nodeKey().equals(failure.nodeKey))
                        .max(Comparator.comparing(WorkflowNodeRun::createdAt).thenComparing(WorkflowNodeRun::id)).orElseThrow();
                AcceptedResult failed = new AcceptedResult(WorkflowNodeAttemptStatus.TERMINAL_FAILED, WorkflowNodeRunStatus.FAILED,
                        Map.of(), Map.of(), Map.of(), Map.of("errorCode", "WORKFLOW_LOOP_BUDGET_EXCEEDED", "safeSummary", failure.getMessage()), List.of());
                graphRepository.updateNodeRun(updateNodeRun(loop, failed, clock.instant()));
                appendEvent(instance, "LOOP_BUDGET_EXCEEDED", Map.of("nodeKey", loop.nodeKey(), "nodeRunId", loop.id()), clock.instant());
            }
            return null;
        });
    }

    private void advanceControlsInTransaction(Long tenantId, Long instanceId, int maxSteps) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(instanceId, "instanceId must not be null");
        if (maxSteps < 1) {
            throw new IllegalArgumentException("maxSteps must be positive");
        }
        WorkflowInstance instance = instanceRepository.findByIdForUpdate(tenantId, instanceId)
                .orElseThrow(() -> new IllegalStateException("Workflow instance not found: " + instanceId));
        if (instance.status() != WorkflowInstanceStatus.ACTIVE || failedNodeCode(tenantId, instanceId).isPresent()) { return; }
        WorkflowTemplate template = findTemplateForInstance(instance);
        CompiledWorkflowGraph graph = executableGraph(releaseLoader.loadForInstance(instance));
        Map<String, WorkflowNodeTemplate> nodesByKey = indexNodes(template);
        Map<String, WorkflowToken> tokens = graphRepository.findTokens(tenantId, instanceId).stream()
                .collect(Collectors.toMap(WorkflowToken::tokenKey, token -> token));
        int steps = 0;
        boolean changed;
        do {
            changed = false;
            List<WorkflowNodeRun> nodeRuns = graphRepository.findNodeRuns(tenantId, instanceId);
            List<WorkflowNodeRun> visibleNodeRuns = new ArrayList<>(nodeRuns);
            Set<String> activationKeys = nodeRuns.stream()
                    .map(WorkflowNodeRun::activationKey)
                    .collect(Collectors.toCollection(LinkedHashSet::new));
            for (WorkflowNodeRun sourceRun : nodeRuns) {
                if (sourceRun.status() != WorkflowNodeRunStatus.SUCCEEDED
                        && sourceRun.status() != WorkflowNodeRunStatus.HANDLED_FAILURE) {
                    continue;
                }
                for (WorkflowGraphEdge edge : graph.outgoingEdges(sourceRun.nodeKey())) {
                    if (!sourceRun.selectedPorts().contains(edge.sourcePort())) {
                        continue;
                    }
                    WorkflowNodeTemplate targetNode = nodesByKey.get(edge.targetNodeKey());
                    TargetScope targetScope = targetScope(sourceRun, edge);
                    String targetActivationKey = WorkflowIterationPath.activationKey(
                            edge.targetNodeKey(),
                            targetScope.iterationPath()
                    );
                    Instant transitionNow = now();
                    if (targetNode.nodeType() == WorkflowNodeType.JOIN) {
                        boolean arrived = graphRepository.findJoinArrivals(tenantId, instanceId, targetActivationKey).stream()
                                .anyMatch(arrival -> arrival.edgeKey().equals(edge.edgeKey()));
                        if (arrived) {
                            consumePendingToken(tokens, tokenKey(sourceRun, edge, targetActivationKey), transitionNow);
                            continue;
                        }
                        if (steps >= maxSteps) {
                            insertPendingToken(instance, sourceRun, edge, targetActivationKey, tokens, transitionNow);
                            return;
                        }
                        // Arrival and any JOIN activation are one atomic edge propagation, including at budget one.
                        if (advanceJoin(instance, sourceRun, edge, targetNode, targetActivationKey,
                                targetScope.iterationPath(), graph, nodesByKey, visibleNodeRuns, activationKeys,
                                tokens, transitionNow)) {
                            steps += 1;
                            changed = true;
                        }
                        continue;
                    }
                    if (activationKeys.contains(targetActivationKey)) {
                        consumePendingToken(tokens, tokenKey(sourceRun, edge, targetActivationKey), transitionNow);
                        continue;
                    }
                    if (steps >= maxSteps) {
                        insertPendingToken(instance, sourceRun, edge, targetActivationKey, tokens, transitionNow);
                        return;
                    }
                    requireLoopBodyTransitionAllowed(
                            instance,
                            sourceRun,
                            edge,
                            nodesByKey.get(sourceRun.nodeKey()),
                            targetScope.iterationPath(),
                            transitionNow
                    );
                    requireLoopScopedNodeRunCreationAllowed(
                            instance,
                            targetNode,
                            targetScope.iterationPath(),
                            graph,
                            nodesByKey,
                            visibleNodeRuns
                    );
                    Map<String, Object> targetPayloadRefs = transitionPayloadRefs(
                            instance,
                            sourceRun,
                            edge,
                            nodesByKey.get(sourceRun.nodeKey()),
                            graph,
                            visibleNodeRuns
                    );
                    steps += 1;
                    insertConsumedToken(instance, sourceRun, edge, targetActivationKey, tokens, transitionNow);
                    WorkflowNodeRun targetRun = createNodeRun(
                            instance,
                            targetNode,
                            targetScope.iterationPath(),
                            targetPayloadRefs,
                            targetPayloadRefs,
                            selectedPortsFor(instance, targetNode, targetPayloadRefs, graph),
                            transitionNow
                    );
                    graphRepository.insertNodeRun(targetRun);
                    freezeBranchSnapshotIfNeeded(instance, targetRun, graph, transitionNow);
                    visibleNodeRuns.add(targetRun);
                    appendNodeEvent(instance, targetRun, transitionNow);
                    activationKeys.add(targetActivationKey);
                    changed = true;
                }
            }
        } while (changed);
        List<WorkflowNodeRun> settled = graphRepository.findNodeRuns(tenantId, instanceId);
        if (settled.stream().anyMatch(run -> run.nodeType() == WorkflowNodeType.END)
                && settled.stream().allMatch(run -> run.status() == WorkflowNodeRunStatus.SUCCEEDED
                        || run.status() == WorkflowNodeRunStatus.HANDLED_FAILURE
                        || run.status() == WorkflowNodeRunStatus.SKIPPED)) {
            completeInstance(instance, clock.instant());
        }
    }

    private Optional<ExecutionDispatch> prepareNextExecution(ExecuteReadyGraphNodesCommand command) {
        WorkflowInstance instance = instanceRepository.findByIdForUpdate(command.tenantId(), command.workflowInstanceId())
                .orElseThrow(() -> new IllegalStateException(
                        "Workflow instance not found: " + command.workflowInstanceId()
                ));
        if (instance.status() != WorkflowInstanceStatus.ACTIVE
                || failedNodeCode(command.tenantId(), command.workflowInstanceId()).isPresent()) {
            return Optional.empty();
        }
        WorkflowTemplate template = findTemplateForInstance(instance);
        Map<String, WorkflowNodeTemplate> nodesByKey = indexNodes(template);
        boolean executorUnavailable = false;
        for (WorkflowNodeRun readyRun : graphRepository.findReadyNodeRuns(command.tenantId(), command.workflowInstanceId())) {
            if (!isExecutorNode(readyRun.nodeType())) {
                if (readyRun.nodeType() != WorkflowNodeType.FORM && readyRun.nodeType() != WorkflowNodeType.JOIN) {
                    executorUnavailable = true;
                }
                continue;
            }
            WorkflowNodeTemplate node = nodesByKey.get(readyRun.nodeKey());
            if (node == null) {
                throw new IllegalStateException("Workflow template node not found: " + readyRun.nodeKey());
            }
            Optional<WorkflowNodeExecutor> executor = Objects.requireNonNull(
                    executorResolver.resolve(node),
                    "executor resolver result must not be null"
            );
            if (executor.isEmpty()) {
                executorUnavailable = true;
                continue;
            }
            WorkflowNodeRun nodeRun = graphRepository.findNodeRunForUpdate(command.tenantId(), readyRun.id())
                    .orElseThrow(() -> new IllegalStateException("Workflow node run not found: " + readyRun.id()));
            if (nodeRun.status() != WorkflowNodeRunStatus.READY) {
                continue;
            }
            Instant now = clock.instant();
            WorkflowNodeAttempt attempt = createExecutionAttempt(instance, nodeRun, node, now);
            graphRepository.insertAttempt(attempt);
            WorkflowNodeRun running = markNodeRunRunning(nodeRun, now);
            graphRepository.updateNodeRun(running);
            appendEvent(
                    instance,
                    "NODE_ATTEMPT_STARTED",
                    Map.of(
                            "nodeKey", running.nodeKey(),
                            "nodeRunId", running.id(),
                            "attemptId", attempt.id(),
                            "executorType", attempt.executorType()
                    ),
                    now
            );
            return Optional.of(new ExecutionDispatch(
                    executor.orElseThrow(),
                    attempt,
                    executionContext(running, node, attempt)
            ));
        }
        if (executorUnavailable) {
            throw WorkflowRuntimeException.executorUnavailable();
        }
        return Optional.empty();
    }

    private WorkflowNodeAttempt latestWaitingApprovalAttempt(Long tenantId, Long workflowInstanceId, Long nodeRunId) {
        WorkflowNodeAttempt latest = graphRepository.findAttempts(tenantId, workflowInstanceId).stream()
                .filter(attempt -> attempt.nodeRunId().equals(nodeRunId))
                .filter(attempt -> attempt.status() == WorkflowNodeAttemptStatus.WAITING_APPROVAL)
                .max(Comparator.comparingInt(WorkflowNodeAttempt::attemptNo)
                        .thenComparing(WorkflowNodeAttempt::id))
                .orElseThrow(() -> new IllegalStateException(
                        "Waiting approval attempt not found for node run: " + nodeRunId
                ));
        return graphRepository.findAttemptForUpdate(tenantId, latest.id())
                .filter(attempt -> attempt.workflowInstanceId().equals(workflowInstanceId))
                .filter(attempt -> attempt.nodeRunId().equals(nodeRunId))
                .filter(attempt -> attempt.status() == WorkflowNodeAttemptStatus.WAITING_APPROVAL)
                .orElseThrow(() -> new IllegalStateException(
                        "Waiting approval attempt is no longer available: " + latest.id()
                ));
    }

    private WorkflowNodeAttempt createExecutionAttempt(
            WorkflowInstance instance,
            WorkflowNodeRun nodeRun,
            WorkflowNodeTemplate node,
            Instant now
    ) {
        int attemptNo = graphRepository.nextAttemptNo(instance.tenantId(), nodeRun.id());
        return new WorkflowNodeAttempt(
                idSupplier.get(),
                instance.tenantId(),
                instance.instanceId(),
                nodeRun.id(),
                attemptNo,
                WorkflowNodeAttemptStatus.RUNNING,
                node.nodeType().name(),
                executorRef(node),
                attemptInputDigest(nodeRun),
                attemptIdempotencyKey(instance, nodeRun, attemptNo),
                null,
                null,
                (long) attemptNo,
                now.plus(Duration.ofMinutes(5)),
                now,
                null,
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                now,
                now,
                0
        );
    }

    private WorkflowNodeRun markNodeRunRunning(WorkflowNodeRun nodeRun, Instant now) {
        return new WorkflowNodeRun(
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
                nodeRun.startedAt() == null ? now : nodeRun.startedAt(),
                null,
                nodeRun.createdAt(),
                now,
                nodeRun.versionNo() + 1
        );
    }

    private WorkflowNodeRun markRetryNodeRunReady(WorkflowNodeRun nodeRun, Instant now) {
        return new WorkflowNodeRun(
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
                WorkflowNodeRunStatus.READY,
                nodeRun.inputRefs(),
                Map.of(),
                List.of(),
                Map.of(),
                Map.of(),
                null,
                null,
                null,
                null,
                nodeRun.deadlineAt(),
                now,
                null,
                null,
                nodeRun.createdAt(),
                now,
                nodeRun.versionNo() + 1
        );
    }

    private WorkflowNodeExecutionContext executionContext(
            WorkflowNodeRun nodeRun,
            WorkflowNodeTemplate node,
            WorkflowNodeAttempt attempt
    ) {
        return new WorkflowNodeExecutionContext(
                nodeRun.tenantId(),
                nodeRun.workflowInstanceId(),
                nodeRun.id(),
                nodeRun.nodeKey(),
                nodeRun.nodeType(),
                nodeRun.inputRefs(),
                node.config(),
                node.extension(),
                attempt.attemptNo(),
                nodeRun.createdAt(),
                attempt.id(),
                attempt.fencingToken(),
                attempt.leaseUntil()
        );
    }

    private AcceptedResult mapResult(
            WorkflowNodeRun nodeRun,
            WorkflowNodeExecutionResult result,
            CompiledWorkflowGraph graph
    ) {
        if (result instanceof WorkflowNodeExecutionResult.Succeeded succeeded) {
            requireSelectedPortsPublished(nodeRun.nodeKey(), succeeded.selectedPorts(), graph);
            return new AcceptedResult(
                    WorkflowNodeAttemptStatus.SUCCEEDED,
                    WorkflowNodeRunStatus.SUCCEEDED,
                    succeeded.outputRefs(),
                    succeeded.outputRefs(),
                    succeeded.usage(),
                    Map.of(),
                    succeeded.selectedPorts()
            );
        }
        if (result instanceof WorkflowNodeExecutionResult.WaitingTimer timer) {
            return new AcceptedResult(WorkflowNodeAttemptStatus.WAITING_TIMER, WorkflowNodeRunStatus.WAITING_TIMER,
                    Map.of("waitMode", timer.mode().name(), "resumeAt", timer.resumeAt().toString(),
                            "deadline", timer.resumeAt().toString()), Map.of(), Map.of(), Map.of(), List.of());
        }
        if (result instanceof WorkflowNodeExecutionResult.WaitingSignal waitingSignal) {
            return new AcceptedResult(
                    WorkflowNodeAttemptStatus.WAITING_SIGNAL,
                    WorkflowNodeRunStatus.WAITING_SIGNAL,
                    signalWaitResult(waitingSignal),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    List.of()
            );
        }
        if (result instanceof WorkflowNodeExecutionResult.WaitingApproval waitingApproval) {
            return new AcceptedResult(
                    WorkflowNodeAttemptStatus.WAITING_APPROVAL,
                    WorkflowNodeRunStatus.WAITING_APPROVAL,
                    Map.of(
                            "policy", waitingApproval.policy(),
                            "assigneePolicy", waitingApproval.assigneePolicy(),
                            "decisionSchema", waitingApproval.decisionSchema(),
                            "deadline", waitingApproval.deadline().toString()
                    ),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    List.of()
            );
        }
        if (result instanceof WorkflowNodeExecutionResult.RetryableFailure retryableFailure) {
            return new AcceptedResult(
                    WorkflowNodeAttemptStatus.RETRYABLE_FAILED,
                    WorkflowNodeRunStatus.RETRY_SCHEDULED,
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(
                            "errorCode", retryableFailure.errorCode(),
                            "category", retryableFailure.category(),
                            "retryAfter", retryableFailure.retryAfter().toString()
                    ),
                    List.of()
            );
        }
        if (result instanceof WorkflowNodeExecutionResult.TerminalFailure terminalFailure) {
            List<String> selectedPorts = graph.outgoingEdges(nodeRun.nodeKey()).stream()
                    .map(WorkflowGraphEdge::sourcePort)
                    .filter("error"::equals)
                    .distinct()
                    .toList();
            return new AcceptedResult(
                    WorkflowNodeAttemptStatus.TERMINAL_FAILED,
                    selectedPorts.isEmpty() ? WorkflowNodeRunStatus.FAILED : WorkflowNodeRunStatus.HANDLED_FAILURE,
                    Map.of(),
                    Map.of("errorCode", terminalFailure.errorCode(), "safeSummary", terminalFailure.safeSummary()),
                    Map.of(),
                    Map.of("errorCode", terminalFailure.errorCode(), "safeSummary", terminalFailure.safeSummary()),
                    selectedPorts
            );
        }
        throw new IllegalStateException("Unsupported workflow node execution result");
    }

    private void requireSelectedPortsPublished(
            String nodeKey,
            List<String> selectedPorts,
            CompiledWorkflowGraph graph
    ) {
        Set<String> publishedPorts = graph.outgoingEdges(nodeKey).stream()
                .map(WorkflowGraphEdge::sourcePort)
                .collect(Collectors.toUnmodifiableSet());
        for (String selectedPort : selectedPorts) {
            if (!publishedPorts.contains(selectedPort)) {
                throw new IllegalStateException("selected port is not published: " + selectedPort);
            }
        }
    }

    private boolean advanceJoin(
            WorkflowInstance instance,
            WorkflowNodeRun sourceRun,
            WorkflowGraphEdge edge,
            WorkflowNodeTemplate joinNode,
            String joinActivationKey,
            String joinIterationPath,
            CompiledWorkflowGraph graph,
            Map<String, WorkflowNodeTemplate> nodesByKey,
            List<WorkflowNodeRun> nodeRuns,
            Set<String> activationKeys,
            Map<String, WorkflowToken> tokens,
            Instant now
    ) {
        List<WorkflowJoinArrival> arrivals = new ArrayList<>(graphRepository.findJoinArrivals(
                instance.tenantId(),
                instance.instanceId(),
                joinActivationKey
        ));
        boolean changed = false;
        WorkflowJoinConfig.Settings joinConfig = WorkflowJoinConfig.resolve(
                joinNode,
                graph.incomingEdges(joinNode.nodeKey()).size()
        );
        WorkflowJoinSnapshot snapshot = findOrCreateJoinSnapshot(
                instance,
                joinNode,
                joinActivationKey,
                joinIterationPath,
                joinConfig,
                graph,
                now
        );
        boolean arrivalMissing = arrivals.stream().noneMatch(arrival -> arrival.edgeKey().equals(edge.edgeKey()));
        Set<String> arrivedEdgeKeys = arrivals.stream()
                .map(WorkflowJoinArrival::edgeKey)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (arrivalMissing) {
            arrivedEdgeKeys.add(edge.edgeKey());
        }
        boolean willActivateJoin = !activationKeys.contains(joinActivationKey)
                && joinReady(arrivedEdgeKeys, snapshot);
        if (arrivalMissing) {
            requireLoopBodyTransitionAllowed(
                    instance,
                    sourceRun,
                    edge,
                    nodesByKey.get(sourceRun.nodeKey()),
                    joinIterationPath,
                    now
            );
        }
        if (willActivateJoin) {
            requireLoopScopedNodeRunCreationAllowed(
                    instance,
                    joinNode,
                    joinIterationPath,
                    graph,
                    nodesByKey,
                    nodeRuns
            );
        }
        if (arrivalMissing) {
            String tokenKey = tokenKey(sourceRun, edge, joinActivationKey);
            insertConsumedToken(instance, sourceRun, edge, joinActivationKey, tokens, now);
            WorkflowJoinArrival arrival = new WorkflowJoinArrival(
                    idSupplier.get(),
                    instance.tenantId(),
                    instance.instanceId(),
                    joinNode.nodeKey(),
                    joinActivationKey,
                    edge.edgeKey(),
                    sourceRun.id(),
                    sourceRun.nodeKey(),
                    edge.sourcePort(),
                    tokenKey,
                    transitionPayloadRefs(instance, sourceRun, edge, nodesByKey.get(sourceRun.nodeKey()), graph, nodeRuns),
                    now
            );
            graphRepository.recordJoinArrival(arrival);
            arrivals.add(arrival);
            appendEvent(
                    instance,
                    "JOIN_ARRIVED",
                    Map.of("nodeKey", joinNode.nodeKey(), "edgeKey", edge.edgeKey(), "sourceNodeKey", sourceRun.nodeKey()),
                    now
            );
            changed = true;
        }
        if (willActivateJoin) {
            Map<String, Object> payloadRefs = joinedPayloadRefs(arrivals, snapshot);
            WorkflowNodeRun joinRun = createNodeRun(
                    instance,
                    joinNode,
                    joinIterationPath,
                    payloadRefs,
                    payloadRefs,
                    selectedPortsFor(instance, joinNode, payloadRefs, graph),
                    now
            );
            graphRepository.insertNodeRun(joinRun);
            nodeRuns.add(joinRun);
            appendNodeEvent(instance, joinRun, now);
            activationKeys.add(joinActivationKey);
            changed = true;
        }
        return changed;
    }

    private WorkflowJoinSnapshot findOrCreateJoinSnapshot(
            WorkflowInstance instance,
            WorkflowNodeTemplate joinNode,
            String joinActivationKey,
            String joinIterationPath,
            WorkflowJoinConfig.Settings joinConfig,
            CompiledWorkflowGraph graph,
            Instant now
    ) {
        return graphRepository.findJoinSnapshotForUpdate(instance.tenantId(), instance.instanceId(), joinActivationKey)
                .orElseGet(() -> {
                    List<String> expectedEdgeKeys = expectedJoinEdgeKeys(
                            instance,
                            joinNode.nodeKey(),
                            joinIterationPath,
                            graph
                    );
                    int requiredArrivals = joinConfig.joinMode() == WorkflowJoinConfig.JoinMode.ALL
                            ? expectedEdgeKeys.size()
                            : joinConfig.requiredArrivals();
                    WorkflowJoinSnapshot snapshot = new WorkflowJoinSnapshot(
                            idSupplier.get(),
                            instance.tenantId(),
                            instance.instanceId(),
                            joinNode.nodeKey(),
                            joinActivationKey,
                            joinConfig.joinMode().name(),
                            requiredArrivals,
                            expectedEdgeKeys,
                            now
                    );
                    graphRepository.insertJoinSnapshot(snapshot);
                    appendEvent(
                            instance,
                            "JOIN_SNAPSHOT_FROZEN",
                            Map.of(
                                    "nodeKey", joinNode.nodeKey(),
                                    "joinActivationKey", joinActivationKey,
                                    "joinMode", snapshot.joinMode(),
                                    "requiredArrivals", snapshot.requiredArrivals(),
                                    "expectedEdges", snapshot.expectedEdgeKeys()
                            ),
                            now
                    );
                    return snapshot;
                });
    }

    private List<String> expectedJoinEdgeKeys(
            WorkflowInstance instance,
            String joinNodeKey,
            String joinIterationPath,
            CompiledWorkflowGraph graph
    ) {
        Set<String> dynamicEdgeKeys = new LinkedHashSet<>();
        for (WorkflowBranchSnapshot snapshot : graphRepository.findBranchSnapshots(
                instance.tenantId(),
                instance.instanceId()
        )) {
            if (!branchSnapshotMatchesPath(snapshot, joinIterationPath)) {
                continue;
            }
            for (WorkflowGraphEdge selectedEdge : selectedBranchEdges(snapshot, graph)) {
                if (selectedEdge.targetNodeKey().equals(joinNodeKey)) {
                    dynamicEdgeKeys.add(selectedEdge.edgeKey());
                    continue;
                }
                dynamicEdgeKeys.addAll(incomingJoinEdgesReachableFrom(
                        selectedEdge.targetNodeKey(),
                        joinNodeKey,
                        graph
                ));
            }
        }
        if (!dynamicEdgeKeys.isEmpty()) {
            return dynamicEdgeKeys.stream().sorted().toList();
        }
        return graph.incomingEdges(joinNodeKey).stream()
                .map(WorkflowGraphEdge::edgeKey)
                .sorted()
                .toList();
    }

    private boolean branchSnapshotMatchesPath(WorkflowBranchSnapshot snapshot, String iterationPath) {
        return WorkflowIterationPath.pathFromActivationKey(snapshot.branchActivationKey()).equals(iterationPath);
    }

    private List<WorkflowGraphEdge> selectedBranchEdges(
            WorkflowBranchSnapshot snapshot,
            CompiledWorkflowGraph graph
    ) {
        Set<String> selectedEdgeKeys = Set.copyOf(snapshot.selectedEdgeKeys());
        return graph.outgoingEdges(snapshot.sourceNodeKey()).stream()
                .filter(edge -> selectedEdgeKeys.contains(edge.edgeKey()))
                .toList();
    }

    private Set<String> incomingJoinEdgesReachableFrom(
            String startNodeKey,
            String joinNodeKey,
            CompiledWorkflowGraph graph
    ) {
        Set<String> incomingJoinEdgeKeys = new LinkedHashSet<>();
        Set<String> visitedNodeKeys = new LinkedHashSet<>();
        ArrayDeque<String> stack = new ArrayDeque<>();
        stack.push(startNodeKey);
        while (!stack.isEmpty()) {
            String nodeKey = stack.pop();
            if (nodeKey.equals(joinNodeKey) || !visitedNodeKeys.add(nodeKey)) {
                continue;
            }
            for (WorkflowGraphEdge edge : graph.outgoingEdges(nodeKey)) {
                if (edge.targetNodeKey().equals(joinNodeKey)) {
                    incomingJoinEdgeKeys.add(edge.edgeKey());
                    continue;
                }
                stack.push(edge.targetNodeKey());
            }
        }
        return incomingJoinEdgeKeys;
    }

    private boolean joinReady(
            String joinNodeKey,
            List<WorkflowJoinArrival> arrivals,
            CompiledWorkflowGraph graph,
            WorkflowJoinConfig.Settings joinConfig
    ) {
        Set<String> arrivedEdges = arrivals.stream()
                .map(WorkflowJoinArrival::edgeKey)
                .collect(Collectors.toUnmodifiableSet());
        return joinReady(joinNodeKey, arrivedEdges, graph, joinConfig);
    }

    private boolean joinReady(
            Set<String> arrivedEdges,
            WorkflowJoinSnapshot snapshot
    ) {
        if ("ALL".equals(snapshot.joinMode())) {
            return snapshot.expectedEdgeKeys().stream()
                    .allMatch(arrivedEdges::contains);
        }
        return arrivedEdges.size() >= snapshot.requiredArrivals();
    }

    private boolean joinReady(
            String joinNodeKey,
            Set<String> arrivedEdges,
            CompiledWorkflowGraph graph,
            WorkflowJoinConfig.Settings joinConfig
    ) {
        if (joinConfig.joinMode() == WorkflowJoinConfig.JoinMode.ALL) {
            return graph.incomingEdges(joinNodeKey).stream()
                    .map(WorkflowGraphEdge::edgeKey)
                    .allMatch(arrivedEdges::contains);
        }
        return arrivedEdges.size() >= joinConfig.requiredArrivals();
    }

    private Map<String, Object> joinedPayloadRefs(
            List<WorkflowJoinArrival> arrivals,
            WorkflowJoinSnapshot snapshot
    ) {
        List<String> arrivedEdges = arrivals.stream()
                .map(WorkflowJoinArrival::edgeKey)
                .sorted()
                .toList();
        return Map.of(
                "arrivedEdges",
                arrivedEdges,
                "joinMode",
                snapshot.joinMode(),
                "requiredArrivals",
                snapshot.requiredArrivals(),
                "frozenExpectedEdges",
                snapshot.expectedEdgeKeys(),
                "frozenAt",
                snapshot.frozenAt().toString()
        );
    }

    private String successPortForSignal(WorkflowNodeRun nodeRun, CompiledWorkflowGraph graph) {
        List<String> ports = defaultSuccessPortsFor(nodeRun.nodeKey(), graph);
        if (!ports.isEmpty()) {
            return ports.getFirst();
        }
        throw new IllegalStateException("signal success port is not published: " + nodeRun.nodeKey());
    }

    private boolean isAcceptedTerminal(WorkflowNodeAttemptStatus status) {
        return status == WorkflowNodeAttemptStatus.SUCCEEDED
                || status == WorkflowNodeAttemptStatus.WAITING_TIMER
                || status == WorkflowNodeAttemptStatus.WAITING_SIGNAL
                || status == WorkflowNodeAttemptStatus.WAITING_APPROVAL
                || status == WorkflowNodeAttemptStatus.RETRYABLE_FAILED
                || status == WorkflowNodeAttemptStatus.TERMINAL_FAILED
                || status == WorkflowNodeAttemptStatus.TIMED_OUT
                || status == WorkflowNodeAttemptStatus.CANCELLED
                || status == WorkflowNodeAttemptStatus.UNKNOWN;
    }

    private WorkflowNodeAttempt updateAttempt(
            WorkflowNodeAttempt attempt,
            AcceptedResult acceptedResult,
            Instant now
    ) {
        return new WorkflowNodeAttempt(
                attempt.id(),
                attempt.tenantId(),
                attempt.workflowInstanceId(),
                attempt.nodeRunId(),
                attempt.attemptNo(),
                acceptedResult.attemptStatus(),
                attempt.executorType(),
                attempt.executorRef(),
                attempt.inputDigest(),
                attempt.idempotencyKey(),
                attempt.deliveryKey(),
                attempt.asyncJobId(),
                attempt.fencingToken(),
                attempt.leaseUntil(),
                attempt.startedAt(),
                now,
                attempt.receipt(),
                acceptedResult.attemptResult(),
                acceptedResult.usage(),
                acceptedResult.error(),
                attempt.createdAt(),
                now,
                attempt.versionNo() + 1
        );
    }

    private WorkflowNodeRun updateNodeRun(
            WorkflowNodeRun nodeRun,
            AcceptedResult acceptedResult,
            Instant now
    ) {
        return new WorkflowNodeRun(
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
                acceptedResult.nodeStatus(),
                nodeRun.inputRefs(),
                acceptedResult.outputRefs(),
                acceptedResult.selectedPorts(),
                acceptedResult.error(),
                isNodeTerminal(acceptedResult.nodeStatus()) ? Map.of() : nodeRun.draftPayload(),
                isNodeTerminal(acceptedResult.nodeStatus()) ? null : nodeRun.draftClientRevision(),
                isNodeTerminal(acceptedResult.nodeStatus()) ? null : nodeRun.draftSavedByType(),
                isNodeTerminal(acceptedResult.nodeStatus()) ? null : nodeRun.draftSavedById(),
                isNodeTerminal(acceptedResult.nodeStatus()) ? null : nodeRun.draftSavedAt(),
                resultDeadline(acceptedResult, nodeRun),
                nodeRun.readyAt(),
                nodeRun.startedAt() == null ? now : nodeRun.startedAt(),
                isNodeTerminal(acceptedResult.nodeStatus()) ? now : null,
                nodeRun.createdAt(),
                now,
                nodeRun.versionNo() + 1
        );
    }

    private Map<String, Object> signalWaitResult(WorkflowNodeExecutionResult.WaitingSignal signal) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("waitMode", "SIGNAL");
        result.put("signalType", signal.signalType());
        result.put("correlationKey", signal.correlationKey());
        result.put("inputSchema", signal.inputSchema());
        if (signal.deadline() != null) { result.put("deadline", signal.deadline().toString()); }
        return Map.copyOf(result);
    }

    private Instant resultDeadline(AcceptedResult result, WorkflowNodeRun nodeRun) {
        Object deadline = result.attemptResult().get("deadline");
        if (deadline == null) { deadline = result.error().get("retryAfter"); }
        return deadline == null ? nodeRun.deadlineAt() : Instant.parse(deadline.toString());
    }

    public int recoverExpiredAttempts(Long tenantId, Long instanceId, int limit) {
        return transactions.required(() -> {
            WorkflowInstance instance = instanceRepository.findByIdForUpdate(tenantId, instanceId).orElseThrow();
            if (instance.status() != WorkflowInstanceStatus.ACTIVE) { return 0; }
            Instant now = clock.instant();
            int recovered = 0;
            for (WorkflowNodeAttempt attempt : graphRepository.findAttempts(tenantId, instanceId)) {
                if (recovered >= limit) { break; }
                if (attempt.status() != WorkflowNodeAttemptStatus.RUNNING
                        || attempt.recoveryAt().isAfter(now)) { continue; }
                WorkflowNodeRun run = graphRepository.findNodeRunForUpdate(tenantId, attempt.nodeRunId()).orElseThrow();
                boolean latest = graphRepository.findAttempts(tenantId, instanceId).stream()
                        .noneMatch(candidate -> candidate.nodeRunId().equals(run.id()) && candidate.attemptNo() > attempt.attemptNo());
                if (latest && run.status() == WorkflowNodeRunStatus.RUNNING) {
                    reconcileAttempt(instance, run, attempt, now);
                    recovered++;
                }
            }
            return recovered;
        });
    }

    private void reconcileAttempt(WorkflowInstance instance, WorkflowNodeRun run, WorkflowNodeAttempt attempt, Instant now) {
        AcceptedResult uncertain = new AcceptedResult(WorkflowNodeAttemptStatus.UNKNOWN,
                WorkflowNodeRunStatus.RECONCILIATION_REQUIRED, Map.of(), Map.of(), Map.of(),
                Map.of("errorCode", "EXECUTION_LEASE_EXPIRED", "safeSummary", "External execution requires reconciliation"), List.of());
        graphRepository.updateAttempt(updateAttempt(attempt, uncertain, now));
        graphRepository.updateNodeRun(updateNodeRun(run, uncertain, now));
        appendEvent(instance, "NODE_RECONCILIATION_REQUIRED", Map.of("attemptId", attempt.id(), "nodeRunId", run.id()), now);
    }

    boolean completeSignalWait(WorkflowInstance instance, WorkflowNodeRun run, String port,
            Map<String, Object> payload, Instant now) {
        WorkflowNodeAttempt latest = latestSignalAttempt(instance, run);
        if (latest == null) { return false; }
        if (run.deadlineAt() != null && !run.deadlineAt().isAfter(now)) {
            expireDueWaits(instance.tenantId(), instance.instanceId(), START_MAX_CONTROL_STEPS);
            return false;
        }
        WorkflowSignalInputSchema.validatePayload(mapConfigValue(latest.result(), "inputSchema"), payload);
        AcceptedResult result = mapResult(run, new WorkflowNodeExecutionResult.Succeeded(payload, List.of(port), Map.of()),
                executableGraph(releaseLoader.loadForInstance(instance)));
        graphRepository.updateAttempt(updateAttempt(latest, result, now));
        graphRepository.updateNodeRun(updateNodeRun(run, result, now));
        return true;
    }

    boolean completeOwnedSignalWait(WorkflowInstance instance, WorkflowNodeRun run, String port,
            Long attemptId, Long fence, String signalType, String correlationKey,
            WorkflowSignalService.OwnedOutcome outcome, String safeCode, Map<String, Object> payload, Instant occurredAt, Instant now) {
        var latest = latestSignalAttempt(instance, run);
        if (latest == null || !latest.id().equals(attemptId) || !Objects.equals(latest.fencingToken(), fence)
                || !signalType.equals(latest.result().get("signalType"))
                || !correlationKey.equals(latest.result().get("correlationKey"))) {
            return false;
        }
        if (outcome == WorkflowSignalService.OwnedOutcome.SUCCEEDED
                && run.deadlineAt() != null && occurredAt.isAfter(run.deadlineAt())) {
            return false;
        }
        var graph = executableGraph(releaseLoader.loadForInstance(instance));
        AcceptedResult result;
        if (outcome == WorkflowSignalService.OwnedOutcome.SUCCEEDED) {
            result = mapResult(run, new WorkflowNodeExecutionResult.Succeeded(payload, List.of(port), Map.of()), graph);
        } else {
            result = mapOwnedSignalFailure(run, graph, outcome == WorkflowSignalService.OwnedOutcome.UNKNOWN, safeCode, payload);
        }
        graphRepository.updateAttempt(updateAttempt(latest, result, now));
        graphRepository.updateNodeRun(updateNodeRun(run, result, now));
        return true;
    }

    private AcceptedResult mapOwnedSignalFailure(WorkflowNodeRun run, CompiledWorkflowGraph graph, boolean unknown,
            String safeCode, Map<String, Object> payload) {
        boolean handled = !unknown && graph.outgoingEdges(run.nodeKey()).stream().anyMatch(edge -> "error".equals(edge.sourcePort()));
        return new AcceptedResult(unknown ? WorkflowNodeAttemptStatus.UNKNOWN : WorkflowNodeAttemptStatus.TERMINAL_FAILED,
                handled ? WorkflowNodeRunStatus.HANDLED_FAILURE : WorkflowNodeRunStatus.FAILED,
                payload, payload, Map.of(), Map.of("errorCode", safeCode), handled ? List.of("error") : List.of());
    }

    private WorkflowNodeAttempt latestSignalAttempt(WorkflowInstance instance, WorkflowNodeRun run) {
        return graphRepository.findAttempts(instance.tenantId(), instance.instanceId()).stream()
                .filter(attempt -> attempt.nodeRunId().equals(run.id()))
                .max(Comparator.comparingInt(WorkflowNodeAttempt::attemptNo).thenComparing(WorkflowNodeAttempt::id))
                .filter(attempt -> attempt.status() == WorkflowNodeAttemptStatus.WAITING_SIGNAL).orElse(null);
    }

    public int expireDueWaits(Long tenantId, Long instanceId, int limit) {
        return transactions.required(() -> {
            WorkflowInstance instance = instanceRepository.findByIdForUpdate(tenantId, instanceId).orElseThrow();
            if (instance.status() != WorkflowInstanceStatus.ACTIVE) { return 0; }
            Instant now = clock.instant();
            int expired = 0;
            CompiledWorkflowGraph graph = executableGraph(releaseLoader.loadForInstance(instance));
            var subscriptions = graphRepository.findSignalSubscriptions(tenantId, instanceId);
            var ownedNodes = subscriptions.stream().filter(WorkflowSignalSubscription::owned)
                    .map(WorkflowSignalSubscription::nodeRunId).collect(Collectors.toSet());
            for (WorkflowNodeRun run : graphRepository.findNodeRuns(tenantId, instanceId)) {
                if (expired >= limit) { break; }
                boolean timer = run.status() == WorkflowNodeRunStatus.WAITING_TIMER;
                if ((!timer && run.status() != WorkflowNodeRunStatus.WAITING_SIGNAL) || run.deadlineAt() == null
                        || run.deadlineAt().isAfter(now)) { continue; }
                WorkflowNodeAttempt latest = graphRepository.findAttempts(tenantId, instanceId).stream()
                        .filter(attempt -> attempt.nodeRunId().equals(run.id()))
                        .max(Comparator.comparingInt(WorkflowNodeAttempt::attemptNo).thenComparing(WorkflowNodeAttempt::id))
                        .orElse(null);
                WorkflowNodeAttemptStatus waitingStatus = timer ? WorkflowNodeAttemptStatus.WAITING_TIMER
                        : WorkflowNodeAttemptStatus.WAITING_SIGNAL;
                if (latest == null || latest.status() != waitingStatus
                        || ownedNodes.contains(run.id())) { continue; }
                WorkflowNodeRun locked = graphRepository.findNodeRunForUpdate(tenantId, run.id()).orElseThrow();
                if (locked.status() != run.status()) { continue; }
                WorkflowNodeExecutionResult completion;
                if (timer) {
                    if (!run.deadlineAt().toString().equals(latest.result().get("resumeAt"))) { continue; }
                    completion = new WorkflowNodeExecutionResult.Succeeded(run.inputRefs(), List.of(successPortForSignal(run, graph)), Map.of());
                } else {
                    WorkflowNodeTemplate node = indexNodes(findTemplateForInstance(instance)).get(run.nodeKey());
                    String timeoutPort = node.config().get("wait") instanceof Map<?, ?>
                            ? WorkflowWaitConfig.parse(node.config()).timeoutPort() : null;
                    completion = timeoutPort == null ? new WorkflowNodeExecutionResult.TerminalFailure(
                            "WAIT_TIMEOUT", "Workflow signal wait expired")
                            : new WorkflowNodeExecutionResult.Succeeded(Map.of("outcome", "TIMED_OUT"), List.of(timeoutPort), Map.of());
                }
                AcceptedResult result = mapResult(run, completion, graph);
                graphRepository.updateNodeRun(updateNodeRun(run, result, now));
                graphRepository.updateAttempt(updateAttempt(latest, result, now));
                for (WorkflowSignalSubscription subscription : subscriptions) {
                    if (subscription.nodeRunId().equals(run.id()) && "WAITING".equals(subscription.status())) {
                        closeSubscription(subscription, "TIMED_OUT", now);
                    }
                }
                appendEvent(instance, timer ? "WAIT_RESUMED" : "WAIT_TIMED_OUT", Map.of("nodeRunId", run.id()), now);
                expired++;
            }
            if (expired > 0) { advanceControls(tenantId, instanceId, START_MAX_CONTROL_STEPS); }
            return expired;
        });
    }

    private boolean isNodeTerminal(WorkflowNodeRunStatus status) {
        return status == WorkflowNodeRunStatus.SUCCEEDED
                || status == WorkflowNodeRunStatus.HANDLED_FAILURE
                || status == WorkflowNodeRunStatus.FAILED
                || status == WorkflowNodeRunStatus.CANCELLED
                || status == WorkflowNodeRunStatus.SKIPPED;
    }

    private CompiledWorkflowGraph executableGraph(WorkflowPublishedReleaseLoader.ValidatedRelease release) {
        return release.graph();
    }

    private WorkflowTemplate findTemplateForInstance(WorkflowInstance instance) {
        return releaseLoader.loadForInstance(instance).template();
    }

    public WorkflowInstance cancel(Long sourceAppId, Long tenantId, Long instanceId, String actorType, String actorId) {
        return transactions.required(() -> {
            WorkflowInstance instance = instanceRepository.findByIdForUpdate(tenantId, instanceId)
                    .orElseThrow(() -> new IllegalStateException("Workflow instance not found"));
            if (!Objects.equals(sourceAppId, instance.sourceAppId())) {
                throw new IllegalStateException("Workflow instance source app mismatch");
            }
            WorkflowRuntimeContracts.requireText(actorType, "actorType");
            if (!"SYSTEM".equals(actorType)) { WorkflowRuntimeContracts.requireText(actorId, "actorId"); }
            if (instance.status() == WorkflowInstanceStatus.CANCELLED) { return instance; }
            requireActive(instance);
            Instant now = clock.instant();
            AcceptedResult cancelled = new AcceptedResult(WorkflowNodeAttemptStatus.CANCELLED,
                    WorkflowNodeRunStatus.CANCELLED, Map.of(), Map.of(), Map.of(), Map.of(), List.of());
            List<WorkflowNodeRun> runs = graphRepository.findNodeRuns(tenantId, instanceId);
            for (WorkflowNodeRun run : runs) {
                if (!isNodeTerminal(run.status())) { graphRepository.updateNodeRun(updateNodeRun(run, cancelled, now)); }
            }
            for (WorkflowNodeAttempt attempt : graphRepository.findAttempts(tenantId, instanceId)) {
                if (attempt.status() == WorkflowNodeAttemptStatus.RUNNING
                        || attempt.status() == WorkflowNodeAttemptStatus.QUEUED
                        || attempt.status() == WorkflowNodeAttemptStatus.CLAIMED
                        || attempt.status() == WorkflowNodeAttemptStatus.WAITING_TIMER
                        || attempt.status() == WorkflowNodeAttemptStatus.WAITING_SIGNAL
                        || attempt.status() == WorkflowNodeAttemptStatus.WAITING_APPROVAL) {
                    graphRepository.updateAttempt(updateAttempt(attempt, cancelled, now));
                }
            }
            for (WorkflowSignalSubscription subscription : graphRepository.findSignalSubscriptions(tenantId, instanceId)) {
                if ("WAITING".equals(subscription.status())) { closeSubscription(subscription, "CANCELLED", now); }
            }
            for (WorkflowApprovalTask task : graphRepository.findApprovalTasks(tenantId, instanceId)) {
                if (task.status() == WorkflowApprovalTaskStatus.ACTIVE) {
                    WorkflowApprovalTask closed = new WorkflowApprovalTask(task.id(), task.tenantId(),
                            task.workflowInstanceId(), task.nodeRunId(), task.attemptId(), WorkflowApprovalTaskStatus.CANCELLED,
                            task.policyMode(), task.requiredApprovals(), task.candidateKeys(), task.policy(),
                            task.assigneePolicy(), task.decisionSchema(), task.deadlineAt(), task.createdAt(), now, now,
                            task.versionNo() + 1);
                    graphRepository.updateApprovalTask(closed);
                    WorkflowNodeRun run = runs.stream().filter(candidate -> candidate.id().equals(task.nodeRunId()))
                            .findFirst().orElseThrow();
                    approvalTaskNotifier.onApprovalTaskCancelled(approvalTaskNotification(instance, run, closed));
                }
            }
            for (WorkflowToken token : graphRepository.findTokens(tenantId, instanceId)) {
                if (TOKEN_PENDING.equals(token.status())) {
                    graphRepository.updateToken(tokenWithStatus(token, TOKEN_CANCELLED, null));
                }
            }
            instance.cancel(now);
            instanceRepository.save(instance);
            Map<String, Object> actor = new LinkedHashMap<>();
            actor.put("actorType", actorType);
            if (actorId != null) { actor.put("actorId", actorId); }
            appendEvent(instance, "WORKFLOW_CANCELLED", actor, now);
            return instance;
        });
    }

    private void closeSubscription(WorkflowSignalSubscription subscription, String status, Instant now) {
        graphRepository.updateSignalSubscription(new WorkflowSignalSubscription(subscription.id(),
                subscription.sourceAppId(), subscription.tenantId(), subscription.workflowInstanceId(),
                subscription.nodeRunId(), subscription.signalType(), subscription.correlationKey(), subscription.successPort(),
                status, subscription.consumedMessageId(), subscription.createdAt(), subscription.consumedAt(), now,
                subscription.versionNo() + 1, subscription.owned()));
    }

    public Optional<Instant> nextExecutionAt(Long sourceAppId, Long tenantId, Long instanceId) {
        WorkflowInstance instance = instanceRepository.findById(sourceAppId, tenantId, instanceId)
                .orElseThrow(() -> new IllegalArgumentException("Workflow instance not found in execution scope"));
        if (instance.status() != WorkflowInstanceStatus.ACTIVE || failedNodeCode(tenantId, instanceId).isPresent()) {
            return Optional.empty();
        }
        return graphRepository.findNextWakeupAt(tenantId, instanceId);
    }

    public Optional<String> terminalFailureCode(Long sourceAppId, Long tenantId, Long instanceId) {
        WorkflowInstance instance = instanceRepository.findById(sourceAppId, tenantId, instanceId)
                .orElseThrow(() -> new IllegalArgumentException("Workflow instance not found in execution scope"));
        if (instance.status() != WorkflowInstanceStatus.ACTIVE) { return Optional.empty(); }
        return failedNodeCode(tenantId, instanceId);
    }

    private Optional<String> failedNodeCode(Long tenantId, Long instanceId) {
        return graphRepository.findNodeRuns(tenantId, instanceId).stream().filter(run -> run.status() == WorkflowNodeRunStatus.FAILED)
                .map(run -> textValue(run.error().get("errorCode"), "WORKFLOW_NODE_FAILED")).findFirst();
    }

    private static final class LoopBudgetExceeded extends IllegalStateException {
        private final String nodeKey;
        private LoopBudgetExceeded(String nodeKey, String message) { super(message); this.nodeKey = nodeKey; }
    }

    public WorkflowTemplate templateForRun(Long tenantId, Long instanceId) {
        WorkflowInstance instance = instanceRepository.findById(tenantId, instanceId)
                .orElseThrow(() -> new IllegalStateException("Workflow instance not found"));
        return releaseLoader.loadForInstanceForRead(instance).template();
    }

    private void requireActive(WorkflowInstance instance) {
        if (instance.status() != WorkflowInstanceStatus.ACTIVE) {
            throw new IllegalStateException("Workflow instance is not active: " + instance.instanceId());
        }
    }

    private Map<String, WorkflowNodeTemplate> indexNodes(WorkflowTemplate template) {
        Map<String, WorkflowNodeTemplate> nodesByKey = new LinkedHashMap<>();
        for (WorkflowNodeTemplate node : template.nodes()) {
            nodesByKey.put(node.nodeKey(), node);
        }
        return Map.copyOf(nodesByKey);
    }

    private void requireNodeRunBelongsToInstance(WorkflowNodeRun nodeRun, Long workflowInstanceId) {
        if (!nodeRun.workflowInstanceId().equals(workflowInstanceId)) {
            throw new IllegalStateException("Workflow node run does not belong to instance");
        }
    }

    private WorkflowNodeTemplate requireFormTemplateNode(WorkflowTemplate template, WorkflowNodeRun nodeRun) {
        WorkflowNodeTemplate node = indexNodes(template).get(nodeRun.nodeKey());
        if (node == null) {
            throw new IllegalStateException("Workflow template node not found: " + nodeRun.nodeKey());
        }
        if (nodeRun.nodeType() != WorkflowNodeType.FORM || node.nodeType() != WorkflowNodeType.FORM) {
            throw new IllegalStateException("Graph FORM node run required: " + nodeRun.nodeKey());
        }
        return node;
    }

    private void requireReadyFormNodeRun(WorkflowNodeRun nodeRun) {
        if (nodeRun.status() != WorkflowNodeRunStatus.READY && nodeRun.status() != WorkflowNodeRunStatus.RUNNING) {
            throw new IllegalStateException("Graph FORM node run is not ready: " + nodeRun.nodeKey());
        }
    }

    private Map<String, Object> mapConfigValue(Map<String, Object> config, String key) {
        Object value = config.get(key);
        if (value == null) {
            return Map.of();
        }
        if (!(value instanceof Map<?, ?> rawMap)) {
            throw new IllegalStateException("Workflow node config value must be an object: " + key);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : rawMap.entrySet()) {
            if (!(entry.getKey() instanceof String textKey)) {
                throw new IllegalStateException("Workflow node config key must be a string: " + key);
            }
            result.put(textKey, entry.getValue());
        }
        return Map.copyOf(result);
    }

    private GraphWorkflowFormView formView(WorkflowNodeRun nodeRun, WorkflowNodeTemplate formNode) {
        return new GraphWorkflowFormView(
                nodeRun.workflowInstanceId(),
                nodeRun.id(),
                nodeRun.nodeKey(),
                formNode.nodeName(),
                nodeRun.nodeType(),
                formNode.ownerType(),
                nodeRun.status(),
                formNode.viewCode(),
                formNode.sortNo(),
                formNode.required(),
                formNode.actionSchema(),
                mapConfigValue(formNode.config(), "form"),
                nodeRun.inputRefs(),
                nodeRun.draftPayload(),
                nodeRun.draftClientRevision(),
                nodeRun.versionNo()
        );
    }

    private WorkflowNodeRun createNodeRun(
            WorkflowInstance instance,
            WorkflowNodeTemplate node,
            Map<String, Object> inputRefs,
            Map<String, Object> outputRefs,
            List<String> selectedPorts,
            Instant now
    ) {
        return createNodeRun(instance, node, WorkflowIterationPath.ROOT, inputRefs, outputRefs, selectedPorts, now);
    }

    private WorkflowNodeRun createNodeRun(
            WorkflowInstance instance,
            WorkflowNodeTemplate node,
            String iterationPath,
            Map<String, Object> inputRefs,
            Map<String, Object> outputRefs,
            List<String> selectedPorts,
            Instant now
    ) {
        String normalizedIterationPath = WorkflowIterationPath.require(iterationPath);
        int iterationNo = WorkflowIterationPath.localIterationNo(normalizedIterationPath);
        WorkflowNodeRunStatus status = isControlNode(node.nodeType())
                ? WorkflowNodeRunStatus.SUCCEEDED
                : WorkflowNodeRunStatus.READY;
        return new WorkflowNodeRun(
                idSupplier.get(),
                instance.tenantId(),
                instance.instanceId(),
                node.nodeKey(),
                node.nodeType(),
                WorkflowIterationPath.activationKey(node.nodeKey(), normalizedIterationPath),
                iterationNo,
                normalizedIterationPath,
                null,
                null,
                status,
                inputRefs,
                status == WorkflowNodeRunStatus.SUCCEEDED ? (node.nodeType() == WorkflowNodeType.END
                        ? io.saasforge.workflow.core.graph.WorkflowEndConfig.parse(node.config()).evaluate(inputRefs) : outputRefs) : Map.of(),
                selectedPorts,
                Map.of(),
                Map.of(),
                null,
                null,
                null,
                null,
                null,
                status == WorkflowNodeRunStatus.READY ? now : null,
                status == WorkflowNodeRunStatus.SUCCEEDED ? now : null,
                status == WorkflowNodeRunStatus.SUCCEEDED ? now : null,
                now,
                now,
                0
        );
    }

    private List<String> selectedPortsFor(
            WorkflowInstance instance,
            WorkflowNodeTemplate node,
            Map<String, Object> inputRefs,
            CompiledWorkflowGraph graph
    ) {
        if (node.nodeType() == WorkflowNodeType.START) {
            return defaultSuccessPortsFor(node.nodeKey(), graph);
        }
        if (node.nodeType() == WorkflowNodeType.END) {
            return List.of();
        }
        if (node.nodeType() == WorkflowNodeType.FORK) {
            return graph.outgoingEdges(node.nodeKey()).stream()
                    .map(WorkflowGraphEdge::sourcePort)
                    .distinct()
                    .toList();
        }
        if (node.nodeType() == WorkflowNodeType.JOIN) {
            return defaultSuccessPortsFor(node.nodeKey(), graph);
        }
        if (node.nodeType() != WorkflowNodeType.CONDITION && node.nodeType() != WorkflowNodeType.LOOP) {
            return List.of();
        }
        List<String> publishedPorts = graph.outgoingEdges(node.nodeKey()).stream()
                .map(WorkflowGraphEdge::sourcePort)
                .distinct()
                .toList();
        WorkflowPublishedReleaseLoader.ValidatedRelease release = releaseLoader.loadForInstance(instance);
        List<String> selectedPorts = nativeConditionEvaluator.evaluate(release.template(), node.nodeKey(),
                release.snapshot().conditions().get(node.nodeKey()), inputRefs, release.contentHash());
        if (node.nodeType() == WorkflowNodeType.LOOP && (selectedPorts.size() != 1
                || !Set.of("body", "done").contains(selectedPorts.getFirst()))) {
            throw new IllegalStateException("LOOP must select exactly body or done");
        }
        requirePublishedPorts(node.nodeKey(), selectedPorts, publishedPorts);
        return selectedPorts;
    }

    private List<String> defaultSuccessPortsFor(String nodeKey, CompiledWorkflowGraph graph) {
        List<String> publishedPorts = graph.outgoingEdges(nodeKey).stream()
                .map(WorkflowGraphEdge::sourcePort)
                .distinct()
                .toList();
        if (publishedPorts.contains(DEFAULT_SUCCESS_PORT)) {
            return List.of(DEFAULT_SUCCESS_PORT);
        }
        return publishedPorts.size() == 1 ? publishedPorts : List.of();
    }

    private void freezeBranchSnapshotIfNeeded(
            WorkflowInstance instance,
            WorkflowNodeRun nodeRun,
            CompiledWorkflowGraph graph,
            Instant now
    ) {
        if (!isBranchSnapshotNode(nodeRun.nodeType()) || nodeRun.selectedPorts().isEmpty()) {
            return;
        }
        List<WorkflowGraphEdge> selectedEdges = selectedOutgoingEdges(nodeRun, graph);
        if (selectedEdges.isEmpty()) {
            return;
        }
        WorkflowBranchSnapshot snapshot = new WorkflowBranchSnapshot(
                idSupplier.get(),
                instance.tenantId(),
                instance.instanceId(),
                nodeRun.activationKey(),
                nodeRun.id(),
                nodeRun.nodeKey(),
                selectedEdges.stream().map(WorkflowGraphEdge::edgeKey).toList(),
                selectedEdges.stream().map(WorkflowGraphEdge::targetNodeKey).distinct().toList(),
                now
        );
        graphRepository.insertBranchSnapshot(snapshot);
        appendEvent(
                instance,
                "BRANCH_SNAPSHOT_FROZEN",
                Map.of(
                        "nodeKey", nodeRun.nodeKey(),
                        "branchActivationKey", snapshot.branchActivationKey(),
                        "selectedEdges", snapshot.selectedEdgeKeys(),
                        "selectedTargets", snapshot.selectedTargetNodeKeys()
                ),
                now
        );
    }

    private List<WorkflowGraphEdge> selectedOutgoingEdges(WorkflowNodeRun nodeRun, CompiledWorkflowGraph graph) {
        Set<String> selectedPorts = Set.copyOf(nodeRun.selectedPorts());
        return graph.outgoingEdges(nodeRun.nodeKey()).stream()
                .filter(edge -> selectedPorts.contains(edge.sourcePort()))
                .toList();
    }

    private boolean isBranchSnapshotNode(WorkflowNodeType nodeType) {
        return nodeType == WorkflowNodeType.CONDITION || nodeType == WorkflowNodeType.FORK;
    }

    private void requirePublishedPorts(String nodeKey, List<String> selectedPorts, List<String> publishedPorts) {
        Set<String> published = Set.copyOf(publishedPorts);
        for (String selectedPort : selectedPorts) {
            if (selectedPort == null || selectedPort.isBlank() || !published.contains(selectedPort)) {
                throw new IllegalStateException("Control selected unpublished port: " + nodeKey);
            }
        }
    }

    private boolean isControlNode(WorkflowNodeType nodeType) {
        return nodeType == WorkflowNodeType.START
                || nodeType == WorkflowNodeType.END
                || nodeType == WorkflowNodeType.CONDITION
                || nodeType == WorkflowNodeType.FORK
                || nodeType == WorkflowNodeType.JOIN
                || nodeType == WorkflowNodeType.LOOP;
    }

    private boolean isExecutorNode(WorkflowNodeType nodeType) {
        return nodeType == WorkflowNodeType.WAIT
                || nodeType == WorkflowNodeType.APPROVAL
                || nodeType == WorkflowNodeType.TOOL
                || nodeType == WorkflowNodeType.AGENT
                || nodeType == WorkflowNodeType.SANDBOX
                || nodeType == WorkflowNodeType.HTTP;
    }

    private String executorRef(WorkflowNodeTemplate node) {
        String executorRef = text(node.config().get("executorRef"));
        if (executorRef == null) {
            executorRef = text(node.config().get("executor_ref"));
        }
        if (executorRef == null) {
            executorRef = text(node.extension().get("executorRef"));
        }
        if (executorRef == null) {
            executorRef = text(node.extension().get("executor_ref"));
        }
        return executorRef;
    }

    private String attemptInputDigest(WorkflowNodeRun nodeRun) {
        String inputRefs = nodeRun.inputRefs().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(entry -> entry.getKey() + "=" + String.valueOf(entry.getValue()))
                .collect(Collectors.joining("|"));
        return sha256(
                nodeRun.tenantId() + "|"
                        + nodeRun.workflowInstanceId() + "|"
                        + nodeRun.id() + "|"
                        + nodeRun.nodeKey() + "|"
                        + nodeRun.activationKey() + "|"
                        + inputRefs
        );
    }

    private String attemptIdempotencyKey(WorkflowInstance instance, WorkflowNodeRun nodeRun, int attemptNo) {
        return "workflow-node-attempt:"
                + instance.tenantId() + ":"
                + instance.instanceId() + ":"
                + nodeRun.id() + ":"
                + attemptNo;
    }

    private String safeExecutorFailureSummary(RuntimeException exception) {
        String type = exception.getClass().getSimpleName();
        if (type == null || type.isBlank()) {
            type = exception.getClass().getName();
        }
        String message = exception.getMessage();
        String summary = type
                + (message == null || message.isBlank() ? "" : ": " + message.trim());
        if (summary.isBlank()) {
            return "Executor failed";
        }
        return summary.length() <= 500 ? summary : summary.substring(0, 500);
    }

    private String sha256(String value) {
        return Sha256Digests.bytes(value.getBytes(StandardCharsets.UTF_8));
    }

    private String text(Object value) {
        if (!(value instanceof String text) || text.isBlank()) {
            return null;
        }
        return text.trim();
    }

    private TargetScope targetScope(WorkflowNodeRun sourceRun, WorkflowGraphEdge edge) {
        if (isLoopBodyTransition(sourceRun, edge)) {
            String parentPath = WorkflowIterationPath.parentPathForLoop(
                    sourceRun.iterationPath(),
                    sourceRun.nodeKey()
            );
            int currentIterationNo = sourceRun.iterationPath().equals(parentPath)
                    ? 0
                    : WorkflowIterationPath.localIterationNo(sourceRun.iterationPath());
            int nextIterationNo = currentIterationNo + 1;
            String iterationPath = WorkflowIterationPath.childPath(parentPath, sourceRun.nodeKey(), nextIterationNo);
            return new TargetScope(iterationPath, nextIterationNo);
        }
        if (isLoopDoneTransition(sourceRun, edge)) {
            String parentPath = WorkflowIterationPath.parentPathForLoop(
                    sourceRun.iterationPath(),
                    sourceRun.nodeKey()
            );
            return new TargetScope(parentPath, WorkflowIterationPath.localIterationNo(parentPath));
        }
        String iterationPath = WorkflowIterationPath.require(sourceRun.iterationPath());
        return new TargetScope(iterationPath, WorkflowIterationPath.localIterationNo(iterationPath));
    }

    private void requireLoopBodyTransitionAllowed(
            WorkflowInstance instance,
            WorkflowNodeRun sourceRun,
            WorkflowGraphEdge edge,
            WorkflowNodeTemplate sourceNode,
            String targetIterationPath,
            Instant now
    ) {
        if (!isLoopBodyTransition(sourceRun, edge)) {
            return;
        }
        int maxIterations = WorkflowLoopConfig.requireMaxIterations(sourceNode);
        int targetIterationNo = WorkflowIterationPath.localIterationNo(targetIterationPath);
        if (targetIterationNo > maxIterations) {
            throw new LoopBudgetExceeded(sourceRun.nodeKey(), "LOOP maxIterations exceeded: " + sourceRun.nodeKey());
        }
        WorkflowLoopConfig.maxElapsedTimeSeconds(sourceNode).ifPresent(maxElapsedTimeSeconds -> {
            long elapsedSeconds = Duration.between(instance.startedAt(), now).getSeconds();
            if (elapsedSeconds > maxElapsedTimeSeconds) {
                throw new LoopBudgetExceeded(sourceRun.nodeKey(), "LOOP maxElapsedTimeSeconds exceeded: " + sourceRun.nodeKey());
            }
        });
    }

    private boolean isLoopBodyTransition(WorkflowNodeRun sourceRun, WorkflowGraphEdge edge) {
        return sourceRun.nodeType() == WorkflowNodeType.LOOP && LOOP_BODY_PORT.equals(edge.sourcePort());
    }

    private boolean isLoopDoneTransition(WorkflowNodeRun sourceRun, WorkflowGraphEdge edge) {
        return sourceRun.nodeType() == WorkflowNodeType.LOOP && "done".equals(edge.sourcePort());
    }

    private void requireLoopScopedNodeRunCreationAllowed(
            WorkflowInstance instance,
            WorkflowNodeTemplate targetNode,
            String targetIterationPath,
            CompiledWorkflowGraph graph,
            Map<String, WorkflowNodeTemplate> nodesByKey,
            List<WorkflowNodeRun> nodeRuns
    ) {
        if (WorkflowIterationPath.ROOT.equals(targetIterationPath)) {
            return;
        }
        for (WorkflowNodeTemplate loopNode : nodesByKey.values()) {
            if (loopNode.nodeType() != WorkflowNodeType.LOOP) {
                continue;
            }
            OptionalInt maxNodeExecutions = WorkflowLoopConfig.maxNodeExecutions(loopNode);
            if (maxNodeExecutions.isEmpty()) {
                continue;
            }
            Set<String> loopScopeNodeKeys = loopScopeNodeKeys(loopNode.nodeKey(), graph);
            if (!loopScopeNodeKeys.contains(targetNode.nodeKey())) {
                continue;
            }
            Optional<String> parentPath = WorkflowIterationPath.parentPathForAncestorLoop(
                    targetIterationPath,
                    loopNode.nodeKey()
            );
            if (parentPath.isEmpty()) {
                continue;
            }
            long nodeExecutionCount = nodeRuns.stream()
                    .filter(nodeRun -> nodeRun.workflowInstanceId().equals(instance.instanceId()))
                    .filter(nodeRun -> loopScopeNodeKeys.contains(nodeRun.nodeKey()))
                    .filter(nodeRun -> WorkflowIterationPath.isInsideLoopScope(
                            nodeRun.iterationPath(),
                            parentPath.orElseThrow(),
                            loopNode.nodeKey()
                    ))
                    .count();
            if (nodeExecutionCount >= maxNodeExecutions.getAsInt()) {
                throw new LoopBudgetExceeded(loopNode.nodeKey(), "LOOP maxNodeExecutions exceeded: " + loopNode.nodeKey());
            }
        }
    }

    private Set<String> loopScopeNodeKeys(String loopNodeKey, CompiledWorkflowGraph graph) {
        Set<String> scopeNodeKeys = new LinkedHashSet<>();
        scopeNodeKeys.add(loopNodeKey);
        ArrayDeque<String> stack = new ArrayDeque<>();
        graph.outgoingEdges(loopNodeKey).stream()
                .filter(edge -> LOOP_BODY_PORT.equals(edge.sourcePort()))
                .map(WorkflowGraphEdge::targetNodeKey)
                .forEach(stack::push);
        while (!stack.isEmpty()) {
            String nodeKey = stack.pop();
            if (!scopeNodeKeys.add(nodeKey)) {
                continue;
            }
            for (WorkflowGraphEdge edge : graph.outgoingEdges(nodeKey)) {
                stack.push(edge.targetNodeKey());
            }
        }
        return Set.copyOf(scopeNodeKeys);
    }

    private Map<String, Object> transitionPayloadRefs(
            WorkflowInstance instance,
            WorkflowNodeRun sourceRun,
            WorkflowGraphEdge edge,
            WorkflowNodeTemplate sourceNode,
            CompiledWorkflowGraph graph,
            List<WorkflowNodeRun> nodeRuns
    ) {
        Map<String, Object> payload = sourceRun.outputRefs();
        if (sourceRun.nodeType() == WorkflowNodeType.LOOP && "done".equals(edge.sourcePort())) {
            payload = switch (WorkflowLoopOutputConfig.resolve(sourceNode)) {
                case LAST -> sourceRun.outputRefs();
                case COLLECT -> collectLoopOutputRefs(instance, sourceRun, graph, nodeRuns);
                case REDUCE -> reduceLoopOutputRefs(instance, sourceRun, sourceNode, graph, nodeRuns);
            };
        }
        var release = releaseLoader.loadForInstance(instance);
        return io.saasforge.workflow.core.graph.WorkflowDataValues.map(
                Objects.requireNonNull(release.snapshot().edgeInputMappings().get(edge.edgeKey()), "Compiled input mapping"), payload);
    }

    private Map<String, Object> collectLoopOutputRefs(
            WorkflowInstance instance,
            WorkflowNodeRun loopRun,
            CompiledWorkflowGraph graph,
            List<WorkflowNodeRun> nodeRuns
    ) {
        Set<String> loopScopeNodeKeys = loopScopeNodeKeys(loopRun.nodeKey(), graph);
        String loopParentPath = WorkflowIterationPath.parentPathForLoop(
                loopRun.iterationPath(),
                loopRun.nodeKey()
        );
        Map<Integer, List<Map<String, Object>>> outputsByIteration = new LinkedHashMap<>();
        nodeRuns.stream()
                .filter(nodeRun -> nodeRun.workflowInstanceId().equals(instance.instanceId()))
                .filter(nodeRun -> nodeRun.status() == WorkflowNodeRunStatus.SUCCEEDED)
                .filter(nodeRun -> loopScopeNodeKeys.contains(nodeRun.nodeKey()))
                .filter(nodeRun -> !nodeRun.nodeKey().equals(loopRun.nodeKey()))
                .filter(nodeRun -> WorkflowIterationPath.directChildIterationNo(
                        nodeRun.iterationPath(),
                        loopParentPath,
                        loopRun.nodeKey()
                ).isPresent())
                .sorted(Comparator.comparingInt((WorkflowNodeRun nodeRun) -> WorkflowIterationPath.directChildIterationNo(
                                nodeRun.iterationPath(),
                                loopParentPath,
                                loopRun.nodeKey()
                        ).orElseThrow())
                        .thenComparing(WorkflowNodeRun::id))
                .forEach(nodeRun -> {
                    int iterationNo = WorkflowIterationPath.directChildIterationNo(
                            nodeRun.iterationPath(),
                            loopParentPath,
                            loopRun.nodeKey()
                    ).orElseThrow();
                    outputsByIteration.computeIfAbsent(iterationNo, ignored -> new ArrayList<>())
                            .add(Map.of(
                                    "nodeKey",
                                    nodeRun.nodeKey(),
                                    "outputRefs",
                                    nodeRun.outputRefs()
                            ));
                });
        List<Map<String, Object>> iterations = outputsByIteration.entrySet().stream()
                .map(entry -> Map.<String, Object>of(
                        "iterationNo",
                        entry.getKey(),
                        "nodeOutputs",
                        List.copyOf(entry.getValue())
                ))
                .toList();
        return Map.of(
                "loopOutputStrategy",
                WorkflowLoopOutputConfig.OutputStrategy.COLLECT.name(),
                "loopNodeKey",
                loopRun.nodeKey(),
                "lastOutputRefs",
                loopRun.outputRefs(),
                "iterations",
                iterations
        );
    }

    private Map<String, Object> reduceLoopOutputRefs(
            WorkflowInstance instance,
            WorkflowNodeRun loopRun,
            WorkflowNodeTemplate loopNode,
            CompiledWorkflowGraph graph,
            List<WorkflowNodeRun> nodeRuns
    ) {
        String reducerKey = WorkflowLoopOutputConfig.reducerKey(loopNode);
        if (reducerKey == null) {
            throw new IllegalStateException("LOOP REDUCE reducerKey must be configured: " + loopRun.nodeKey());
        }
        WorkflowLoopReducer reducer = loopReducerRegistry.find(reducerKey)
                .orElseThrow(() -> new IllegalStateException(
                        "LOOP REDUCE reducer is not registered: " + reducerKey
                ));
        Instant reducedAt = now();
        List<WorkflowLoopIterationOutput> iterations = loopIterationOutputs(instance, loopRun, graph, nodeRuns);
        WorkflowLoopReduceContext context = new WorkflowLoopReduceContext(
                instance.tenantId(),
                instance.instanceId(),
                loopRun.nodeKey(),
                reducerKey,
                WorkflowLoopOutputConfig.reducerConfig(loopNode),
                iterations,
                reducedAt
        );
        Map<String, Object> reducerOutput = WorkflowRuntimeContracts.copyMap(
                reducer.reduce(context),
                "loopReducerOutput"
        );
        Map<String, Object> outputRefs = new LinkedHashMap<>(reducerOutput);
        outputRefs.put("loopOutputStrategy", WorkflowLoopOutputConfig.OutputStrategy.REDUCE.name());
        outputRefs.put("loopNodeKey", loopRun.nodeKey());
        outputRefs.put("reducerKey", reducerKey);
        outputRefs.put("iterationCount", iterations.size());
        outputRefs.put("reducedAt", reducedAt.toString());
        return WorkflowRuntimeContracts.copyMap(outputRefs, "outputRefs");
    }

    private List<WorkflowLoopIterationOutput> loopIterationOutputs(
            WorkflowInstance instance,
            WorkflowNodeRun loopRun,
            CompiledWorkflowGraph graph,
            List<WorkflowNodeRun> nodeRuns
    ) {
        Set<String> loopScopeNodeKeys = loopScopeNodeKeys(loopRun.nodeKey(), graph);
        String loopParentPath = WorkflowIterationPath.parentPathForLoop(
                loopRun.iterationPath(),
                loopRun.nodeKey()
        );
        Map<Integer, Map<String, Map<String, Object>>> outputsByIteration = new LinkedHashMap<>();
        nodeRuns.stream()
                .filter(nodeRun -> nodeRun.workflowInstanceId().equals(instance.instanceId()))
                .filter(nodeRun -> nodeRun.status() == WorkflowNodeRunStatus.SUCCEEDED)
                .filter(nodeRun -> loopScopeNodeKeys.contains(nodeRun.nodeKey()))
                .filter(nodeRun -> !nodeRun.nodeKey().equals(loopRun.nodeKey()))
                .filter(nodeRun -> WorkflowIterationPath.directChildIterationNo(
                        nodeRun.iterationPath(),
                        loopParentPath,
                        loopRun.nodeKey()
                ).isPresent())
                .sorted(Comparator.comparingInt((WorkflowNodeRun nodeRun) -> WorkflowIterationPath.directChildIterationNo(
                                nodeRun.iterationPath(),
                                loopParentPath,
                                loopRun.nodeKey()
                        ).orElseThrow())
                        .thenComparing(WorkflowNodeRun::id))
                .forEach(nodeRun -> {
                    int iterationNo = WorkflowIterationPath.directChildIterationNo(
                            nodeRun.iterationPath(),
                            loopParentPath,
                            loopRun.nodeKey()
                    ).orElseThrow();
                    outputsByIteration
                            .computeIfAbsent(iterationNo, ignored -> new LinkedHashMap<>())
                            .put(nodeRun.nodeKey(), nodeRun.outputRefs());
                });
        return outputsByIteration.entrySet().stream()
                .map(entry -> new WorkflowLoopIterationOutput(entry.getKey(), entry.getValue()))
                .toList();
    }

    private void insertConsumedToken(WorkflowInstance instance, WorkflowNodeRun sourceRun, WorkflowGraphEdge edge,
            String targetActivationKey, Map<String, WorkflowToken> tokens, Instant now) {
        String key = tokenKey(sourceRun, edge, targetActivationKey);
        if (tokens.containsKey(key)) {
            consumePendingToken(tokens, key, now);
            return;
        }
        insertToken(instance, sourceRun, edge, key, TOKEN_CONSUMED, tokens, now);
    }

    private void insertPendingToken(WorkflowInstance instance, WorkflowNodeRun sourceRun, WorkflowGraphEdge edge,
            String targetActivationKey, Map<String, WorkflowToken> tokens, Instant now) {
        String key = tokenKey(sourceRun, edge, targetActivationKey);
        if (!tokens.containsKey(key)) {
            insertToken(instance, sourceRun, edge, key, TOKEN_PENDING, tokens, now);
        }
    }

    private void insertToken(WorkflowInstance instance, WorkflowNodeRun sourceRun, WorkflowGraphEdge edge,
            String key, String status, Map<String, WorkflowToken> tokens, Instant now) {
        WorkflowToken token = new WorkflowToken(idSupplier.get(), instance.tenantId(), instance.instanceId(), key,
                sourceRun.id(), sourceRun.nodeKey(), edge.sourcePort(), edge.targetNodeKey(), sourceRun.branchGroupKey(),
                sourceRun.joinEpoch(), sourceRun.iterationNo(), sourceRun.iterationPath(), status, sourceRun.outputRefs(),
                now, TOKEN_CONSUMED.equals(status) ? now : null);
        graphRepository.insertToken(token);
        tokens.put(key, token);
    }

    private void consumePendingToken(Map<String, WorkflowToken> tokens, String key, Instant now) {
        WorkflowToken token = tokens.get(key);
        if (token != null && TOKEN_PENDING.equals(token.status())) {
            WorkflowToken consumed = tokenWithStatus(token, TOKEN_CONSUMED, now);
            graphRepository.updateToken(consumed);
            tokens.put(key, consumed);
        }
    }

    private WorkflowToken tokenWithStatus(WorkflowToken token, String status, Instant consumedAt) {
        return new WorkflowToken(token.id(), token.tenantId(), token.workflowInstanceId(), token.tokenKey(),
                token.sourceNodeRunId(), token.sourceNodeKey(), token.sourcePort(), token.targetNodeKey(),
                token.branchGroupKey(), token.joinEpoch(), token.iterationNo(), token.iterationPath(), status,
                token.payloadRefs(), token.createdAt(), consumedAt);
    }

    private String tokenKey(WorkflowNodeRun sourceRun, WorkflowGraphEdge edge, String targetActivationKey) {
        return "token:" + sourceRun.id() + ":" + edge.edgeKey() + ":" + edge.sourcePort() + ":" + targetActivationKey;
    }

    private void appendNodeEvent(WorkflowInstance instance, WorkflowNodeRun nodeRun, Instant now) {
        String eventType = nodeRun.status() == WorkflowNodeRunStatus.READY ? "NODE_READY" : "NODE_SUCCEEDED";
        appendEvent(instance, eventType, Map.of("nodeKey", nodeRun.nodeKey()), now);
    }

    private void appendEvent(WorkflowInstance instance, String eventType, Map<String, Object> payload, Instant now) {
        long sequence = graphRepository.nextEventSequence(instance.tenantId(), instance.instanceId());
        graphRepository.appendEvent(instance.tenantId(), instance.instanceId(), sequence, eventType, payload, now);
    }

    private void completeInstance(WorkflowInstance instance, Instant now) {
        WorkflowInstance completed = new WorkflowInstance(instance.tenantId(), instance.sourceAppId(), instance.instanceId(), instance.flowCode(), instance.flowMode(), instance.flowVersion(), WorkflowInstanceStatus.COMPLETED, instance.startedAt(), now, instance.cancelledAt(), instance.createdAt(), now, instance.versionNo() + 1, instance.templateId(), instance.expectedContentHash());
        instanceRepository.save(completed);
    }

    private boolean retryDue(WorkflowNodeRun nodeRun, Instant now) {
        Object retryAfter = nodeRun.error().get("retryAfter");
        if (!(retryAfter instanceof String retryAfterText) || retryAfterText.isBlank()) {
            return false;
        }
        return !Instant.parse(retryAfterText).isAfter(now);
    }

    private Instant now() {
        return clock.instant();
    }

    private record AcceptedResult(
            WorkflowNodeAttemptStatus attemptStatus,
            WorkflowNodeRunStatus nodeStatus,
            Map<String, Object> attemptResult,
            Map<String, Object> outputRefs,
            Map<String, Object> usage,
            Map<String, Object> error,
            List<String> selectedPorts
    ) {
    }


    private record TargetScope(String iterationPath, int iterationNo) {
    }

    private record ExecutionDispatch(
            WorkflowNodeExecutor executor,
            WorkflowNodeAttempt attempt,
            WorkflowNodeExecutionContext context
    ) {
    }

    private record ApprovalActor(
            String deciderType,
            String deciderId
    ) {
    }
}
