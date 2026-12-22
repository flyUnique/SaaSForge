package io.saasforge.app.agent.web;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.application.AgentRunReplayCommand;
import io.saasforge.agent.application.AgentRunReplayResult;
import io.saasforge.agent.application.SubmitAgentRunCommand;
import io.saasforge.agent.application.SubmitAgentRunResult;
import io.saasforge.agent.application.query.AgentRuntimeQueries;
import io.saasforge.agent.application.query.AgentRuntimeViews;
import io.saasforge.agent.application.runtime.AgentRunCancellationResult;
import io.saasforge.agent.application.security.AgentRunIdentitySnapshotFactory;
import io.saasforge.agent.application.thread.AgentConversationViews;
import io.saasforge.agent.application.thread.AgentThreadCommands;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.run.AgentRunReplay;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.security.SecurityContext;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

public final class AgentRuntimeWebMapper {

    private static final Pattern DECIMAL = Pattern.compile("^[0-9]+$");
    private static final int MAX_CONTENT_BYTES = 65_536;
    private static final Set<String> FORBIDDEN_FIELDS =
            Set.of(
                    "appId",
                    "app_id",
                    "tenantId",
                    "tenant_id",
                    "sourceAppId",
                    "source_app_id",
                    "userId",
                    "user_id",
                    "principalId",
                    "principal_id",
                    "provider",
                    "providerCode",
                    "modelName",
                    "releaseId",
                    "agentReleaseId",
                    "toolUrl",
                    "credential",
                    "secret",
                    "permission",
                    "permissions",
                    "runtimePrompt",
                    "systemPrompt",
                    "systemPromptOverride",
                    "systemInstruction");

    private final ObjectMapper strictMapper;
    private final ObjectMapper nodeMapper;
    private final AgentRunIdentitySnapshotFactory identitySnapshotFactory;

