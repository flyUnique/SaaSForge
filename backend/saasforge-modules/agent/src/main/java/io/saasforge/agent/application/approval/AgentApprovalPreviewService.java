package io.saasforge.agent.application.approval;

import io.saasforge.agent.application.security.AgentCallerContexts;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.agent.application.query.AgentApprovalQueryService;
import io.saasforge.agent.core.approval.AgentApproval;
import io.saasforge.agent.core.approval.AgentApprovalDecision;
import io.saasforge.agent.core.approval.AgentApprovalStatus;
import io.saasforge.agent.core.payload.AgentPayloadContexts;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.thread.AgentThread;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;

import java.time.Clock;
import java.util.List;
import java.util.Objects;

public final class AgentApprovalPreviewService {
    private final AgentApprovalRepository approvals;
    private final AgentRunRepository runs;
    private final AgentToolCallRepository tools;
    private final AgentThreadRepository threads;
    private final AgentCapabilityRepository capabilities;
    private final AgentPayloadCodec payloadCodec;
    private final Clock clock;

    public AgentApprovalPreviewService(AgentApprovalRepository approvals, AgentRunRepository runs,
            AgentToolCallRepository tools, AgentThreadRepository threads, AgentCapabilityRepository capabilities,
            AgentPayloadCodec payloadCodec, Clock clock) {
        this.approvals = Objects.requireNonNull(approvals);
        this.runs = Objects.requireNonNull(runs);
        this.tools = Objects.requireNonNull(tools);
        this.threads = Objects.requireNonNull(threads);
        this.capabilities = Objects.requireNonNull(capabilities);
        this.payloadCodec = Objects.requireNonNull(payloadCodec);
        this.clock = Objects.requireNonNull(clock);
    }

    public AgentApprovalPreview get(SecurityContext context, Long approvalId) {
        Objects.requireNonNull(context, "context must not be null");
        if (!context.hasPermission("agent:approval:read")) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "AGENT_APPROVAL_PREVIEW_FORBIDDEN",
                    "approval preview requires read permission");
        }
        AgentCallerContexts.requireAuthenticated(context);
        AgentRuntimeScope scope = new AgentRuntimeScope(context.tenantId(), context.appId());
        Long id = AgentContracts.requirePositiveId(approvalId, "approvalId");
        AgentApproval approval = approvals.findById(scope, id)
                .orElseThrow(AgentApprovalPreviewService::notFound);
        AgentRun run = runs.findById(scope, approval.runId()).orElseThrow(AgentApprovalPreviewService::notFound);
        AgentThread thread = threads.findById(scope, run.threadId()).orElseThrow(AgentApprovalPreviewService::notFound);
        var tool = tools.findById(scope, approval.toolCallId())
                .filter(row -> row.runId().equals(run.id()) && row.stepId().equals(approval.stepId()))
                .filter(row -> id.equals(row.approvalId()))
                .orElseThrow(AgentApprovalPreviewService::notFound);
        var capability = capabilities.findVisibleVersionById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(context.appId(), context.tenantId())), tool.capabilityVersionId())
                .filter(row -> row.ref().equals(tool.capabilityRef()))
                .orElseThrow(AgentApprovalPreviewService::notFound);
        List<AgentApprovalDecision> decisions = approvals.findDecisions(scope, id);
        boolean available = !approval.storedFrozenArguments().isRedacted();
        JsonNode arguments = JsonNodeFactory.instance.objectNode();
        boolean previewTruncated = false;
        if (available) {
            var preview = AgentApprovalArgumentPreview.renderWithMetadata(payloadCodec.decode(
                    AgentPayloadContexts.approvalFrozenArguments(scope, id),
                    approval.storedFrozenArguments()), capability.inputSchema());
            arguments = preview.arguments();
            previewTruncated = preview.truncated();
        }
        String denied = decisionUnavailableReason(context, approval, thread, decisions);
        return new AgentApprovalPreview(AgentApprovalQueryService.detail(approval, decisions),
                tool.capabilityRef().capabilityCode(), tool.capabilityRef().capabilityVersion(),
                thread.creatorPrincipalType(), thread.creatorPrincipalId(),
                arguments, available, previewTruncated, denied == null, denied);
    }

    private String decisionUnavailableReason(SecurityContext context, AgentApproval approval, AgentThread thread,
            List<AgentApprovalDecision> decisions) {
        if (!context.hasPermission("agent:approval:decide")) {
            return "AGENT_APPROVAL_DECISION_FORBIDDEN";
        }
        if (approval.status() != AgentApprovalStatus.PENDING) {
            return "AGENT_APPROVAL_NOT_PENDING";
        }
        if (!clock.instant().isBefore(approval.expiresAt())) {
            return "AGENT_APPROVAL_EXPIRED";
        }
        if (approval.storedFrozenArguments().isRedacted()) {
            return "AGENT_APPROVAL_ARGUMENTS_UNAVAILABLE";
        }
        if (thread.creatorPrincipalType() == context.actor().actorType()
                && thread.creatorPrincipalId().equals(context.actor().actorId())) {
            return "AGENT_APPROVAL_SELF_DECISION_FORBIDDEN";
        }
        if (decisions.stream().anyMatch(decision -> decision.actorType() == context.actor().actorType()
                && decision.actorId().equals(context.actor().actorId()))) {
            return "AGENT_APPROVAL_ALREADY_DECIDED";
        }
        return null;
    }

    private static AgentMetadataNotFoundException notFound() {
        return new AgentMetadataNotFoundException("agent approval not found");
    }
}
