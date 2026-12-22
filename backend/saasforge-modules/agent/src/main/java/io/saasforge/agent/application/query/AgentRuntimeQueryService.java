package io.saasforge.agent.application.query;

import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunResult;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.run.AgentRunStep;
import io.saasforge.agent.core.run.AgentRunStepStatus;
import io.saasforge.agent.core.run.AgentToolCall;
import io.saasforge.agent.core.run.AgentToolCallStatus;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.port.runtime.AgentRunPageQuery;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunResultRepository;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Objects;

public final class AgentRuntimeQueryService {

    private static final int MAX_PAGE_SIZE = 500;

    private final AgentRunRepository runs;
    private final AgentThreadRepository threads;
    private final AgentRunStepRepository steps;
    private final AgentToolCallRepository toolCalls;
    private final AgentRunResultRepository results;

    public AgentRuntimeQueryService(
            AgentRunRepository runs,
            AgentThreadRepository threads,
            AgentRunStepRepository steps,
            AgentToolCallRepository toolCalls,
            AgentRunResultRepository results) {
        this.runs = Objects.requireNonNull(runs, "runs must not be null");
        this.threads = Objects.requireNonNull(threads, "threads must not be null");
        this.steps = Objects.requireNonNull(steps, "steps must not be null");
        this.toolCalls = Objects.requireNonNull(toolCalls, "toolCalls must not be null");
        this.results = Objects.requireNonNull(results, "results must not be null");
    }

    public AgentRuntimeViews.RunPage listRuns(
            SecurityContext context, AgentRuntimeQueries.Runs query) {
        SecurityContext requiredContext =
                Objects.requireNonNull(context, "context must not be null");
        AgentRuntimeQueries.Runs requiredQuery =
                Objects.requireNonNull(query, "query must not be null");
        int requestedLimit = requiredQuery.limit();
        var creator = requiredContext.actor();
        List<AgentRunRepository.Summary> visible = runs.listSummaries(
                runtimeScope(requiredContext),
                new AgentRunPageQuery(
                        creator.actorType(),
                        creator.actorId(),
                        requiredQuery.statuses(),
                        requiredQuery.createdFromInclusive(),
                        requiredQuery.createdToExclusive(),
                        requiredQuery.beforeRunIdExclusive(),
                        requestedLimit + 1));
        List<AgentRuntimeViews.RunSummary> items = visible.stream()
                .limit(requestedLimit)
                .map(this::summary)
                .toList();
        Long nextRunId = visible.size() > requestedLimit ? items.getLast().runId() : null;
        return new AgentRuntimeViews.RunPage(items, nextRunId);
    }

    /** Verify the same thread ownership as the detail read without loading steps, tools or results. */
    public AgentRuntimeViews.RunSummary getRunSummary(SecurityContext context, Long runId) {
        return summary(AgentRunRepository.Summary.from(requireVisibleRun(context, runId)));
    }

    public AgentRuntimeViews.RunDetail getRun(SecurityContext context, Long runId) {
        AgentRun run = requireVisibleRun(context, runId);
        AgentRuntimeScope scope = run.scope();
        List<AgentRuntimeViews.StepView> stepViews =
                steps.listByRunId(scope, run.id(), 0, MAX_PAGE_SIZE).stream()
                        .map(this::toStepView)
                        .toList();
        List<AgentRuntimeViews.ToolCallView> toolCallViews =
                toolCalls.findByRunId(scope, run.id(), 0L, MAX_PAGE_SIZE).stream()
                        .map(this::toToolCallView)
                        .toList();
        boolean approvalNeeded =
                run.status() == AgentRunStatus.WAITING_APPROVAL
                        || toolCallViews.stream()
                                .anyMatch(
                                        tool ->
                                                tool.status()
                                                        == AgentToolCallStatus.WAITING_APPROVAL);
        Long currentStepId =
                stepViews.stream()
                        .filter(step -> isActive(step.status()))
                        .map(AgentRuntimeViews.StepView::stepId)
                        .findFirst()
                        .orElse(null);
        var result =
                run.status() == AgentRunStatus.SUCCEEDED
                        ? results.findByRunId(scope, run.id())
                                .filter(
                                        row ->
                                                row.scope().equals(scope)
                                                        && row.runId().equals(run.id())
                                                        && row.asyncJobId()
                                                                .equals(run.asyncJobId()))
                                .map(this::toResultView)
                                .orElse(null)
                        : null;
        return new AgentRuntimeViews.RunDetail(
                toRunSummary(AgentRunRepository.Summary.from(run), currentStepId, approvalNeeded),
                stepViews, toolCallViews, result);
    }

