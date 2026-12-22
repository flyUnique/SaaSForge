package io.saasforge.ai.application;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.ai.core.AiInvocationPayloadContext;
import io.saasforge.ai.core.AiPayloadDigest;
import io.saasforge.ai.port.AiInvocationPayloadCodec;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

public final class AiInvocationDebugSnapshotFactory {

    private final ObjectMapper objectMapper;
    private final AiInvocationPayloadCodec payloadCodec;

    public AiInvocationDebugSnapshotFactory(ObjectMapper objectMapper, AiInvocationPayloadCodec payloadCodec) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.payloadCodec = Objects.requireNonNull(payloadCodec, "payloadCodec must not be null");
    }

    public String create(AiInvocationPayloadContext context, JsonNode request) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(request, "request must not be null");
        ObjectNode snapshot = objectMapper.createObjectNode();
        copyText(request, snapshot, "modelProfileCode");
        copyText(request, snapshot, "modelName");
        copyNumber(request, snapshot, "temperature");
        copyNumber(request, snapshot, "maxOutputTokens");
        copyNumber(request, snapshot, "timeoutMillis");
        copyText(request, snapshot, "toolChoiceMode");
        fingerprint(snapshot, "requestFingerprint", context, request);
        fingerprint(snapshot, "responseSchemaFingerprint", context, request.path("responseJsonSchema"));

        ArrayNode messages = snapshot.putArray("messages");
        JsonNode sourceMessages = request.path("messages");
        snapshot.put("messageCount", sourceMessages.isArray() ? sourceMessages.size() : 0);
        if (sourceMessages.isArray()) {
            for (int messageIndex = 0; messageIndex < sourceMessages.size(); messageIndex++) {
                JsonNode sourceMessage = sourceMessages.get(messageIndex);
                ObjectNode message = messages.addObject();
                message.put("index", messageIndex);
                copyText(sourceMessage, message, "role");
                ArrayNode parts = message.putArray("contentParts");
                JsonNode sourceParts = sourceMessage.path("contentParts");
                if (sourceParts.isArray()) {
                    for (int partIndex = 0; partIndex < sourceParts.size(); partIndex++) {
                        JsonNode sourcePart = sourceParts.get(partIndex);
                        ObjectNode part = parts.addObject();
                        part.put("index", partIndex);
                        copyText(sourcePart, part, "type");
                        part.put("byteCount", sensitiveByteCount(sourcePart));
                        fingerprint(part, "contentFingerprint", context, sourcePart);
                        copyText(sourcePart, part, "contentType");
                    }
                }
            }
        }

        ArrayNode tools = snapshot.putArray("tools");
        JsonNode sourceTools = request.path("tools");
        snapshot.put("toolCount", sourceTools.isArray() ? sourceTools.size() : 0);
        if (sourceTools.isArray()) {
            for (JsonNode sourceTool : sourceTools) {
                ObjectNode tool = tools.addObject();
                copyText(sourceTool, tool, "code");
                copyNumber(sourceTool, tool, "version");
                fingerprint(tool, "schemaFingerprint", context, sourceTool.path("inputSchema"));
            }
        }
        try {
            return objectMapper.writeValueAsString(snapshot);
        } catch (JacksonException exception) {
            throw new IllegalStateException("AI debug snapshot cannot be serialized", exception);
        }
    }

    private void fingerprint(ObjectNode target, String field, AiInvocationPayloadContext context, JsonNode value) {
        AiPayloadDigest digest = payloadCodec.fingerprint(context, value == null ? objectMapper.nullNode() : value);
        ObjectNode node = target.putObject(field);
        node.put("digest", digest.digest());
    }

    private int sensitiveByteCount(JsonNode part) {
        String value = part.path("text").asText(part.path("url").asText(""));
        return value.getBytes(StandardCharsets.UTF_8).length;
    }

    private static void copyText(JsonNode source, ObjectNode target, String field) {
        if (source.hasNonNull(field) && source.get(field).isTextual()) {
            target.put(field, source.get(field).asText());
        }
    }

    private static void copyNumber(JsonNode source, ObjectNode target, String field) {
        if (source.hasNonNull(field) && source.get(field).isNumber()) {
            target.set(field, source.get(field));
        }
    }
}
