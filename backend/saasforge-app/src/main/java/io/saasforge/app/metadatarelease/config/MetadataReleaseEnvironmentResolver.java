package io.saasforge.app.metadatarelease.config;

import org.springframework.core.env.Environment;

/** Shared environment identity for resource release and generic routes. */
public final class MetadataReleaseEnvironmentResolver {
    private MetadataReleaseEnvironmentResolver() { }

    public static String resolve(Environment environment) {
        String configured = environment.getProperty("saasforge.env");
        if (configured != null && !configured.isBlank() && configured.equals(configured.trim())) {
            return configured;
        }
        String[] profiles = environment.getActiveProfiles();
        if (profiles.length == 1) {
            return profiles[0];
        }
        String apolloEnvironment = environment.getProperty("env");
        return apolloEnvironment != null && !apolloEnvironment.isBlank()
                && apolloEnvironment.equals(apolloEnvironment.trim())
                ? apolloEnvironment : "default";
    }
}
