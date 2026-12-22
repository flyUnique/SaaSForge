package io.saasforge.ai.adapter.provider;

import io.saasforge.ai.port.AiUsageEvidence;

/** Carries only safe accounting facts; never retain the unvalidated provider body in exceptions. */
public final class AiStreamFailure extends ProviderException {
    private final AiUsageEvidence usage;
    public AiStreamFailure(String code, AiUsageEvidence usage) {
        super(code, "AI provider stream did not produce an accepted result", false);
        this.usage = java.util.Objects.requireNonNull(usage);
    }
    public AiUsageEvidence usage() { return usage; }
}
