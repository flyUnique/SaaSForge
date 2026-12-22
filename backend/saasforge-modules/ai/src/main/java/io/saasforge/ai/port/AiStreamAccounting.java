package io.saasforge.ai.port;

public record AiStreamAccounting(AiUsageEvidence usage, boolean dispatched) {
    public AiStreamAccounting { java.util.Objects.requireNonNull(usage); }
}