    public AgentRuntimeWebMapper() {
        this.strictMapper =
                new tools.jackson.databind.json.JsonMapper()
                        .rebuild().findAndAddModules()
                        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true).build();
        this.nodeMapper = new tools.jackson.databind.json.JsonMapper();
        this.identitySnapshotFactory = new AgentRunIdentitySnapshotFactory();
    }

    public AgentThreadCommands.CreateThread toCreateThread(JsonNode body) {
        AgentRuntimeRequests.CreateThread request =
                read(body, AgentRuntimeRequests.CreateThread.class);
        return new AgentThreadCommands.CreateThread(
                positiveLong(request.definitionId(), "definitionId"),
                request.aliasCode(),
                request.idempotencyKey());
    }

    public AgentRuntimeRequests.AppendRun toAppendRun(JsonNode body) {
        AgentRuntimeRequests.AppendRun request = read(body, AgentRuntimeRequests.AppendRun.class);
        JsonNode content = Objects.requireNonNull(request.content(), "content must not be null");
        if (content.isNull()) {
            throw new IllegalArgumentException("content must not be null");
        }
        int canonicalBytes = AgentCanonicalJson.canonicalBytes(content).length;
        if (canonicalBytes > MAX_CONTENT_BYTES) {
            throw new IllegalArgumentException(
                    "content exceeds max canonical bytes: " + MAX_CONTENT_BYTES);
        }
        return new AgentRuntimeRequests.AppendRun(content.deepCopy(), request.idempotencyKey());
    }

    public String toCancelIdempotencyKey(JsonNode body) {
        return read(body, AgentRuntimeRequests.CancelRun.class).idempotencyKey();
    }

    public AgentRunReplayCommand toReplayRun(JsonNode body) {
        AgentRuntimeRequests.ReplayRun request = read(body, AgentRuntimeRequests.ReplayRun.class);
        if (request.content() != null) {
            int canonicalBytes = AgentCanonicalJson.canonicalBytes(request.content()).length;
            if (canonicalBytes > MAX_CONTENT_BYTES) {
                throw new IllegalArgumentException(
                        "content exceeds max canonical bytes: " + MAX_CONTENT_BYTES);
            }
        }
        return new AgentRunReplayCommand(request.idempotencyKey(), request.content());
    }

    public SubmitAgentRunCommand toSubmitRun(
            SecurityContext context,
            AgentRuntimeViews.ThreadView thread,
            Long pathThreadId,
            AgentRuntimeRequests.AppendRun request,
            Instant now) {
        SecurityContext requiredContext =
                Objects.requireNonNull(context, "context must not be null");
        AgentRuntimeViews.ThreadView requiredThread =
                Objects.requireNonNull(thread, "thread must not be null");
        Long requiredPathThreadId = AgentContracts.requirePositiveId(pathThreadId, "pathThreadId");
        if (!requiredThread.threadId().equals(requiredPathThreadId)) {
            throw new IllegalArgumentException("path thread does not match resolved thread");
        }
        AgentRuntimeRequests.AppendRun requiredRequest =
                Objects.requireNonNull(request, "request must not be null");
        Instant requiredNow = Objects.requireNonNull(now, "now must not be null");
        AgentRunIdentitySnapshot identity = identitySnapshotFactory.snapshot(requiredContext);
        return new SubmitAgentRunCommand(
                new AgentRuntimeScope(requiredContext.tenantId(), requiredContext.appId()),
                requiredThread.threadId(),
                requiredThread.agentDefinitionId(),
                requiredThread.agentReleaseId(),
                requiredContext.actor().actorType(),
                requiredContext.actor().actorId(),
                requiredContext.authMethod(),
                requiredContext.sessionId(),
                requiredContext.appCode(),
                requiredContext.appContext().appName(),
                requiredContext.appContext().appVersion(),
                requiredContext.traceId(),
                Map.of("source", "AGENT_RUNTIME_API"),
                identity.roleDigest(),
                identity.permissionDigest(),
                identity.dataScopeDigest(),
                identity.orgContextDigest(),
                requiredRequest.idempotencyKey(),
                runRequestHash(requiredContext, requiredThread, requiredRequest),
                requiredRequest.content(),
                requiredThread.inputMessageClassification(),
                safeSummary(requiredRequest.content()),
                requiredNow.plus(requiredThread.messageRetention()),
                requiredNow.plus(requiredThread.runDeadline()));
    }

    public AgentRuntimeQueries.Runs toRunsQuery(
            Set<AgentRunStatus> statuses,
            String createdFromInclusive,
            String createdToExclusive,
            String beforeRunId,
            int limit) {
        return new AgentRuntimeQueries.Runs(
                statuses == null || statuses.isEmpty()
                        ? EnumSet.allOf(AgentRunStatus.class)
                        : statuses,
                parseInstantOrDefault(createdFromInclusive, Instant.EPOCH),
                parseInstantOrDefault(createdToExclusive, Instant.parse("9999-12-31T23:59:59Z")),
                beforeRunId == null || beforeRunId.isBlank()
                        ? null
                        : positiveLong(beforeRunId, "beforeRunId"),
                limit);
    }

    public AgentRuntimeResponses.ThreadResponse thread(AgentRuntimeViews.ThreadView view) {
        return new AgentRuntimeResponses.ThreadResponse(
                view.threadId(),
                view.agentDefinitionId(),
                view.agentReleaseId(),
                view.creatorPrincipalType(),
                view.creatorPrincipalId(),
                view.authenticationMethod(),
                (long) view.lastMessageSequence(),
                view.createdAt(),
                view.versionNo(),
                view.idempotentReplay(),
                view.latestRunId(),
                view.continuationBlockCode());
    }

    public AgentRuntimeResponses.RunSubmissionResponse submission(SubmitAgentRunResult result) {
        return new AgentRuntimeResponses.RunSubmissionResponse(
                result.threadId(),
                result.inputMessageId(),
                result.runId(),
                result.asyncJobId(),
                (long) result.messageSequence(),
                result.status(),
                result.threadCreated(),
                result.idempotentReplay());
    }

    public AgentRuntimeResponses.RunReplayResponse replay(AgentRunReplayResult result) {
        return replay(
                result.replay(),
                result.submission() == null ? null : submission(result.submission()));
    }

    public AgentRuntimeResponses.RunReplayResponse replay(AgentRunReplay replay) {
        return replay(replay, null);
    }

    private AgentRuntimeResponses.RunReplayResponse replay(
            AgentRunReplay replay, AgentRuntimeResponses.RunSubmissionResponse submission) {
        return new AgentRuntimeResponses.RunReplayResponse(
                replay.id(),
                replay.sourceRunId(),
                replay.replayRunId(),
                replay.mode(),
                replay.requestedByType().name(),
                replay.requestedById(),
                replay.createdAt(),
                submission);
    }

    public AgentRuntimeResponses.MessagePageResponse messagePage(
            AgentRuntimeViews.MessagePage page) {
        return new AgentRuntimeResponses.MessagePageResponse(
                page.items().stream().map(this::messageSummary).toList(),
                page.nextBeforeSequenceExclusive());
    }

    public AgentRuntimeResponses.ConversationSnapshotResponse conversationSnapshot(
            AgentConversationViews.Snapshot snapshot) {
        return new AgentRuntimeResponses.ConversationSnapshotResponse(
                snapshot.head(),
                snapshot.messages().stream()
                        .map(message -> new AgentRuntimeResponses.ConversationMessageResponse(
                                messageSummary(message.summary()), message.content()))
                        .toList(),
                snapshot.runs(),
                snapshot.nextBeforeSequenceExclusive(),
                snapshot.assistantContentUnavailable());
    }

    public AgentRuntimeResponses.MessageDetailResponse messageDetail(
            AgentRuntimeViews.MessageDetail detail) {
        return new AgentRuntimeResponses.MessageDetailResponse(
                detail.messageId(),
                detail.threadId(),
                detail.runId(),
                (long) detail.messageSequence(),
                detail.role(),
                detail.dataClassification(),
                detail.safeSummary(),
                true,
                detail.content(),
                detail.retentionExpiresAt(),
                detail.createdByType(),
                detail.createdById(),
                detail.createdAt());
    }

    public AgentRuntimeResponses.RunPageResponse runPage(AgentRuntimeViews.RunPage page) {
        return new AgentRuntimeResponses.RunPageResponse(
                page.items().stream().map(this::runSummary).toList(), page.nextRunId());
    }

    public AgentRuntimeResponses.RunDetailResponse runDetail(AgentRuntimeViews.RunDetail detail) {
        return new AgentRuntimeResponses.RunDetailResponse(
                runSummary(detail.run()),
                detail.steps().stream().map(this::step).toList(),
                detail.toolCalls().stream().map(this::toolCall).toList(),
                detail.result() == null ? null : result(detail.result()));
    }

    public AgentRuntimeResponses.RunCancellationResponse cancellation(
            AgentRunCancellationResult result) {
        return new AgentRuntimeResponses.RunCancellationResponse(
                runSummary(result.run()), result.changed());
    }

    public AgentRuntimeResponses.EventPageResponse eventPage(AgentRuntimeViews.EventPage page) {
        return new AgentRuntimeResponses.EventPageResponse(
                page.items().stream().map(this::event).toList(), page.nextAfterSequence());
    }

    public long toEventCursor(String afterSequence, String lastEventId) {
        Long queryCursor = nonNegativeLongOrNull(afterSequence, "afterSequence");
        Long headerCursor = nonNegativeLongOrNull(lastEventId, "Last-Event-ID");
        if (queryCursor != null && headerCursor != null && !queryCursor.equals(headerCursor)) {
            throw new IllegalArgumentException(
                    "Last-Event-ID and afterSequence must be equal when both are provided");
        }
        if (queryCursor != null) {
            return queryCursor;
        }
        if (headerCursor != null) {
            return headerCursor;
        }
        return 0L;
    }

    public int toEventLimit(int limit) {
        if (limit < 1 || limit > 500) {
            throw new IllegalArgumentException("limit must be between 1 and 500");
        }
        return limit;
    }

    private AgentRuntimeResponses.MessageSummaryResponse messageSummary(
            AgentRuntimeViews.MessageSummary view) {
        return new AgentRuntimeResponses.MessageSummaryResponse(
                view.messageId(),
                view.threadId(),
                view.runId(),
                (long) view.messageSequence(),
                view.role(),
                view.dataClassification(),
                view.safeSummary(),
                view.contentAvailable(),
                view.retentionExpiresAt(),
                view.redactedAt(),
                view.createdByType(),
                view.createdById(),
                view.createdAt());
    }

    private AgentRuntimeResponses.RunSummaryResponse runSummary(AgentRuntimeViews.RunSummary view) {
        return new AgentRuntimeResponses.RunSummaryResponse(
                view.runId(),
                view.threadId(),
                view.agentReleaseId(),
                view.inputMessageId(),
                view.asyncJobId(),
                view.status(),
                view.currentStepId(),
                view.approvalNeeded(),
                view.lastEventSequence(),
                view.finalMessageId(),
                view.safeErrorCode(),
                view.createdAt(),
                view.deadlineAt(),
                view.startedAt(),
                view.terminalAt(),
                view.traceId(),
                view.versionNo());
    }

    private AgentRuntimeResponses.RunSummaryResponse runSummary(AgentRun run) {
        return new AgentRuntimeResponses.RunSummaryResponse(
                run.id(),
                run.threadId(),
                run.agentReleaseId(),
                run.inputMessageId(),
                run.asyncJobId(),
                run.status(),
                null,
                run.status() == AgentRunStatus.WAITING_APPROVAL,
                run.lastEventSequence(),
                null,
                run.terminalReasonCode(),
                run.createdAt(),
                run.deadlineAt(),
                run.startedAt(),
                run.terminalAt(),
                run.identitySnapshot().traceId(),
                run.versionNo());
    }

    private AgentRuntimeResponses.StepResponse step(AgentRuntimeViews.StepView view) {
        return new AgentRuntimeResponses.StepResponse(
                view.stepId(),
                view.runId(),
                (long) view.stepNo(),
                view.type(),
                view.status(),
                view.safeErrorCode(),
                view.createdAt(),
                view.startedAt(),
                view.terminalAt(),
                view.versionNo());
    }

    private AgentRuntimeResponses.ToolCallResponse toolCall(AgentRuntimeViews.ToolCallView view) {
        return new AgentRuntimeResponses.ToolCallResponse(
                view.toolCallId(),
                view.runId(),
                view.stepId(),
                view.capabilityVersionId(),
                view.capabilityCode(),
                view.capabilityVersion(),
                view.riskLevel(),
                view.minimumApprovalMode(),
                view.status(),
                view.approvalId(),
                view.safeErrorCode(),
                view.createdAt(),
                view.startedAt(),
                view.terminalAt(),
                view.versionNo());
    }

    private AgentRuntimeResponses.ResultResponse result(AgentRuntimeViews.ResultView view) {
        return new AgentRuntimeResponses.ResultResponse(
                view.resultId(),
                view.runId(),
                view.finalMessageId(),
                view.modelObservationId(),
                view.stateRevision(),
                view.finalDigest(),
                view.acceptedAt());
    }

    private AgentRuntimeResponses.EventResponse event(AgentRuntimeViews.EventView view) {
        return new AgentRuntimeResponses.EventResponse(
                view.eventId(),
                view.runId(),
                view.sequence(),
                view.eventType(),
                view.safePayload(),
                view.createdAt());
    }

    private <T> T read(JsonNode body, Class<T> type) {
        Objects.requireNonNull(body, "request body must not be null");
        rejectForbiddenFields(body);
        try {
            return strictMapper.treeToValue(body, type);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException(
                    "invalid agent runtime request: " + ex.getOriginalMessage(), ex);
        }
    }

    private static void rejectForbiddenFields(JsonNode node) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.properties().iterator();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                if (FORBIDDEN_FIELDS.contains(field.getKey())) {
                    throw new IllegalArgumentException(
                            "field is not accepted by agent runtime API: " + field.getKey());
                }
                rejectForbiddenFields(field.getValue());
            }
            return;
        }
        if (node.isArray()) {
            node.forEach(AgentRuntimeWebMapper::rejectForbiddenFields);
        }
    }

    private String runRequestHash(
            SecurityContext context,
            AgentRuntimeViews.ThreadView thread,
            AgentRuntimeRequests.AppendRun request) {
        ObjectNode node = nodeMapper.createObjectNode();
        node.put("tenantId", context.tenantId());
        node.put("sourceAppId", context.appId());
        node.put("threadId", thread.threadId());
        node.put("agentDefinitionId", thread.agentDefinitionId());
        node.put("agentReleaseId", thread.agentReleaseId());
        node.put("principalType", context.actor().actorType().name());
        node.put("principalId", context.actor().actorId());
        node.put("authenticationMethod", context.authMethod().name());
        node.put("idempotencyKey", request.idempotencyKey());
        node.set("content", request.content());
        return AgentCanonicalJson.sha256Hex(node);
    }

    private static String safeSummary(JsonNode content) {
        String raw = "USER_MESSAGE";
        if (content.isTextual()) {
            raw = content.asText();
        } else if (content.isObject()
                && content.hasNonNull("text")
                && content.get("text").isTextual()) {
            raw = content.get("text").asText();
        }
        String normalized = raw.replaceAll("\\s+", " ").trim();
        if (normalized.isBlank()) {
            return "USER_MESSAGE";
        }
        return normalized.length() <= 120 ? normalized : normalized.substring(0, 120);
    }

    private static Instant parseInstantOrDefault(String value, Instant defaultValue) {
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        return Instant.parse(value.trim());
    }

    private static long positiveLong(String value, String field) {
        if (value == null || !DECIMAL.matcher(value).matches()) {
            throw new IllegalArgumentException(field + " must be a decimal string");
        }
        long parsed = Long.parseLong(value);
        if (parsed <= 0L) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return parsed;
    }

    private static Long nonNegativeLongOrNull(String value, String field) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (!DECIMAL.matcher(trimmed).matches()) {
            throw new IllegalArgumentException(field + " must be a non-negative decimal string");
        }
        try {
            return Long.parseLong(trimmed);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(
                    field + " must be a non-negative decimal string", exception);
        }
    }
}
