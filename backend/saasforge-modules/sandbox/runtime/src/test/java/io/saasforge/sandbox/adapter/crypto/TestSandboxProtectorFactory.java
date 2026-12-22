package io.saasforge.sandbox.adapter.crypto;

import io.saasforge.security.crypto.AesGcmCredentialCipher;
import io.saasforge.sandbox.adapter.payload.JsonSandboxProviderBindingStorage;
import io.saasforge.sandbox.adapter.payload.JsonSandboxProviderSessionStorage;
import io.saasforge.sandbox.adapter.payload.JsonSandboxPortTargetCodec;

import java.security.SecureRandom;
import java.util.Map;

/** Deterministic test key configuration; protection still uses the production AEAD implementation. */
public final class TestSandboxProtectorFactory {
    private TestSandboxProtectorFactory() { }
    public static SandboxCredentialCipher cipher() {
        return new SandboxCredentialCipher(new AesGcmCredentialCipher(Map.of("test-v1", new byte[32]),
                "test-v1", new SecureRandom()));
    }
    public static JsonSandboxProviderBindingStorage bindings() {
        return new JsonSandboxProviderBindingStorage(cipher());
    }
    public static JsonSandboxProviderSessionStorage sessions() {
        return new JsonSandboxProviderSessionStorage(cipher());
    }
    public static JsonSandboxPortTargetCodec targets() {
        return new JsonSandboxPortTargetCodec();
    }
}
