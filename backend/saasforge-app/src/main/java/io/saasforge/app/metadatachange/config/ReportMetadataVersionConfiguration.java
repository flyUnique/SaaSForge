package io.saasforge.app.metadatachange.config;

import io.saasforge.app.metadatachange.adapter.ReportMetadataVersionProvider;
import io.saasforge.metadatachange.autoconfigure.MetadataChangeRuntimeAutoConfiguration;
import io.saasforge.metadatachange.autoconfigure.MetadataChangePersistenceAutoConfiguration;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.autoconfigure.ReportingPersistenceAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {ReportingPersistenceAutoConfiguration.class, MetadataChangePersistenceAutoConfiguration.class},
        before = MetadataChangeRuntimeAutoConfiguration.class)
@ConditionalOnBean({ReportDefinitionRepository.class, ReportVersionRepository.class, ReportCanonicalJson.class, MetadataRevisionRepository.class})
public class ReportMetadataVersionConfiguration {
    @Bean
    @ConditionalOnMissingBean(ReportMetadataVersionProvider.class)
    ReportMetadataVersionProvider reportMetadataVersionProvider(ReportDefinitionRepository definitions,
            ReportVersionRepository versions, ReportCanonicalJson json, MetadataSnapshotCodec codec) {
        return new ReportMetadataVersionProvider(definitions, versions, new ReportAccessPolicy(), json, codec);
    }
}
