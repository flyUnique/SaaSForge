package io.saasforge.metadatarelease.core.model;

public record ValidationIssue(
        String code,
        String resourceKey,
        String fieldPath
) {
    public ValidationIssue {
        code = ReleaseModelRules.required(code, "code");
        resourceKey = ReleaseModelRules.required(resourceKey, "resourceKey");
        fieldPath = ReleaseModelRules.required(fieldPath, "fieldPath");
    }
}
