package io.saasforge.metadatarelease.port;

import tools.jackson.databind.JsonNode;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;

/** Opt-in local native reference projection. Implementations reauthorize current DB/config facts and perform no external IO. */
public interface NativeBusinessReferenceBindingProvider extends BusinessReferenceBindingProvider {
    JsonNode nativeValue(BindingScope scope, EnvironmentRequirement requirement, String targetKey, String nativeContractJson);
}
