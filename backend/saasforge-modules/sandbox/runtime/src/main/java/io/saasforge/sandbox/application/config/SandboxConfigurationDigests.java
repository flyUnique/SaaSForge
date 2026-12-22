package io.saasforge.sandbox.application.config;

import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.port.SandboxConfigurationRepository.SandboxTemplateRow;

/** Native configuration digests include explicit ownership and every immutable definition field. */
public final class SandboxConfigurationDigests {
    private SandboxConfigurationDigests() { }
    public static String templateDigest(
            MetadataScope scope,
            Long appId,
            String code,
            int version,
            String templateSnapshot
    ) {
        return sha256Digest(
                "sandbox-template-config",
                scope.name(),
                nullableLong(appId),
                code,
                Integer.toString(version),
                templateSnapshot
        );
    }

    public static String profileDigest(
            MetadataScope scope,
            Long appId,
            String code,
            int version,
            long ttlSeconds,
            boolean networkAllowed,
            boolean backgroundProcessAllowed
    ) {
        return sha256Digest(
                "sandbox-profile-config",
                scope.name(),
                nullableLong(appId),
                code,
                Integer.toString(version),
                Long.toString(ttlSeconds),
                Boolean.toString(networkAllowed),
                Boolean.toString(backgroundProcessAllowed)
        );
    }

    public static String providerRouteDigest(
            MetadataScope scope,
            Long appId,
            String code,
            int version,
            SandboxTemplateRow template,
            String providerCode,
            String protocolVersion,
            String routeSnapshot
    ) {
        return sha256Digest(
                "sandbox-provider-route-config",
                scope.name(),
                nullableLong(appId),
                code,
                Integer.toString(version),
                template.scope().name(),
                nullableLong(template.appId()),
                template.code(),
                Integer.toString(template.version()),
                template.digest(),
                providerCode,
                protocolVersion,
                routeSnapshot
        );
    }

    private static String nullableLong(Long value) {
        return value == null ? "" : Long.toString(value);
    }

    private static String sha256Digest(String... parts) {
        var bytes = new java.io.ByteArrayOutputStream();
        for (String part : parts) {
            byte[] value = part.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            bytes.writeBytes(Integer.toString(value.length).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            bytes.write(':'); bytes.writeBytes(value); bytes.write('\n');
        }
        return "sha256:" + io.saasforge.common.crypto.Sha256Digests.bytes(bytes.toByteArray());
    }
}
