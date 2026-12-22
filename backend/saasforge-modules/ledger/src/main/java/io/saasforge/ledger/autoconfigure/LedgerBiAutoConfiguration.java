package io.saasforge.ledger.autoconfigure;

import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.bi.application.dataset.PublishedBiReadService;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.ledger.adapter.bi.BiLedgerSource;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(afterName = {"io.saasforge.bi.autoconfigure.BiRuntimeAutoConfiguration",
        "io.saasforge.reporting.autoconfigure.ReportingBiAdapterAutoConfiguration"})
@ConditionalOnBean({PublishedBiReadService.class, BiDatasetRepository.class, BiDatasetQueryPort.class, ReportBiReadPort.class})
public class LedgerBiAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(BiLedgerSource.class)
    BiLedgerSource ledgerBiSource(PublishedBiReadService reads, BiDatasetRepository datasets, BiDatasetQueryPort queries, ReportBiReadPort adapter) {
        return new BiLedgerSource(reads, datasets, queries, adapter);
    }
}
