package io.saasforge.notification.adapter.persistence.mybatis;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.notification.domain.InboxMessage;
import io.saasforge.notification.domain.InboxMessageStatus;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageChannelAccount;
import io.saasforge.notification.domain.MessageChannelAccountStatus;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.notification.domain.MessageEventRule;
import io.saasforge.notification.domain.MessageEventRuleStatus;
import io.saasforge.notification.domain.MessageRequest;
import io.saasforge.notification.domain.MessageRequestSource;
import io.saasforge.notification.domain.MessageRequestStatus;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageTemplateStatus;
import io.saasforge.notification.domain.MessageTriggerKind;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.domain.RecipientType;

import java.util.List;

public class NotificationEntityConverter {

    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };

    public MessageTemplateEntity toTemplateEntity(MessageTemplate template) {
        MessageTemplateEntity entity = new MessageTemplateEntity();
        entity.id = template.id();
        entity.appId = template.appId();
        entity.tenantId = template.tenantId();
        entity.templateCode = template.templateCode();
        entity.templateName = template.templateName();
        entity.channels = channelsToJson(template.channels());
        entity.messageType = template.messageType().name();
        entity.contentFormat = template.contentFormat().name();
        entity.languageTag = template.languageTag();
        entity.version = template.version();
        entity.status = template.status().name();
        entity.subjectTemplate = template.subjectTemplate();
        entity.bodyTemplate = template.bodyTemplate();
        entity.providerTemplateId = template.providerTemplateId();
        entity.variablesSchema = template.variablesSchema();
        entity.configPayload = template.configPayload();
        entity.publishedAt = template.publishedAt();
        entity.publishedBy = template.publishedBy();
        entity.createdBy = template.createdBy();
        entity.updatedBy = template.updatedBy();
        entity.createdAt = template.createdAt();
        entity.updatedAt = template.updatedAt();
        entity.versionNo = template.versionNo();
        return entity;
    }

    public MessageTemplate toTemplateDomain(MessageTemplateEntity entity) {
        return new MessageTemplate(
                entity.id, entity.appId, entity.tenantId, entity.templateCode, entity.templateName,
                channelsFromJson(entity.channels), MessageType.valueOf(entity.messageType),
                MessageContentFormat.valueOf(entity.contentFormat),
                entity.languageTag, entity.version, MessageTemplateStatus.valueOf(entity.status),
                entity.subjectTemplate, entity.bodyTemplate, entity.providerTemplateId,
                entity.variablesSchema, entity.configPayload, entity.publishedAt, entity.publishedBy,
                entity.createdBy, entity.updatedBy, entity.createdAt, entity.updatedAt, entity.versionNo
        );
    }

    private static String channelsToJson(List<MessageChannel> channels) {
        try {
            return JSON.writeValueAsString(channels.stream().map(MessageChannel::name).toList());
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("message template channels are invalid", ex);
        }
    }

    private static List<MessageChannel> channelsFromJson(String channels) {
        try {
            return JSON.readValue(channels, STRING_LIST)
                    .stream()
                    .map(MessageChannel::valueOf)
                    .toList();
        } catch (JacksonException | IllegalArgumentException ex) {
            throw new IllegalArgumentException("message template channels are invalid", ex);
        }
    }

    public MessageEventRuleEntity toEventRuleEntity(MessageEventRule rule) {
        MessageEventRuleEntity entity = new MessageEventRuleEntity();
        entity.id = rule.id();
        entity.appId = rule.appId();
        entity.tenantId = rule.tenantId();
        entity.ruleCode = rule.ruleCode();
        entity.ruleName = rule.ruleName();
        entity.triggerKind = rule.triggerKind().name();
        entity.triggerCode = rule.triggerCode();
        entity.triggerOutcome = rule.triggerOutcome();
        entity.triggerSchemaVersion = rule.triggerSchemaVersion();
        entity.status = rule.status().name();
        entity.priority = rule.priority();
        entity.conditionPayload = rule.conditionPayload();
        entity.recipientStrategy = rule.recipientStrategy();
        entity.templateBindings = rule.templateBindings();
        entity.contextEnrichments = rule.contextEnrichments();
        entity.throttlePolicy = rule.throttlePolicy();
        entity.idempotencyPolicy = rule.idempotencyPolicy();
        entity.bizType = rule.bizType();
        entity.bizId = rule.bizId();
        entity.createdBy = rule.createdBy();
        entity.updatedBy = rule.updatedBy();
        entity.createdAt = rule.createdAt();
        entity.updatedAt = rule.updatedAt();
        entity.versionNo = rule.versionNo();
        entity.mqBindingCode = rule.mqBindingCode();
        return entity;
    }

    public MessageEventRule toEventRuleDomain(MessageEventRuleEntity entity) {
        return new MessageEventRule(
                entity.id, entity.appId, entity.tenantId, entity.ruleCode, entity.ruleName,
                MessageTriggerKind.valueOf(entity.triggerKind), entity.triggerCode,
                entity.triggerOutcome, entity.triggerSchemaVersion,
                MessageEventRuleStatus.valueOf(entity.status), entity.priority, entity.conditionPayload,
                entity.recipientStrategy, entity.templateBindings, entity.contextEnrichments, entity.throttlePolicy,
                entity.idempotencyPolicy, entity.bizType, entity.bizId, entity.createdBy, entity.updatedBy, entity.createdAt,
                entity.updatedAt, entity.versionNo, entity.mqBindingCode
        );
    }

    public MessageRequestEntity toRequestEntity(MessageRequest request) {
        MessageRequestEntity entity = new MessageRequestEntity();
        entity.id = request.id();
        entity.tenantId = request.tenantId();
        entity.sourceAppId = request.sourceAppId();
        entity.requestSource = request.requestSource().name();
        entity.sourceEventId = request.sourceEventId();
        entity.sourceEventType = request.sourceEventType();
        entity.ruleId = request.ruleId();
        entity.messageType = request.messageType().name();
        entity.bizType = request.bizType();
        entity.bizId = request.bizId();
        entity.idempotencyKey = request.idempotencyKey();
        entity.status = request.status().name();
        entity.retentionClass = request.retentionClass().name();
        entity.retentionUntil = request.retentionUntil();
        entity.contentRedactedAt = request.contentRedactedAt();
        entity.variableSnapshot = request.variableSnapshot();
        entity.recipientSnapshot = request.recipientSnapshot();
        entity.traceId = request.traceId();
        entity.createdByType = request.createdByType();
        entity.createdById = request.createdById();
        entity.executionReference = request.executionReference();
        entity.createdAt = request.createdAt();
        entity.updatedAt = request.updatedAt();
        entity.versionNo = request.versionNo();
        entity.ruleRevisionId = request.ruleRevisionId();
        entity.mqBindingCode = request.mqBindingCode();
        return entity;
    }

    public MessageRequest toRequestDomain(MessageRequestEntity entity) {
        return new MessageRequest(
                entity.id, entity.tenantId, entity.sourceAppId, MessageRequestSource.valueOf(entity.requestSource),
                entity.sourceEventId, entity.sourceEventType, entity.ruleId,
                MessageType.valueOf(entity.messageType), entity.bizType, entity.bizId,
                entity.idempotencyKey, MessageRequestStatus.valueOf(entity.status),
                io.saasforge.retention.core.RetentionClass.valueOf(entity.retentionClass),
                entity.retentionUntil, entity.contentRedactedAt,
                entity.variableSnapshot, entity.recipientSnapshot, entity.traceId,
                entity.createdByType, entity.createdById, entity.executionReference, entity.createdAt, entity.updatedAt,
                entity.versionNo, entity.ruleRevisionId, entity.mqBindingCode
        );
    }

    public MessageDeliveryEntity toDeliveryEntity(MessageDelivery delivery) {
        MessageDeliveryEntity entity = new MessageDeliveryEntity();
        entity.id = delivery.id();
        entity.tenantId = delivery.tenantId();
        entity.requestId = delivery.requestId();
        entity.channel = delivery.channel().name();
        entity.templateId = delivery.templateId();
        entity.templateCode = delivery.templateCode();
        entity.templateVersion = delivery.templateVersion();
        entity.contentFormat = delivery.contentFormat().name();
        entity.recipientType = delivery.recipientType().name();
        entity.recipientId = delivery.recipientId();
        entity.recipientAddressHash = delivery.recipientAddressHash();
        entity.recipientAddressMask = delivery.recipientAddressMask();
        entity.recipientAddressDirectAllowed = delivery.recipientAddressDirectAllowed();
        entity.subjectSnapshot = delivery.subjectSnapshot();
        entity.bodySnapshot = delivery.bodySnapshot();
        entity.channelPayloadSnapshot = delivery.channelPayloadSnapshot();
        entity.status = delivery.status().name();
        entity.priority = delivery.priority();
        entity.scheduledAt = delivery.scheduledAt();
        entity.nextRetryAt = delivery.nextRetryAt();
        entity.attempts = delivery.attempts();
        entity.maxAttempts = delivery.maxAttempts();
        entity.providerCode = delivery.providerCode();
        entity.channelAccountId = delivery.channelAccountId();
        entity.providerMessageId = delivery.providerMessageId();
        entity.providerStatus = delivery.providerStatus();
        entity.providerErrorCode = delivery.providerErrorCode();
        entity.providerErrorMessage = delivery.providerErrorMessage();
        entity.sentAt = delivery.sentAt();
        entity.deliveredAt = delivery.deliveredAt();
        entity.failedAt = delivery.failedAt();
        entity.createdAt = delivery.createdAt();
        entity.updatedAt = delivery.updatedAt();
        entity.versionNo = delivery.versionNo();
        return entity;
    }

    public MessageDelivery toDeliveryDomain(MessageDeliveryEntity entity) {
        return new MessageDelivery(
                entity.id, entity.tenantId, entity.requestId, MessageChannel.valueOf(entity.channel),
                entity.templateId, entity.templateCode, entity.templateVersion,
                MessageContentFormat.valueOf(entity.contentFormat),
                RecipientType.valueOf(entity.recipientType), entity.recipientId,
                entity.recipientAddressHash, entity.recipientAddressMask,
                Boolean.TRUE.equals(entity.recipientAddressDirectAllowed), entity.subjectSnapshot,
                entity.bodySnapshot, entity.channelPayloadSnapshot, MessageDeliveryStatus.valueOf(entity.status),
                entity.priority, entity.scheduledAt, entity.nextRetryAt, entity.attempts, entity.maxAttempts,
                entity.providerCode, entity.channelAccountId, entity.providerMessageId,
                entity.providerStatus, entity.providerErrorCode, entity.providerErrorMessage,
                entity.sentAt, entity.deliveredAt, entity.failedAt, entity.createdAt,
                entity.updatedAt, entity.versionNo
        );
    }

    public InboxMessageEntity toInboxEntity(InboxMessage inbox) {
        InboxMessageEntity entity = new InboxMessageEntity();
        entity.id = inbox.id();
        entity.tenantId = inbox.tenantId();
        entity.deliveryId = inbox.deliveryId();
        entity.recipientType = inbox.recipientType().name();
        entity.recipientId = inbox.recipientId();
        entity.title = inbox.title();
        entity.content = inbox.content();
        entity.contentFormat = inbox.contentFormat().name();
        entity.bizType = inbox.bizType();
        entity.bizId = inbox.bizId();
        entity.actionPayload = inbox.actionPayload();
        entity.status = inbox.status().name();
        entity.readAt = inbox.readAt();
        entity.archivedAt = inbox.archivedAt();
        entity.createdAt = inbox.createdAt();
        entity.updatedAt = inbox.updatedAt();
        return entity;
    }

    public InboxMessage toInboxDomain(InboxMessageEntity entity) {
        return new InboxMessage(
                entity.id, entity.tenantId, entity.deliveryId, RecipientType.valueOf(entity.recipientType),
                entity.recipientId, entity.title, entity.content,
                MessageContentFormat.valueOf(entity.contentFormat), entity.bizType, entity.bizId,
                entity.actionPayload, InboxMessageStatus.valueOf(entity.status), entity.readAt,
                entity.archivedAt, entity.createdAt, entity.updatedAt
        );
    }

    public MessageChannelAccountEntity toChannelAccountEntity(MessageChannelAccount account) {
        MessageChannelAccountEntity entity = new MessageChannelAccountEntity();
        entity.id = account.id();
        entity.appId = account.appId();
        entity.tenantId = account.tenantId();
        entity.channel = account.channel().name();
        entity.httpEndpointProfileId = account.httpEndpointProfileId();
        entity.callbackPath = account.callbackPath();
        entity.createdBy = account.createdBy();
        entity.updatedBy = account.updatedBy();
        entity.providerCode = account.providerCode();
        entity.accountName = account.accountName();
        entity.senderName = account.senderName();
        entity.senderAddress = account.senderAddress();
        entity.priority = account.priority();
        entity.status = account.status().name();
        entity.configPayload = account.configPayload();
        entity.secretRef = account.secretRef();
        entity.credentialCiphertext = account.credentialCiphertext();
        entity.credentialKeyVersion = account.credentialKeyVersion();
        entity.dailyQuota = account.dailyQuota();
        entity.monthlyQuota = account.monthlyQuota();
        entity.createdAt = account.createdAt();
        entity.updatedAt = account.updatedAt();
        entity.versionNo = account.versionNo();
        return entity;
    }

    public MessageChannelAccount toChannelAccountDomain(MessageChannelAccountEntity entity) {
        return new MessageChannelAccount(
                entity.id, entity.appId, entity.tenantId, MessageChannel.valueOf(entity.channel), entity.providerCode,
                entity.accountName, entity.senderName, entity.senderAddress, entity.priority,
                MessageChannelAccountStatus.valueOf(entity.status), entity.configPayload, entity.secretRef,
                entity.credentialCiphertext, entity.credentialKeyVersion,
                entity.dailyQuota, entity.monthlyQuota, entity.createdAt, entity.updatedAt, entity.versionNo,
                entity.httpEndpointProfileId, entity.callbackPath, entity.createdBy, entity.updatedBy
        );
    }
}
