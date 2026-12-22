package io.saasforge.sandbox.provider;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class SandboxRecoveryMetadataCodec {

    public String scopeTag(SandboxRuntimeScope scope, Long sandboxId) {
        SandboxRuntimeScope requiredScope = Objects.requireNonNull(scope, "scope must not be null");
        Long requiredSandboxId = requirePositive(sandboxId, "sandboxId");
        return requiredScope.tenantId() + "." + requiredScope.sourceAppId() + "." + requiredSandboxId;
    }

    public String attemptTag(
            SandboxRuntimeScope scope,
            Long sandboxId,
            Long operationId,
            String canonicalRequestDigest
    ) {
        Objects.requireNonNull(scope, "scope must not be null");
        Long requiredSandboxId = requirePositive(sandboxId, "sandboxId");
        Long requiredOperationId = requirePositive(operationId, "operationId");
        requireDigest(canonicalRequestDigest, "canonicalRequestDigest");
        return requiredSandboxId + "." + requiredOperationId;
    }

    public Map<String, String> metadata(
            String scopeTag,
            String attemptTag,
            String canonicalRequestDigest,
            String bindingDigest
    ) {
        LinkedHashMap<String, String> result = new LinkedHashMap<>();
        result.put("saasforge.scope", requireText(scopeTag, "scopeTag"));
        result.put("saasforge.attempt", requireText(attemptTag, "attemptTag"));
        result.put("saasforge.request", compactDigest(canonicalRequestDigest, "canonicalRequestDigest"));
        result.put("saasforge.binding", compactDigest(bindingDigest, "bindingDigest"));
        return Map.copyOf(result);
    }

    public String compactDigest(String value, String name) {
        String digest = requireDigest(value, name);
        byte[] bytes = HexFormat.of().parseHex(digest.substring("sha256:".length()));
        return "sha256-" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static Long requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static String requireDigest(String value, String name) {
        String text = requireText(value, name);
        if (!text.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException(name + " must be a sha256 digest");
        }
        return text;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
