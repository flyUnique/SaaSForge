package io.saasforge.managedfunction.application;

import io.saasforge.managedfunction.port.ManagedFunctionControlPlaneProfileResolver;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

public final class ConfiguredManagedFunctionControlPlaneProfileResolver
        implements ManagedFunctionControlPlaneProfileResolver {

    private final Map<String, ManagedFunctionControlPlaneProfile> profiles;

    public ConfiguredManagedFunctionControlPlaneProfileResolver(
            Collection<ManagedFunctionControlPlaneProfile> profiles
    ) {
        if (profiles == null) {
            throw new IllegalArgumentException("profiles are required");
        }
        Map<String, ManagedFunctionControlPlaneProfile> indexed = new LinkedHashMap<>();
        for (ManagedFunctionControlPlaneProfile profile : profiles) {
            if (profile == null) {
                throw new IllegalArgumentException("control-plane profile must not be null");
            }
            if (indexed.putIfAbsent(profile.code(), profile) != null) {
                throw new IllegalArgumentException("duplicate control-plane profile: " + profile.code());
            }
        }
        this.profiles = Map.copyOf(indexed);
    }

    @Override
    public ManagedFunctionControlPlaneProfile require(ManagedFunctionTargetSnapshot target) {
        if (target == null || target.controlPlaneProfileCode() == null) {
            throw new IllegalArgumentException("managed function target controlPlaneProfileCode is required");
        }
        ManagedFunctionControlPlaneProfile profile = profiles.get(target.controlPlaneProfileCode());
        if (profile == null) {
            throw new IllegalStateException("managed function control-plane profile is unavailable: "
                    + target.controlPlaneProfileCode());
        }
        profile.requireMatches(target);
        return profile;
    }
}
