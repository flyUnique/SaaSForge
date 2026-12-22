package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.metadatarelease.adapter.ExchangeInstallationWorkbookAdapter;
import io.saasforge.metadatarelease.core.ReleaseAttachmentService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = MetadataReleaseFileConfiguration.class)
public class ExchangeInstallationFileConfiguration {
    @Bean
    @ConditionalOnBean(ReleaseAttachmentService.class)
    @ConditionalOnMissingBean
    ExchangeInstallationWorkbookAdapter exchangeInstallationWorkbookAdapter(ReleaseAttachmentService attachments) {
        return new ExchangeInstallationWorkbookAdapter(attachments);
    }
}
