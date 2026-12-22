package io.saasforge.expression.model;

import java.util.Objects;
import java.util.Optional;

public record ExpressionProviderDescriptor(
        ExpressionProviderCoordinates coordinates,
        String securityProfileVersion,
        String engineArtifactVersion,
        Optional<ExpressionAuthoringProfile> authoringProfile,
        ExpressionCapabilities capabilities
) {
    public ExpressionProviderDescriptor {
        Objects.requireNonNull(coordinates, "coordinates");
        Objects.requireNonNull(capabilities, "capabilities");
        requireText(coordinates.providerCode(), "providerCode");
        requireText(coordinates.providerContractVersion(), "providerContractVersion");
        requireText(coordinates.dialectVersion(), "dialectVersion");
        securityProfileVersion = requireText(
                securityProfileVersion, "securityProfileVersion");
        engineArtifactVersion = requireText(
                engineArtifactVersion, "engineArtifactVersion");
        authoringProfile = Objects.requireNonNull(
                authoringProfile, "authoringProfile");
        if (authoringProfile.isPresent()
                && !securityProfileVersion.equals(
                authoringProfile.orElseThrow().policy().securityProfileVersion())) {
            throw new IllegalArgumentException(
                    "authoring profile security version must match descriptor");
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
        return value.trim();
    }
}
