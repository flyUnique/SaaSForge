package io.saasforge.app.metadatachange.config;

import io.saasforge.app.metadatachange.adapter.contract.ContractTemplateMetadataVersionProvider;
import io.saasforge.contract.autoconfigure.ContractPersistenceAutoConfiguration;
import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.metadatachange.autoconfigure.MetadataChangePersistenceAutoConfiguration;
import io.saasforge.metadatachange.autoconfigure.MetadataChangeRuntimeAutoConfiguration;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {ContractPersistenceAutoConfiguration.class, MetadataChangePersistenceAutoConfiguration.class},
        before = MetadataChangeRuntimeAutoConfiguration.class)
@ConditionalOnBean({ContractTemplateRepository.class, ContractTemplateVersionRepository.class, MetadataRevisionRepository.class})
public class ContractTemplateMetadataVersionConfiguration {
    @Bean
    @ConditionalOnMissingBean(ContractTemplateMetadataVersionProvider.class)
    ContractTemplateMetadataVersionProvider contractTemplateMetadataVersionProvider(ContractTemplateRepository p0, ContractTemplateVersionRepository p1, MetadataSnapshotCodec codec) {
        return new ContractTemplateMetadataVersionProvider(p0, p1, codec);
    }
}
