package io.saasforge.notification.adapter.persistence.mybatis;

import io.saasforge.cache.adapter.metadata.MetadataBodyField;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import io.saasforge.metadatachange.core.MetadataContentReference;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import java.util.List;

public final class NotificationRuntimeContents {
    public static final String TEMPLATE_COLUMNS = "id,app_id,tenant_id,template_code,template_name,channels,message_type,content_format,language_tag,version,status,subject_template,body_template,provider_template_id,variables_schema,config_payload,published_at,published_by,created_by,updated_by,created_at,updated_at,version_no";
    public static final String RULE_COLUMNS = "id,app_id,tenant_id,rule_code,rule_name,trigger_kind,trigger_code,trigger_outcome,trigger_schema_version,status,priority,condition_payload,recipient_strategy,template_bindings,context_enrichments,throttle_policy,idempotency_policy,biz_type,biz_id,created_by,updated_by,created_at,updated_at,version_no,mq_binding_code";
    public static final NativeMetadataContentDefinition<MessageTemplateEntity> TEMPLATE = NativeMetadataContentDefinition.create(
            "MESSAGE_TEMPLATE", "消息模板正文", "message-template-content", List.of(
                    new MetadataBodyField<>("subject_template", row -> row.subjectTemplate, (row, value) -> row.subjectTemplate = value),
                    new MetadataBodyField<>("body_template", row -> row.bodyTemplate, (row, value) -> row.bodyTemplate = value),
                    new MetadataBodyField<>("provider_template_id", row -> row.providerTemplateId, (row, value) -> row.providerTemplateId = value),
                    new MetadataBodyField<>("variables_schema", row -> row.variablesSchema, (row, value) -> row.variablesSchema = value),
                    new MetadataBodyField<>("config_payload", row -> row.configPayload, (row, value) -> row.configPayload = value)),
            row -> reference("MESSAGE_TEMPLATE", row.appId, row.tenantId, row.templateCode, row.id, row.versionNo));
    public static final NativeMetadataContentDefinition<MessageEventRuleEntity> RULE = NativeMetadataContentDefinition.create(
            "MESSAGE_EVENT_RULE", "消息事件规则正文", List.of(
                    new MetadataBodyField<>("condition_payload", row -> row.conditionPayload, (row, value) -> row.conditionPayload = value),
                    new MetadataBodyField<>("recipient_strategy", row -> row.recipientStrategy, (row, value) -> row.recipientStrategy = value),
                    new MetadataBodyField<>("template_bindings", row -> row.templateBindings, (row, value) -> row.templateBindings = value),
                    new MetadataBodyField<>("context_enrichments", row -> row.contextEnrichments, (row, value) -> row.contextEnrichments = value),
                    new MetadataBodyField<>("throttle_policy", row -> row.throttlePolicy, (row, value) -> row.throttlePolicy = value),
                    new MetadataBodyField<>("idempotency_policy", row -> row.idempotencyPolicy, (row, value) -> row.idempotencyPolicy = value)),
            row -> reference("MESSAGE_EVENT_RULE", row.appId, row.tenantId, row.ruleCode, row.id, row.versionNo));

    private static MetadataContentReference reference(String type, Long appId, Long tenantId, String code, Long id, Long revision) {
        if (revision == null) return null;
        return new MetadataContentReference(new MetadataIdentity(tenantId == null ? MetadataScope.APP : MetadataScope.TENANT,
                appId, tenantId, type, code), id, Long.toString(revision), 1, null, null);
    }

    private NotificationRuntimeContents() { }
}
