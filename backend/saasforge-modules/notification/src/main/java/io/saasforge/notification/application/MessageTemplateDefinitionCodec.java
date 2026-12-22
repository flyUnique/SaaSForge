package io.saasforge.notification.application;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.metadatachange.core.MetadataSnapshot;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.notification.domain.MessageTemplateDefinition;
import java.util.Set;

/** Shared canonical full-content identity; nested JSON does not depend on PostgreSQL formatting. */
public final class MessageTemplateDefinitionCodec {
    private final MetadataSnapshotCodec codec = new MetadataSnapshotCodec(MetadataSnapshotCodec.MAXIMUM_PROJECTION_BYTES);
    private final ObjectMapper mapper = io.saasforge.common.json.JsonContractSupport.strictMapper();
    private static final Set<String> FIELDS = Set.of("templateCode", "templateName", "channels", "messageType", "contentFormat", "languageTag",
            "subjectTemplate", "bodyTemplate", "providerTemplateId", "variablesSchema", "configPayload");
    public MessageTemplateDefinition normalize(MessageTemplateDefinition value) {
        return new MessageTemplateDefinition(value.templateCode(), value.templateName(), value.channels(), value.messageType(), value.contentFormat(),
                value.languageTag(), value.subjectTemplate(), value.bodyTemplate(), value.providerTemplateId(),
                codec.jsonValue(value.variablesSchema()).toString(), codec.jsonValue(value.configPayload()).toString());
    }
    public MetadataSnapshot snapshot(MessageTemplateDefinition value) { return codec.encode(1, mapper.valueToTree(normalize(value)).toString(), FIELDS); }
    public MessageTemplateDefinition content(String json) {
        var snapshot = codec.encode(1, json, FIELDS);
        try {
            var tree = mapper.readTree(snapshot.canonicalJson());
            if (tree.size() != FIELDS.size()) throw new IllegalArgumentException("Incomplete template content");
            return normalize(mapper.treeToValue(tree, MessageTemplateDefinition.class));
        } catch (tools.jackson.core.JacksonException failure) { throw new IllegalArgumentException("Invalid template content", failure); }
    }
}
