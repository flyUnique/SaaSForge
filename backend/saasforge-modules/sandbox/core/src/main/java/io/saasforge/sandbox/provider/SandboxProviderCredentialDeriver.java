package io.saasforge.sandbox.provider;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class SandboxProviderCredentialDeriver {

    private static final String ALGORITHM = "HmacSHA256";
    private static final String DOMAIN = "saasforge/sandbox/provider-credential/v1";

    private final Map<String, byte[]> keysByVersion;
    private final String activeKeyVersion;

    public SandboxProviderCredentialDeriver(Map<String, byte[]> keysByVersion, String activeKeyVersion) {
        Objects.requireNonNull(keysByVersion, "keysByVersion must not be null");
        if (keysByVersion.isEmpty()) {
            throw new IllegalArgumentException("keysByVersion must not be empty");
        }
        LinkedHashMap<String, byte[]> copied = new LinkedHashMap<>();
        keysByVersion.forEach((version, key) -> {
            String requiredVersion = requireText(version, "keyVersion");
            byte[] requiredKey = Objects.requireNonNull(key, "key must not be null");
            if (requiredKey.length != 32) {
                throw new IllegalArgumentException("provider credential root key must contain 32 bytes");
            }
            copied.put(requiredVersion, requiredKey.clone());
        });
        this.keysByVersion = Map.copyOf(copied);
        this.activeKeyVersion = requireText(activeKeyVersion, "activeKeyVersion");
        if (!this.keysByVersion.containsKey(this.activeKeyVersion)) {
            throw new IllegalArgumentException("active provider credential root key is unavailable");
        }
    }

    public DerivedCredential deriveActive(
            String purpose,
            SandboxRuntimeScope scope,
            Long sandboxId,
            Long operationId,
            String contextDigest
    ) {
        return new DerivedCredential(
                activeKeyVersion,
                derive(activeKeyVersion, purpose, scope, sandboxId, operationId, contextDigest));
    }

    public String derive(
            String keyVersion,
            String purpose,
            SandboxRuntimeScope scope,
            Long sandboxId,
            Long operationId,
            String contextDigest
    ) {
        String requiredVersion = requireText(keyVersion, "keyVersion");
        byte[] key = keysByVersion.get(requiredVersion);
        if (key == null) {
            throw new IllegalArgumentException("provider credential root key version is unavailable");
        }
        String requiredPurpose = requirePurpose(purpose);
        SandboxRuntimeScope requiredScope = Objects.requireNonNull(scope, "scope must not be null");
        Long requiredSandboxId = requirePositive(sandboxId, "sandboxId");
        Long requiredOperationId = requirePositive(operationId, "operationId");
        String requiredDigest = requireDigest(contextDigest, "contextDigest");
        String material = String.join("\n",
                DOMAIN,
                requiredPurpose,
                requiredScope.tenantId().toString(),
                requiredScope.sourceAppId().toString(),
                requiredSandboxId.toString(),
                requiredOperationId.toString(),
                requiredDigest);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hmac(key, material));
    }

    private static byte[] hmac(byte[] key, String material) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(key, ALGORITHM));
            return mac.doFinal(material.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("HMAC-SHA256 is unavailable", exception);
        }
    }

    private static String requirePurpose(String value) {
        String text = requireText(value, "purpose");
        if (!text.matches("^[a-z0-9][a-z0-9._-]{0,63}$")) {
            throw new IllegalArgumentException("purpose is invalid");
        }
        return text;
    }

    private static String requireDigest(String value, String name) {
        String text = requireText(value, name);
        if (!text.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException(name + " must be a sha256 digest");
        }
        return text;
    }

    private static Long requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    public record DerivedCredential(String keyVersion, String value) {

        public DerivedCredential {
            keyVersion = requireText(keyVersion, "keyVersion");
            value = requireText(value, "value");
        }
    }
}
