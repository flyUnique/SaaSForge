package io.saasforge.app.metadatachange.config;

import io.saasforge.app.metadatachange.adapter.bi.BiDatasetMetadataVersionProvider;
import io.saasforge.app.metadatachange.adapter.bi.BiDimensionMetadataVersionProvider;
import io.saasforge.app.metadatachange.adapter.bi.BiMetricMetadataVersionProvider;
import io.saasforge.app.metadatachange.adapter.bi.BiChartMetadataVersionProvider;
import io.saasforge.app.metadatachange.adapter.bi.BiDashboardMetadataVersionProvider;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.autoconfigure.BiPersistenceAutoConfiguration;
import io.saasforge.metadatachange.autoconfigure.MetadataChangePersistenceAutoConfiguration;
import io.saasforge.metadatachange.autoconfigure.MetadataChangeRuntimeAutoConfiguration;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {BiPersistenceAutoConfiguration.class, MetadataChangePersistenceAutoConfiguration.class},
        before = MetadataChangeRuntimeAutoConfiguration.class)
@ConditionalOnBean({BiDatasetRepository.class, BiSemanticRepository.class, BiChartRepository.class,
        BiDashboardRepository.class, MetadataRevisionRepository.class})
public class BiMetadataVersionConfiguration {
    @Bean
    @ConditionalOnMissingBean(BiDatasetMetadataVersionProvider.class)
    BiDatasetMetadataVersionProvider biDatasetMetadataVersionProvider(BiDatasetRepository repository, MetadataSnapshotCodec codec) {
        return new BiDatasetMetadataVersionProvider(repository, codec);
    }

    @Bean
    @ConditionalOnMissingBean(BiDimensionMetadataVersionProvider.class)
    BiDimensionMetadataVersionProvider biDimensionMetadataVersionProvider(BiSemanticRepository repository, MetadataSnapshotCodec codec) {
        return new BiDimensionMetadataVersionProvider(repository, codec);
    }

    @Bean
    @ConditionalOnMissingBean(BiMetricMetadataVersionProvider.class)
    BiMetricMetadataVersionProvider biMetricMetadataVersionProvider(BiSemanticRepository repository, MetadataSnapshotCodec codec) {
        return new BiMetricMetadataVersionProvider(repository, codec);
    }

    @Bean
    @ConditionalOnMissingBean(BiChartMetadataVersionProvider.class)
    BiChartMetadataVersionProvider biChartMetadataVersionProvider(BiChartRepository repository, MetadataSnapshotCodec codec) {
        return new BiChartMetadataVersionProvider(repository, codec);
    }

    @Bean
    @ConditionalOnMissingBean(BiDashboardMetadataVersionProvider.class)
    BiDashboardMetadataVersionProvider biDashboardMetadataVersionProvider(BiDashboardRepository repository, MetadataSnapshotCodec codec) {
        return new BiDashboardMetadataVersionProvider(repository, codec);
    }
}
