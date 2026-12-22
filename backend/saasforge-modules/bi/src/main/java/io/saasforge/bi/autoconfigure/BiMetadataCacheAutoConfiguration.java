package io.saasforge.bi.autoconfigure;

import io.saasforge.bi.adapter.persistence.mybatis.BiNativeMetadataDefinitions;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import io.saasforge.cache.autoconfigure.CacheCoreAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = CacheCoreAutoConfiguration.class, before = BiPersistenceAutoConfiguration.class)
public class BiMetadataCacheAutoConfiguration {
    @Bean
    NativeMetadataContentDefinition<io.saasforge.bi.adapter.persistence.mybatis.dataset.BiDatasetVersionEntity> biDatasetNativeContentDefinition() {
        return BiNativeMetadataDefinitions.BI_DATASET_VERSION;
    }
    @Bean
    NativeMetadataContentDefinition<io.saasforge.bi.adapter.persistence.mybatis.semantic.BiDimensionVersionEntity> biDimensionNativeContentDefinition() {
        return BiNativeMetadataDefinitions.BI_DIMENSION;
    }
    @Bean
    NativeMetadataContentDefinition<io.saasforge.bi.adapter.persistence.mybatis.semantic.BiMetricVersionEntity> biMetricNativeContentDefinition() {
        return BiNativeMetadataDefinitions.BI_METRIC_VERSION;
    }
    @Bean
    NativeMetadataContentDefinition<io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartVersionEntity> biChartNativeContentDefinition() {
        return BiNativeMetadataDefinitions.BI_CHART;
    }
    @Bean
    NativeMetadataContentDefinition<io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardVersionEntity> biDashboardNativeContentDefinition() {
        return BiNativeMetadataDefinitions.BI_DASHBOARD;
    }
}
