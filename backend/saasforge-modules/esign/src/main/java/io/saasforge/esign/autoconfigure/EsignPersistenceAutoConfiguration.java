package io.saasforge.esign.autoconfigure;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.esign.adapter.persistence.mybatis.EsignCallbackRecordMapper;
import io.saasforge.esign.adapter.persistence.mybatis.EsignFlowMapper;
import io.saasforge.esign.adapter.persistence.mybatis.EsignProviderSealBindingMapper;
import io.saasforge.esign.adapter.persistence.mybatis.EsignProviderSubjectBindingMapper;
import io.saasforge.esign.adapter.persistence.mybatis.EsignSignFieldMapper;
import io.saasforge.esign.adapter.persistence.mybatis.EsignSignerMapper;
import io.saasforge.esign.adapter.persistence.mybatis.MybatisPlusEsignCallbackRecordRepository;
import io.saasforge.esign.adapter.persistence.mybatis.MybatisPlusEsignFlowRepository;
import io.saasforge.esign.adapter.persistence.mybatis.MybatisPlusEsignProviderBindingRepositories;
import io.saasforge.esign.adapter.persistence.mybatis.MybatisPlusEsignSignFieldRepository;
import io.saasforge.esign.adapter.persistence.mybatis.MybatisPlusEsignSignerRepository;
import io.saasforge.esign.port.EsignCallbackRecordRepository;
import io.saasforge.esign.port.EsignFlowRepository;
import io.saasforge.esign.port.EsignProviderSealBindingRepository;
import io.saasforge.esign.port.EsignProviderSubjectBindingRepository;
import io.saasforge.esign.port.EsignSignFieldRepository;
import io.saasforge.esign.port.EsignSignerRepository;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = MybatisPlusAutoConfiguration.class)
@ConditionalOnClass({SqlSessionFactory.class, EsignFlowMapper.class, EsignCallbackRecordMapper.class})
@ConditionalOnBean(SqlSessionFactory.class)
public class EsignPersistenceAutoConfiguration {

    @Bean
    public static MapperScannerConfigurer esignMapperScannerConfigurer() {
        MapperScannerConfigurer configurer = new MapperScannerConfigurer();
        configurer.setBasePackage(EsignFlowMapper.class.getPackageName());
        configurer.setAnnotationClass(Mapper.class);
        return configurer;
    }

    @Bean
    @ConditionalOnMissingBean(EsignFlowRepository.class)
    EsignFlowRepository esignFlowRepository(EsignFlowMapper mapper, ObjectMapper objectMapper) {
        return new MybatisPlusEsignFlowRepository(mapper, objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean(EsignCallbackRecordRepository.class)
    EsignCallbackRecordRepository esignCallbackRecordRepository(
            EsignCallbackRecordMapper mapper,
            ObjectMapper objectMapper
    ) {
        return new MybatisPlusEsignCallbackRecordRepository(mapper, objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean(EsignSignerRepository.class)
    EsignSignerRepository esignSignerRepository(EsignSignerMapper mapper) {
        return new MybatisPlusEsignSignerRepository(mapper);
    }

    @Bean
    @ConditionalOnMissingBean(EsignSignFieldRepository.class)
    EsignSignFieldRepository esignSignFieldRepository(EsignSignFieldMapper mapper) {
        return new MybatisPlusEsignSignFieldRepository(mapper);
    }

    @Bean
    @ConditionalOnMissingBean
    MybatisPlusEsignProviderBindingRepositories esignProviderBindingRepositories(
            EsignProviderSubjectBindingMapper subjectMapper,
            EsignProviderSealBindingMapper sealMapper
    ) {
        return new MybatisPlusEsignProviderBindingRepositories(subjectMapper, sealMapper);
    }

    @Bean
    @ConditionalOnMissingBean(EsignProviderSubjectBindingRepository.class)
    EsignProviderSubjectBindingRepository esignProviderSubjectBindingRepository(
            MybatisPlusEsignProviderBindingRepositories repositories
    ) {
        return repositories.subjects();
    }

    @Bean
    @ConditionalOnMissingBean(EsignProviderSealBindingRepository.class)
    EsignProviderSealBindingRepository esignProviderSealBindingRepository(
            MybatisPlusEsignProviderBindingRepositories repositories
    ) {
        return repositories.seals();
    }
}
