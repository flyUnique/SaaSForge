package io.saasforge.sandbox.application;

import io.saasforge.sandbox.provider.SandboxExecutionPolicy;
import io.saasforge.sandbox.core.metadata.SandboxProfile;
import io.saasforge.sandbox.core.metadata.SandboxProviderRoute;
import io.saasforge.sandbox.core.metadata.SandboxTemplate;

import java.time.Duration;
import java.util.Objects;

public record SandboxResolvedRoute(
        Long templateId,
        String templateCode,
        int templateVersion,
        String templateDigest,
        Long profileId,
        String profileCode,
        int profileVersion,
        String profileDigest,
        Duration ttl,
        Long providerRouteId,
        String providerRouteCode,
        int providerRouteVersion,
        String providerCode,
        String protocolVersion,
        String providerRouteDigest,
        String providerRouteSnapshot
) {

    public SandboxResolvedRoute {
        templateId = requirePositive(templateId, "templateId");
        templateCode = requireText(templateCode, "templateCode");
        if (templateVersion <= 0) {
            throw new IllegalArgumentException("templateVersion must be positive");
        }
        templateDigest = requireDigest(templateDigest, "templateDigest");
        profileId = requirePositive(profileId, "profileId");
        profileCode = requireText(profileCode, "profileCode");
        if (profileVersion <= 0) {
            throw new IllegalArgumentException("profileVersion must be positive");
        }
        profileDigest = requireDigest(profileDigest, "profileDigest");
        Objects.requireNonNull(ttl, "ttl must not be null");
        if (ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("ttl must be positive");
        }
        providerRouteId = requirePositive(providerRouteId, "providerRouteId");
        providerRouteCode = requireText(providerRouteCode, "providerRouteCode");
        if (providerRouteVersion <= 0) {
            throw new IllegalArgumentException("providerRouteVersion must be positive");
        }
        providerCode = requireText(providerCode, "providerCode");
        protocolVersion = requireText(protocolVersion, "protocolVersion");
        providerRouteDigest = requireDigest(providerRouteDigest, "providerRouteDigest");
        providerRouteSnapshot = requireText(providerRouteSnapshot, "providerRouteSnapshot");
    }

    static SandboxResolvedRoute from(SandboxTemplate template, SandboxProfile profile, SandboxProviderRoute route) {
        return new SandboxResolvedRoute(
                template.id(),
                template.code(),
                template.version(),
                template.digest(),
                profile.id(),
                profile.code(),
                profile.version(),
                profile.digest(),
                profile.ttl(),
                route.id(),
                route.code(),
                route.version(),
                route.providerCode(),
                route.protocolVersion(),
                route.digest(),
                new SandboxExecutionPolicy(
                        profile.networkAllowed(), profile.backgroundProcessAllowed()).pinTo(route.routeSnapshot())
        );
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

    private static String requireDigest(String value, String name) {
        String text = requireText(value, name);
        if (!text.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException(name + " must be a sha256 digest");
        }
        return text;
    }
}
