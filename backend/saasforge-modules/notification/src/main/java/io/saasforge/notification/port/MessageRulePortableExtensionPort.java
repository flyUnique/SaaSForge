package io.saasforge.notification.port;

import io.saasforge.metadatarelease.core.PortableContentReferences.ValueType;
import java.util.List;
import java.util.Map;

/** A native extension explicitly declares every environment reference in its configuration. */
public interface MessageRulePortableExtensionPort {
    String category();
    String code();
    String contractVersion();
    String contractDigest();
    List<Reference> references(Map<String, Object> configuration);

    /** Pure structural validation values; object shapes are supplied by their owning extension, never copied from source identities. */
    default tools.jackson.databind.JsonNode validationValue(String namespace, ValueType type, String contractJson, String placeholder) {
        if (type == ValueType.OBJECT) throw new IllegalArgumentException("MESSAGE_RULE_PORTABLE_OBJECT_VALIDATION_REQUIRED");
        return tools.jackson.databind.node.StringNode.valueOf(placeholder);
    }

    record Reference(String pointer, String namespace, ValueType valueType, String contractJson) { }
}
