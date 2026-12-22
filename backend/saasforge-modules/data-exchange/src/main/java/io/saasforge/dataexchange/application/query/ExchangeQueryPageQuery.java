package io.saasforge.dataexchange.application.query;

import java.util.Objects;

public record ExchangeQueryPageQuery(
        Long appId,
        Long tenantId,
        String keyword,
        Boolean enabled,
        int pageNo,
        int pageSize,
        boolean includeUnpublished
) {

    public ExchangeQueryPageQuery(Long appId, Long tenantId, String keyword, Boolean enabled, int pageNo, int pageSize) {
        this(appId, tenantId, keyword, enabled, pageNo, pageSize, false);
    }

    public ExchangeQueryPageQuery {
        Objects.requireNonNull(appId, "appId");
        if (appId <= 0) {
            throw new IllegalArgumentException("appId must be positive");
        }
        Objects.requireNonNull(tenantId, "tenantId");
        if (tenantId <= 0) {
            throw new IllegalArgumentException("tenantId must be positive");
        }
        keyword = normalizeKeyword(keyword);
        if (pageNo <= 0) {
            throw new IllegalArgumentException("pageNo must be positive");
        }
        if (pageSize <= 0 || pageSize > 100) {
            throw new IllegalArgumentException("pageSize must be between 1 and 100");
        }
    }

    public long offset() {
        return Math.multiplyExact((long) pageNo - 1L, pageSize);
    }

    private static String normalizeKeyword(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
