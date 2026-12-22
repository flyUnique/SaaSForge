package io.saasforge.ai.port;

import java.util.Set;

public interface AiModelProvider {

    String providerCode();

    default boolean requiresHttpCredentialProof() { return false; }

    Set<AiProviderCapability> capabilities();

    AiModelResponse generate(AiModelRequest request);

    /** A custom provider remains unavailable to exact native execution until its owner supplies real binding metadata. */
    default java.util.Optional<AiNativeProviderBinding> nativeBinding() { return java.util.Optional.empty(); }

    default AiModelResponse stream(AiModelRequest request, AiModelStreamListener listener,
            java.util.function.BooleanSupplier cancelled) {
        AiModelResponse response = stream(request, listener::content, cancelled);
        listener.usage(new AiUsageEvidence(response.promptTokens(), response.completionTokens()));
        return response;
    }

    /** Optional provider stream. The default makes one final call and emits no synthetic deltas. */
    default AiModelResponse stream(AiModelRequest request, java.util.function.Consumer<String> contentDelta,
            java.util.function.BooleanSupplier cancelled) {
        return generate(request);
    }
}
