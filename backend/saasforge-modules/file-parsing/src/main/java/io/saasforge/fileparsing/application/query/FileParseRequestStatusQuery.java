package io.saasforge.fileparsing.application.query;

import io.saasforge.security.SecurityContext;
import java.util.List;
import java.util.Objects;

public record FileParseRequestStatusQuery(SecurityContext context, String profileCode, String bizId, List<Long> requestIds) {
    public FileParseRequestStatusQuery {
        Objects.requireNonNull(context, "context must not be null");
        if (profileCode == null || profileCode.isBlank()) throw new IllegalArgumentException("profileCode must not be blank");
        profileCode = profileCode.trim();
        bizId = bizId == null || bizId.isBlank() ? null : bizId.trim();
        if (requestIds == null || requestIds.isEmpty() || requestIds.size() > 100
                || requestIds.stream().anyMatch(id -> id == null || id < 1)) {
            throw new IllegalArgumentException("requestIds must contain 1 to 100 positive IDs");
        }
        requestIds = requestIds.stream().distinct().toList();
    }
}
