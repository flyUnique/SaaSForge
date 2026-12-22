package io.saasforge.app.im.web;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.type.LogicalType;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImMessageKind;
import io.saasforge.im.core.ImRules;

public final class ImRequestCodec {
    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .withCoercionConfig(LogicalType.Textual, config -> config
                    .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
            .build();
    public <T> T read(byte[] raw, Class<T> type) {
        try { return read(json.readTree(raw),type); }
        catch(RuntimeException invalid) { throw new ImException("IM_REQUEST_INVALID"); }
    }
    private void requireStringReferences(JsonNode node) {
        if(node==null) { return; }
        if(node.isObject()) {
            node.properties().iterator().forEachRemaining(field -> {
                if((field.getKey().equals("fileId") || field.getKey().equals("referenceId")) && !field.getValue().isNull()) {
                    ImRules.require(field.getValue().isTextual(),"IM_REQUEST_INVALID");
                }
                requireStringReferences(field.getValue());
            });
        } else if(node.isArray()) { node.forEach(this::requireStringReferences); }
    }
    public <T> T read(JsonNode body, Class<T> type) {
        requireStringReferences(body);
        try { return json.treeToValue(body, type); }
        catch (RuntimeException invalid) { throw new ImException("IM_REQUEST_INVALID"); }
    }
    public ImRequests.Webhook webhook(byte[] raw) {
        try { return read(raw, ImRequests.Webhook.class); }
        catch (RuntimeException invalid) { throw new ImException("IM_REQUEST_INVALID"); }
    }
    public static Long id(String value) {
        long id = cursor(value); ImRules.require(id > 0, "IM_ID_INVALID"); return id;
    }
    public static long cursor(String value) {
        ImRules.require(value != null && value.matches("[0-9]{1,19}"), "IM_CURSOR_INVALID");
        try { return Long.parseLong(value); } catch (NumberFormatException invalid) { throw new ImException("IM_CURSOR_INVALID"); }
    }
    public static ImContent userContent(ImContent content) {
        ImRules.require(content != null && content.parts().stream().allMatch(part -> part.kind() == ImMessageKind.TEXT
                || part.kind() == ImMessageKind.ATTACHMENT), "IM_CONTENT_KIND_DENIED");
        return content;
    }
}
