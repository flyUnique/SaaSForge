package io.saasforge.notification.domain;

import java.time.Instant;
import java.util.Objects;

public record MessageEventRule(
        Long id,
        Long appId,
        Long tenantId,
        String ruleCode,
        String ruleName,
        MessageTriggerKind triggerKind,
        String triggerCode,
        String triggerOutcome,
        Integer triggerSchemaVersion,
        MessageEventRuleStatus status,
        Integer priority,
        String conditionPayload,
        String recipientStrategy,
        String templateBindings,
        String contextEnrichments,
        String throttlePolicy,
        String idempotencyPolicy,
        String bizType,
        String bizId,
        Long createdBy,
        Long updatedBy,
        Instant createdAt,
        Instant updatedAt,
        Long versionNo,
        String mqBindingCode
) {

    public MessageEventRule {
        mqBindingCode = NotificationMqTargetCode.optional(mqBindingCode);
        Objects.requireNonNull(id, "id must not be null");
        requirePositive(appId, "appId must be positive");
        requireNullablePositive(tenantId, "tenantId must be positive");
        Objects.requireNonNull(triggerSchemaVersion, "triggerSchemaVersion must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        requireText(ruleCode, "ruleCode must not be blank");
        requireText(ruleName, "ruleName must not be blank");
        new MessageTriggerKey(triggerKind, triggerCode, triggerSchemaVersion, triggerOutcome);
        conditionPayload = defaultJsonObject(conditionPayload);
        recipientStrategy = defaultJsonArray(recipientStrategy);
        templateBindings = defaultJsonArray(templateBindings);
        contextEnrichments = defaultJsonArray(contextEnrichments);
        throttlePolicy = defaultJsonObject(throttlePolicy);
        idempotencyPolicy = defaultJsonObject(idempotencyPolicy);
        priority = priority == null ? 0 : priority;
        requirePositive(createdBy, "createdBy must be a registered SYS_USER id");
        requirePositive(updatedBy, "updatedBy must be a registered SYS_USER id");
        if (versionNo == null || versionNo < 0) {
            throw new IllegalArgumentException("versionNo must be explicit and nonnegative");
        }
    }

    public static MessageEventRule enabled(
            Long id,
            Long appId,
            Long tenantId,
            String ruleCode,
            String ruleName,
            MessageTriggerKey triggerKey,
            Integer priority,
            String conditionPayload,
            String recipientStrategy,
            String templateBindings,
            String contextEnrichments,
            String throttlePolicy,
            String idempotencyPolicy,
            String bizType,
            String bizId,
            Long actorId,
            Instant now
    ) {
        return new MessageEventRule(
                id,
                appId,
                tenantId,
                ruleCode,
                ruleName,
                triggerKey.kind(),
                triggerKey.code(),
                triggerKey.outcome(),
                triggerKey.schemaVersion(),
                MessageEventRuleStatus.ENABLED,
                priority,
                conditionPayload,
                recipientStrategy,
                templateBindings,
                contextEnrichments,
                throttlePolicy,
                idempotencyPolicy,
                bizType,
                bizId,
                actorId,
                actorId,
                now,
                now,
                0L, null
        );
    }

    public static MessageEventRule enabled(
            Long id,
            Long appId,
            Long tenantId,
            String ruleCode,
            String ruleName,
            MessageTriggerKey triggerKey,
            Integer priority,
            String conditionPayload,
            String recipientStrategy,
            String templateBindings,
            String throttlePolicy,
            String idempotencyPolicy,
            String bizType,
            String bizId,
            Long actorId,
            Instant now
    ) {
        return enabled(
                id,
                appId,
                tenantId,
                ruleCode,
                ruleName,
                triggerKey,
                priority,
                conditionPayload,
                recipientStrategy,
                templateBindings,
                "[]",
                throttlePolicy,
                idempotencyPolicy,
                bizType,
                bizId,
                actorId,
                now
        );
    }

    public MessageTriggerKey triggerKey() {
        return new MessageTriggerKey(triggerKind, triggerCode, triggerSchemaVersion, triggerOutcome);
    }

    public MessageEventRule update(
            String nextRuleName,
            MessageTriggerKey nextTriggerKey,
            Integer nextPriority,
            String nextConditionPayload,
            String nextRecipientStrategy,
            String nextTemplateBindings,
            String nextContextEnrichments,
            String nextThrottlePolicy,
            String nextBizType,
            String nextBizId,
            Long actorId,
            Instant now
    ) {
        Objects.requireNonNull(nextTriggerKey, "nextTriggerKey must not be null");
        Objects.requireNonNull(now, "now must not be null");
        requirePositive(actorId, "actorId must be a registered SYS_USER id");
        requireText(nextRuleName, "ruleName must not be blank");
        return new MessageEventRule(
                id,
                appId,
                tenantId,
                ruleCode,
                nextRuleName,
                nextTriggerKey.kind(),
                nextTriggerKey.code(),
                nextTriggerKey.outcome(),
                nextTriggerKey.schemaVersion(),
                status,
                nextPriority == null ? priority : nextPriority,
                nextConditionPayload,
                nextRecipientStrategy,
                nextTemplateBindings,
                nextContextEnrichments,
                nextThrottlePolicy,
                idempotencyPolicy,
                nextBizType,
                nextBizId,
                createdBy,
                actorId,
                createdAt,
                now,
                versionNo + 1, mqBindingCode
        );
    }

    public MessageEventRule asDraft() {
        return new MessageEventRule(id, appId, tenantId, ruleCode, ruleName, triggerKind, triggerCode, triggerOutcome,
                triggerSchemaVersion, MessageEventRuleStatus.DRAFT, priority, conditionPayload, recipientStrategy,
                templateBindings, contextEnrichments, throttlePolicy, idempotencyPolicy, bizType, bizId,
                createdBy, updatedBy, createdAt, updatedAt, versionNo, mqBindingCode);
    }

    public MessageEventRule publishContent(MessageEventRule draft, Long actorId, Instant now) {
        if (!id.equals(draft.id()) || !appId.equals(draft.appId()) || !Objects.equals(tenantId, draft.tenantId()) || !ruleCode.equals(draft.ruleCode())) {
            throw new IllegalArgumentException("Published event rule identity must remain unchanged");
        }
        return new MessageEventRule(id, appId, tenantId, ruleCode, draft.ruleName(), draft.triggerKind(), draft.triggerCode(),
                draft.triggerOutcome(), draft.triggerSchemaVersion(), status == MessageEventRuleStatus.DRAFT || status == MessageEventRuleStatus.WITHDRAWN ? MessageEventRuleStatus.ENABLED : status,
                draft.priority(), draft.conditionPayload(), draft.recipientStrategy(), draft.templateBindings(), draft.contextEnrichments(),
                draft.throttlePolicy(), draft.idempotencyPolicy(), draft.bizType(), draft.bizId(), createdBy, actorId, createdAt, now, versionNo + 1, draft.mqBindingCode());
    }

    public MessageEventRule selectInstallationContent(MessageEventRule content, MessageEventRuleStatus selection, Long actorId, Instant now) {
        return withContent(content, selection, actorId, now);
    }

    public MessageEventRule stageAuthorDraft(MessageEventRule content, Long actorId, Instant now) {
        if (status != MessageEventRuleStatus.WITHDRAWN) throw new IllegalStateException("Only a withdrawn rule can restart authoring");
        return withContent(content, MessageEventRuleStatus.DRAFT, actorId, now);
    }

    private MessageEventRule withContent(MessageEventRule content, MessageEventRuleStatus selection, Long actorId, Instant now) {
        if (!id.equals(content.id()) || !appId.equals(content.appId()) || !Objects.equals(tenantId, content.tenantId())
                || !ruleCode.equals(content.ruleCode())) throw new IllegalArgumentException("Rule installation identity changed");
        requirePositive(actorId, "actorId must be a registered SYS_USER id");
        Objects.requireNonNull(now);
        return new MessageEventRule(id, appId, tenantId, ruleCode, content.ruleName(), content.triggerKind(), content.triggerCode(),
                content.triggerOutcome(), content.triggerSchemaVersion(), selection, content.priority(), content.conditionPayload(),
                content.recipientStrategy(), content.templateBindings(), content.contextEnrichments(), content.throttlePolicy(),
                content.idempotencyPolicy(), content.bizType(), content.bizId(), createdBy, actorId, createdAt, now, Math.addExact(versionNo, 1), content.mqBindingCode());
    }

    public MessageEventRule enable(Long actorId, Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        requirePositive(actorId, "actorId must be a registered SYS_USER id");
        if (status == MessageEventRuleStatus.ENABLED) {
            return this;
        }
        return withStatus(MessageEventRuleStatus.ENABLED, actorId, now);
    }

    public MessageEventRule disable(Long actorId, Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        requirePositive(actorId, "actorId must be a registered SYS_USER id");
        if (status == MessageEventRuleStatus.DISABLED) {
            return this;
        }
        return withStatus(MessageEventRuleStatus.DISABLED, actorId, now);
    }

    public boolean matches(
            MessageTriggerKey candidateTriggerKey,
            String candidateBizType,
            String candidateBizId
    ) {
        return triggerKey().equals(candidateTriggerKey)
                && (bizType == null || bizType.equals(candidateBizType))
                && (bizId == null || bizId.equals(candidateBizId));
    }

    private MessageEventRule withStatus(MessageEventRuleStatus nextStatus, Long actorId, Instant now) {
        return new MessageEventRule(
                id,
                appId,
                tenantId,
                ruleCode,
                ruleName,
                triggerKind,
                triggerCode,
                triggerOutcome,
                triggerSchemaVersion,
                nextStatus,
                priority,
                conditionPayload,
                recipientStrategy,
                templateBindings,
                contextEnrichments,
                throttlePolicy,
                idempotencyPolicy,
                bizType,
                bizId,
                createdBy,
                actorId,
                createdAt,
                now,
                versionNo + 1, mqBindingCode
        );
    }

    public MessageEventRule withMqBindingCode(String code) {
        return new MessageEventRule(id, appId, tenantId, ruleCode, ruleName, triggerKind, triggerCode, triggerOutcome, triggerSchemaVersion, status, priority, conditionPayload, recipientStrategy, templateBindings, contextEnrichments, throttlePolicy, idempotencyPolicy, bizType, bizId, createdBy, updatedBy, createdAt, updatedAt, versionNo, code);
    }

    private static String defaultJsonObject(String value) {
        return value == null || value.isBlank() ? "{}" : value;
    }

    private static String defaultJsonArray(String value) {
        return value == null || value.isBlank() ? "[]" : value;
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }

    private static void requirePositive(Long value, String message) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(message);
        }
    }

    private static void requireNullablePositive(Long value, String message) {
        if (value != null && value <= 0) {
            throw new IllegalArgumentException(message);
        }
    }
}
