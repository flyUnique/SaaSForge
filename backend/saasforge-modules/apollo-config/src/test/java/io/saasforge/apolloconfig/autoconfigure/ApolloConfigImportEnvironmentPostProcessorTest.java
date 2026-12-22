package io.saasforge.apolloconfig.autoconfigure;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ApolloConfigImportEnvironmentPostProcessorTest {

    private final ApolloConfigImportEnvironmentPostProcessor processor =
            new ApolloConfigImportEnvironmentPostProcessor();

    @Test
    void stripsApolloImportWhenDisabledEvenIfEnvRequestsApollo() {
        ConfigurableEnvironment environment = environment(Map.of(
                "APOLLO_ENABLED", "false",
                "SPRING_CONFIG_IMPORT", "apollo://application,classpath:extra.properties"
        ));

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.config.import")).isEqualTo("classpath:extra.properties");
        assertThat(environment.getProperty("SPRING_CONFIG_IMPORT")).isEqualTo("classpath:extra.properties");
    }

    @Test
    void leavesEnvironmentUntouchedWhenDisabledAndNoApolloImport() {
        ConfigurableEnvironment environment = environment(Map.of(
                "saasforge.apollo.enabled", "false",
                "SPRING_CONFIG_IMPORT", "classpath:extra.properties"
        ));

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getPropertySources().contains(ApolloConfigImportEnvironmentPostProcessor.PROPERTY_SOURCE_NAME))
                .isFalse();
        assertThat(environment.getProperty("SPRING_CONFIG_IMPORT")).isEqualTo("classpath:extra.properties");
    }

    @Test
    void addsDefaultApolloImportWhenEnabledAndImportMissing() {
        ConfigurableEnvironment environment = environment(Map.of(
                "APOLLO_ENABLED", "true"
        ));

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.config.import"))
                .isEqualTo(ApolloConfigImportEnvironmentPostProcessor.DEFAULT_APOLLO_IMPORT);
    }

    @Test
    void keepsExplicitApolloNamespacesWhenEnabled() {
        ConfigurableEnvironment environment = environment(Map.of(
                "saasforge.apollo.enabled", "true",
                "SPRING_CONFIG_IMPORT", "apollo://application,apollo://saasforge.common"
        ));

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.config.import"))
                .isEqualTo("apollo://application,apollo://saasforge.common");
    }

    @Test
    void preservesNonApolloImportsWhenEnabled() {
        ConfigurableEnvironment environment = environment(Map.of(
                "APOLLO_ENABLED", "true",
                "SPRING_CONFIG_IMPORT", "application,functions,classpath:extra.properties"
        ));

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.config.import"))
                .isEqualTo("application,functions,classpath:extra.properties,apollo://application");
    }

    @Test
    void preservesNonApolloImportsWhenDisabled() {
        ConfigurableEnvironment environment = environment(Map.of(
                "APOLLO_ENABLED", "false",
                "SPRING_CONFIG_IMPORT", "application,functions,classpath:extra.properties"
        ));

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("SPRING_CONFIG_IMPORT")).isEqualTo("application,functions,classpath:extra.properties");
    }

    @Test
    void runsImmediatelyBeforeConfigDataEnvironmentPostProcessor() {
        assertThat(processor.getOrder())
                .isEqualTo(org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor.ORDER - 1);
    }

    private static ConfigurableEnvironment environment(Map<String, Object> values) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("test", values));
        return environment;
    }
}
