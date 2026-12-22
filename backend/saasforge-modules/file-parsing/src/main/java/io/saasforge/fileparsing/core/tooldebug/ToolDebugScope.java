package io.saasforge.fileparsing.core.tooldebug;

/** The requester is part of the technical owner identity, never a client supplied actor. */
public record ToolDebugScope(Long tenantId, Long sourceAppId, Long requestedBy) {
    public ToolDebugScope {
        if (tenantId == null || tenantId < 1 || sourceAppId == null || sourceAppId < 1 || requestedBy == null || requestedBy < 1)
            throw new IllegalArgumentException("TOOL_DEBUG_TRUSTED_SCOPE_REQUIRED");
    }
}
