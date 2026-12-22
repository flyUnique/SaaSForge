package io.saasforge.fileparsing.core.business;

/** Current requester authorization and its actual HTTP or asynchronous execution source. */
public record FileParseBusinessContext(
        Long appId,
        Long tenantId,
        Long principalId,
        String sessionId,
        String traceId,
        String executionReference
) {
    public FileParseBusinessContext(Long appId, Long tenantId, Long principalId, String sessionId, String traceId) {
        this(appId, tenantId, principalId, sessionId, traceId, null);
    }

    public static FileParseBusinessContext forExecution(Long appId, Long tenantId, Long principalId,
            String traceId, String executionReference) {
        return new FileParseBusinessContext(appId, tenantId, principalId, null, traceId, executionReference);
    }

    public FileParseBusinessContext {
        if (appId == null || appId <= 0 || tenantId == null || tenantId <= 0 || principalId == null || principalId <= 0) {
            throw new IllegalArgumentException("business context requires registered requester and positive App/tenant");
        }
        boolean session = sessionId != null && !sessionId.isBlank();
        boolean execution = executionReference != null && (executionReference.matches("[A-Za-z0-9][A-Za-z0-9:._-]{0,199}")
                || executionReference.matches("async-job:[1-9][0-9]{0,18}/attempt:[1-9][0-9]{0,9}"));
        if (session == execution || (!session && sessionId != null) || (!execution && executionReference != null)) {
            throw new IllegalArgumentException("business context requires one real session or explicit execution reference");
        }
    }
}
