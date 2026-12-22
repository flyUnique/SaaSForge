package io.saasforge.externalautomation.autoconfigure;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.externalautomation.adapter.persistence.mybatis.ExternalAuthChallengeMapper;
import io.saasforge.externalautomation.adapter.persistence.mybatis.ExternalAutomationEntityConverter;
import io.saasforge.externalautomation.adapter.persistence.mybatis.ExternalSiteAccountMapper;
import io.saasforge.externalautomation.adapter.persistence.mybatis.MybatisPlusExternalAuthChallengeRepository;
import io.saasforge.externalautomation.adapter.persistence.mybatis.MybatisPlusExternalSiteAccountRepository;
import io.saasforge.externalautomation.adapter.retention.ExternalAuthChallengeRetentionContributor;
import io.saasforge.externalautomation.port.ExternalAuthChallengeRepository;
import io.saasforge.externalautomation.port.ExternalSiteAccountRepository;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = MybatisPlusAutoConfiguration.class)
@ConditionalOnProperty(prefix = "saasforge.external-automation", name = "enabled", havingValue = "true")
@ConditionalOnClass({SqlSessionFactory.class, ExternalSiteAccountMapper.class})
@ConditionalOnBean(SqlSessionFactory.class)
public class ExternalAutomationPersistenceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(ExternalSiteAccountMapper.class)
    public static MapperScannerConfigurer externalAutomationMapperScannerConfigurer() {
        MapperScannerConfigurer configurer = new MapperScannerConfigurer();
        configurer.setBasePackage(ExternalSiteAccountMapper.class.getPackageName());
        configurer.setAnnotationClass(Mapper.class);
        return configurer;
    }

    @Bean
    @ConditionalOnMissingBean(ExternalAutomationEntityConverter.class)
    public ExternalAutomationEntityConverter externalAutomationEntityConverter(ObjectMapper objectMapper) {
        return new ExternalAutomationEntityConverter(objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean(ExternalSiteAccountRepository.class)
    public ExternalSiteAccountRepository externalSiteAccountRepository(
            ExternalSiteAccountMapper mapper,
            ExternalAutomationEntityConverter converter
    ) {
        return new MybatisPlusExternalSiteAccountRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean(ExternalAuthChallengeRepository.class)
    public ExternalAuthChallengeRepository externalAuthChallengeRepository(
            ExternalAuthChallengeMapper mapper,
            ExternalAutomationEntityConverter converter
    ) {
        return new MybatisPlusExternalAuthChallengeRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean(ExternalAuthChallengeRetentionContributor.class)
    public ExternalAuthChallengeRetentionContributor externalAuthChallengeRetentionContributor(
            ExternalAuthChallengeMapper mapper
    ) {
        return new ExternalAuthChallengeRetentionContributor(mapper);
    }
}
