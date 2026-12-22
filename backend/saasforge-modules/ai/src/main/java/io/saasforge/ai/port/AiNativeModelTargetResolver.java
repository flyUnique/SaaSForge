package io.saasforge.ai.port;

/** Server registration owns the exact version and provider implementation/configuration binding. */
@FunctionalInterface
public interface AiNativeModelTargetResolver {
    record Binding(AiResolvedModelProfile resolved,String providerBindingDigest) {
        public Binding {
            java.util.Objects.requireNonNull(resolved);
            if(providerBindingDigest==null || !providerBindingDigest.matches("[a-f0-9]{64}"))throw new IllegalArgumentException("AI_NATIVE_PROVIDER_BINDING_REQUIRED");
        }
    }
    Binding resolve(Long sourceAppId,String profileCode,String profileVersion);
}
