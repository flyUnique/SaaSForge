package io.saasforge.iam.core.directory;

import java.util.Objects;
import java.util.Set;

public record DirectorySourceDefinition(DirectorySourceKey key, String displayName,
        Set<String> managementAppCodes, int pageSize) {
    public DirectorySourceDefinition {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(displayName, "displayName");
        managementAppCodes = Set.copyOf(managementAppCodes);
        if (displayName.isBlank() || displayName.length() > 100 || managementAppCodes.isEmpty()
                || managementAppCodes.stream().anyMatch(code -> code == null || code.isBlank())
                || pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("Directory source definition is incomplete");
        }
    }
}
