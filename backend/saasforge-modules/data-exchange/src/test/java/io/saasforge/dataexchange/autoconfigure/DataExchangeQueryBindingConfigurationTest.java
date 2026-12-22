package io.saasforge.dataexchange.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import java.time.Clock;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.QueryVersionBindingRepository;
import io.saasforge.dataexchange.application.port.SqlQueryExecutor;
import io.saasforge.dataexchange.application.port.SqlSafetyValidator;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.dataexchange.application.query.QueryVersionBindingService;
import io.saasforge.dataexchange.application.security.DataScopeGuardProfileRegistry;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class DataExchangeQueryBindingConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataExchangeReleaseAutoConfiguration.class,
                    DataExchangePublishedQueryAutoConfiguration.class, DataExchangeNativeApplicationAutoConfiguration.class))

            .withBean(ExchangeQueryRepository.class, () -> mock(ExchangeQueryRepository.class))
            .withBean(ExchangeDataSourceRepository.class, () -> mock(ExchangeDataSourceRepository.class))
            .withBean(DataSourceConfigurationRevisionService.class, () -> mock(DataSourceConfigurationRevisionService.class))
            .withBean(SqlQueryExecutor.class, () -> mock(SqlQueryExecutor.class))
            .withBean(SqlSafetyValidator.class, () -> mock(SqlSafetyValidator.class))
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(DataExchangeProperties.class, DataExchangeProperties::new)
            .withBean(DataScopeGuardProfileRegistry.class, DataScopeGuardProfileRegistry::firstPhase);

    @Test
    void wiresBindingAndPublishedReaderTogether() {
        runner.withBean(QueryVersionBindingRepository.class, () -> mock(QueryVersionBindingRepository.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(QueryVersionBindingService.class);
                    assertThat(context).hasSingleBean(PublishedExchangeQueryReadService.class);
                });
    }

    @Test
    void missingBindingsCannotSilentlyCreateAnUnboundReader() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(QueryVersionBindingService.class);
            assertThat(context).doesNotHaveBean(PublishedExchangeQueryReadService.class);
        });
    }
}
