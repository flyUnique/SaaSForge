package io.saasforge.todo.port;

import io.saasforge.security.TenantContext;

/** Resolves authoritative tenant metadata for an already validated event tenant identity. */
@FunctionalInterface
public interface TodoEventTenantContextResolver {
    TenantContext resolve(Long tenantId);
}
