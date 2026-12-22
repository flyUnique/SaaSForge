package io.saasforge.notification.application.release;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.PortableContentReferences;
import io.saasforge.metadatarelease.core.PortableContentReferences.Kind;
import io.saasforge.metadatarelease.core.PortableContentReferences.Slot;
import io.saasforge.metadatarelease.core.PortableContentReferences.ValueType;
import io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataSchema.Content;
import io.saasforge.notification.application.MessageRulePolicyCodec;
import io.saasforge.notification.application.TemplateBindingJsonCodec;
import io.saasforge.notification.application.context.NotificationContextEnrichmentJsonCodec;
import io.saasforge.notification.application.recipient.RecipientStrategyBindingJsonCodec;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.MessageRulePortableExtensionPort;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** Complete native content with declared target references and channel-qualified template dependencies. */
public final class MessageRulePortableContent {
    private static final ObjectMapper JSON = JsonContractSupport.strictMapper();
    private static final PortableArtifactJson CANONICAL = new PortableArtifactJson();
    private static final Set<String> JSON_FIELDS = Set.of("conditionPayload", "recipientStrategy", "templateBindings", "contextEnrichments", "throttlePolicy", "idempotencyPolicy");
    private final Map<String, MessageRulePortableExtensionPort> extensions;
    public record Reference(String logicalKey, String namespace, ValueType valueType, String contractJson, ExtensionUse extension) {
        public Reference {
            if (logicalKey == null || namespace == null || !namespace.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,255}")) throw invalid();
            Objects.requireNonNull(valueType);
            if (!tree(contractJson).isObject() || !CANONICAL.canonicalize(contractJson).equals(contractJson)) throw invalid();
        }
    }
    public record TemplateReference(String logicalKey, MessageChannel channel, String sourceCode) {
        public TemplateReference { if (logicalKey == null || channel == null || sourceCode == null || sourceCode.isBlank() || sourceCode.length() > 100) throw invalid(); }
    }
    public record ExtensionUse(String category, String code) {
        public ExtensionUse { if (category == null || code == null || code.isBlank()) throw invalid(); }
    }
    public record Portable(PortableContentReferences.Detached content, List<Reference> references, List<TemplateReference> templates, List<ExtensionUse> extensions) {
        public Portable {
            Objects.requireNonNull(content); references = List.copyOf(references); templates = List.copyOf(templates); extensions = List.copyOf(extensions);
            if (!content.jsonFields().equals(JSON_FIELDS)) throw invalid();
            var bindings = content.slots().stream().filter(slot -> slot.kind() == Kind.BINDING).map(Slot::logicalKey).collect(Collectors.toSet());
            var dependencies = content.slots().stream().filter(slot -> slot.kind() == Kind.DEPENDENCY).map(Slot::logicalKey).collect(Collectors.toSet());
            if (bindings.size() != references.size() || dependencies.size() != templates.size()
                    || !bindings.equals(references.stream().map(Reference::logicalKey).collect(Collectors.toSet()))
                    || !dependencies.equals(templates.stream().map(TemplateReference::logicalKey).collect(Collectors.toSet()))
                    || content.slots().stream().anyMatch(slot -> slot.kind() == Kind.ATTACHMENT)
                    || extensions.stream().distinct().count() != extensions.size()) throw invalid();
            for (var reference : references) {
                if (content.slots().stream().filter(slot -> slot.logicalKey().equals(reference.logicalKey())).anyMatch(slot -> slot.valueType() != reference.valueType())
                        || reference.extension() != null && !extensions.contains(reference.extension())) throw invalid();
            }
        }
    }
    public record Exported(Portable content, Map<String, JsonNode> sourceValues) { }
    public MessageRulePortableContent(List<MessageRulePortableExtensionPort> extensions) {
        var indexed = new LinkedHashMap<String, MessageRulePortableExtensionPort>();
        for (var extension : extensions) if (indexed.putIfAbsent(extension.category() + ":" + extension.code(), extension) != null) throw invalid();
        this.extensions = Map.copyOf(indexed);
    }
    public Exported export(Content source) {
        source = normalizeAudienceIdentifiers(source);
        MessageRulePolicyCodec.validate(source.conditionPayload(), source.throttlePolicy(), source.idempotencyPolicy(), source.bizType(), source.bizId());
        new RecipientStrategyBindingJsonCodec().parse(source.recipientStrategy());
        new TemplateBindingJsonCodec().parse(source.templateBindings());
        new NotificationContextEnrichmentJsonCodec().parse(source.contextEnrichments());
        var builder = new Builder(source);
        if (source.mqBindingCode() != null) builder.binding("mqBindingCode", "", "notification.rule.mq-target", ValueType.TEXT,
                CANONICAL.canonicalJson(Map.of("channel", "async-job", "publishMode", "RELIABLE_OUTBOX")), null);
        if (source.bizId() != null) {
            String namespace = "notification.rule.business." + source.bizType();
            String contract = CANONICAL.canonicalJson(Map.of("bizType", source.bizType()));
            builder.binding("bizId", "", namespace, ValueType.TEXT, contract, null);
            if (tree(source.conditionPayload()).hasNonNull("bizId")) builder.binding("conditionPayload", "/bizId", namespace, ValueType.TEXT, contract, null);
        }
        var recipients = tree(source.recipientStrategy());
        for (int index = 0; index < recipients.size(); index++) {
            var binding = recipients.get(index); String code = text(binding, "strategyType");
            builder.use("RECIPIENT", code);
            String path = "/" + index + "/configPayload";
            var config = binding.path("configPayload");
            if (code.equals("FIXED_RECIPIENTS")) {
                var list = config.path("recipients"); if (!list.isArray()) throw invalid();
                for (int recipient = 0; recipient < list.size(); recipient++) {
                    var item = list.get(recipient); var type = RecipientType.valueOf(text(item, "recipientType"));
                    var channels = item.has("channels") ? item.get("channels") : JSON.valueToTree(defaultChannels(type));
                    String contract = CANONICAL.canonicalJson(Map.of("recipientType", type.name(), "channels", channels));
                    builder.binding("recipientStrategy", path + "/recipients/" + recipient, "notification.rule.recipient." + type.name(), ValueType.OBJECT, contract, null);
                }
            } else if (code.equals("IAM_AUDIENCE")) {
                for (var field : List.of("userIds", "roleIds", "orgIds")) {
                    var list = config.get(field); if (list == null) continue; if (!list.isArray()) throw invalid();
                    String namespace = "notification.rule.iam." + field;
                    for (int id = 0; id < list.size(); id++) builder.binding("recipientStrategy", path + "/" + field + "/" + id,
                            namespace, ValueType.INTERNAL_ID, CANONICAL.canonicalJson(Map.of("selector", field)), null);
                }
            } else if (code.equals("BIZ_REFERENCE_RECIPIENT")) builder.use("BIZ_LOOKUP", text(config, "lookupKey"));
            else if (!code.equals("TRIGGER_FIELD_RECIPIENT")) builder.extension("RECIPIENT", code, "recipientStrategy", path, config);
        }
        var templates = tree(source.templateBindings());
        for (int index = 0; index < templates.size(); index++) {
            var binding = templates.get(index); var channel = MessageChannel.valueOf(text(binding, "channel"));
            builder.template("/" + index + "/templateCode", channel, text(binding, "templateCode"));
            var routes = binding.get("templateRoutes");
            if (routes != null) for (int route = 0; route < routes.size(); route++) builder.template("/" + index + "/templateRoutes/" + route + "/templateCode", channel, text(routes.get(route), "templateCode"));
            if (binding.hasNonNull("routeStrategy")) {
                var strategy = binding.get("routeStrategy"); String code = text(strategy, "strategyType"); builder.use("TEMPLATE_ROUTE", code);
                var config = strategy.path("configPayload");
                if (Set.of("SMS_REGION", "CONTACT_REGION").contains(code)) { if (!config.isObject() || !config.isEmpty()) throw invalid(); }
                else builder.extension("TEMPLATE_ROUTE", code, "templateBindings", "/" + index + "/routeStrategy/configPayload", config);
            }
        }
        var enrichments = tree(source.contextEnrichments());
        for (int index = 0; index < enrichments.size(); index++) {
            var enrichment = enrichments.get(index); String code = text(enrichment, "enricherType"); builder.use("CONTEXT_ENRICHER", code);
            builder.extension("CONTEXT_ENRICHER", code, "contextEnrichments", "/" + index + "/configPayload", enrichment.path("configPayload"));
        }
        return builder.finish();
    }
    public Content attach(Portable portable, Map<String, ? extends JsonNode> values) {
        validate(portable);
        for (var reference : portable.references()) if (reference.namespace().startsWith("notification.rule.recipient.")) {
            var value = values.get(reference.logicalKey()); var contract = tree(reference.contractJson());
            if (value == null || !value.isObject() || !value.path("recipientType").equals(contract.get("recipientType"))
                    || !JSON.valueToTree(value.has("channels") ? value.get("channels") : defaultChannels(RecipientType.valueOf(text(value, "recipientType"))))
                        .equals(contract.get("channels"))) throw invalid();
        }
        return read(PortableContentReferences.attach(portable.content(), values));
    }
    private static Content normalizeAudienceIdentifiers(Content source) {
        var recipients = tree(source.recipientStrategy());
        if (!recipients.isArray()) throw invalid();
        for (var binding : recipients) {
            if (!binding.path("strategyType").asText().equals("IAM_AUDIENCE")) continue;
            for (var field : List.of("userIds", "roleIds", "orgIds")) {
                var ids = binding.path("configPayload").get(field);
                if (ids == null) continue;
                if (!ids.isArray()) throw invalid();
                for (int index = 0; index < ids.size(); index++) {
                    var value = ids.get(index);
                    if (value.isIntegralNumber()) {
                        if (!value.canConvertToLong() || value.longValue() <= 0) throw invalid();
                        ((tools.jackson.databind.node.ArrayNode) ids).set(index, StringNode.valueOf(Long.toString(value.longValue())));
                    }
                }
            }
        }
        return new Content(source.ruleCode(), source.ruleName(), source.triggerKey(), source.priority(), source.conditionPayload(),
                CANONICAL.canonicalJson(recipients), source.templateBindings(), source.contextEnrichments(), source.throttlePolicy(),
                source.idempotencyPolicy(), source.bizType(), source.bizId(), source.mqBindingCode());
    }
    public Content validate(Portable portable) {
        var values = new LinkedHashMap<String, JsonNode>();
        for (int index = 0; index < portable.references().size(); index++) {
            var reference = portable.references().get(index);
            JsonNode value = StringNode.valueOf(reference.valueType() == ValueType.INTERNAL_ID ? Integer.toString(index + 1) : "REFERENCE_" + reference.logicalKey());
            if (reference.namespace().equals("notification.rule.mq-target")) value = StringNode.valueOf("validation-target");
            if (reference.extension() != null) {
                var use = reference.extension(); var extension = extensions.get(use.category() + ":" + use.code());
                if (extension == null) throw invalid();
                value = extension.validationValue(reference.namespace(), reference.valueType(), reference.contractJson(), value.textValue());
                if (value == null) throw invalid();
            } else if (reference.valueType() == ValueType.OBJECT) {
                var shape = (ObjectNode) tree(reference.contractJson()).deepCopy();
                if (!reference.namespace().startsWith("notification.rule.recipient.")) throw invalid();
                shape.put("recipientId", "REFERENCE_" + reference.logicalKey()); value = shape;
            }
            values.put(reference.logicalKey(), value);
        }
        for (var reference : portable.templates()) values.put(reference.logicalKey(), StringNode.valueOf(reference.sourceCode()));
        var source = read(PortableContentReferences.attach(portable.content(), values));
        if (!export(source).content().equals(portable)) throw invalid();
        return source;
    }
    private final class Builder {
        final ObjectNode root; final List<Slot> slots = new ArrayList<>(); final List<Reference> references = new ArrayList<>();
        final List<TemplateReference> templates = new ArrayList<>(); final List<ExtensionUse> used = new ArrayList<>();
        final Map<String, JsonNode> values = new LinkedHashMap<>(); final Map<String, String> aliases = new LinkedHashMap<>();
        Builder(Content source) { root = JSON.valueToTree(source); }
        void use(String category, String code) { var use = new ExtensionUse(category, code); if (!used.contains(use)) used.add(use); }
        void binding(String field, String pointer, String namespace, ValueType type, String contract, ExtensionUse extension) {
            var value = JSON_FIELDS.contains(field) ? tree(root.get(field).textValue()).at(pointer) : root.get(field).at(pointer);
            if (value.isMissingNode() || value.isNull()) throw invalid();
            String alias = CANONICAL.canonicalJson(List.of(namespace, type, contract, value, extension == null ? "BUILTIN" : extension));
            String key = aliases.get(alias);
            if (key == null) { key = "reference." + references.size(); aliases.put(alias, key); references.add(new Reference(key, namespace, type, contract, extension)); values.put(key, value); }
            slots.add(new Slot(key, field, pointer, Kind.BINDING, type));
        }
        void template(String pointer, MessageChannel channel, String code) {
            var existing = templates.stream().filter(value -> value.channel() == channel && value.sourceCode().equals(code)).findFirst();
            var reference = existing.orElseGet(() -> { var value = new TemplateReference("template." + templates.size(), channel, code); templates.add(value); values.put(value.logicalKey(), StringNode.valueOf(code)); return value; });
            slots.add(new Slot(reference.logicalKey(), "templateBindings", pointer, Kind.DEPENDENCY, ValueType.TEXT));
        }
        void extension(String category, String code, String field, String pointer, JsonNode config) {
            var extension = extensions.get(category + ":" + code);
            if (extension == null) throw new IllegalArgumentException("MESSAGE_RULE_PORTABLE_EXTENSION_REQUIRED");
            if (!config.isObject()) throw invalid();
            Map<String, Object> map = JSON.convertValue(config, new tools.jackson.core.type.TypeReference<>() { });
            for (var reference : extension.references(Map.copyOf(map))) binding(field, pointer + reference.pointer(), reference.namespace(), reference.valueType(), reference.contractJson(), new ExtensionUse(category, code));
        }
        Exported finish() {
            var detached = PortableContentReferences.detach(CANONICAL.canonicalJson(root), JSON_FIELDS, slots);
            return new Exported(new Portable(detached, references, templates, used.stream().sorted(Comparator.comparing(ExtensionUse::category).thenComparing(ExtensionUse::code)).toList()), Map.copyOf(values));
        }
    }
    private static List<String> defaultChannels(RecipientType type) {
        return List.of(switch (type) { case EMAIL_ADDRESS -> "EMAIL"; case PHONE_NUMBER -> "SMS"; case DINGTALK_GROUP -> "DINGTALK"; default -> "INBOX"; });
    }
    private static Content read(String value) {
        try { var content = JSON.readValue(value, Content.class); MessageRulePolicyCodec.validate(content.conditionPayload(), content.throttlePolicy(), content.idempotencyPolicy(), content.bizType(), content.bizId()); return content; }
        catch (tools.jackson.core.JacksonException failure) { throw invalid(); }
    }
    private static JsonNode tree(String value) { try { var result = JSON.readTree(value); if (result == null) throw invalid(); return result; } catch (tools.jackson.core.JacksonException failure) { throw invalid(); } }
    private static String text(JsonNode value, String field) { var node = value.get(field); if (node == null || !node.isTextual() || node.textValue().isBlank()) throw invalid(); return node.textValue(); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("MESSAGE_RULE_PORTABLE_CONTENT_INVALID"); }
}
