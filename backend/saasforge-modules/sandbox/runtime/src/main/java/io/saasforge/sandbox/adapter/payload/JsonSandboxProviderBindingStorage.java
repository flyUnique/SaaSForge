package io.saasforge.sandbox.adapter.payload;

import io.saasforge.sandbox.adapter.crypto.SandboxCredentialCipher;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.port.SandboxProtectedProviderBinding;
import io.saasforge.sandbox.port.SandboxProviderBindingProtector;

import io.saasforge.sandbox.provider.SandboxContentDigests;

import java.util.Arrays;
import java.util.Objects;
import java.util.function.Consumer;

/** Binding metadata is ordinary JSON; only explicitly declared credentials use AEAD. */
public final class JsonSandboxProviderBindingStorage implements SandboxProviderBindingProtector {
    private final SandboxCredentialContentCodec codec;

    public JsonSandboxProviderBindingStorage(SandboxCredentialCipher cipher) {
        this(new SandboxCredentialContentCodec(cipher));
    }

    private JsonSandboxProviderBindingStorage(SandboxCredentialContentCodec codec) {
        this.codec = codec;
    }

    /** Cloud Function bindings contain ordinary metadata, so inventory can verify them without a keyring. */
    public static JsonSandboxProviderBindingStorage withoutCredentials() {
        return new JsonSandboxProviderBindingStorage(SandboxCredentialContentCodec.withoutCredentials());
    }

    @Override
    public SandboxProtectedProviderBinding protect(SandboxRuntimeScope scope, Long sandboxId,
            String providerRouteDigest, SandboxPreparedProviderBinding binding) {
        Objects.requireNonNull(binding, "binding");
        requireScope(scope, sandboxId, providerRouteDigest, binding.digest());
        var content = codec.encode(binding.canonicalPayload(), binding.credentialFields(),
                context(scope, sandboxId, providerRouteDigest, binding.digest()));
        return new SandboxProtectedProviderBinding(codec.json(new Document(binding.providerCode(),
                binding.protocolVersion(), binding.format(), binding.digest(), binding.providerScopeTag(), content)),
                providerRouteDigest, binding.digest());
    }

    @Override
    public void use(SandboxRuntimeScope scope, Long sandboxId, String providerRouteDigest,
            SandboxProtectedProviderBinding stored, Consumer<SandboxPreparedProviderBinding> action) {
        Objects.requireNonNull(stored, "stored");
        Objects.requireNonNull(action, "action");
        requireScope(scope, sandboxId, providerRouteDigest, stored.digest());
        if (!providerRouteDigest.equals(stored.providerRouteDigest())) {
            throw new IllegalArgumentException("sandbox provider route does not match stored binding");
        }
        Document document = codec.read(stored.payload(), Document.class);
        if (!stored.digest().equals(document.digest())) {
            throw new IllegalArgumentException("sandbox provider binding digest mismatch");
        }
        byte[] content = codec.decode(document.content(), context(scope, sandboxId, providerRouteDigest, stored.digest()));
        try {
            if (!SandboxContentDigests.sha256(content).equals(stored.digest())) {
                throw new IllegalArgumentException("sandbox binding content digest mismatch");
            }
            action.accept(new SandboxPreparedProviderBinding(document.providerCode(), document.protocolVersion(),
                    document.format(), content, document.digest(), document.providerScopeTag(),
                    document.content().credentialFields()));
        } finally {
            Arrays.fill(content, (byte) 0);
        }
    }

    private static String[] context(SandboxRuntimeScope scope, Long sandboxId, String routeDigest, String digest) {
        return new String[]{"SANDBOX_PROVIDER_BINDING", scope.tenantId().toString(), scope.sourceAppId().toString(),
                sandboxId.toString(), routeDigest, digest};
    }

    private static void requireScope(SandboxRuntimeScope scope, Long sandboxId, String routeDigest, String digest) {
        Objects.requireNonNull(scope, "scope");
        if (sandboxId == null || sandboxId <= 0 || routeDigest == null || !routeDigest.matches("sha256:[0-9a-f]{64}")
                || digest == null || !digest.matches("sha256:[0-9a-f]{64}")) {
            throw new IllegalArgumentException("invalid sandbox provider binding identity");
        }
    }

    public record Document(String providerCode, String protocolVersion, String format, String digest,
            String providerScopeTag, SandboxCredentialContentCodec.StoredContent content) { }
}
