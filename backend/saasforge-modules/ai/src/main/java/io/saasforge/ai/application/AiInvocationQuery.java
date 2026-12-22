package io.saasforge.ai.application;

import io.saasforge.ai.port.AiInvocationSearchCriteria;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record AiInvocationQuery(SecurityContext context, int pageNo, int pageSize, AiInvocationSearchCriteria criteria) {

    public AiInvocationQuery(SecurityContext context, int pageNo, int pageSize) {
        this(context, pageNo, pageSize, AiInvocationSearchCriteria.emptyCriteria());
    }

    public AiInvocationQuery {
        Objects.requireNonNull(context, "context must not be null");
        criteria = criteria == null ? AiInvocationSearchCriteria.emptyCriteria() : criteria;
        if (pageNo < 1 || pageSize < 1) {
            throw new IllegalArgumentException("pageNo and pageSize must be positive");
        }
    }

    public int offset() {
        return Math.multiplyExact(pageNo - 1, pageSize);
    }
}