    private AgentRun requireVisibleRun(SecurityContext context, Long runId) {
        AgentRuntimeScope scope = runtimeScope(Objects.requireNonNull(context, "context must not be null"));
        AgentRun run = runs.findById(scope, AgentContracts.requirePositiveId(runId, "runId"))
                .orElseThrow(() -> notFound("agent run not found"));
        var creator = context.actor();
        threads.findById(scope, run.threadId())
                .filter(thread -> thread.creatorPrincipalType() == creator.actorType())
                .filter(thread -> thread.creatorPrincipalId().equals(creator.actorId()))
                .orElseThrow(() -> notFound("agent run not found"));
        return run;
    }

    private AgentRuntimeViews.RunSummary summary(AgentRunRepository.Summary run) {
        return toRunSummary(run, null, run.status() == AgentRunStatus.WAITING_APPROVAL);
    }

    private AgentRuntimeViews.RunSummary toRunSummary(
            AgentRunRepository.Summary run, Long currentStepId, boolean approvalNeeded) {
        return new AgentRuntimeViews.RunSummary(
                run.id(),
                run.threadId(),
                run.agentReleaseId(),
                run.inputMessageId(),
                run.asyncJobId(),
                run.status(),
                currentStepId,
                approvalNeeded,
                run.lastEventSequence(),
                null,
                run.terminalReasonCode(),
                run.createdAt(),
                run.deadlineAt(),
                run.startedAt(),
                run.terminalAt(),
                run.traceId(),
                run.versionNo());
    }

    private AgentRuntimeViews.StepView toStepView(AgentRunStep step) {
        return new AgentRuntimeViews.StepView(
                step.id(),
                step.runId(),
                step.stepNo(),
                step.type(),
                step.status(),
                step.terminalReasonCode(),
                step.createdAt(),
                step.startedAt(),
                step.terminalAt(),
                step.versionNo());
    }

    private AgentRuntimeViews.ToolCallView toToolCallView(AgentToolCall toolCall) {
        return new AgentRuntimeViews.ToolCallView(
                toolCall.id(),
                toolCall.runId(),
                toolCall.stepId(),
                toolCall.capabilityVersionId(),
                toolCall.capabilityRef().capabilityCode(),
                toolCall.capabilityRef().capabilityVersion(),
                toolCall.riskLevel(),
                toolCall.minimumApprovalMode(),
                toolCall.status(),
                toolCall.approvalId(),
                toolCall.safeErrorCode(),
                toolCall.createdAt(),
                toolCall.startedAt(),
                toolCall.terminalAt(),
                toolCall.versionNo());
    }

    private AgentRuntimeViews.ResultView toResultView(AgentRunResult result) {
        return new AgentRuntimeViews.ResultView(
                result.id(),
                result.runId(),
                result.finalMessageId(),
                result.modelObservationId(),
                result.stateRevision(),
                result.finalDigest(),
                result.acceptedAt());
    }

    private static boolean isActive(AgentRunStepStatus status) {
        return status == AgentRunStepStatus.PENDING
                || status == AgentRunStepStatus.RUNNING
                || status == AgentRunStepStatus.WAITING;
    }

    private static AgentRuntimeScope runtimeScope(SecurityContext context) {
        return new AgentRuntimeScope(context.tenantId(), context.appId());
    }

    private static AgentMetadataNotFoundException notFound(String message) {
        return new AgentMetadataNotFoundException(message);
    }
}
