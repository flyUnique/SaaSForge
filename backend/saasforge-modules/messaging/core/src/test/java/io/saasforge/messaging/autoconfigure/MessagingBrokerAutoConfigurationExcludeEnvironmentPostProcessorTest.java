package io.saasforge.messaging.autoconfigure;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

class MessagingBrokerAutoConfigurationExcludeEnvironmentPostProcessorTest {

    private final MessagingBrokerAutoConfigurationExcludeEnvironmentPostProcessor processor =
            new MessagingBrokerAutoConfigurationExcludeEnvironmentPostProcessor();

    @Test
    void excludesBrokerAutoConfigurationsWhenMessagingDisabled() {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("saasforge.messaging.enabled", "false");
        environment.setProperty(
                "spring.autoconfigure.exclude",
                "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration"
        );

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.autoconfigure.exclude"))
                .contains("org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration")
                .contains(MessagingBrokerAutoConfigurationExcludeEnvironmentPostProcessor.RABBIT_AUTO_CONFIGURATION)
                .contains(MessagingBrokerAutoConfigurationExcludeEnvironmentPostProcessor.KAFKA_AUTO_CONFIGURATION);
        assertThat(environment.getPropertySources()
                .contains(MessagingBrokerAutoConfigurationExcludeEnvironmentPostProcessor.PROPERTY_SOURCE_NAME))
                .isTrue();
    }

    @Test
    void persistedFactoriesAlwaysOwnClientsWhenMessagingIsEnabled() {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("saasforge.messaging.enabled", "true");

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getPropertySources()
                .contains(MessagingBrokerAutoConfigurationExcludeEnvironmentPostProcessor.PROPERTY_SOURCE_NAME))
                .isTrue();
        assertThat(environment.getProperty("spring.autoconfigure.exclude"))
                .contains(MessagingBrokerAutoConfigurationExcludeEnvironmentPostProcessor.RABBIT_AUTO_CONFIGURATION)
                .contains(MessagingBrokerAutoConfigurationExcludeEnvironmentPostProcessor.KAFKA_AUTO_CONFIGURATION);
    }

    @Test
    void treatsMissingMessagingFlagAsDisabled() {
        MockEnvironment environment = new MockEnvironment();

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.autoconfigure.exclude"))
                .contains(MessagingBrokerAutoConfigurationExcludeEnvironmentPostProcessor.RABBIT_AUTO_CONFIGURATION)
                .contains(MessagingBrokerAutoConfigurationExcludeEnvironmentPostProcessor.KAFKA_AUTO_CONFIGURATION);
    }

    @Test
    void environmentAliasDoesNotReenableSingleBrokerBootClients() {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("MESSAGING_ENABLED", "true");

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getPropertySources()
                .contains(MessagingBrokerAutoConfigurationExcludeEnvironmentPostProcessor.PROPERTY_SOURCE_NAME))
                .isTrue();
    }

    @Test
    void runsAfterConfigDataEnvironmentPostProcessor() {
        assertThat(MessagingBrokerAutoConfigurationExcludeEnvironmentPostProcessor.ORDER)
                .isGreaterThan(ConfigDataEnvironmentPostProcessor.ORDER);
    }
}
