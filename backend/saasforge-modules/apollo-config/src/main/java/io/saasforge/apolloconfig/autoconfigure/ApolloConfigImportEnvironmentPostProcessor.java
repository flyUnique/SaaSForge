package io.saasforge.apolloconfig.autoconfigure;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Makes {@code saasforge.apollo.enabled} / {@code APOLLO_ENABLED} the single load switch.
 * Runs before {@link ConfigDataEnvironmentPostProcessor} so Apollo Config Data import is added or
 * stripped before Spring Boot processes {@code spring.config.import}.
 *
 */
public class ApolloConfigImportEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    static final String PROPERTY_SOURCE_NAME = "saasforgeApolloConfigImport";
    static final String DEFAULT_APOLLO_IMPORT = "apollo://application";

    /**
     * Immediately before Spring Boot Config Data so import adjustments are visible to Apollo loading.
     */
    static final int ORDER = ConfigDataEnvironmentPostProcessor.ORDER - 1;

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        boolean enabled = isEnabled(environment);
        List<String> locations = splitImport(firstNonBlank(
                environment.getProperty("spring.config.import"),
                environment.getProperty("SPRING_CONFIG_IMPORT")
        ));
        List<String> adjusted;
        if (enabled) {
            adjusted = ensureApolloImport(locations);
        } else {
            adjusted = stripApolloImport(locations);
            if (adjusted.equals(locations) && locations.stream().noneMatch(ApolloConfigImportEnvironmentPostProcessor::isApolloImport)) {
                return;
            }
        }
        String importValue = String.join(",", adjusted);
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("spring.config.import", importValue);
        properties.put("SPRING_CONFIG_IMPORT", importValue);
        environment.getPropertySources().addFirst(new MapPropertySource(PROPERTY_SOURCE_NAME, properties));
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    static boolean isEnabled(ConfigurableEnvironment environment) {
        String value = firstNonBlank(
                environment.getProperty("saasforge.apollo.enabled"),
                environment.getProperty("APOLLO_ENABLED")
        );
        return value != null && Boolean.parseBoolean(value.trim());
    }

    static List<String> ensureApolloImport(List<String> locations) {
        if (locations.stream().anyMatch(ApolloConfigImportEnvironmentPostProcessor::isApolloImport)) {
            return List.copyOf(locations);
        }
        List<String> adjusted = new ArrayList<>(locations);
        adjusted.add(DEFAULT_APOLLO_IMPORT);
        return List.copyOf(adjusted);
    }

    static List<String> stripApolloImport(List<String> locations) {
        return locations.stream()
                .filter(location -> !isApolloImport(location))
                .toList();
    }

    static boolean isApolloImport(String location) {
        if (location == null || location.isBlank()) {
            return false;
        }
        String normalized = location.trim().toLowerCase(Locale.ROOT);
        return normalized.startsWith("apollo://") || normalized.startsWith("optional:apollo://");
    }

    static List<String> splitImport(String configImport) {
        if (configImport == null || configImport.isBlank()) {
            return List.of();
        }
        List<String> locations = new ArrayList<>();
        for (String part : configImport.split(",", -1)) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                locations.add(trimmed);
            }
        }
        return List.copyOf(locations);
    }

    private static String firstNonBlank(String first, String second) {
        if (first != null && !first.isBlank()) {
            return first;
        }
        if (second != null && !second.isBlank()) {
            return second;
        }
        return null;
    }
}
