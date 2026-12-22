package io.saasforge.fileparsing.application.query;

import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Objects;

public record FileParseRequestPageQuery(
        SecurityContext context,
        String profileCode,
        String keyword,
        String bizId,
        List<FileParseRequestStatus> statuses,
        int pageNo,
        int pageSize
) {

    public FileParseRequestPageQuery(
            SecurityContext context,
            String profileCode,
            String keyword,
            int pageNo,
            int pageSize
    ) {
        this(context, profileCode, keyword, null, List.of(), pageNo, pageSize);
    }

    public FileParseRequestPageQuery(
            SecurityContext context,
            String profileCode,
            String keyword,
            List<FileParseRequestStatus> statuses,
            int pageNo,
            int pageSize
    ) {
        this(context, profileCode, keyword, null, statuses, pageNo, pageSize);
    }

    public FileParseRequestPageQuery {
        context = Objects.requireNonNull(context, "context must not be null");
        profileCode = requireText(profileCode, "profileCode");
        bizId = optionalText(bizId);
        statuses = statuses == null ? List.of() : List.copyOf(statuses);
        if (pageNo < 1) {
            throw new IllegalArgumentException("pageNo must be greater than or equal to 1");
        }
        if (pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("pageSize must be between 1 and 100");
        }
        keyword = keyword == null || keyword.isBlank() ? null : keyword.trim();
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }

    private static String optionalText(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
