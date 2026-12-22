package io.saasforge.contract.autoconfigure;

import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import io.saasforge.contract.adapter.persistence.mybatis.ContractTemplateContent;
import io.saasforge.contract.adapter.persistence.mybatis.ContractTemplateVersionEntity;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(before = ContractPersistenceAutoConfiguration.class)
public class ContractContentCacheAutoConfiguration {
    @Bean
    NativeMetadataContentDefinition<ContractTemplateVersionEntity> contractTemplateContentDefinition() { return ContractTemplateContent.DEFINITION; }
}
