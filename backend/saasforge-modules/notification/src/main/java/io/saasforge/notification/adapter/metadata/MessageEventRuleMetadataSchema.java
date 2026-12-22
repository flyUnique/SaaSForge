package io.saasforge.notification.adapter.metadata;

import io.saasforge.metadata.MetadataScope;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.metadatachange.core.MetadataSnapshot;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataResourceSchema;
import io.saasforge.notification.domain.MessageEventRule;
import io.saasforge.notification.domain.MessageTriggerKey;
import java.time.Instant;
import java.util.Set;

public final class MessageEventRuleMetadataSchema implements MetadataResourceSchema {
    private static final Set<String> FIELDS_V1 = Set.of("ruleCode", "ruleName", "triggerKey", "priority", "conditionPayload", "recipientStrategy", "templateBindings", "contextEnrichments", "throttlePolicy", "idempotencyPolicy", "bizType", "bizId");
    private static final Set<String> FIELDS_V2 = java.util.stream.Stream.concat(FIELDS_V1.stream(), java.util.stream.Stream.of("mqBindingCode"))
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    private static Set<String> fields(int version) {
        return switch (version) {
            case 1 -> FIELDS_V1;
            case 2 -> FIELDS_V2;
            default -> throw new IllegalArgumentException("Unsupported message event rule schema");
        };
    }
    private final MetadataSnapshotCodec codec;
    private final ObjectMapper mapper = io.saasforge.common.json.JsonContractSupport.strictMapper();
    public record Content(String ruleCode, String ruleName, MessageTriggerKey triggerKey, Integer priority,
            String conditionPayload, String recipientStrategy, String templateBindings, String contextEnrichments,
            String throttlePolicy, String idempotencyPolicy, String bizType, String bizId, String mqBindingCode) {
        public Content {
            mqBindingCode = io.saasforge.notification.domain.NotificationMqTargetCode.optional(mqBindingCode);
            if (ruleCode == null || ruleCode.isBlank() || ruleCode.length() > 100
                    || ruleName == null || ruleName.isBlank() || ruleName.length() > 100
                    || triggerKey == null || priority == null)
                throw new IllegalArgumentException("Complete native message rule identity and priority required");
        }
    }
    public MessageEventRuleMetadataSchema(MetadataSnapshotCodec codec) { this.codec = codec; }

    @Override public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport() {
        return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(
                io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.NON_EXECUTABLE, java.util.Set.of(MetadataScope.APP, MetadataScope.TENANT), "MESSAGE_EVENT_RULE_REVISION", false, false, "EVENT_RULE_MAPPING_IS_NOT_EXECUTABLE", null);
    }
    @Override public String resourceType() { return "MESSAGE_EVENT_RULE"; }
    @Override public boolean canRestore(int version) { return false; }
    @Override public MetadataSnapshot encode(int version, String json) {
        var snapshot = codec.encode(version, json, fields(version));
        content(snapshot);
        return snapshot;
    }
    public MetadataSnapshot snapshot(MessageEventRule rule) {
        return encode(2, mapper.valueToTree(new Content(rule.ruleCode(), rule.ruleName(), rule.triggerKey(), rule.priority(),
                rule.conditionPayload(), rule.recipientStrategy(), rule.templateBindings(), rule.contextEnrichments(),
                rule.throttlePolicy(), rule.idempotencyPolicy(), rule.bizType(), rule.bizId(), rule.mqBindingCode())).toString());
    }
    public Content content(MetadataSnapshot snapshot) {
        try {
            var tree = mapper.readTree(snapshot.canonicalJson());
            if (tree.size() != fields(snapshot.schemaVersion()).size()) throw new IllegalArgumentException("Incomplete message event rule content");
            if (snapshot.schemaVersion() == 1) {
                // Historical v1 explicitly meant the application default. Only the in-memory projection gains the new field.
                tree = tree.deepCopy();
                ((tools.jackson.databind.node.ObjectNode) tree).putNull("mqBindingCode");
            }
            var value = mapper.treeToValue(tree, Content.class);
            io.saasforge.notification.application.MessageRulePolicyCodec.validate(value.conditionPayload(), value.throttlePolicy(),
                    value.idempotencyPolicy(), value.bizType(), value.bizId());
            return new Content(value.ruleCode(), value.ruleName(), value.triggerKey(), value.priority(),
                    codec.jsonValue(value.conditionPayload()).toString(), codec.jsonValue(value.recipientStrategy()).toString(),
                    codec.jsonValue(value.templateBindings()).toString(), codec.jsonValue(value.contextEnrichments()).toString(),
                    codec.jsonValue(value.throttlePolicy()).toString(), codec.jsonValue(value.idempotencyPolicy()).toString(), value.bizType(), value.bizId(), value.mqBindingCode());
        } catch (tools.jackson.core.JacksonException failure) { throw new IllegalArgumentException("Invalid message event rule content", failure); }
    }
    public MessageEventRule project(MessageEventRule runtime, MetadataSnapshot snapshot, Long actor, Instant at) {
        var value = content(snapshot);
        return new MessageEventRule(runtime.id(), runtime.appId(), runtime.tenantId(), value.ruleCode(), value.ruleName(),
                value.triggerKey().kind(), value.triggerKey().code(), value.triggerKey().outcome(), value.triggerKey().schemaVersion(),
                runtime.status(), value.priority(), value.conditionPayload(), value.recipientStrategy(), value.templateBindings(),
                value.contextEnrichments(), value.throttlePolicy(), value.idempotencyPolicy(), value.bizType(), value.bizId(),
                runtime.createdBy(), actor == null ? runtime.updatedBy() : actor, runtime.createdAt(), actor == null ? runtime.updatedAt() : at, runtime.versionNo(), value.mqBindingCode());
    }
}
