package io.saasforge.notification.application.release;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.StringNode;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.metadatarelease.core.PortableContentReferences;
import io.saasforge.metadatarelease.core.PortableContentReferences.Kind;
import io.saasforge.metadatarelease.core.PortableContentReferences.Slot;
import io.saasforge.metadatarelease.core.PortableContentReferences.ValueType;
import io.saasforge.notification.application.MessageTemplateDefinitionCodec;
import io.saasforge.notification.application.MessageTemplateDefinitionValidator;
import io.saasforge.notification.application.TemplateVariableSchemaParser;
import io.saasforge.notification.application.email.EmailAttachmentSource;
import io.saasforge.notification.application.email.EmailSignatureMode;
import io.saasforge.notification.application.email.EmailTemplateConfigurationParser;
import io.saasforge.notification.application.email.EmailTemplateStaticResources;
import io.saasforge.notification.domain.MessageTemplateDefinition;
import io.saasforge.notification.domain.MessageChannel;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Complete native content with explicit, checked file and environment-reference slots. */
public final class MessageTemplatePortableContent {
    public enum ReferenceType {
        SIGNATURE_IMAGE, INLINE_IMAGE, ATTACHMENT, PROVIDER_ROUTE, PROVIDER_TEMPLATE, SIGN_NAME,
        GLOBAL_FROM, GLOBAL_REGION, GLOBAL_ENDPOINT, GLOBAL_CHANNEL, GLOBAL_TASK, NAVIGATION_TARGET, NAVIGATION_PATH;

        public boolean attachment() { return this == SIGNATURE_IMAGE || this == INLINE_IMAGE || this == ATTACHMENT; }
        public MessageChannel channel() {
            if (attachment()) throw invalid();
            return this == NAVIGATION_TARGET || this == NAVIGATION_PATH ? MessageChannel.INBOX : MessageChannel.SMS;
        }
        public int maximumLength() { return this == NAVIGATION_PATH ? 2048 : this == PROVIDER_TEMPLATE ? 128 : 256; }
        public String purpose() {
            return switch (this) {
                case SIGNATURE_IMAGE -> EmailTemplateStaticResources.purpose(EmailTemplateStaticResources.SIGNATURE_ROLE);
                case INLINE_IMAGE -> EmailTemplateStaticResources.purpose(EmailTemplateStaticResources.INLINE_IMAGE_ROLE);
                case ATTACHMENT -> EmailTemplateStaticResources.purpose(EmailTemplateStaticResources.ATTACHMENT_ROLE);
                default -> throw invalid();
            };
        }
    }
    public record Reference(String logicalKey, ReferenceType type) {
        public Reference {
            Objects.requireNonNull(type);
            if (logicalKey == null || !logicalKey.matches("[a-z_]+\\.[0-9]{1,4}")) throw invalid();
        }
    }
    public record Portable(PortableContentReferences.Detached content, List<Reference> references) {
        public Portable {
            Objects.requireNonNull(content); references = List.copyOf(references);
            if (references.stream().map(Reference::logicalKey).distinct().count() != references.size()) throw invalid();
        }
    }
    /** Source values are used only by the authorized source extractor, never serialized into the portable payload. */
    public record Exported(Portable content, Map<String, String> sourceValues) {
        public Exported { Objects.requireNonNull(content); sourceValues = Map.copyOf(sourceValues); }
    }
    private static final Set<String> JSON_FIELDS = Set.of("configPayload", "variablesSchema");
    private static final Map<String, ReferenceType> CONFIG_REFERENCES = Map.of(
            "providerRoute", ReferenceType.PROVIDER_ROUTE, "signName", ReferenceType.SIGN_NAME,
            "globalFrom", ReferenceType.GLOBAL_FROM, "globalRegion", ReferenceType.GLOBAL_REGION,
            "globalEndpointOverride", ReferenceType.GLOBAL_ENDPOINT, "globalChannelId", ReferenceType.GLOBAL_CHANNEL,
            "globalTaskId", ReferenceType.GLOBAL_TASK);
    private final MessageTemplateDefinitionCodec nativeCodec = new MessageTemplateDefinitionCodec();
    private final MessageTemplateDefinitionValidator validator = new MessageTemplateDefinitionValidator(
            new TemplateVariableSchemaParser(), new EmailTemplateConfigurationParser());

