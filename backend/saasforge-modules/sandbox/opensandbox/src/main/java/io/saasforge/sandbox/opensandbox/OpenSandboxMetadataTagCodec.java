package io.saasforge.sandbox.opensandbox;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxRecoveryMetadataCodec;

import java.util.LinkedHashMap;
import java.util.Map;

public final class OpenSandboxMetadataTagCodec {

    private final SandboxRecoveryMetadataCodec recoveryMetadata = new SandboxRecoveryMetadataCodec();

    public String scopeTag(SandboxRuntimeScope scope, Long sandboxId) {
        return recoveryMetadata.scopeTag(scope, sandboxId);
    }

    public String attemptTag(
            SandboxRuntimeScope scope,
            Long sandboxId,
            Long operationId,
            String canonicalRequestDigest
    ) {
        return recoveryMetadata.attemptTag(scope, sandboxId, operationId, canonicalRequestDigest);
    }

    Map<String, String> recoveryMetadata(
            String scopeTag, String attemptTag, String canonicalRequestDigest, String bindingDigest) {
        return recoveryMetadata.metadata(scopeTag, attemptTag, canonicalRequestDigest, bindingDigest);
    }

    public Map<String, String> metadata(
            String scopeTag,
            String attemptTag,
            String canonicalRequestDigest,
            String bindingDigest,
            String runtimeImageDigest,
            String namespace
    ) {
        LinkedHashMap<String, String> result = new LinkedHashMap<>(recoveryMetadata(
                scopeTag, attemptTag, canonicalRequestDigest, bindingDigest));
        result.put("saasforge.runtime", recoveryMetadata.compactDigest(
                runtimeImageDigest, "runtimeImageDigest"));
        result.put("saasforge.namespace", requireText(namespace, "namespace"));
        return Map.copyOf(result);
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
