package io.saasforge.ai.application;

/** Called only for an owned invocation. Content is schema-declared provisional FINAL text, never planner JSON. */
public interface AiGovernedStream {
    void claimed(Long invocationId, int attemptNo);
    void text(Long invocationId, int attemptNo, long sequence, String text);
    default void usage(Long invocationId, int attemptNo, io.saasforge.ai.port.AiUsageEvidence usage) { }
    boolean cancelled();
    void finished(Long invocationId, int attemptNo, boolean validated);
}
