package io.saasforge.app.workflow.web;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.app.workflow.application.AcceptWorkflowRunAttemptResultCommand;
import io.saasforge.app.workflow.application.DecideWorkflowRunApprovalCommand;
import io.saasforge.app.workflow.application.DispatchWorkflowRunCommand;
import io.saasforge.app.workflow.application.ReceiveWorkflowSignalCommand;
import io.saasforge.app.workflow.application.SaveWorkflowRunFormDraftCommand;
import io.saasforge.app.workflow.application.StartWorkflowRunCommand;
import io.saasforge.app.workflow.application.SubmitWorkflowRunFormCommand;
import io.saasforge.app.workflow.application.WorkflowRunRuntime;
import io.saasforge.app.workflow.application.WorkflowRunApplicationService;
import io.saasforge.app.workflow.application.WorkflowRunPageQuery;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstancePage;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.runtime.GraphWorkflowFormView;
import io.saasforge.workflow.core.runtime.WorkflowNodeAttempt;
import io.saasforge.workflow.core.runtime.WorkflowNodeAttemptStatus;
import io.saasforge.workflow.core.runtime.WorkflowNodeExecutionResult;
import io.saasforge.workflow.core.runtime.WorkflowNodeRun;
import io.saasforge.workflow.core.runtime.WorkflowNodeRunStatus;
import io.saasforge.workflow.core.runtime.WorkflowApprovalDecision;
import io.saasforge.workflow.core.runtime.WorkflowApprovalPolicy;
import io.saasforge.workflow.core.runtime.WorkflowApprovalTask;
import io.saasforge.workflow.core.runtime.WorkflowApprovalTaskStatus;
import io.saasforge.workflow.core.runtime.WorkflowBranchSnapshot;
import io.saasforge.workflow.core.runtime.WorkflowJoinSnapshot;
import io.saasforge.workflow.core.runtime.WorkflowRunEvent;
import io.saasforge.workflow.core.runtime.WorkflowToken;
import io.saasforge.workflow.core.signal.WorkflowSignalSubscription;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

@RestController
@RequestMapping("/api/v1/workflows/runs")
@RequirePrincipal(PrincipalType.SYS_USER)
public class WorkflowRunController {

    private static final String RESOURCE_CODE = "workflow:run";

    private final WorkflowRunApplicationService runService;

    public WorkflowRunController(WorkflowRunApplicationService runService) {
        this.runService = Objects.requireNonNull(runService, "runService must not be null");
    }

