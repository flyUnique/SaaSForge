package io.saasforge.bi.autoconfigure;

import io.saasforge.bi.adapter.dataexchange.DataExchangeBiDatasetQueryAdapter;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.dataexchange.application.release.ExchangeInstallationQueryReadService;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class BiDataExchangeAdapterAutoConfigurationTest {

    private final PublishedExchangeQueryReadService published =
            mock(PublishedExchangeQueryReadService.class);
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    BiDataExchangeAdapterAutoConfiguration.class))

            .withBean(Clock.class, Clock::systemUTC)
            .withBean(PublishedExchangeQueryReadService.class, () -> published);

    @Test
    void doesNotAssembleIncompleteAdapterWithoutRequiredReleaseService() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(BiDatasetQueryPort.class);
        });
    }

    @Test
    void injectsReleaseServiceForInstalledQueryResolution() {
        ExchangeInstallationQueryReadService releases = mock(ExchangeInstallationQueryReadService.class);

        contextRunner.withBean(ExchangeInstallationQueryReadService.class, () -> releases)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(BiDatasetQueryPort.class))
                            .isExactlyInstanceOf(DataExchangeBiDatasetQueryAdapter.class);
                    assertThat(ReflectionTestUtils.getField(
                            context.getBean(BiDatasetQueryPort.class), "releases"))
                            .isSameAs(releases);
                });
    }
}
