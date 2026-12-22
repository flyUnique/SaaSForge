package io.saasforge.agent.adapter.persistence.mybatis.metadata;


import io.saasforge.metadata.MetadataOwner;

import java.util.Objects;

final class AgentMetadataPersistenceSupport {

    private static final int MAX_PAGE_SIZE = 500;

    private AgentMetadataPersistenceSupport() {
    }

    static <T> com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<T> exactOwnerQuery(MetadataOwner owner) {
        var required = requireScope(owner);
        var query = new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<T>().eq("app_id", required.appId());
        if (required.tenantId() == null) query.isNull("tenant_id"); else query.eq("tenant_id", required.tenantId());
        return query;
    }

    static MetadataOwner requireScope(MetadataOwner scope) {
        return io.saasforge.agent.core.scope.AgentMetadataOwners.require(scope);
    }

    static io.saasforge.agent.core.scope.AgentMetadataLookup requireLookup(
            io.saasforge.agent.core.scope.AgentMetadataLookup lookup) {
        return Objects.requireNonNull(lookup, "lookup");
    }

    static Long requirePositive(Long value, String field) {
        if (value == null || value <= 0L) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    static long requireNonNegative(long value, String field) {
        if (value < 0L) {
            throw new IllegalArgumentException(field + " must be non-negative");
        }
        return value;
    }

    static int requireNonNegative(int value, String field) {
        if (value < 0) {
            throw new IllegalArgumentException(field + " must be non-negative");
        }
        return value;
    }

    static int requirePositive(int value, String field) {
        if (value <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }

    static int capLimit(int limit) {
        return Math.min(requirePositive(limit, "limit"), MAX_PAGE_SIZE);
    }

    static <T> java.util.List<T> readBindings(tools.jackson.databind.ObjectMapper mapper, String value, Class<T> type) {
        try {
            return java.util.List.copyOf(mapper.readValue(value, mapper.getTypeFactory().constructCollectionType(java.util.List.class, type)));
        } catch (tools.jackson.core.JacksonException error) {
            throw new IllegalStateException("Invalid native Agent bindings", error);
        }
    }
}
