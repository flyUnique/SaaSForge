package io.saasforge.agent.application.studio;

import io.saasforge.agent.core.definition.AgentDraftContent;

import java.util.Objects;

public final class AgentDraftCommands {

    private AgentDraftCommands() {
    }

    public record SaveDraft(
            long expectedVersionNo,
            String mutationId,
            AgentDraftContent content,
            Long authorizedAvatarFileId,
            boolean clearAvatar
    ) {
        public SaveDraft(long expectedVersionNo, String mutationId, AgentDraftContent content) {
            this(
                    expectedVersionNo,
                    mutationId,
                    content,
                    content == null ? null : content.conversationExperience().avatarFileId(),
                    false
            );
        }

        public SaveDraft {
            if (expectedVersionNo < 0L) {
                throw new IllegalArgumentException("expectedVersionNo must be non-negative");
            }
            mutationId = requireText(mutationId, "mutationId");
            content = Objects.requireNonNull(content, "content must not be null");
            if (authorizedAvatarFileId != null && authorizedAvatarFileId <= 0L) {
                throw new IllegalArgumentException("authorizedAvatarFileId must be positive");
            }
            if (authorizedAvatarFileId != null && clearAvatar) {
                throw new IllegalArgumentException("avatar cannot be replaced and cleared together");
            }
        }
    }

    public record ResetDraft(long expectedVersionNo, Long releaseId, String mutationId) {
        public ResetDraft {
            if (expectedVersionNo < 0L) {
                throw new IllegalArgumentException("expectedVersionNo must be non-negative");
            }
            if (releaseId == null || releaseId <= 0L) {
                throw new IllegalArgumentException("releaseId must be positive");
            }
            mutationId = requireText(mutationId, "mutationId");
        }
    }

    private static String requireText(String value, String field) {
        String normalized = Objects.requireNonNull(value, field + " must not be null").trim();
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return normalized;
    }
}
