package io.saasforge.fileparsing.core.flow;

public record FileParseExecutionScope(Long tenantId, Long sourceAppId, Long requestId) {
    public FileParseExecutionScope {
        if (tenantId == null || tenantId < 1 || sourceAppId == null || sourceAppId < 1
                || requestId == null || requestId < 1) {
            throw new IllegalArgumentException("execution scope requires positive tenant, App and request IDs");
        }
    }
}
