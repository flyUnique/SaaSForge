package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.CapabilityRequirement;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.notification.application.release.MessageTemplatePortableContent;
import io.saasforge.notification.application.release.MessageTemplatePortableContent.ReferenceType;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageTemplateDefinition;
import io.saasforge.notification.port.SmsProviderSendMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** One exact contract shared by source extraction, native preparation and capability admission. */
public final class MessageTemplateReleaseContracts {
    private static final PortableArtifactJson JSON = new PortableArtifactJson();
    private MessageTemplateReleaseContracts() { }
    public static String providerKey(ArtifactRef source, MessageChannel channel) {
        return referenceKey(source, "message-provider." + channel.name().toLowerCase(Locale.ROOT));
    }
    public static String referenceKey(ArtifactRef source, String localKey) { return referenceKey(source.key(), source.originDomain(), source.version(), localKey); }
    private static String referenceKey(ArtifactKey key, String origin, String version, String localKey) {
        if (!key.resourceType().equals("MESSAGE_TEMPLATE") || origin == null || origin.isBlank() || version == null || !version.matches("[1-9][0-9]{0,9}"))
            throw new IllegalArgumentException("MESSAGE_TEMPLATE_SOURCE_IDENTITY_INVALID");
        return io.saasforge.metadatarelease.core.ArtifactBindingKeys.logicalKey(key, origin, version, localKey);
    }
    public static String namespace(ReferenceType type) { return "notification.template." + type.name().toLowerCase(Locale.ROOT); }
    public static List<EnvironmentRequirement> requirements(ArtifactKey key, String origin, String version,
            MessageTemplateDefinition definition, MessageTemplatePortableContent.Portable portable) {
        if (!key.resourceCode().equals(definition.templateCode())) throw new IllegalArgumentException("MESSAGE_TEMPLATE_SOURCE_IDENTITY_INVALID");
        var requirements = new ArrayList<EnvironmentRequirement>();
        for (var channel : definition.channels()) {
            var contract = new LinkedHashMap<String, Object>();
            contract.put("schemaVersion", 1); contract.put("channel", channel.name()); contract.put("contentFormat", definition.contentFormat().name());
            contract.put("providerSendMode", channel == MessageChannel.SMS ? sendMode(definition).name() : null);
            contract.put("routingMode", channel == MessageChannel.DINGTALK ? "RUNTIME_GROUP" : null);
            requirements.add(requirement(referenceKey(key, origin, version, "message-provider." + channel.name().toLowerCase(Locale.ROOT)), "MESSAGE_PROVIDER", contract));
        }
        for (var reference : portable.references()) {
            if (!reference.type().attachment() && !definition.channels().contains(reference.type().channel()))
                throw new IllegalArgumentException("MESSAGE_TEMPLATE_REFERENCE_CHANNEL_INVALID");
            if (!reference.type().attachment() && reference.type() != ReferenceType.PROVIDER_ROUTE)
                requirements.add(requirement(referenceKey(key, origin, version, reference.logicalKey()), "BUSINESS_REFERENCE", Map.of("schemaVersion", 1,
                        "namespace", namespace(reference.type()), "schemaDigest", schemaDigest(reference.type(), definition))));
        }
        if (portable.references().stream().anyMatch(reference -> reference.type() == ReferenceType.PROVIDER_ROUTE) && !definition.channels().contains(MessageChannel.SMS))
            throw new IllegalArgumentException("MESSAGE_TEMPLATE_PROVIDER_ROUTE_CHANNEL_INVALID");
        return requirements;
    }
    public static String schemaDigest(ReferenceType type, MessageTemplateDefinition definition) {
        var config = config(definition);
        var parameters = config.path("providerParameterKeys");
        if (!parameters.isMissingNode() && !parameters.isNull() && !parameters.isArray()) throw new IllegalArgumentException("MESSAGE_TEMPLATE_PROVIDER_PARAMETERS_INVALID");
        return JSON.digestValue(Map.of("schemaVersion", 1, "referenceType", type.name(),
                "channels", definition.channels().stream().map(Enum::name).sorted().toList(), "contentFormat", definition.contentFormat().name(),
                "sendMode", sendMode(definition).name(), "providerParameterKeys", parameters.isMissingNode() || parameters.isNull() ? List.of() : parameters,
                "variablesSchema", JSON.canonicalize(definition.variablesSchema())));
    }
    public static SmsProviderSendMode sendMode(MessageTemplateDefinition definition) {
        var mode = config(definition).get("providerSendMode");
        if (mode == null || mode.isNull()) return SmsProviderSendMode.TEMPLATE_CODE;
        if (!mode.isTextual()) throw new IllegalArgumentException("MESSAGE_TEMPLATE_PROVIDER_MODE_INVALID");
        return SmsProviderSendMode.valueOf(mode.textValue());
    }
    public static CapabilityRequirement renderer() {
        return new CapabilityRequirement("MESSAGE_TEMPLATE_RENDERER", "native", "1", JSON.digestValue(Map.of("schemaVersion", 1,
                "formats", Arrays.stream(MessageContentFormat.values()).map(Enum::name).sorted().toList(),
                "staticResources", Arrays.stream(ReferenceType.values()).filter(ReferenceType::attachment).map(ReferenceType::purpose).sorted().toList())));
    }
    private static tools.jackson.databind.JsonNode config(MessageTemplateDefinition definition) {
        try { return JsonContractSupport.strictMapper().readTree(definition.configPayload()); }
        catch (tools.jackson.core.JacksonException failure) { throw new IllegalArgumentException("MESSAGE_TEMPLATE_PROVIDER_CONFIG_INVALID", failure); }
    }
    private static EnvironmentRequirement requirement(String key, String kind, Map<String, Object> contract) {
        String content = JSON.canonicalJson(contract); return new EnvironmentRequirement(key, kind, content, JSON.digest(content));
    }
}
