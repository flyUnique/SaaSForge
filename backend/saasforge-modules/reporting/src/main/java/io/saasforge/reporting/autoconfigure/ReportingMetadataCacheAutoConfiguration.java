package io.saasforge.reporting.autoconfigure;

import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import io.saasforge.cache.autoconfigure.CacheCoreAutoConfiguration;
import io.saasforge.reporting.adapter.persistence.mybatis.ReportNativeMetadataDefinition;
import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportVersionEntity;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = CacheCoreAutoConfiguration.class, before = ReportingPersistenceAutoConfiguration.class)
public class ReportingMetadataCacheAutoConfiguration {
    @Bean
    NativeMetadataContentDefinition<ReportVersionEntity> reportNativeMetadataContentDefinition() {
        return ReportNativeMetadataDefinition.CONTENT;
    }
}
