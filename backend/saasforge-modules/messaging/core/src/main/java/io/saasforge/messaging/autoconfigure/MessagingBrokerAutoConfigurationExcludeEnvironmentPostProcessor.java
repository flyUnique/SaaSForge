package io.saasforge.messaging.autoconfigure;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Native persisted factories own every connection; Boot singletons must never invent a default Broker. */
public class MessagingBrokerAutoConfigurationExcludeEnvironmentPostProcessor
        implements EnvironmentPostProcessor, Ordered {

    static final String PROPERTY_SOURCE_NAME = "saasforgeMessagingBrokerAutoConfigurationExclude";

    static final String RABBIT_AUTO_CONFIGURATION =
            "org.springframework.boot.amqp.autoconfigure.RabbitAutoConfiguration";

    static final String KAFKA_AUTO_CONFIGURATION =
            "org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration";

    private static final List<String> BROKER_AUTO_CONFIGURATIONS = List.of(
            RABBIT_AUTO_CONFIGURATION,
            KAFKA_AUTO_CONFIGURATION
    );

    /**
     * After Config Data so existing explicit auto-configuration exclusions can be preserved.
     */
    static final int ORDER = ConfigDataEnvironmentPostProcessor.ORDER + 20;

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        List<String> existing = existingExcludes(environment);
        Set<String> merged = new LinkedHashSet<>(existing);
        boolean changed = false;
        for (String autoConfiguration : BROKER_AUTO_CONFIGURATIONS) {
            changed = merged.add(autoConfiguration) || changed;
        }
        if (!changed) {
            return;
        }
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("spring.autoconfigure.exclude", String.join(",", merged));
        environment.getPropertySources().addFirst(new MapPropertySource(PROPERTY_SOURCE_NAME, properties));
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    private static List<String> existingExcludes(ConfigurableEnvironment environment) {
        List<String> bound = Binder.get(environment)
                .bind("spring.autoconfigure.exclude", Bindable.listOf(String.class))
                .orElse(List.of());
        if (!bound.isEmpty()) {
            return bound;
        }
        String raw = environment.getProperty("spring.autoconfigure.exclude");
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        for (String part : raw.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                values.add(trimmed);
            }
        }
        return values;
    }

}
