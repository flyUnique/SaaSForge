package io.saasforge.ai.adapter.provider.managedfunction;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.adapter.provider.ProviderException;
import io.saasforge.ai.port.AiContentPart;
import io.saasforge.ai.port.AiMessage;
import io.saasforge.ai.port.AiMessageRole;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiStopReason;
import io.saasforge.ai.port.AiToolChoiceMode;
import io.saasforge.ai.port.AiToolIntent;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

public final class AiChatCompletionPayload {

    private static final ObjectMapper PAYLOAD_OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    private AiChatCompletionPayload() {
    }

    public static Map<String, Object> toInput(AiModelRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        rejectUnsupportedNativeTooling(request);
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("modelProfileCode", request.modelProfileCode());
        input.put("model", request.modelName());
        input.put("temperature", request.temperature());
        input.put("maxTokens", request.maxOutputTokens());
        input.put("timeoutMillis", request.timeout().toMillis());
        List<Map<String, Object>> messages = new ArrayList<>();
        request.messages().forEach(message -> messages.add(messageToMap(message)));
        input.put("messages", List.copyOf(messages));
        if (request.responseSchema() != null) {
            input.put("responseSchema", PAYLOAD_OBJECT_MAPPER.convertValue(request.responseSchema(), Object.class));
        }
        return Map.copyOf(input);
    }

    public static AiModelRequest toRequest(Map<String, Object> input) {
        Objects.requireNonNull(input, "input must not be null");
        String modelProfileCode = text(input.get("modelProfileCode"), "structured-default");
        String model = requireText(input.get("model"), "model");
        double temperature = number(input.get("temperature"), 0D).doubleValue();
        int maxTokens = number(input.get("maxTokens"), 1).intValue();
        long timeoutMillis = number(input.get("timeoutMillis"), 60_000L).longValue();
        if (!(input.get("messages") instanceof List<?> rawMessages) || rawMessages.isEmpty()) {
            throw new IllegalArgumentException("messages must not be empty");
        }
        List<AiMessage> messages = new ArrayList<>();
        for (Object rawMessage : rawMessages) {
            messages.add(mapToMessage(rawMessage));
        }
        JsonNode responseSchema = responseSchema(input.get("responseSchema"));
        return new AiModelRequest(
                modelProfileCode,
                model,
                messages,
                temperature,
                maxTokens,
                Duration.ofMillis(timeoutMillis),
                responseSchema,
                List.of(),
                AiToolChoiceMode.NONE,
                null
        );
    }

    public static Map<String, Object> toOutput(AiModelResponse response, ObjectMapper objectMapper) {
        Objects.requireNonNull(response, "response must not be null");
        Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("content", objectMapper.convertValue(response.output(), Map.class));
        output.put("providerRequestId", response.providerRequestId());
        output.put("promptTokens", response.promptTokens());
        output.put("completionTokens", response.completionTokens());
        output.put("stopReason", response.stopReason().name());
        output.put("toolIntents", response.toolIntents().stream()
                .map(intent -> toolIntentToMap(intent, objectMapper))
                .toList());
        return output;
    }

    public static AiModelResponse toResponse(Map<String, Object> output, ObjectMapper objectMapper) {
        Objects.requireNonNull(output, "output must not be null");
        Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        Object content = output.get("content");
        JsonNode node = contentNode(content, objectMapper);
        if (node == null || !node.isObject()) {
            throw new ProviderException("AI_PROVIDER_PROTOCOL_ERROR", "AI provider response is invalid", false);
        }
        Object providerRequestId = output.get("providerRequestId");
        return new AiModelResponse(
                providerRequestId instanceof String text ? text : null,
                node,
                number(output.get("promptTokens"), 0).intValue(),
                number(output.get("completionTokens"), 0).intValue(),
                stopReason(output.get("stopReason")),
                toolIntents(output.get("toolIntents"), objectMapper)
        );
    }

    private static JsonNode contentNode(Object content, ObjectMapper objectMapper) {
        if (content instanceof Map<?, ?>) {
            return objectMapper.valueToTree(content);
        }
        if (content instanceof String text && !text.isBlank()) {
            try {
                return objectMapper.readTree(text);
            } catch (JacksonException ex) {
                throw new ProviderException("AI_PROVIDER_PROTOCOL_ERROR", "AI provider response is invalid", false, ex);
            }
        }
        throw new ProviderException("AI_PROVIDER_PROTOCOL_ERROR", "AI provider response is invalid", false);
    }

    private static Map<String, Object> messageToMap(AiMessage message) {
        if (message.role() == AiMessageRole.TOOL) {
            throw unsupportedNativeTooling();
        }
        Map<String, Object> mapped = new LinkedHashMap<>();
        mapped.put("role", message.role().name().toLowerCase(Locale.ROOT));
        if (message.textOnly()) {
            mapped.put("content", message.textContent());
            return mapped;
        }
        List<Map<String, Object>> parts = new ArrayList<>();
        message.contentParts().forEach(part -> parts.add(contentPartToMap(part)));
        mapped.put("content", List.copyOf(parts));
        return mapped;
    }

