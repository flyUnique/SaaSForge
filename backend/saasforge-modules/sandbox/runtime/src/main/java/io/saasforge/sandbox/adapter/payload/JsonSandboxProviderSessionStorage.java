package io.saasforge.sandbox.adapter.payload;

import io.saasforge.sandbox.adapter.crypto.SandboxCredentialCipher;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxProtectedProviderSession;
import io.saasforge.sandbox.port.SandboxProviderSessionProtector;
import io.saasforge.sandbox.provider.SandboxProviderSessionMaterial;

import io.saasforge.sandbox.provider.SandboxContentDigests;

import java.util.Arrays;
import java.util.Objects;
import java.util.function.Consumer;

/** Session metadata is ordinary JSON; only explicitly declared credentials use AEAD. */
public final class JsonSandboxProviderSessionStorage implements SandboxProviderSessionProtector {
    private final SandboxCredentialContentCodec codec;

    public JsonSandboxProviderSessionStorage(SandboxCredentialCipher cipher) {
        this.codec = new SandboxCredentialContentCodec(cipher);
    }

    @Override
    public SandboxProtectedProviderSession protect(SandboxRuntimeScope scope, Long sandboxId,
            String bindingDigest, long fence, SandboxProviderSessionMaterial material) {
        Objects.requireNonNull(material, "material");
        requireScope(scope, sandboxId, bindingDigest, fence);
        var content = material.use(bytes -> codec.encode(bytes, material.credentialFields(),
                context(scope, sandboxId, bindingDigest, fence, material.format(), material.digest())));
        return new SandboxProtectedProviderSession(codec.json(content), bindingDigest, material.format(), material.digest(), fence);
    }

    @Override
    public void use(SandboxRuntimeScope scope, Long sandboxId, String bindingDigest, long fence,
            SandboxProtectedProviderSession stored, Consumer<SandboxProviderSessionMaterial> action) {
        Objects.requireNonNull(stored, "stored");
        Objects.requireNonNull(action, "action");
        requireScope(scope, sandboxId, bindingDigest, fence);
        if (fence != stored.fencingToken() || !bindingDigest.equals(stored.bindingDigest())) {
            throw new IllegalArgumentException("sandbox provider session does not match its trusted binding");
        }
        var document = codec.read(stored.payload(), SandboxCredentialContentCodec.StoredContent.class);
        byte[] content = codec.decode(document,
                context(scope, sandboxId, bindingDigest, fence, stored.materialFormat(), stored.sessionDigest()));
        try (var material = new SandboxProviderSessionMaterial(stored.materialFormat(), content,
                stored.sessionDigest(), document.credentialFields())) {
            if (!SandboxContentDigests.sha256(content).equals(stored.sessionDigest())) {
                throw new IllegalArgumentException("sandbox session content digest mismatch");
            }
            action.accept(material);
        } finally {
            Arrays.fill(content, (byte) 0);
        }
    }

    private static String[] context(SandboxRuntimeScope scope, Long sandboxId, String digest,
            long fence, String format, String sessionDigest) {
        return new String[]{"SANDBOX_PROVIDER_SESSION", scope.tenantId().toString(), scope.sourceAppId().toString(),
                sandboxId.toString(), digest, Long.toString(fence), format, sessionDigest};
    }

    private static void requireScope(SandboxRuntimeScope scope, Long sandboxId, String digest, long fence) {
        Objects.requireNonNull(scope, "scope");
        if (sandboxId == null || sandboxId <= 0 || fence < 0 || digest == null || !digest.matches("sha256:[0-9a-f]{64}")) {
            throw new IllegalArgumentException("invalid sandbox provider session identity");
        }
    }
}
