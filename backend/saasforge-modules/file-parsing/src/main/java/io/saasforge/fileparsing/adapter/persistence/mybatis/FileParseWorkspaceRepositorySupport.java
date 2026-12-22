package io.saasforge.fileparsing.adapter.persistence.mybatis;

import java.util.List;
import java.util.Objects;

final class FileParseWorkspaceRepositorySupport {

    private FileParseWorkspaceRepositorySupport() {
    }

    static Long requireId(Long value, String fieldName) {
        if (value == null || value < 1) {
            throw new IllegalArgumentException(fieldName + " must be positive");
        }
        return value;
    }

    static List<Long> requireRequestIds(List<Long> requestIds) {
        return Objects.requireNonNull(requestIds, "requestIds must not be null").stream()
                .map(id -> requireId(id, "requestId")).distinct().toList();
    }
}
