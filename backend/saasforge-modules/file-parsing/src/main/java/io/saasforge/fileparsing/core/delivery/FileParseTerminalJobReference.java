package io.saasforge.fileparsing.core.delivery;

public record FileParseTerminalJobReference(Long tenantId, Long sourceAppId, Long requestId, Long jobId, long requestVersion) {
    public FileParseTerminalJobReference {
        if (tenantId == null || tenantId < 1 || sourceAppId == null || sourceAppId < 1
                || requestId == null || requestId < 1 || jobId == null || jobId < 1 || requestVersion < 0) {
            throw new IllegalArgumentException("terminal recovery requires persisted scope and version");
        }
    }
}
