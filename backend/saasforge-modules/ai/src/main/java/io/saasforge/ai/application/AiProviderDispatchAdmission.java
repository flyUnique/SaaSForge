package io.saasforge.ai.application;

/** Local durable authorization immediately before a new provider dispatch; replay never calls it. */
@FunctionalInterface
public interface AiProviderDispatchAdmission {
    boolean allow(Long invocationId, int attemptNo, boolean streaming);
}
