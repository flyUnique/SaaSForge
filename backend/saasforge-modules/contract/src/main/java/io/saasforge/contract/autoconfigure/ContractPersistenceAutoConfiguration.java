package io.saasforge.contract.autoconfigure;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.contract.adapter.persistence.mybatis.ContractSealProfileMapper;
import io.saasforge.contract.adapter.persistence.mybatis.ContractInstanceMapper;
import io.saasforge.contract.adapter.persistence.mybatis.ContractSignerProfileMapper;
import io.saasforge.contract.adapter.persistence.mybatis.ContractSigningAuthorizationMapper;
import io.saasforge.contract.adapter.persistence.mybatis.ContractSigningEntityMapper;
import io.saasforge.contract.adapter.persistence.mybatis.MybatisPlusContractSigningIdentityRepositories;
import io.saasforge.contract.adapter.persistence.mybatis.MybatisPlusContractInstanceRepository;
import io.saasforge.contract.adapter.persistence.mybatis.ContractTemplateMapper;
import io.saasforge.contract.adapter.persistence.mybatis.ContractTemplateOptionMapper;
import io.saasforge.contract.adapter.persistence.mybatis.ContractTemplateVersionMapper;
import io.saasforge.contract.adapter.persistence.mybatis.MybatisPlusContractTemplateRepositories;
import io.saasforge.contract.port.ContractSealProfileRepository;
import io.saasforge.contract.port.ContractInstanceRepository;
import io.saasforge.contract.port.ContractSignerProfileRepository;
import io.saasforge.contract.port.ContractSigningAuthorizationRepository;
import io.saasforge.contract.port.ContractSigningEntityRepository;
import io.saasforge.contract.port.ContractTemplateOptionRepository;
import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import tools.jackson.databind.ObjectMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = MybatisPlusAutoConfiguration.class)
@ConditionalOnClass({SqlSessionFactory.class, ContractSigningEntityMapper.class})
@ConditionalOnBean(SqlSessionFactory.class)
public class ContractPersistenceAutoConfiguration {

    @Bean
    public static MapperScannerConfigurer contractMapperScannerConfigurer() {
        MapperScannerConfigurer configurer = new MapperScannerConfigurer();
        configurer.setBasePackage(ContractSigningEntityMapper.class.getPackageName());
        configurer.setAnnotationClass(Mapper.class);
        return configurer;
    }

    @Bean
    @ConditionalOnMissingBean(ContractInstanceRepository.class)
    ContractInstanceRepository contractInstanceRepository(
            ContractInstanceMapper mapper,
            ObjectMapper objectMapper
    ) {
        return new MybatisPlusContractInstanceRepository(mapper, objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    MybatisPlusContractSigningIdentityRepositories contractSigningIdentityRepositories(
            ContractSigningEntityMapper entityMapper,
            ContractSignerProfileMapper signerMapper,
            ContractSigningAuthorizationMapper authorizationMapper,
            ContractSealProfileMapper sealMapper
    ) {
        return new MybatisPlusContractSigningIdentityRepositories(
                entityMapper,
                signerMapper,
                authorizationMapper,
                sealMapper
        );
    }

    @Bean
    @ConditionalOnMissingBean(ContractSigningEntityRepository.class)
    ContractSigningEntityRepository contractSigningEntityRepository(
            MybatisPlusContractSigningIdentityRepositories repositories
    ) {
        return repositories.entities();
    }

    @Bean
    @ConditionalOnMissingBean(ContractSignerProfileRepository.class)
    ContractSignerProfileRepository contractSignerProfileRepository(
            MybatisPlusContractSigningIdentityRepositories repositories
    ) {
        return repositories.signers();
    }

    @Bean
    @ConditionalOnMissingBean(ContractSigningAuthorizationRepository.class)
    ContractSigningAuthorizationRepository contractSigningAuthorizationRepository(
            MybatisPlusContractSigningIdentityRepositories repositories
    ) {
        return repositories.authorizations();
    }

    @Bean
    @ConditionalOnMissingBean(ContractSealProfileRepository.class)
    ContractSealProfileRepository contractSealProfileRepository(
            MybatisPlusContractSigningIdentityRepositories repositories
    ) {
        return repositories.seals();
    }

    @Bean
    @ConditionalOnMissingBean
    MybatisPlusContractTemplateRepositories contractTemplateRepositories(
            ContractTemplateMapper templateMapper,
            ContractTemplateVersionMapper versionMapper,
            ContractTemplateOptionMapper optionMapper,
            ObjectMapper objectMapper,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.cache.adapter.metadata.NativeMetadataContentCache> contentCache
    ) {
        return new MybatisPlusContractTemplateRepositories(
                templateMapper,
                versionMapper,
                optionMapper,
                objectMapper,
                contentCache.getIfAvailable()
        );
    }

    @Bean
    @ConditionalOnMissingBean(ContractTemplateRepository.class)
    ContractTemplateRepository contractTemplateRepository(MybatisPlusContractTemplateRepositories repositories) {
        return repositories.templates();
    }

    @Bean
    @ConditionalOnMissingBean(ContractTemplateVersionRepository.class)
    ContractTemplateVersionRepository contractTemplateVersionRepository(
            MybatisPlusContractTemplateRepositories repositories
    ) {
        return repositories.versions();
    }

    @Bean
    @ConditionalOnMissingBean(ContractTemplateOptionRepository.class)
    ContractTemplateOptionRepository contractTemplateOptionRepository(
            MybatisPlusContractTemplateRepositories repositories
    ) {
        return repositories.options();
    }
}
