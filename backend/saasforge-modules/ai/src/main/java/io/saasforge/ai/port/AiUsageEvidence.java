package io.saasforge.ai.port;

/** Measured aggregate tokens, or explicitly unknown. Reservations are never token measurements. */
public record AiUsageEvidence(Integer promptTokens, Integer completionTokens) {
    public AiUsageEvidence {
        if ((promptTokens == null) != (completionTokens == null)
                || promptTokens != null && (promptTokens < 0 || completionTokens < 0)) {
            throw new IllegalArgumentException("invalid aggregate usage evidence");
        }
    }
    public static AiUsageEvidence unknown() { return new AiUsageEvidence(null, null); }
    public boolean known() { return promptTokens != null; }
}
