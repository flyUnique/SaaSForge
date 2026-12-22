package io.saasforge.ai.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class AiModelCatalogException extends ApplicationException {
    public AiModelCatalogException(ErrorType type, String code, String message) { super(type, code, message); }
    public static AiModelCatalogException denied() {
        return new AiModelCatalogException(ErrorType.FORBIDDEN, "AI_MODEL_ACCESS_DENIED", "AI model management permission required");
    }
    public static AiModelCatalogException conflict() {
        return new AiModelCatalogException(ErrorType.CONFLICT, "AI_MODEL_VERSION_CONFLICT", "AI model was modified concurrently");
    }
    public static AiModelCatalogException notFound() {
        return new AiModelCatalogException(ErrorType.NOT_FOUND, "AI_MODEL_NOT_FOUND", "App model was not found");
    }

    public static AiModelCatalogException gatewayUnavailable() {
        return new AiModelCatalogException(ErrorType.BUSINESS, "AI_MODEL_GATEWAY_UNAVAILABLE", "Model gateway catalog is unavailable");
    }
}
