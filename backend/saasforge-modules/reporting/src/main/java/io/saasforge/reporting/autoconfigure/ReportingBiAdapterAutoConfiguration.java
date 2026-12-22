package io.saasforge.reporting.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.dataset.PublishedBiReadService;
import io.saasforge.reporting.adapter.bi.BiReportReadAdapter;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportDatasetReleasePort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(
        after = ReportingFoundationAutoConfiguration.class,
        afterName = "io.saasforge.bi.autoconfigure.BiRuntimeAutoConfiguration"
)
public class ReportingBiAdapterAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(ReportBiReadPort.class)
    @ConditionalOnBean(PublishedBiReadService.class)
    ReportBiReadPort reportBiReadPort(
            PublishedBiReadService publishedBiReadService,
            ObjectMapper objectMapper,
            ObjectProvider<ReportDatasetReleasePort> releases
    ) {
        return new BiReportReadAdapter(publishedBiReadService, objectMapper, releases::getIfAvailable);
    }
}
