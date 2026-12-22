package io.saasforge.apolloconfig.autoconfigure;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class ApolloConfigAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ApolloConfigAutoConfiguration.class));

    @Test
    void registersPropertiesAndValidatorWhenDisabledByDefault() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ApolloConfigProperties.class);
            assertThat(context).hasSingleBean(ApolloConfigValidator.class);

            ApolloConfigProperties properties = context.getBean(ApolloConfigProperties.class);
            assertThat(properties.isEnabled()).isFalse();
        });
    }

    @Test
    void failsWhenDisabledButApolloImportRemains() {
        contextRunner
                .withPropertyValues(
                        "saasforge.apollo.enabled=false",
                        "spring.config.import=apollo://application"
                )
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining("ApolloConfigImportEnvironmentPostProcessor");
                });
    }

    @Test
    void failsWhenEnabledWithoutMeta() {
        contextRunner
                .withPropertyValues(
                        "saasforge.apollo.enabled=true",
                        "app.id=saasforge",
                        "env=DEV",
                        "spring.config.import=apollo://application"
                )
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining("apollo.meta must not be blank");
                });
    }

    @Test
    void failsWhenEnabledWithoutApolloConfigImport() {
        contextRunner
                .withPropertyValues(
                        "saasforge.apollo.enabled=true",
                        "app.id=saasforge",
                        "env=DEV",
                        "apollo.meta=http://apollo-config:8080"
                )
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining("spring.config.import must contain an apollo:// location");
                });
    }

    @Test
    void registersValidatorWhenEnabledAndConfigured() {
        contextRunner
                .withPropertyValues(
                        "saasforge.apollo.enabled=true",
                        "app.id=saasforge",
                        "env=PRO",
                        "apollo.meta=http://apollo-config:8080",
                        "apollo.cluster=default",
                        "spring.config.import=apollo://application,apollo://saasforge.common"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ApolloConfigProperties.class);
                    assertThat(context).hasSingleBean(ApolloConfigValidator.class);

                    ApolloConfigProperties properties = context.getBean(ApolloConfigProperties.class);
                    assertThat(properties.isEnabled()).isTrue();
                });
    }
}
