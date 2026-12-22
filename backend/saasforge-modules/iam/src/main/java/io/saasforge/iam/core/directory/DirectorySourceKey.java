package io.saasforge.iam.core.directory;

import java.util.Objects;

public record DirectorySourceKey(String sourceCode, String enterpriseNamespace) {
    public DirectorySourceKey {
        Objects.requireNonNull(sourceCode, "sourceCode");
        Objects.requireNonNull(enterpriseNamespace, "enterpriseNamespace");
        if (!sourceCode.matches("[a-z][a-z0-9-]{0,63}") || enterpriseNamespace.isBlank()
                || enterpriseNamespace.length() > 128 || !enterpriseNamespace.equals(enterpriseNamespace.trim())
                || enterpriseNamespace.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Directory source coordinate is invalid");
        }
    }
}