    @PostMapping
    @RequirePermission(
            permissionCode = "workflow:run:start",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<WorkflowRunResponse> start(@RequestBody StartWorkflowRunRequest request) {
        SecurityContext context = SecurityContextHolder.requireContext();
        WorkflowInstance run = runService.start(new StartWorkflowRunCommand(
                context,
                request.flowCode(),
                request.input()
        ));
        return WebResponse.success(WorkflowRunResponse.from(run));
    }

    @GetMapping
    @RequirePermission(
            permissionCode = "workflow:run:runtime-read",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<PageResult<WorkflowRunResponse>> list(
            @RequestParam(required = false) String flowCode,
            @RequestParam(required = false) WorkflowInstanceStatus status,
            @RequestParam(required = false) Instant createdFrom,
            @RequestParam(required = false) Instant createdTo,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        WorkflowInstancePage page = runService.page(context(), new WorkflowRunPageQuery(
                flowCode,
                status,
                createdFrom,
                createdTo,
                pageRequest.pageNo(),
                pageRequest.pageSize()
        ));
        return WebResponse.success(PageResult.of(
                page.items().stream().map(WorkflowRunResponse::from).toList(),
                page.total(),
                pageRequest
        ));
    }

    @GetMapping("/{runId}")
    @RequirePermission(
            permissionCode = "workflow:run:read",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<WorkflowRunResponse> get(@PathVariable Long runId) {
        return WebResponse.success(WorkflowRunResponse.from(runService.get(context(), runId)));
    }

    @GetMapping("/{runId}/nodes")
    @RequirePermission(
            permissionCode = "workflow:run:read",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<List<WorkflowNodeRunResponse>> listNodes(@PathVariable Long runId) {
        return WebResponse.success(runService.listNodes(context(), runId).stream()
                .map(WorkflowNodeRunResponse::from)
                .toList());
    }

    @GetMapping("/{runId}/runtime")
    @RequirePermission(
            permissionCode = "workflow:run:runtime-read",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<WorkflowRunRuntimeResponse> getRuntime(@PathVariable Long runId) {
        return WebResponse.success(WorkflowRunRuntimeResponse.from(runService.getRuntime(context(), runId)));
    }

    @GetMapping("/{runId}/template")
    @RequirePermission(permissionCode = "workflow:run:runtime-read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<WorkflowTemplateResponse> getRunTemplate(@PathVariable Long runId) {
        return WebResponse.success(WorkflowTemplateResponse.from(runService.getTemplate(context(), runId)));
    }

    @GetMapping("/{runId}/runtime/summary")
    @RequirePermission(permissionCode = "workflow:run:runtime-read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<WorkflowRunRuntimeResponse> getRuntimeSummary(@PathVariable Long runId) {
        return WebResponse.success(WorkflowRunRuntimeResponse.from(runService.getRuntimeSummary(context(), runId)));
    }

    @GetMapping("/{runId}/runtime/events")
    @RequirePermission(permissionCode = "workflow:run:runtime-read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<WorkflowEventsPageResponse> getEventsPage(@PathVariable Long runId,
            @RequestParam(defaultValue = "0") long afterSequence, @RequestParam(defaultValue = "50") int limit) {
        var page = runService.eventsPage(context(), runId, afterSequence, limit);
        return WebResponse.success(new WorkflowEventsPageResponse(page.events().stream()
                .map(WorkflowRunEventResponse::from).toList(), page.nextSequence(), page.hasMore()));
    }

    @GetMapping("/{runId}/runtime/nodes/{nodeRunId}")
    @RequirePermission(permissionCode = "workflow:run:runtime-read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<WorkflowNodeDetailResponse> getNodeDetail(@PathVariable Long runId, @PathVariable Long nodeRunId) {
        var detail = runService.nodeDetail(context(), runId, nodeRunId);
        return WebResponse.success(new WorkflowNodeDetailResponse(WorkflowNodeRunResponse.from(detail.nodeRun()),
                detail.attempts().stream().map(WorkflowNodeAttemptResponse::from).toList(),
                detail.tokens().stream().map(WorkflowTokenResponse::from).toList(),
                detail.approvalTasks().stream().map(task -> WorkflowApprovalTaskResponse.from(task,
                        detail.allowedApprovalActions().getOrDefault(task.id(), List.of()))).toList(),
                detail.approvalDecisions().stream().map(WorkflowApprovalDecisionResponse::from).toList(),
                detail.attemptsTruncated(), detail.tokensTruncated(), detail.approvalDecisionsTruncated(),
                detail.joinSnapshots().stream().map(WorkflowJoinSnapshotResponse::from).toList(),
                detail.branchSnapshots().stream().map(WorkflowBranchSnapshotResponse::from).toList()));
    }

    public record WorkflowEventsPageResponse(List<WorkflowRunEventResponse> events, long nextSequence, boolean hasMore) { }

    public record WorkflowNodeDetailResponse(WorkflowNodeRunResponse nodeRun, List<WorkflowNodeAttemptResponse> attempts,
            List<WorkflowTokenResponse> tokens, List<WorkflowApprovalTaskResponse> approvalTasks,
            List<WorkflowApprovalDecisionResponse> approvalDecisions, boolean attemptsTruncated, boolean tokensTruncated, boolean approvalDecisionsTruncated,
            List<WorkflowJoinSnapshotResponse> joinSnapshots, List<WorkflowBranchSnapshotResponse> branchSnapshots) { }

    @GetMapping("/{runId}/attempts")
    @RequirePermission(
            permissionCode = "workflow:run:runtime-read",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<List<WorkflowNodeAttemptResponse>> listAttempts(@PathVariable Long runId) {
        return WebResponse.success(runService.listAttempts(context(), runId).stream()
                .map(WorkflowNodeAttemptResponse::from)
                .toList());
    }

    @GetMapping("/{runId}/attempts/{attemptId}")
    @RequirePermission(
            permissionCode = "workflow:run:runtime-read",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<WorkflowNodeAttemptResponse> getAttempt(
            @PathVariable Long runId,
            @PathVariable Long attemptId
    ) {
        return WebResponse.success(WorkflowNodeAttemptResponse.from(runService.getAttempt(
                context(),
                runId,
                attemptId
        )));
    }

    @GetMapping("/{runId}/nodes/{nodeRunId}/form")
    @RequirePermission(
            permissionCode = "workflow:run:form-read",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<WorkflowRunFormResponse> getForm(
            @PathVariable Long runId,
            @PathVariable Long nodeRunId
    ) {
        return WebResponse.success(WorkflowRunFormResponse.from(runService.getForm(context(), runId, nodeRunId)));
    }

    @PutMapping("/{runId}/nodes/{nodeRunId}/draft")
    @RequirePermission(
            permissionCode = "workflow:run:form-save-draft",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<WorkflowRunFormResponse> saveFormDraft(
            @PathVariable Long runId,
            @PathVariable Long nodeRunId,
            @RequestBody SaveWorkflowRunFormDraftRequest request
    ) {
        return WebResponse.success(WorkflowRunFormResponse.from(runService.saveFormDraft(
                new SaveWorkflowRunFormDraftCommand(
                        context(),
                        runId,
                        nodeRunId,
                        request.data(),
                        request.clientRevision(), request.expectedVersionNo()
                )
        )));
    }

    @PostMapping("/{runId}/nodes/{nodeRunId}/submit")
    @RequirePermission(
            permissionCode = "workflow:run:form-submit",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<WorkflowRunResponse> submitForm(
            @PathVariable Long runId,
            @PathVariable Long nodeRunId,
            @RequestBody SubmitWorkflowRunFormRequest request
    ) {
        return WebResponse.success(WorkflowRunResponse.from(runService.submitForm(new SubmitWorkflowRunFormCommand(
                context(),
                runId,
                nodeRunId,
                request.data(),
                request.selectedPorts(), request.expectedVersionNo()
        ))));
    }

    @GetMapping("/{runId}/events")
    @RequirePermission(
            permissionCode = "workflow:run:read",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<List<WorkflowRunEventResponse>> listEvents(@PathVariable Long runId) {
        return WebResponse.success(runService.listEvents(context(), runId).stream()
                .map(WorkflowRunEventResponse::from)
                .toList());
    }

    @PostMapping("/{runId}/signals")
    @RequirePermission(
            permissionCode = "workflow:run:signal",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<WorkflowRunResponse> receiveSignal(
            @PathVariable Long runId,
            @RequestBody ReceiveWorkflowSignalRequest request
    ) {
        WorkflowInstance run = runService.receiveSignal(new ReceiveWorkflowSignalCommand(
                context(),
                runId,
                request.signalType(),
                request.correlationKey(),
                request.messageId(),
                request.payload(),
                request.occurredAt()
        ));
        return WebResponse.success(WorkflowRunResponse.from(run));
    }

    @PostMapping("/{runId}/attempts/{attemptId}/result")
    @RequirePermission(
            permissionCode = "workflow:run:attempt-result",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<WorkflowRunResponse> acceptAttemptResult(
            @PathVariable Long runId,
            @PathVariable Long attemptId,
            @RequestBody AcceptWorkflowAttemptResultRequest request
    ) {
        WorkflowInstance run = runService.acceptAttemptResult(new AcceptWorkflowRunAttemptResultCommand(
                context(),
                runId,
                attemptId,
                request.toExecutionResult()
        ));
        return WebResponse.success(WorkflowRunResponse.from(run));
    }

    @PostMapping("/{runId}/nodes/{nodeRunId}/approval/decision")
    @RequirePermission(
            permissionCode = "workflow:run:approval-decide",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<WorkflowRunResponse> decideApproval(
            @PathVariable Long runId,
            @PathVariable Long nodeRunId,
            @RequestBody DecideWorkflowApprovalRequest request
    ) {
        WorkflowInstance run = runService.decideApproval(new DecideWorkflowRunApprovalCommand(
                context(),
                runId,
                nodeRunId,
                request.outputRefs(),
                request.selectedPorts(),
                request.idempotencyKey()
        ));
        return WebResponse.success(WorkflowRunResponse.from(run));
    }

    @PostMapping("/{runId}/cancel")
    @RequirePermission(
            permissionCode = "workflow:run:cancel",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<WorkflowRunResponse> cancel(@PathVariable Long runId) {
        return WebResponse.success(WorkflowRunResponse.from(runService.cancel(context(), runId)));
    }

    @PostMapping("/{runId}/dispatch")
    @RequirePermission(
            permissionCode = "workflow:run:dispatch",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<WorkflowRunResponse> dispatch(
            @PathVariable Long runId,
            @RequestBody DispatchWorkflowRunRequest request
    ) {
        return WebResponse.success(WorkflowRunResponse.from(runService.dispatch(new DispatchWorkflowRunCommand(
                context(),
                runId,
                request.idempotencyKey()
        ))));
    }

    private SecurityContext context() {
        return SecurityContextHolder.requireContext();
    }

    public record StartWorkflowRunRequest(
            String flowCode,
            Map<String, Object> input
    ) {
    }

    public record ReceiveWorkflowSignalRequest(
            String signalType,
            String correlationKey,
            String messageId,
            Map<String, Object> payload,
            Instant occurredAt
    ) {
    }

    public record SaveWorkflowRunFormDraftRequest(
            Map<String, Object> data,
            String clientRevision,
            Integer expectedVersionNo
    ) {
        public SaveWorkflowRunFormDraftRequest {
            if (expectedVersionNo == null || expectedVersionNo < 0) {
                throw new IllegalArgumentException("expectedVersionNo must be explicitly provided and non-negative");
            }
        }
    }

    public record SubmitWorkflowRunFormRequest(
            Map<String, Object> data,
            List<String> selectedPorts,
            Integer expectedVersionNo
    ) {
        public SubmitWorkflowRunFormRequest {
            if (expectedVersionNo == null || expectedVersionNo < 0) {
                throw new IllegalArgumentException("expectedVersionNo must be explicitly provided and non-negative");
            }
        }
    }

    public record DecideWorkflowApprovalRequest(
            Map<String, Object> outputRefs,
            List<String> selectedPorts,
            String idempotencyKey
    ) {
    }

    public record AcceptWorkflowAttemptResultRequest(
            String resultType,
            Map<String, Object> outputRefs,
            List<String> selectedPorts,
            Map<String, Object> usage,
            String signalType,
            String correlationKey,
            Map<String, Object> inputSchema,
            Instant deadline,
            Map<String, Object> policy,
            Map<String, Object> assigneePolicy,
            Map<String, Object> decisionSchema,
            String errorCode,
            String category,
            Instant retryAfter,
            String safeSummary
    ) {
        private WorkflowNodeExecutionResult toExecutionResult() {
            return switch (requireText(resultType, "resultType").toUpperCase(Locale.ROOT)) {
                case "SUCCEEDED" -> new WorkflowNodeExecutionResult.Succeeded(
                        mapOrEmpty(outputRefs),
                        listOrEmpty(selectedPorts),
                        mapOrEmpty(usage)
                );
                case "WAITING_SIGNAL" -> new WorkflowNodeExecutionResult.WaitingSignal(
                        signalType,
                        correlationKey,
                        mapOrEmpty(inputSchema),
                        requireInstant(deadline, "deadline")
                );
                case "WAITING_APPROVAL" -> new WorkflowNodeExecutionResult.WaitingApproval(
                        mapOrEmpty(policy),
                        mapOrEmpty(assigneePolicy),
                        mapOrEmpty(decisionSchema),
                        requireInstant(deadline, "deadline")
                );
                case "RETRYABLE_FAILURE" -> new WorkflowNodeExecutionResult.RetryableFailure(
                        errorCode,
                        category,
                        requireInstant(retryAfter, "retryAfter")
                );
                case "TERMINAL_FAILURE" -> new WorkflowNodeExecutionResult.TerminalFailure(
                        errorCode,
                        safeSummary
                );
                default -> throw new IllegalArgumentException("unsupported workflow attempt result type: " + resultType);
            };
        }

        private static Map<String, Object> mapOrEmpty(Map<String, Object> value) {
            return value == null ? Map.of() : value;
        }

        private static List<String> listOrEmpty(List<String> value) {
            return value == null ? List.of() : value;
        }

        private static Instant requireInstant(Instant value, String name) {
            if (value == null) {
                throw new IllegalArgumentException(name + " must not be null");
            }
            return value;
        }

        private static String requireText(String value, String name) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException(name + " must not be blank");
            }
            return value;
        }
    }

    public record DispatchWorkflowRunRequest(
            String idempotencyKey
    ) {
    }

    public record WorkflowRunResponse(
            Long runId,
            Long tenantId,
            Long sourceAppId,
            String flowCode,
            WorkflowFlowMode flowMode,
            int flowVersion,
            WorkflowInstanceStatus status,
            Instant startedAt,
            Instant completedAt,
            Instant cancelledAt,
            Instant createdAt,
            Instant updatedAt,
            long versionNo
    ) {
        private static WorkflowRunResponse from(WorkflowInstance run) {
            return new WorkflowRunResponse(
                    run.instanceId(),
                    run.tenantId(),
                    run.sourceAppId(),
                    run.flowCode(),
                    run.flowMode(),
                    run.flowVersion(),
                    run.status(),
                    run.startedAt(),
                    run.completedAt(),
                    run.cancelledAt(),
                    run.createdAt(),
                    run.updatedAt(),
                    run.versionNo()
            );
        }
    }

    public record WorkflowNodeRunResponse(
            Long nodeRunId,
            Long runId,
            String nodeKey,
            WorkflowNodeType nodeType,
            WorkflowNodeRunStatus status,
            int iterationNo,
            String iterationPath,
            Map<String, Object> inputRefs,
            Map<String, Object> outputRefs,
            List<String> selectedPorts,
            Map<String, Object> error,
            Instant readyAt,
            Instant startedAt,
            Instant completedAt,
            Instant createdAt,
            Instant updatedAt,
            int versionNo,
            Instant deadlineAt
    ) {
        private static WorkflowNodeRunResponse from(WorkflowNodeRun nodeRun) {
            return new WorkflowNodeRunResponse(
                    nodeRun.id(),
                    nodeRun.workflowInstanceId(),
                    nodeRun.nodeKey(),
                    nodeRun.nodeType(),
                    nodeRun.status(),
                    nodeRun.iterationNo(),
                    nodeRun.iterationPath(),
                    nodeRun.inputRefs(),
                    nodeRun.outputRefs(),
                    nodeRun.selectedPorts(),
                    nodeRun.error(),
                    nodeRun.readyAt(),
                    nodeRun.startedAt(),
                    nodeRun.completedAt(),
                    nodeRun.createdAt(),
                    nodeRun.updatedAt(),
                    nodeRun.versionNo(), nodeRun.deadlineAt()
            );
        }
    }

    public record WorkflowRunFormResponse(
            Long runId,
            Long nodeRunId,
            String nodeKey,
            String nodeName,
            WorkflowNodeType nodeType,
            WorkflowNodeRunStatus status,
            String viewCode,
            Map<String, Object> actionSchema,
            Map<String, Object> formConfig,
            Map<String, Object> inputRefs,
            Map<String, Object> draftPayload,
            String draftClientRevision,
            int versionNo,
            List<String> allowedActions,
            List<String> allowedPorts
    ) {
        private static WorkflowRunFormResponse from(GraphWorkflowFormView view) {
            return new WorkflowRunFormResponse(
                    view.workflowInstanceId(),
                    view.nodeRunId(),
                    view.nodeKey(), view.nodeName(),
                    view.nodeType(),
                    view.status(),
                    view.viewCode(),
                    view.actionSchema(),
                    view.formConfig(),
                    view.inputRefs(),
                    view.draftPayload(),
                    view.draftClientRevision(),
                    view.versionNo(), stringList(view.actionSchema().get("allowedActions")),
                    stringList(view.actionSchema().get("allowedPorts"))
            );
        }
        private static List<String> stringList(Object value) {
            return value instanceof List<?> values ? values.stream().filter(String.class::isInstance)
                    .map(String.class::cast).toList() : List.of();
        }
    }

    public record WorkflowRunEventResponse(
            long sequence,
            String eventType,
            Map<String, Object> payload,
            Instant occurredAt
    ) {
        private static WorkflowRunEventResponse from(WorkflowRunEvent event) {
            return new WorkflowRunEventResponse(
                    event.sequence(),
                    event.eventType(),
                    event.payload(),
                    event.occurredAt()
            );
        }
    }

    public record WorkflowRunRuntimeResponse(
            WorkflowRunResponse run,
            WorkflowRunRuntimeSummaryResponse summary,
            List<WorkflowNodeRunResponse> nodeRuns,
            List<WorkflowNodeAttemptResponse> attempts,
            List<WorkflowTokenResponse> tokens,
            List<WorkflowSignalSubscriptionResponse> signalSubscriptions,
            List<WorkflowApprovalTaskResponse> approvalTasks,
            List<WorkflowApprovalDecisionResponse> approvalDecisions,
            List<WorkflowJoinSnapshotResponse> joinSnapshots,
            List<WorkflowBranchSnapshotResponse> branchSnapshots,
            List<WorkflowRunEventResponse> events,
            boolean nodeRunsTruncated
    ) {
        private static WorkflowRunRuntimeResponse from(WorkflowRunRuntime runtime) {
            return new WorkflowRunRuntimeResponse(
                    WorkflowRunResponse.from(runtime.run()),
                    WorkflowRunRuntimeSummaryResponse.from(runtime),
                    runtime.nodeRuns().stream().map(WorkflowNodeRunResponse::from).toList(),
                    runtime.attempts().stream().map(WorkflowNodeAttemptResponse::from).toList(),
                    runtime.tokens().stream().map(WorkflowTokenResponse::from).toList(),
                    runtime.signalSubscriptions().stream().map(WorkflowSignalSubscriptionResponse::from).toList(),
                    runtime.approvalTasks().stream().map(task -> WorkflowApprovalTaskResponse.from(task,
                            runtime.allowedApprovalActions().getOrDefault(task.id(), List.of()))).toList(),
                    runtime.approvalDecisions().stream().map(WorkflowApprovalDecisionResponse::from).toList(),
                    runtime.joinSnapshots().stream().map(WorkflowJoinSnapshotResponse::from).toList(),
                    runtime.branchSnapshots().stream().map(WorkflowBranchSnapshotResponse::from).toList(),
                    runtime.events().stream().map(WorkflowRunEventResponse::from).toList(), runtime.nodeRunsTruncated()
            );
        }
    }

    public record WorkflowApprovalTaskResponse(
            Long taskId,
            Long runId,
            Long nodeRunId,
            Long attemptId,
            WorkflowApprovalTaskStatus status,
            WorkflowApprovalPolicy.Mode policyMode,
            int requiredApprovals,
            List<String> candidateKeys,
            Map<String, Object> policy,
            Map<String, Object> assigneePolicy,
            Map<String, Object> decisionSchema,
            Instant deadlineAt,
            Instant createdAt,
            Instant completedAt,
            Instant updatedAt,
            int versionNo,
            List<String> allowedActions
    ) {
        private static WorkflowApprovalTaskResponse from(WorkflowApprovalTask task, List<String> allowedActions) {
            return new WorkflowApprovalTaskResponse(
                    task.id(),
                    task.workflowInstanceId(),
                    task.nodeRunId(),
                    task.attemptId(),
                    task.status(),
                    task.policyMode(),
                    task.requiredApprovals(),
                    task.candidateKeys(),
                    task.policy(),
                    task.assigneePolicy(),
                    task.decisionSchema(),
                    task.deadlineAt(),
                    task.createdAt(),
                    task.completedAt(),
                    task.updatedAt(),
                    task.versionNo(), allowedActions
            );
        }
    }

    public record WorkflowApprovalDecisionResponse(
            Long decisionId,
            Long runId,
            Long approvalTaskId,
            Long nodeRunId,
            Long attemptId,
            String deciderType,
            String deciderId,
            String decision,
            Map<String, Object> outputRefs,
            List<String> selectedPorts,
            Instant decidedAt,
            Instant createdAt
    ) {
        private static WorkflowApprovalDecisionResponse from(WorkflowApprovalDecision decision) {
            return new WorkflowApprovalDecisionResponse(
                    decision.id(),
                    decision.workflowInstanceId(),
                    decision.approvalTaskId(),
                    decision.nodeRunId(),
                    decision.attemptId(),
                    decision.deciderType(),
                    decision.deciderId(),
                    decision.decision(),
                    decision.outputRefs(),
                    decision.selectedPorts(),
                    decision.decidedAt(),
                    decision.createdAt()
            );
        }
    }

    public record WorkflowJoinSnapshotResponse(
            Long snapshotId,
            Long runId,
            String joinNodeKey,
            String joinActivationKey,
            String joinMode,
            int requiredArrivals,
            List<String> expectedEdgeKeys,
            Instant frozenAt
    ) {
        private static WorkflowJoinSnapshotResponse from(WorkflowJoinSnapshot snapshot) {
            return new WorkflowJoinSnapshotResponse(
                    snapshot.id(),
                    snapshot.workflowInstanceId(),
                    snapshot.joinNodeKey(),
                    snapshot.joinActivationKey(),
                    snapshot.joinMode(),
                    snapshot.requiredArrivals(),
                    snapshot.expectedEdgeKeys(),
                    snapshot.frozenAt()
            );
        }
    }

    public record WorkflowBranchSnapshotResponse(
            Long snapshotId,
            Long runId,
            String branchActivationKey,
            Long sourceNodeRunId,
            String sourceNodeKey,
            List<String> selectedEdgeKeys,
            List<String> selectedTargetNodeKeys,
            Instant createdAt
    ) {
        private static WorkflowBranchSnapshotResponse from(WorkflowBranchSnapshot snapshot) {
            return new WorkflowBranchSnapshotResponse(
                    snapshot.id(),
                    snapshot.workflowInstanceId(),
                    snapshot.branchActivationKey(),
                    snapshot.sourceNodeRunId(),
                    snapshot.sourceNodeKey(),
                    snapshot.selectedEdgeKeys(),
                    snapshot.selectedTargetNodeKeys(),
                    snapshot.createdAt()
            );
        }
    }

    public record WorkflowRunRuntimeSummaryResponse(
            Map<String, Long> nodeRunStatusCounts,
            Map<String, Long> attemptStatusCounts,
            Map<String, Long> tokenStatusCounts,
            Map<String, Long> signalSubscriptionStatusCounts,
            boolean hasReadyNode,
            boolean hasRunningNode,
            boolean hasWaitingNode,
            boolean hasRetryScheduledNode,
            String waitReason,
            Instant nextWakeupAt
    ) {
        private static WorkflowRunRuntimeSummaryResponse from(WorkflowRunRuntime runtime) {
            WorkflowRunRuntime.Summary summary = runtime.summary();
            return new WorkflowRunRuntimeSummaryResponse(
                    summary.nodeRunStatusCounts(),
                    summary.attemptStatusCounts(),
                    summary.tokenStatusCounts(),
                    summary.signalSubscriptionStatusCounts(),
                    summary.hasReadyNode(),
                    summary.hasRunningNode(),
                    summary.hasWaitingNode(),
                    summary.hasRetryScheduledNode(), runtime.waitReason(), runtime.nextWakeupAt()
            );
        }
    }

    public record WorkflowNodeAttemptResponse(
            Long attemptId,
            Long runId,
            Long nodeRunId,
            String nodeKey,
            String nodeType,
            int attemptNo,
            WorkflowNodeAttemptStatus status,
            String executorType,
            String executorRef,
            String inputDigest,
            String idempotencyKey,
            String deliveryKey,
            Long asyncJobId,
            Long fencingToken,
            Instant leaseUntil,
            Instant startedAt,
            Instant completedAt,
            Map<String, Object> receipt,
            Map<String, Object> result,
            Map<String, Object> usage,
            Map<String, Object> error,
            Instant createdAt,
            Instant updatedAt,
            int versionNo
    ) {
        private static WorkflowNodeAttemptResponse from(WorkflowNodeAttempt attempt) {
            return new WorkflowNodeAttemptResponse(
                    attempt.id(),
                    attempt.workflowInstanceId(),
                    attempt.nodeRunId(),
                    attempt.executorRef(),
                    attempt.executorType(),
                    attempt.attemptNo(),
                    attempt.status(),
                    attempt.executorType(),
                    attempt.executorRef(),
                    attempt.inputDigest(),
                    attempt.idempotencyKey(),
                    attempt.deliveryKey(),
                    attempt.asyncJobId(),
                    attempt.fencingToken(),
                    attempt.leaseUntil(),
                    attempt.startedAt(),
                    attempt.completedAt(),
                    attempt.receipt(),
                    attempt.result(),
                    attempt.usage(),
                    attempt.error(),
                    attempt.createdAt(),
                    attempt.updatedAt(),
                    attempt.versionNo()
            );
        }
    }

    public record WorkflowTokenResponse(
            Long tokenId,
            Long runId,
            String tokenKey,
            Long sourceNodeRunId,
            String sourceNodeKey,
            String sourcePort,
            String targetNodeKey,
            String branchGroupKey,
            Integer joinEpoch,
            int iterationNo,
            String iterationPath,
            String status,
            Map<String, Object> payloadRefs,
            Instant createdAt,
            Instant consumedAt
    ) {
        private static WorkflowTokenResponse from(WorkflowToken token) {
            return new WorkflowTokenResponse(
                    token.id(),
                    token.workflowInstanceId(),
                    token.tokenKey(),
                    token.sourceNodeRunId(),
                    token.sourceNodeKey(),
                    token.sourcePort(),
                    token.targetNodeKey(),
                    token.branchGroupKey(),
                    token.joinEpoch(),
                    token.iterationNo(),
                    token.iterationPath(),
                    token.status(),
                    token.payloadRefs(),
                    token.createdAt(),
                    token.consumedAt()
            );
        }
    }

    public record WorkflowSignalSubscriptionResponse(
            Long subscriptionId,
            Long runId,
            Long nodeRunId,
            String signalType,
            String correlationKey,
            String successPort,
            String status,
            String consumedMessageId,
            Instant createdAt,
            Instant consumedAt,
            Instant updatedAt,
            int versionNo
    ) {
        private static WorkflowSignalSubscriptionResponse from(WorkflowSignalSubscription subscription) {
            return new WorkflowSignalSubscriptionResponse(
                    subscription.id(),
                    subscription.workflowInstanceId(),
                    subscription.nodeRunId(),
                    subscription.signalType(),
                    subscription.correlationKey(),
                    subscription.successPort(),
                    subscription.status(),
                    subscription.consumedMessageId(),
                    subscription.createdAt(),
                    subscription.consumedAt(),
                    subscription.updatedAt(),
                    subscription.versionNo()
            );
        }
    }
}
