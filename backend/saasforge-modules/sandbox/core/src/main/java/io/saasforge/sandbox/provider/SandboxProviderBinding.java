package io.saasforge.sandbox.provider;

import java.util.Objects;

public record SandboxProviderBinding(
        String providerCode,
        String protocolVersion,
        SandboxProvider provider,
        SandboxLifecycleProvider lifecycle,
        SandboxProcessProvider process,
        SandboxFilesystemProvider filesystem,
        SandboxNetworkProvider network,
        SandboxSnapshotProvider snapshot
) {

    public SandboxProviderBinding {
        providerCode = requireText(providerCode, "providerCode");
        protocolVersion = requireText(protocolVersion, "protocolVersion");
        Objects.requireNonNull(provider, "provider must not be null");
        Objects.requireNonNull(lifecycle, "lifecycle must not be null");
        Objects.requireNonNull(process, "process must not be null");
        Objects.requireNonNull(filesystem, "filesystem must not be null");
        Objects.requireNonNull(network, "network must not be null");
        Objects.requireNonNull(snapshot, "snapshot must not be null");
        if (!providerCode.equals(provider.providerCode())) {
            throw new IllegalArgumentException("provider code mismatch");
        }
        if (!protocolVersion.equals(provider.protocolVersion())) {
            throw new IllegalArgumentException("protocol version mismatch");
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
