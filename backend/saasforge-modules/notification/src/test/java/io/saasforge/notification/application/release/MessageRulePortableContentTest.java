package io.saasforge.notification.application.release;

import tools.jackson.databind.node.StringNode;
import io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataSchema.Content;
import io.saasforge.notification.domain.MessageTriggerKey;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MessageRulePortableContentTest {
    private final MessageRulePortableContent codec = new MessageRulePortableContent(List.of());

    @Test void mqSelectionIsAnExplicitTextReferenceThatMustBeMappedInTheTargetEnvironment() {
        var base = content("[]","[]",null);
        var selected = new Content(base.ruleCode(),base.ruleName(),base.triggerKey(),base.priority(),base.conditionPayload(),base.recipientStrategy(),base.templateBindings(),
                base.contextEnrichments(),base.throttlePolicy(),base.idempotencyPolicy(),base.bizType(),base.bizId(),"source-rocket-jobs");
        var exported = codec.export(selected);
        assertThat(exported.content().references()).hasSize(1);
        var reference = exported.content().references().getFirst();
        assertThat(reference.namespace()).isEqualTo("notification.rule.mq-target");
        assertThat(reference.valueType()).isEqualTo(io.saasforge.metadatarelease.core.PortableContentReferences.ValueType.TEXT);
        assertThat(exported.content().content().toString()).doesNotContain("source-rocket-jobs");
        assertThatThrownBy(() -> codec.attach(exported.content(),Map.of())).isInstanceOf(IllegalArgumentException.class);
        var attached = codec.attach(exported.content(),Map.of(reference.logicalKey(),tools.jackson.databind.node.StringNode.valueOf("target-kafka-jobs")));
        assertThat(attached.mqBindingCode()).isEqualTo("target-kafka-jobs");
        assertThat(codec.validate(exported.content()).mqBindingCode()).isNotNull();
    }

    @Test void fixedRecipientIdentityAndContactEvidenceAreRemovedTogetherWhileAllPoliciesRemain() {
        String recipients = "[{\"strategyType\":\"FIXED_RECIPIENTS\",\"channels\":[\"INBOX\"],\"required\":false,\"configPayload\":{\"recipients\":[{\"recipientType\":\"SYS_USER\",\"recipientId\":\"9000000000000000001\",\"addressHash\":\"" + "a".repeat(64)
                + "\",\"addressMask\":\"SOURCE_MASK\",\"channels\":[\"INBOX\"]}]}}]";
        var exported = codec.export(content(recipients, "[]", "SOURCE_BIZ"));
        assertThat(exported.content().content().contentJson()).doesNotContain("9000000000000000001", "SOURCE_MASK", "a".repeat(64), "SOURCE_BIZ")
                .contains("Complete rule", "rateLimitSeconds", "321", "false");
        assertThat(exported.content().references()).hasSize(2);
        var targetRecipient = io.saasforge.common.json.JsonContractSupport.strictMapper().createObjectNode()
                .put("recipientType", "SYS_USER").put("recipientId", "9000000000000000002");
        targetRecipient.putArray("channels").add("INBOX");
        var values = exported.content().references().stream().collect(java.util.stream.Collectors.toMap(MessageRulePortableContent.Reference::logicalKey,
                reference -> reference.namespace().equals("notification.rule.business.CASE") ? StringNode.valueOf("TARGET_BIZ") : targetRecipient));
        var attached = codec.attach(exported.content(), values);
        assertThat(attached.recipientStrategy()).contains("9000000000000000002").doesNotContain("SOURCE_MASK");
        assertThat(attached.bizId()).isEqualTo("TARGET_BIZ");
        assertThat(attached.conditionPayload()).contains("TARGET_BIZ");
        assertThat(attached.throttlePolicy()).isEqualTo("{\"rateLimitSeconds\":321}");
    }

    @Test void everyDefaultRoutedAndFallbackTemplateIsAnExplicitChannelDependency() {
        String templates = "[{\"channel\":\"SMS\",\"templateCode\":\"fallback\",\"required\":true,\"routeStrategy\":{\"strategyType\":\"SMS_REGION\",\"required\":false,\"configPayload\":{}},\"templateRoutes\":[{\"routeKey\":\"LOCAL\",\"templateCode\":\"local\"},{\"routeKey\":\"GLOBAL\",\"templateCode\":\"global\"}],\"fallbackPolicy\":\"DEFAULT_TEMPLATE\"}]";
        var exported = codec.export(content("[]", templates, null));
        assertThat(exported.content().templates()).extracting(MessageRulePortableContent.TemplateReference::sourceCode)
                .containsExactlyInAnyOrder("fallback", "local", "global");
        assertThat(exported.content().extensions()).extracting(MessageRulePortableContent.ExtensionUse::code).contains("SMS_REGION");
        var values = exported.content().templates().stream().collect(java.util.stream.Collectors.toMap(MessageRulePortableContent.TemplateReference::logicalKey,
                reference -> StringNode.valueOf("target-" + reference.sourceCode())));
        assertThat(codec.attach(exported.content(), values).templateBindings()).contains("target-fallback", "target-local", "target-global", "DEFAULT_TEMPLATE");
        assertThatThrownBy(() -> codec.attach(exported.content(), Map.of())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void iamSelectorsRemainExactStringReferencesAndUndeclaredExtensionConfigurationIsRejected() {
        String recipient = "[{\"strategyType\":\"IAM_AUDIENCE\",\"channels\":[\"INBOX\"],\"required\":true,\"configPayload\":{\"audienceMode\":\"SELECTED\",\"userIds\":[\"9000000000000000001\"],\"roleIds\":[\"9000000000000000002\"],\"orgIds\":[\"9000000000000000003\"],\"includeChildOrgs\":true,\"onlyActiveUsers\":true}}]";
        var exported = codec.export(content(recipient, "[]", null));
        assertThat(exported.content().references()).hasSize(3);
        assertThat(exported.content().content().contentJson()).doesNotContain("9000000000000000001", "9000000000000000002", "9000000000000000003")
                .contains("includeChildOrgs", "onlyActiveUsers");
        assertThatThrownBy(() -> codec.export(content(recipient.replace("IAM_AUDIENCE", "CUSTOM_STRATEGY"), "[]", null)))
                .hasMessage("MESSAGE_RULE_PORTABLE_EXTENSION_REQUIRED");
        assertThatThrownBy(() -> new MessageRulePortableContent.Portable(exported.content().content(), List.of(), exported.content().templates(), exported.content().extensions()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void differentRecipientsWithTheSameContractRemainIndependentAfterPortableValidation() {
        String recipients = "[{\"strategyType\":\"FIXED_RECIPIENTS\",\"channels\":[\"INBOX\"],\"required\":true,\"configPayload\":{\"recipients\":[{\"recipientType\":\"SYS_USER\",\"recipientId\":\"9000000000000000001\"},{\"recipientType\":\"SYS_USER\",\"recipientId\":\"9000000000000000002\"}]}}]";
        var portable = codec.export(content(recipients, "[]", null)).content();
        assertThat(portable.references()).hasSize(2);
        assertThat(codec.validate(portable).recipientStrategy()).isNotBlank();
    }

    @Test void nativeLongAudienceSelectorsAreDetachedLosslesslyAndNeverPassThroughJavascriptNumbers() {
        var source = content("[{\"strategyType\":\"IAM_AUDIENCE\",\"channels\":[\"INBOX\"],\"required\":true,\"configPayload\":{\"audienceMode\":\"SELECTED\",\"userIds\":[9007199254740993],\"onlyActiveUsers\":true}}]", "[]", null);
        var exported = codec.export(source);
        assertThat(exported.sourceValues().values()).singleElement().satisfies(value -> {
            assertThat(value.isTextual()).isTrue(); assertThat(value.asText()).isEqualTo("9007199254740993");
        });
        assertThat(exported.content().content().contentJson()).doesNotContain("9007199254740993");
        var attached = codec.attach(exported.content(), Map.of(exported.content().references().getFirst().logicalKey(), StringNode.valueOf("9007199254740995")));
        assertThat(attached.recipientStrategy()).contains("\"9007199254740995\"");
        assertThatThrownBy(() -> codec.export(content(source.recipientStrategy().replace("9007199254740993", "9223372036854775808"), "[]", null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void customObjectReferencesUseTheirOwningExtensionContractAndRetainEveryOtherConfigurationField() {
        var extension = new io.saasforge.notification.port.MessageRulePortableExtensionPort() {
            @Override public String category() { return "CONTEXT_ENRICHER"; }
            @Override public String code() { return "CUSTOM_ACCOUNT"; }
            @Override public String contractVersion() { return "1"; }
            @Override public String contractDigest() { return "a".repeat(64); }
            @Override public List<Reference> references(Map<String, Object> configuration) {
                return List.of(new Reference("/account", "custom.account", io.saasforge.metadatarelease.core.PortableContentReferences.ValueType.OBJECT, "{\"entityCode\":\"ACCOUNT\"}"));
            }
            @Override public tools.jackson.databind.JsonNode validationValue(String namespace,
                    io.saasforge.metadatarelease.core.PortableContentReferences.ValueType type, String contract, String placeholder) {
                return io.saasforge.common.json.JsonContractSupport.strictMapper().createObjectNode().put("entityCode", "ACCOUNT").put("id", placeholder);
            }
        };
        var customCodec = new MessageRulePortableContent(List.of(extension));
        var base = content("[]", "[]", null);
        var source = new Content(base.ruleCode(), base.ruleName(), base.triggerKey(), base.priority(), base.conditionPayload(), base.recipientStrategy(),
                base.templateBindings(), "[{\"enricherType\":\"CUSTOM_ACCOUNT\",\"idField\":\"accountCode\",\"variables\":[],\"configPayload\":{\"account\":{\"entityCode\":\"ACCOUNT\",\"id\":\"SOURCE_ACCOUNT\"},\"budget\":123}}]",
                base.throttlePolicy(), base.idempotencyPolicy(), null, null, null);
        var exported = customCodec.export(source);
        assertThat(exported.content().content().contentJson()).doesNotContain("SOURCE_ACCOUNT").contains("123");
        assertThat(customCodec.validate(exported.content()).contextEnrichments()).doesNotContain("SOURCE_ACCOUNT");
        var target = io.saasforge.common.json.JsonContractSupport.strictMapper().createObjectNode().put("entityCode", "ACCOUNT").put("id", "TARGET_ACCOUNT");
        assertThat(customCodec.attach(exported.content(), Map.of(exported.content().references().getFirst().logicalKey(), target)).contextEnrichments())
                .contains("TARGET_ACCOUNT", "123");
        assertThatThrownBy(() -> codec.validate(exported.content())).isInstanceOf(IllegalArgumentException.class);
    }

    private static Content content(String recipient, String templates, String bizId) {
        return new Content("rule", "Complete rule", MessageTriggerKey.event("generic.changed", 1), 321,
                bizId == null ? "{}" : "{\"bizType\":\"CASE\",\"bizId\":\"" + bizId + "\"}", recipient, templates, "[]",
                "{\"rateLimitSeconds\":321}", "{}", bizId == null ? null : "CASE", bizId, null);
    }
}
