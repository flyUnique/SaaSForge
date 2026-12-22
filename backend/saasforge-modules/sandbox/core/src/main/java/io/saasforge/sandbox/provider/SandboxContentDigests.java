package io.saasforge.sandbox.provider;

import io.saasforge.common.crypto.Sha256Digests;

public final class SandboxContentDigests {
    private SandboxContentDigests() { }

    public static String sha256(byte[] bytes) {
        return "sha256:" + Sha256Digests.bytes(bytes);
    }
}
