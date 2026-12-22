package io.saasforge.apolloconfig.autoconfigure;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.core.env.Environment;

import java.util.Arrays;
import java.util.Objects;

@ConfigurationProperties(prefix = "saasforge.apollo")
public class ApolloConfigProperties {

    private boolean enabled;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    void validate(Environment environment) {
        Objects.requireNonNull(environment, "environment must not be null");
        boolean hasApolloImport = hasApolloImport(environment);
        if (!enabled) {
            if (hasApolloImport) {
                throw new IllegalArgumentException(
                        "spring.config.import still contains apollo:// while saasforge.apollo.enabled=false; "
                                + "Apollo import should have been stripped by ApolloConfigImportEnvironmentPostProcessor");
            }
            return;
        }
        requireText(environment.getProperty("app.id"), "app.id");
        requireText(environment.getProperty("env"), "env");
        requireText(environment.getProperty("apollo.meta"), "apollo.meta");
        if (!hasApolloImport) {
            throw new IllegalArgumentException(
                    "spring.config.import must contain an apollo:// location when saasforge.apollo.enabled=true");
        }
    }

    private static boolean hasApolloImport(Environment environment) {
        String configImport = environment.getProperty("spring.config.import", "");
        return Arrays.stream(configImport.split(",", -1))
                .map(String::trim)
                .anyMatch(value -> value.startsWith("apollo://") || value.startsWith("optional:apollo://"));
    }

    private static void requireText(String value, String propertyName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(propertyName + " must not be blank");
        }
    }
}
