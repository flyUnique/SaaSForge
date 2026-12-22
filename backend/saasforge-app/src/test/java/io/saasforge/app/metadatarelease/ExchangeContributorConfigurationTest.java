package io.saasforge.app.metadatarelease;

import io.saasforge.app.metadatarelease.adapter.ExchangeMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.ExchangeReleaseServices;
import io.saasforge.app.metadatarelease.config.ExchangeContributorConfiguration;
import io.saasforge.metadatarelease.port.MetadataApplicationContributor;
import io.saasforge.metadatarelease.port.MetadataContributor;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class ExchangeContributorConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ExchangeContributorConfiguration.class));

    @Test
    void registersOneCompleteContributorPerTypeForBothProtocolsWithoutIo() {
        runner.withBean(ExchangeReleaseServices.class, () -> {
            var services = mock(ExchangeReleaseServices.class);
            when(services.mapper()).thenReturn(new tools.jackson.databind.json.JsonMapper());
            return services;
        }).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBeansOfType(MetadataContributor.class).values()).extracting(MetadataContributor::resourceType)
                    .containsExactlyInAnyOrder("EXCHANGE_DATA_SOURCE", "EXCHANGE_QUERY_VERSION", "EXCHANGE_TEMPLATE");
            assertThat(context.getBeansOfType(MetadataApplicationContributor.class).values())
                    .containsExactlyInAnyOrderElementsOf(context.getBeansOfType(ExchangeMetadataContributor.class).values());
            verify(context.getBean(ExchangeReleaseServices.class), times(3)).mapper();
            verifyNoMoreInteractions(context.getBean(ExchangeReleaseServices.class));
        });
    }

    @Test
    void requiresTheCompleteOwnedServicesInsteadOfRegisteringPartialCapabilities() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ExchangeMetadataContributor.class));
    }
}
