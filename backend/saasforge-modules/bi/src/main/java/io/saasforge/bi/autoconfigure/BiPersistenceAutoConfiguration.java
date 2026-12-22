package io.saasforge.bi.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartDimensionBindingMapper;
import io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartEntityConverter;
import io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartMapper;
import io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartMetricBindingMapper;
import io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartVersionMapper;
import io.saasforge.bi.adapter.persistence.mybatis.chart.MybatisBiChartRepository;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardEntityConverter;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardFilterBindingMapper;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardFilterMapper;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardMapper;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardVersionMapper;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardWidgetMapper;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.MybatisBiDashboardRepository;
import io.saasforge.bi.adapter.persistence.mybatis.dataset.BiDatasetEntityConverter;
import io.saasforge.bi.adapter.persistence.mybatis.dataset.BiDatasetMapper;
import io.saasforge.bi.adapter.persistence.mybatis.dataset.BiDatasetVersionMapper;
import io.saasforge.bi.adapter.persistence.mybatis.dataset.MybatisBiDatasetRepository;
import io.saasforge.bi.adapter.persistence.mybatis.semantic.BiDimensionVersionMapper;
import io.saasforge.bi.adapter.persistence.mybatis.semantic.BiMetricMapper;
import io.saasforge.bi.adapter.persistence.mybatis.semantic.BiMetricVersionMapper;
import io.saasforge.bi.adapter.persistence.mybatis.semantic.BiSemanticEntityConverter;
import io.saasforge.bi.adapter.persistence.mybatis.semantic.BiSemanticMapper;
import io.saasforge.bi.adapter.persistence.mybatis.semantic.MybatisBiSemanticRepository;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.port.BiNativePublicationRepository;
import io.saasforge.bi.adapter.persistence.mybatis.release.BiNativePublicationMapper;
import io.saasforge.bi.adapter.persistence.mybatis.release.MybatisBiNativePublicationRepository;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
@ConditionalOnClass({SqlSessionFactory.class, BiDatasetMapper.class})
@ConditionalOnBean({SqlSessionFactory.class, ObjectMapper.class})
public class BiPersistenceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(BiNativePublicationRepository.class)
    BiNativePublicationRepository biNativePublicationRepository(BiNativePublicationMapper mapper, SqlSessionFactory sqlSessionFactory) {
        return new MybatisBiNativePublicationRepository(mapper,
                sqlSessionFactory.getConfiguration().getEnvironment().getDataSource());
    }

    @Bean
    @ConditionalOnMissingBean(name = "biMapperScannerConfigurer")
    public static MapperScannerConfigurer biMapperScannerConfigurer() {
        MapperScannerConfigurer configurer = new MapperScannerConfigurer();
        configurer.setBasePackage("io.saasforge.bi.adapter.persistence.mybatis");
        return configurer;
    }

    @Bean
    @ConditionalOnMissingBean(BiDatasetRepository.class)
    BiDatasetRepository biDatasetRepository(
            BiDatasetMapper mapper,
            BiDatasetVersionMapper versionMapper,
            ObjectMapper objectMapper,
            SqlSessionFactory sqlSessionFactory,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.cache.adapter.metadata.NativeMetadataContentCache> contentCache
    ) {
        return new MybatisBiDatasetRepository(
                mapper, versionMapper, new BiDatasetEntityConverter(objectMapper),
                sqlSessionFactory.getConfiguration().getEnvironment().getDataSource(), contentCache.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean(BiSemanticRepository.class)
    BiSemanticRepository biSemanticRepository(
            BiSemanticMapper dimensionMapper,
            BiDimensionVersionMapper dimensionVersionMapper,
            BiMetricMapper metricMapper,
            BiMetricVersionMapper metricVersionMapper,
            ObjectMapper objectMapper,
            SqlSessionFactory sqlSessionFactory,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.cache.adapter.metadata.NativeMetadataContentCache> contentCache
    ) {
        return new MybatisBiSemanticRepository(
                dimensionMapper, dimensionVersionMapper, metricMapper, metricVersionMapper,
                new BiSemanticEntityConverter(objectMapper),
                sqlSessionFactory.getConfiguration().getEnvironment().getDataSource(), contentCache.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean(BiChartRepository.class)
    BiChartRepository biChartRepository(
            BiChartMapper mapper,
            BiChartVersionMapper versionMapper,
            BiChartDimensionBindingMapper dimensionMapper,
            BiChartMetricBindingMapper metricMapper,
            ObjectMapper objectMapper,
            SqlSessionFactory sqlSessionFactory,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.cache.adapter.metadata.NativeMetadataContentCache> contentCache
    ) {
        return new MybatisBiChartRepository(
                mapper, versionMapper, dimensionMapper, metricMapper,
                new BiChartEntityConverter(objectMapper),
                sqlSessionFactory.getConfiguration().getEnvironment().getDataSource(), contentCache.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean(BiDashboardRepository.class)
    BiDashboardRepository biDashboardRepository(
            BiDashboardMapper mapper,
            BiDashboardVersionMapper versionMapper,
            BiDashboardWidgetMapper widgetMapper,
            BiDashboardFilterMapper filterMapper,
            BiDashboardFilterBindingMapper bindingMapper,
            BiChartVersionMapper chartVersionMapper,
            ObjectMapper objectMapper,
            SqlSessionFactory sqlSessionFactory,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.cache.adapter.metadata.NativeMetadataContentCache> contentCache
    ) {
        return new MybatisBiDashboardRepository(
                mapper, versionMapper, widgetMapper, filterMapper, bindingMapper,
                chartVersionMapper, new BiDashboardEntityConverter(objectMapper),
                sqlSessionFactory.getConfiguration().getEnvironment().getDataSource(), contentCache.getIfAvailable());
    }
}