    public Exported export(MessageTemplateDefinition definition) {
        validator.validate(definition);
        var normalized = nativeCodec.normalize(definition);
        var builder = new References();
        if (normalized.providerTemplateId() != null)
            builder.add(ReferenceType.PROVIDER_TEMPLATE, "providerTemplateId", "", normalized.providerTemplateId());
        JsonNode config = object(normalized.configPayload());
        CONFIG_REFERENCES.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
            var value = config.get(entry.getKey());
            if (value != null && !value.isNull()) builder.add(entry.getValue(), "configPayload", "/" + entry.getKey(), text(value));
        });
        var action = config.path("actionPayload");
        if (action.hasNonNull("target")) builder.add(ReferenceType.NAVIGATION_TARGET, "configPayload", "/actionPayload/target", text(action.get("target")));
        if (action.hasNonNull("path")) builder.add(ReferenceType.NAVIGATION_PATH, "configPayload", "/actionPayload/path", text(action.get("path")));
        var email = config.path("email");
        var parsed = new EmailTemplateConfigurationParser().parse(normalized.configPayload(), normalized.variablesSchema());
        if (parsed.signature().mode() == EmailSignatureMode.TEMPLATE_CUSTOM)
            images(builder, email.path("signature").path("inlineImages"), ReferenceType.SIGNATURE_IMAGE, "/email/signature/inlineImages");
        images(builder, email.path("inlineImages"), ReferenceType.INLINE_IMAGE, "/email/inlineImages");
        var attachments = email.path("attachments");
        for (int index = 0; index < parsed.attachments().size(); index++) {
            if (parsed.attachments().get(index).source() == EmailAttachmentSource.STATIC_FILE)
                builder.add(ReferenceType.ATTACHMENT, "configPayload", "/email/attachments/" + index + "/fileCode", text(attachments.get(index).get("fileCode")));
        }
        var slots = builder.slots.stream().sorted(Comparator.comparing(Slot::field).thenComparing(Slot::pointer)).toList();
        var detached = PortableContentReferences.detach(nativeCodec.snapshot(normalized).canonicalJson(), JSON_FIELDS, slots);
        return new Exported(new Portable(detached, builder.references.values().stream().sorted(Comparator.comparing(Reference::logicalKey)).toList()), builder.values);
    }
    /** Returns a contract-only shape with deterministic reference placeholders; attach supplies all real target values. */
    public MessageTemplateDefinition validate(Portable portable) {
        if (!portable.content().jsonFields().equals(JSON_FIELDS)) throw invalid();
        var placeholders = new LinkedHashMap<String, JsonNode>();
        portable.references().forEach(reference -> placeholders.put(reference.logicalKey(), StringNode.valueOf(
                (reference.type() == ReferenceType.NAVIGATION_PATH ? "/reference/" : "REFERENCE_") + reference.logicalKey())));
        var reconstructed = nativeCodec.content(PortableContentReferences.attach(portable.content(), placeholders));
        if (!export(reconstructed).content().equals(portable)) throw invalid();
        return reconstructed;
    }
    public MessageTemplateDefinition attach(Portable portable, Map<String, String> targetValues) {
        validate(portable);
        var values = new LinkedHashMap<String, JsonNode>();
        targetValues.forEach((key, value) -> values.put(key, StringNode.valueOf(value)));
        var definition = nativeCodec.content(PortableContentReferences.attach(portable.content(), values));
        validator.validate(definition);
        return definition;
    }
    private static void images(References refs, JsonNode images, ReferenceType type, String path) {
        for (int index = 0; index < images.size(); index++) refs.add(type, "configPayload", path + "/" + index + "/fileCode", text(images.get(index).get("fileCode")));
    }
    private static JsonNode object(String value) {
        try {
            var node = JsonContractSupport.strictMapper().readTree(value);
            if (!node.isObject()) throw invalid();
            return node;
        } catch (tools.jackson.core.JacksonException failure) { throw invalid(); }
    }
    private static String text(JsonNode value) {
        if (value == null || !value.isTextual() || value.textValue().isBlank()) throw invalid();
        return value.textValue();
    }
    private static final class References {
        private final List<Slot> slots = new ArrayList<>();
        private final Map<String, Reference> references = new LinkedHashMap<>();
        private final Map<String, String> values = new LinkedHashMap<>();
        private final Map<ReferenceType, Map<String, String>> identities = new java.util.EnumMap<>(ReferenceType.class);
        private void add(ReferenceType type, String field, String pointer, String source) {
            var perType = identities.computeIfAbsent(type, unused -> new LinkedHashMap<>());
            var key = perType.computeIfAbsent(source, unused -> type.name().toLowerCase(Locale.ROOT) + "." + perType.size());
            references.putIfAbsent(key, new Reference(key, type)); values.putIfAbsent(key, source);
            slots.add(new Slot(key, field, pointer, type.attachment() ? Kind.ATTACHMENT : Kind.BINDING, ValueType.TEXT));
        }
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("MESSAGE_TEMPLATE_PORTABLE_REFERENCE_INVALID"); }
}
