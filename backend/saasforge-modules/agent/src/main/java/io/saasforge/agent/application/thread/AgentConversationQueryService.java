package io.saasforge.agent.application.thread;

import io.saasforge.agent.application.security.AgentCallerContexts;
import io.saasforge.agent.core.approval.AgentApproval;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.run.AgentRunStep;
import io.saasforge.agent.core.run.AgentRunStepType;
import io.saasforge.agent.core.thread.AgentThread;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.runtime.AgentConversationRunReader;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import java.util.List;
import java.util.Objects;
import tools.jackson.databind.node.JsonNodeFactory;

public final class AgentConversationQueryService {
    private static final int MAX_PAGE_SIZE = 50;

    private final AgentThreadService threads;
    private final AgentConversationRunReader runs;
    private final AgentRunStepRepository steps;
    private final AgentApprovalRepository approvals;

    public AgentConversationQueryService(
            AgentThreadService threads, AgentConversationRunReader runs, AgentRunStepRepository steps,
            AgentApprovalRepository approvals) {
        this.threads = Objects.requireNonNull(threads);
        this.runs = Objects.requireNonNull(runs);
        this.steps = Objects.requireNonNull(steps);
        this.approvals = Objects.requireNonNull(approvals);
    }

    public AgentConversationViews.Head head(SecurityContext context, Long threadId) {
        return head(context, authorizedThread(context, threadId));
    }

    public AgentConversationViews.Snapshot snapshot(
            SecurityContext context, Long threadId, long beforeSequence, int limit) {
        AgentThread thread = authorizedThread(context, threadId);
        long before = AgentMessageWindow.before(thread, beforeSequence);
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_PAGE_SIZE);
        }
        var head = head(context, thread);
        var batch = threads.conversationMessages(context, thread, before, limit);
        var page = batch.messages();
        var pageRuns = runs.forMessages(thread.scope(), thread.id(),
                        page.stream().map(item -> item.summary().messageId()).toList(),
                        page.stream().map(item -> item.summary().runId()).filter(Objects::nonNull).distinct().toList())
                .stream().map(row -> forHistory(row, head.latestRun())).toList();
        return new AgentConversationViews.Snapshot(
                head, page, pageRuns, batch.nextBeforeSequenceExclusive(), batch.assistantContentUnavailable());
    }

    private AgentThread authorizedThread(SecurityContext context, Long threadId) {
        AgentCallerContexts.requireAuthenticated(context);
        if (!allowed(context, "agent:run")) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "AGENT_CONVERSATION_FORBIDDEN",
                    "agent conversation requires current run read permission");
        }
        return threads.visibleThread(context, threadId);
    }

    private AgentConversationViews.Head head(SecurityContext context, AgentThread thread) {
        boolean approvalReadAllowed = allowed(context, "agent:approval");
        var latest = runs.latest(thread.scope(), thread.id(), (long) thread.lastMessageSequence() + 1)
                .map(row -> currentTurn(thread, row, approvalReadAllowed)).orElse(null);
        var continuation = threads.continuation(thread);
        String block = continuation.blockCode();
        boolean assistantSourceUnavailable = continuation.assistantSourceUnavailable();
        return new AgentConversationViews.Head(thread.id(), thread.executionPurpose(), (long) thread.lastMessageSequence(),
                cursor(thread, block, assistantSourceUnavailable, approvalReadAllowed, latest),
                block, assistantSourceUnavailable, approvalReadAllowed, latest);
    }

    private AgentConversationViews.Turn currentTurn(
            AgentThread thread, AgentConversationRunReader.Turn row, boolean approvalReadAllowed) {
        AgentRunStepType phase = row.status() == AgentRunStatus.RUNNING
                ? steps.findActiveByRunId(thread.scope(), row.runId()).map(AgentRunStep::type).orElse(null)
                : null;
        List<Long> pending = row.status() == AgentRunStatus.WAITING_APPROVAL && approvalReadAllowed
                ? approvals.findPendingByRunId(thread.scope(), row.runId()).stream().map(AgentApproval::id).sorted().toList()
                : List.of();
        return turn(row, phase, pending);
    }

    private static AgentConversationViews.Turn forHistory(
            AgentConversationRunReader.Turn row, AgentConversationViews.Turn latest) {
        return latest != null && latest.runId().equals(row.runId()) ? latest : turn(row, null, List.of());
    }

    private static AgentConversationViews.Turn turn(
            AgentConversationRunReader.Turn row, AgentRunStepType phase, List<Long> pending) {
        return new AgentConversationViews.Turn(row.runId(), row.inputMessageId(), row.finalMessageId(),
                row.status(), phase, row.safeErrorCode(), pending);
    }

    private static boolean allowed(SecurityContext context, String resource) {
        return context.hasPermission(resource + ":read") && context.hasDataScope(resource, DataScopeType.ALL);
    }

    private static String cursor(
            AgentThread thread, String block, boolean assistantSourceUnavailable, boolean approvalReadAllowed,
            AgentConversationViews.Turn latest) {
        var values = JsonNodeFactory.instance.arrayNode().add(thread.id())
                .add(thread.executionPurpose().name()).add(thread.versionNo()).add(thread.lastMessageSequence()).add(block)
                .add(assistantSourceUnavailable).add(approvalReadAllowed);
        if (latest != null) {
            values.add(latest.runId()).add(latest.inputMessageId()).add(latest.finalMessageId())
                    .add(latest.status().name()).add(latest.phase() == null ? null : latest.phase().name())
                    .add(latest.safeErrorCode());
            latest.approvalIds().forEach(values::add);
        }
        return AgentCanonicalJson.sha256Hex(values);
    }
}