    private static Map<String, Object> contentPartToMap(AiContentPart part) {
        Map<String, Object> mapped = new LinkedHashMap<>();
        switch (part.type()) {
            case TEXT -> {
                mapped.put("type", "text");
                mapped.put("text", part.text());
            }
            case IMAGE_URL -> {
                mapped.put("type", "image_url");
                mapped.put("image_url", Map.of("url", part.url().toString()));
            }
            case FILE_URL -> {
                mapped.put("type", "file");
                Map<String, Object> file = new LinkedHashMap<>();
                file.put("file_url", part.url().toString());
                file.put("filename", part.filename());
                file.put("content_type", part.contentType());
                mapped.put("file", file);
            }
        }
        return mapped;
    }

    private static AiMessage mapToMessage(Object rawMessage) {
        if (!(rawMessage instanceof Map<?, ?> message)) {
            throw new IllegalArgumentException("message must be an object");
        }
        AiMessageRole role = AiMessageRole.valueOf(requireText(message.get("role"), "role").toUpperCase(Locale.ROOT));
        String toolCallId = nullableText(message.get("toolCallId"));
        String toolName = nullableText(message.get("toolName"));
        Object content = message.get("content");
        if (content instanceof String text) {
            return new AiMessage(role, List.of(AiContentPart.text(text)), toolCallId, toolName);
        }
        if (content instanceof List<?> parts) {
            List<AiContentPart> contentParts = new ArrayList<>();
            for (Object part : parts) {
                contentParts.add(mapToContentPart(part));
            }
            return new AiMessage(role, contentParts, toolCallId, toolName);
        }
        throw new IllegalArgumentException("message content is invalid");
    }

    private static AiContentPart mapToContentPart(Object rawPart) {
        if (!(rawPart instanceof Map<?, ?> part)) {
            throw new IllegalArgumentException("content part must be an object");
        }
        String type = requireText(part.get("type"), "type");
        return switch (type) {
            case "text" -> AiContentPart.text(requireText(part.get("text"), "text"));
            case "image_url" -> {
                if (!(part.get("image_url") instanceof Map<?, ?> image) || image.get("url") == null) {
                    throw new IllegalArgumentException("image_url is invalid");
                }
                yield AiContentPart.imageUrl(URI.create(String.valueOf(image.get("url"))));
            }
            case "file" -> {
                if (!(part.get("file") instanceof Map<?, ?> file)) {
                    throw new IllegalArgumentException("file is invalid");
                }
                yield AiContentPart.fileUrl(
                        URI.create(requireText(file.get("file_url"), "file_url")),
                        requireText(file.get("filename"), "filename"),
                        requireText(file.get("content_type"), "content_type")
                );
            }
            default -> throw new IllegalArgumentException("unsupported content part type: " + type);
        };
    }

    private static String requireText(Object value, String fieldName) {
        if (!(value instanceof String text) || text.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return text.trim();
    }

    private static String text(Object value, String defaultValue) {
        if (value instanceof String text && !text.isBlank()) {
            return text.trim();
        }
        return defaultValue;
    }

    private static String nullableText(Object value) {
        if (value instanceof String text && !text.isBlank()) {
            return text.trim();
        }
        return null;
    }

    private static Number number(Object value, Number defaultValue) {
        if (value instanceof Number number) {
            return number;
        }
        return defaultValue;
    }

    private static JsonNode responseSchema(Object value) {
        if (value == null) {
            return null;
        }
        JsonNode node = value instanceof JsonNode jsonNode
                ? jsonNode
                : PAYLOAD_OBJECT_MAPPER.valueToTree(value);
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("responseSchema must be an object");
        }
        return node.deepCopy();
    }

    private static AiStopReason stopReason(Object value) {
        if (value instanceof String text && !text.isBlank()) {
            return AiStopReason.valueOf(text.trim());
        }
        return AiStopReason.COMPLETED;
    }

    private static List<AiToolIntent> toolIntents(Object value, ObjectMapper objectMapper) {
        if (!(value instanceof List<?> rawIntents) || rawIntents.isEmpty()) {
            return List.of();
        }
        List<AiToolIntent> intents = new ArrayList<>();
        for (Object rawIntent : rawIntents) {
            if (!(rawIntent instanceof Map<?, ?> intent)) {
                throw new ProviderException("AI_PROVIDER_PROTOCOL_ERROR", "AI provider response is invalid", false);
            }
            String code = requireText(intent.get("code"), "code");
            int version = number(intent.get("version"), 1).intValue();
            intents.add(new AiToolIntent(code, version, objectMapper.valueToTree(intent.get("arguments"))));
        }
        return intents;
    }

    private static Map<String, Object> toolIntentToMap(AiToolIntent intent, ObjectMapper objectMapper) {
        Map<String, Object> mapped = new LinkedHashMap<>();
        mapped.put("code", intent.code());
        mapped.put("version", intent.version());
        mapped.put("arguments", objectMapper.convertValue(intent.arguments(), Map.class));
        return Map.copyOf(mapped);
    }

    private static void rejectUnsupportedNativeTooling(AiModelRequest request) {
        if (request.requiresNativeToolCalling()) {
            throw unsupportedNativeTooling();
        }
    }

    private static ProviderException unsupportedNativeTooling() {
        return new ProviderException(
                "AI_PROVIDER_CAPABILITY_UNSUPPORTED",
                "AI provider does not support native tool calling",
                false
        );
    }
}
