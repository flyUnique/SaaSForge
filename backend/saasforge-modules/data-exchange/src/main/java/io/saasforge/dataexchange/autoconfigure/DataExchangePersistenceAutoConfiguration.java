package io.saasforge.dataexchange.autoconfigure;

import io.saasforge.dataexchange.adapter.persistence.mybatis.ExchangeInstallationCandidateMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.MybatisExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.dataexchange.adapter.persistence.mybatis.DataSourceMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.ExportAcceptanceMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.MybatisExportAcceptanceRepository;
import io.saasforge.dataexchange.application.port.ExportAcceptanceRepository;
import io.saasforge.dataexchange.adapter.persistence.mybatis.DataSourceConfigurationRevisionMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.DataSourceTenantGrantMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.DataSourceVersionMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.MybatisExchangeDataSourceRepository;
import io.saasforge.dataexchange.adapter.persistence.mybatis.MybatisDataSourceConfigurationRevisionRepository;
import io.saasforge.dataexchange.adapter.persistence.mybatis.MybatisExchangeQueryRepository;
import io.saasforge.dataexchange.adapter.persistence.mybatis.MybatisExchangeTemplateRepository;
import io.saasforge.dataexchange.adapter.persistence.mybatis.QueryMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.QueryVersionBindingMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.MybatisQueryVersionBindingRepository;
import io.saasforge.dataexchange.application.port.QueryVersionBindingRepository;
import io.saasforge.dataexchange.adapter.persistence.mybatis.QueryVersionMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.TemplateMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.TemplateVersionMapper;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevisionRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = MybatisPlusAutoConfiguration.class)
@ConditionalOnClass({
        SqlSessionFactory.class,
        DataSourceMapper.class,
        QueryMapper.class,
        TemplateMapper.class
})
@ConditionalOnBean(SqlSessionFactory.class)
public class DataExchangePersistenceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(ExchangeInstallationCandidateRepository.class)
    public ExchangeInstallationCandidateRepository exchangeInstallationCandidateRepository(ExchangeInstallationCandidateMapper candidates,
            DataSourceVersionMapper sources, QueryVersionMapper queries, TemplateVersionMapper templates) {
        return new MybatisExchangeInstallationCandidateRepository(candidates, sources, queries, templates);
    }

    @Bean
    @ConditionalOnMissingBean({
            DataSourceMapper.class,
            ExchangeInstallationCandidateMapper.class,
            ExportAcceptanceMapper.class,
            DataSourceConfigurationRevisionMapper.class,
            DataSourceVersionMapper.class,
            DataSourceTenantGrantMapper.class,
            QueryMapper.class,
            QueryVersionMapper.class,
            QueryVersionBindingMapper.class,
            TemplateMapper.class,
            TemplateVersionMapper.class
    })
    public static MapperScannerConfigurer dataExchangeMapperScannerConfigurer() {
        MapperScannerConfigurer configurer = new MapperScannerConfigurer();
        configurer.setBasePackage("io.saasforge.dataexchange.adapter.persistence.mybatis");
        return configurer;
    }

    @Bean
    @ConditionalOnMissingBean(ExchangeDataSourceRepository.class)
    public ExchangeDataSourceRepository exchangeDataSourceRepository(
            DataSourceMapper dataSourceMapper,
            DataSourceVersionMapper versionMapper,
            DataSourceTenantGrantMapper grantMapper,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.cache.adapter.metadata.NativeMetadataContentCache> contentCache
    ) {
        return new MybatisExchangeDataSourceRepository(dataSourceMapper, versionMapper, grantMapper, contentCache.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.dataexchange.application.port.DataSourceBindingCandidateRepository.class)
    public io.saasforge.dataexchange.application.port.DataSourceBindingCandidateRepository dataSourceBindingCandidateRepository(
            DataSourceConfigurationRevisionMapper mapper) {
        return new io.saasforge.dataexchange.adapter.persistence.mybatis.MybatisDataSourceBindingCandidateRepository(mapper);
    }

    @Bean
    @ConditionalOnMissingBean(DataSourceConfigurationRevisionRepository.class)
    public DataSourceConfigurationRevisionRepository dataSourceConfigurationRevisionRepository(
            DataSourceConfigurationRevisionMapper mapper
    ) {
        return new MybatisDataSourceConfigurationRevisionRepository(mapper);
    }

    @Bean
    @ConditionalOnMissingBean(ExportAcceptanceRepository.class)
    public ExportAcceptanceRepository exportAcceptanceRepository(ExportAcceptanceMapper mapper) {
        return new MybatisExportAcceptanceRepository(mapper);
    }

    @Bean
    @ConditionalOnMissingBean(QueryVersionBindingRepository.class)
    public QueryVersionBindingRepository queryVersionBindingRepository(QueryVersionBindingMapper mapper) {
        return new MybatisQueryVersionBindingRepository(mapper);
    }

    @Bean
    @ConditionalOnMissingBean(ExchangeQueryRepository.class)
    public ExchangeQueryRepository exchangeQueryRepository(
            QueryMapper queryMapper,
            QueryVersionMapper versionMapper,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.cache.adapter.metadata.NativeMetadataContentCache> contentCache
    ) {
        return new MybatisExchangeQueryRepository(queryMapper, versionMapper, contentCache.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean(ExchangeTemplateRepository.class)
    public ExchangeTemplateRepository exchangeTemplateRepository(
            TemplateMapper templateMapper,
            TemplateVersionMapper versionMapper,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.cache.adapter.metadata.NativeMetadataContentCache> contentCache
    ) {
        return new MybatisExchangeTemplateRepository(templateMapper, versionMapper, contentCache.getIfAvailable());
    }
}
