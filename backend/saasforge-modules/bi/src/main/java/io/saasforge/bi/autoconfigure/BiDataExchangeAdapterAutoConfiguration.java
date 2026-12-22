package io.saasforge.bi.autoconfigure;

import io.saasforge.bi.adapter.dataexchange.DataExchangeBiDatasetQueryAdapter;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.dataexchange.application.release.ExchangeInstallationQueryReadService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(
        after = BiRuntimePortAutoConfiguration.class,
        afterName = {"io.saasforge.dataexchange.autoconfigure.DataExchangePublishedQueryAutoConfiguration",
                "io.saasforge.dataexchange.autoconfigure.DataExchangeInstallationQueryReadAutoConfiguration"}
)
public class BiDataExchangeAdapterAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(BiDatasetQueryPort.class)
    @ConditionalOnBean({PublishedExchangeQueryReadService.class, ExchangeInstallationQueryReadService.class})
    BiDatasetQueryPort biDatasetQueryPort(
            PublishedExchangeQueryReadService exchange,
            ExchangeInstallationQueryReadService releases,
            Clock clock
    ) {
        return new DataExchangeBiDatasetQueryAdapter(
                exchange, releases, clock);
    }
}
