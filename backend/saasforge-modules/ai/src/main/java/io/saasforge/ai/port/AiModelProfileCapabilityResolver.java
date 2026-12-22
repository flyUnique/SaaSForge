package io.saasforge.ai.port;

public interface AiModelProfileCapabilityResolver {

    AiResolvedModelProfile resolve(Long appId, String modelProfileCode);
}
