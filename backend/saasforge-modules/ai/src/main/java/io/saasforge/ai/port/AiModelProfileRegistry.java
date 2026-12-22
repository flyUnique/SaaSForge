package io.saasforge.ai.port;

import io.saasforge.ai.core.AiModelProfile;

import java.util.List;

public interface AiModelProfileRegistry {

    AiModelProfile resolve(Long appId, String code);

    List<AiModelProfile> listAvailable(Long appId);
}
