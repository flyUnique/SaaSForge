package io.saasforge.sandbox.cloudfunction;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttempt;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

public final class CloudFunctionSessionAffinity {

    private static final char[] BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".toCharArray();
    private static final String DOMAIN = "saasforge/cloud-function/session-affinity-v1";

    public String derive(
            SandboxRuntimeScope scope,
            CloudFunctionProviderBinding binding,
            Long sandboxId,
            SandboxProviderResourceAttempt attempt
    ) {
        Objects.requireNonNull(scope, "scope must not be null");
        Objects.requireNonNull(binding, "binding must not be null");
        Objects.requireNonNull(attempt, "attempt must not be null");
        if (!binding.tenantId().equals(scope.tenantId())
                || !binding.sourceAppId().equals(scope.sourceAppId())
                || !binding.logicalSandboxId().equals(sandboxId)) {
            throw new IllegalArgumentException("session affinity input does not match the pinned sandbox binding");
        }
        String input = DOMAIN + '\n'
                + binding.managedFunction().target().platform().name() + '\n'
                + binding.managedFunction().bindingDigest() + '\n'
                + binding.providerRouteDigest() + '\n'
                + binding.tenantId() + '\n'
                + binding.sourceAppId() + '\n'
                + sandboxId + '\n'
                + attempt.kind().name() + ':' + attempt.operationId() + ':'
                + attempt.operationType().name() + ':' + attempt.canonicalRequestDigest();
        return "lpx-" + base32(sha256(input)).substring(0, 32);
    }

    private static byte[] sha256(String value) {
        return Sha256Digests.rawBytes(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String base32(byte[] bytes) {
        StringBuilder result = new StringBuilder((bytes.length * 8 + 4) / 5);
        int buffer = 0;
        int bitsLeft = 0;
        for (byte value : bytes) {
            buffer = (buffer << 8) | (value & 0xff);
            bitsLeft += 8;
            while (bitsLeft >= 5) {
                result.append(BASE32[(buffer >> (bitsLeft - 5)) & 31]);
                bitsLeft -= 5;
            }
        }
        if (bitsLeft > 0) {
            result.append(BASE32[(buffer << (5 - bitsLeft)) & 31]);
        }
        return result.toString();
    }
}
