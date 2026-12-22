package io.saasforge.ai.port;

import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

public record AiMessage(
        AiMessageRole role,
        List<AiContentPart> contentParts,
        String toolCallId,
        String toolName
) {

    public AiMessage(AiMessageRole role, List<AiContentPart> contentParts) {
        this(role, contentParts, null, null);
    }

    public AiMessage {
        role = Objects.requireNonNull(role, "role must not be null");
        contentParts = immutableContentParts(contentParts);
        toolCallId = normalizeText(toolCallId);
        toolName = normalizeText(toolName);
        if (role == AiMessageRole.TOOL) {
            if (toolCallId == null) {
                throw new IllegalArgumentException("toolCallId must not be blank for TOOL messages");
            }
            if (toolName == null) {
                throw new IllegalArgumentException("toolName must not be blank for TOOL messages");
            }
        } else if (toolCallId != null || toolName != null) {
            throw new IllegalArgumentException("tool metadata is only allowed for TOOL messages");
        }
    }

    public static AiMessage systemText(String text) {
        return new AiMessage(AiMessageRole.SYSTEM, List.of(AiContentPart.text(text)));
    }

    public static AiMessage userText(String text) {
        return new AiMessage(AiMessageRole.USER, List.of(AiContentPart.text(text)));
    }

    public static AiMessage toolResult(String toolCallId, String toolName, JsonNode content) {
        JsonNode copiedContent = Objects.requireNonNull(content, "content must not be null").deepCopy();
        return new AiMessage(
                AiMessageRole.TOOL,
                List.of(AiContentPart.text(copiedContent.toString())),
                toolCallId,
                toolName
        );
    }

    public boolean textOnly() {
        return contentParts.stream().allMatch(part -> part.type() == AiContentPartType.TEXT);
    }

    public String textContent() {
        return contentParts.stream()
                .filter(part -> part.type() == AiContentPartType.TEXT)
                .map(AiContentPart::text)
                .collect(Collectors.joining("\n"));
    }

    private static List<AiContentPart> immutableContentParts(List<AiContentPart> contentParts) {
        Objects.requireNonNull(contentParts, "contentParts must not be null");
        if (contentParts.isEmpty()) {
            throw new IllegalArgumentException("contentParts must not be empty");
        }
        contentParts.forEach(part -> Objects.requireNonNull(part, "content part must not be null"));
        return List.copyOf(contentParts);
    }

    private static String normalizeText(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
