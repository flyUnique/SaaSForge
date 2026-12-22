package io.saasforge.agent.core.definition;

import io.saasforge.agent.core.support.AgentContracts;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

public record AgentConversationExperience(
        Long avatarFileId,
        String prologue,
        List<String> suggestedQuestions,
        boolean suggestReplies
) {
    private static final int MAX_PROLOGUE_BYTES = 4_096;
    private static final int MAX_SUGGESTED_QUESTIONS = 8;
    private static final int MAX_SUGGESTED_QUESTION_BYTES = 500;

    public AgentConversationExperience {
        if (avatarFileId != null) {
            avatarFileId = AgentContracts.requirePositiveId(avatarFileId, "avatarFileId");
        }
        prologue = prologue == null ? "" : prologue;
        requireMaxBytes(prologue, MAX_PROLOGUE_BYTES, "prologue");
        Objects.requireNonNull(suggestedQuestions, "suggestedQuestions must not be null");
        if (suggestedQuestions.size() > MAX_SUGGESTED_QUESTIONS) {
            throw new IllegalArgumentException("suggestedQuestions must contain at most " + MAX_SUGGESTED_QUESTIONS + " items");
        }
        suggestedQuestions = suggestedQuestions.stream()
                .map(question -> AgentContracts.requireNonBlank(question, "suggestedQuestion"))
                .peek(question -> requireMaxBytes(question, MAX_SUGGESTED_QUESTION_BYTES, "suggestedQuestion"))
                .toList();
    }

    public static AgentConversationExperience empty() {
        return new AgentConversationExperience(null, "", List.of(), false);
    }

    private static void requireMaxBytes(String value, int maxBytes, String field) {
        if (value.getBytes(StandardCharsets.UTF_8).length > maxBytes) {
            throw new IllegalArgumentException(field + " is too long");
        }
    }
}
