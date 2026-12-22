package io.saasforge.agent.application.studio;

import io.saasforge.agent.core.definition.AgentDraftContent;

import java.time.Instant;
import java.util.List;

public final class AgentDraftViews {

    private AgentDraftViews() {
    }

    public record DraftView(
            Long draftId,
            Long definitionId,
            String scope,
            boolean persisted,
            Long baseReleaseId,
            AgentDraftContent content,
            Long materializedReleaseId,
            Long materializedDraftVersionNo,
            String materializedContentHash,
            long versionNo,
            Instant updatedAt
    ) {
    }

    public record ValidationIssue(String section, String path, String code, String message) {
    }

    public record ValidationResult(boolean valid, List<ValidationIssue> issues) {
        public ValidationResult {
            issues = List.copyOf(issues);
        }
    }
}
