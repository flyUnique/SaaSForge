package io.saasforge.app.agent.web;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.query.AgentGovernanceQueries;
import io.saasforge.agent.application.query.AgentGovernanceViews;
import io.saasforge.agent.core.approval.AgentApprovalDecisionValue;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.policy.AgentPolicyContent;
import io.saasforge.agent.core.policy.AgentPolicyScope;

import java.time.Instant;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

public final class AgentGovernanceWebMapper {

    private static final Pattern DECIMAL = Pattern.compile("^[0-9]+$");
    private static final Set<String> FORBIDDEN_FIELDS = Set.of(
            "appId",
            "app_id",
            "tenantId",
            "tenant_id",
            "sourceAppId",
            "source_app_id",
            "userId",
            "user_id",
            "actorId",
            "actor_id",
            "decidedBy",
            "decided_by",
            "policyCode",
            "policy_code",
            "provider",
            "providerCode",
            "modelName",
            "runtimePrompt",
            "systemPrompt",
            "systemInstruction",
            "toolArguments",
            "normalizedArguments",
            "credential",
            "secret",
            "permission",
            "permissions"
    );

    private final ObjectMapper strictMapper;

    public AgentGovernanceWebMapper() {
        this.strictMapper = new tools.jackson.databind.json.JsonMapper()
                .rebuild().findAndAddModules()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true).build();
    }

    public AgentGovernanceQueries.Approvals toApprovals(String afterApprovalId, int limit) {
        return new AgentGovernanceQueries.Approvals(
                nonNegativeLong(defaultDecimal(afterApprovalId, "0"), "afterApprovalId"),
                limit
        );
    }

    public AgentGovernanceQueries.Usage toUsage(
            String occurredFromInclusive,
            String occurredToExclusive,
            String definitionId,
            String capabilityCode,
            String capabilityVersion,
            int limit
    ) {
        return new AgentGovernanceQueries.Usage(
                parseInstantOrDefault(occurredFromInclusive, Instant.EPOCH),
                parseInstantOrDefault(occurredToExclusive, Instant.parse("9999-12-31T23:59:59Z")),
                blank(definitionId) ? null : positiveLong(definitionId, "definitionId"),
                blank(capabilityCode) ? null : capabilityCode.trim(),
                blank(capabilityVersion) ? null : positiveInt(capabilityVersion, "capabilityVersion"),
                limit
        );
    }

    public AgentGovernanceQueries.Policies toPolicies(
            Set<AgentPolicyScope> scopes,
            String afterPolicyId,
            int limit
    ) {
        return new AgentGovernanceQueries.Policies(
                scopes == null ? Set.of() : scopes,
                nonNegativeLong(defaultDecimal(afterPolicyId, "0"), "afterPolicyId"),
                limit
        );
    }

    public AgentGovernanceQueries.PolicyTarget toPolicyTarget(AgentPolicyScope scope, Long scopeRef) {
        return new AgentGovernanceQueries.PolicyTarget(
                Objects.requireNonNull(scope, "scope must not be null"),
                scopeRef
        );
    }

    public AgentGovernanceQueries.PutPolicy toPutPolicy(
            AgentPolicyScope scope,
            Long scopeRef,
            JsonNode body
    ) {
        requirePolicyRoute(scope, scopeRef);
        requireObject(body);
        requireFields(
                body,
                "executionEnabled",
                "maxModelTurns",
                "maxToolCalls",
                "maxWriteActions",
                "maxWallClockMillis",
                "maxInputTokens",
                "maxOutputTokens",
                "maxOutputBytes",
                "minimumRiskLevel",
                "minimumApprovalMode",
                "expectedVersion"
        );
        AgentGovernanceRequests.PutPolicy request = read(body, AgentGovernanceRequests.PutPolicy.class);
        return new AgentGovernanceQueries.PutPolicy(
                scope,
                scopeRef,
                new AgentPolicyContent(
                        Objects.requireNonNull(request.executionEnabled(), "executionEnabled must not be null"),
                        positiveInt(request.maxModelTurns(), "maxModelTurns"),
                        positiveInt(request.maxToolCalls(), "maxToolCalls"),
                        positiveInt(request.maxWriteActions(), "maxWriteActions"),
                        positiveLong(request.maxWallClockMillis(), "maxWallClockMillis"),
                        positiveLong(request.maxInputTokens(), "maxInputTokens"),
                        positiveLong(request.maxOutputTokens(), "maxOutputTokens"),
                        positiveLong(request.maxOutputBytes(), "maxOutputBytes"),
                        Objects.requireNonNull(request.minimumRiskLevel(), "minimumRiskLevel must not be null"),
                        Objects.requireNonNull(request.minimumApprovalMode(), "minimumApprovalMode must not be null")
                ),
                nonNegativeLong(request.expectedVersion(), "expectedVersion")
        );
    }

    public AgentGovernanceQueries.DecideApproval toDecision(
            Long approvalId,
            AgentApprovalDecisionValue decision,
            JsonNode body
    ) {
        requireObject(body);
        requireFields(body, "decisionEventId", "safeReason");
        AgentGovernanceRequests.Decision request = read(body, AgentGovernanceRequests.Decision.class);
        return new AgentGovernanceQueries.DecideApproval(
                approvalId,
                decision,
                request.decisionEventId(),
                request.safeReason()
        );
    }

    public AgentGovernanceResponses.ApprovalPageResponse approvalPage(
            AgentGovernanceViews.ApprovalPage page
    ) {
        return new AgentGovernanceResponses.ApprovalPageResponse(
                page.items().stream().map(this::approvalSummary).toList(),
                page.nextApprovalId()
        );
    }

    public AgentGovernanceResponses.ApprovalDetailResponse approvalDetail(
            AgentGovernanceViews.ApprovalDetail detail
    ) {
        return new AgentGovernanceResponses.ApprovalDetailResponse(
                approvalSummary(detail.approval()),
                detail.decisions().stream().map(this::decision).toList()
        );
    }

    public AgentGovernanceResponses.ApprovalDecisionResultResponse approvalDecision(
            AgentGovernanceViews.ApprovalDecisionResult result
    ) {
        return new AgentGovernanceResponses.ApprovalDecisionResultResponse(
                approvalDetail(result.detail()),
                result.changed(),
                result.idempotentReplay()
        );
    }

    public AgentGovernanceResponses.UsageSummaryResponse usageSummary(
            AgentGovernanceViews.UsageSummary summary
    ) {
        return new AgentGovernanceResponses.UsageSummaryResponse(
                summary.rows().stream().map(this::usageRow).toList()
        );
    }

    public AgentGovernanceResponses.PolicyPageResponse policyPage(
            AgentGovernanceViews.PolicyPage page
    ) {
        return new AgentGovernanceResponses.PolicyPageResponse(
                page.items().stream().map(this::policy).toList(),
                page.nextPolicyId()
        );
    }

    public AgentGovernanceResponses.PolicyResponse policy(AgentGovernanceViews.PolicyView view) {
        return new AgentGovernanceResponses.PolicyResponse(
                view.policyId(),
                view.platform(),
                view.targetScope(),
                view.scopeRefId(),
                view.policyCode(),
                view.policyVersion(),
                view.status(),
                policyContent(view.content()),
                view.createdBy(),
                view.createdAt(),
                view.activatedBy(),
                view.activatedAt(),
                view.retiredBy(),
                view.retiredAt(),
                view.versionNo()
        );
    }

    private AgentGovernanceResponses.ApprovalSummaryResponse approvalSummary(
            AgentGovernanceViews.ApprovalSummary view
    ) {
        return new AgentGovernanceResponses.ApprovalSummaryResponse(
                view.approvalId(),
                view.runId(),
                view.stepId(),
                view.toolCallId(),
                view.asyncJobId(),
                view.mode(),
                view.riskLevel(),
                view.frozenArgumentDigest(),
                view.status(),
                view.requiredDecisionCount(),
                view.acceptedDecisionCount(),
                view.expiresAt(),
                view.createdAt(),
                view.consumedAt(),
                view.terminalAt(),
                view.versionNo()
        );
    }

    private AgentGovernanceResponses.ApprovalDecisionResponse decision(
            AgentGovernanceViews.ApprovalDecisionView view
    ) {
        return new AgentGovernanceResponses.ApprovalDecisionResponse(
                view.decisionId(),
                view.approvalId(),
                view.decisionEventId(),
                view.decisionSlot(),
                view.decision(),
                view.actorType(),
                view.actorId(),
                view.safeReason(),
                view.decidedAt()
        );
    }

    private AgentGovernanceResponses.UsageRowResponse usageRow(AgentGovernanceViews.UsageRow view) {
        AgentCapabilityRef capability = view.capability();
        return new AgentGovernanceResponses.UsageRowResponse(
                view.definitionId(),
                capability == null ? null : new AgentGovernanceResponses.CapabilityRefResponse(
                        capability.capabilityCode(),
                        capability.capabilityVersion()
                ),
                view.usageCode(),
                view.budgetUnit(),
                view.totalAmount(),
                view.entryCount()
        );
    }

    private static AgentGovernanceResponses.PolicyContentResponse policyContent(AgentPolicyContent content) {
        return new AgentGovernanceResponses.PolicyContentResponse(
                content.executionEnabled(),
                Integer.toString(content.maxModelTurns()),
                Integer.toString(content.maxToolCalls()),
                Integer.toString(content.maxWriteActions()),
                Long.toString(content.maxWallClockMillis()),
                Long.toString(content.maxInputTokens()),
                Long.toString(content.maxOutputTokens()),
                Long.toString(content.maxOutputBytes()),
                content.minimumRiskLevel(),
                content.minimumApprovalMode()
        );
    }

    private <T> T read(JsonNode body, Class<T> type) {
        rejectForbiddenFields(body);
        try {
            return strictMapper.treeToValue(body, type);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("invalid agent governance request: " + ex.getOriginalMessage(), ex);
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
                    throw new IllegalArgumentException("field is not accepted by agent governance API: " + field.getKey());
                }
                rejectForbiddenFields(field.getValue());
            }
            return;
        }
        if (node.isArray()) {
            node.forEach(AgentGovernanceWebMapper::rejectForbiddenFields);
        }
    }

    private static void requirePolicyRoute(AgentPolicyScope scope, Long scopeRef) {
        Objects.requireNonNull(scope, "scope must not be null");
        if ((scope == AgentPolicyScope.APP || scope == AgentPolicyScope.TENANT) && scopeRef != null) {
            throw new IllegalArgumentException("scopeRef must be absent for " + scope);
        }
        if ((scope == AgentPolicyScope.AGENT_RELEASE || scope == AgentPolicyScope.CAPABILITY) && scopeRef == null) {
            throw new IllegalArgumentException("scopeRef is required for " + scope);
        }
    }

    private static void requireObject(JsonNode body) {
        Objects.requireNonNull(body, "request body must not be null");
        if (!body.isObject()) {
            throw new IllegalArgumentException("request body must be a JSON object");
        }
    }

    private static void requireFields(JsonNode body, String... fields) {
        for (String field : fields) {
            if (!body.has(field) || body.get(field).isNull()) {
                throw new IllegalArgumentException(field + " must be provided");
            }
        }
    }

    private static Instant parseInstantOrDefault(String value, Instant defaultValue) {
        if (blank(value)) {
            return defaultValue;
        }
        return Instant.parse(value.trim());
    }

    private static String defaultDecimal(String value, String defaultValue) {
        return blank(value) ? defaultValue : value.trim();
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static int positiveInt(Integer value, String field) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    private static int positiveInt(String value, String field) {
        long parsed = positiveLong(value, field);
        if (parsed > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(field + " exceeds integer range");
        }
        return Math.toIntExact(parsed);
    }

    private static long positiveLong(String value, String field) {
        long parsed = parseLong(value, field);
        if (parsed <= 0L) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return parsed;
    }

    private static long nonNegativeLong(String value, String field) {
        long parsed = parseLong(value, field);
        if (parsed < 0L) {
            throw new IllegalArgumentException(field + " must not be negative");
        }
        return parsed;
    }

    private static long parseLong(String value, String field) {
        if (value == null || !DECIMAL.matcher(value.trim()).matches()) {
            throw new IllegalArgumentException(field + " must be a decimal string");
        }
        return Long.parseLong(value.trim());
    }
}
