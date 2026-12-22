package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.metadatarelease.adapter.MessageTemplatePortableArtifactExporter;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.autoconfigure.FileRuntimeAutoConfiguration;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.notification.application.MessageTemplateInstallationService;
import io.saasforge.notification.autoconfigure.NotificationTemplateInstallationAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {NotificationTemplateInstallationAutoConfiguration.class, IamPersistenceAutoConfiguration.class,
        FileRuntimeAutoConfiguration.class, MetadataReleaseJsonConfiguration.class})
@ConditionalOnBean({MessageTemplateInstallationService.class, FileApplicationService.class, IamAuthenticationService.class, PortableArtifactJson.class})
public class MessageTemplateSourceConfiguration {
    @Bean
    @ConditionalOnMissingBean
    MessageTemplatePortableArtifactExporter messageTemplatePortableArtifactExporter(MessageTemplateInstallationService service,
            FileApplicationService files, IamAuthenticationService authentication, PortableArtifactJson json) {
        return new MessageTemplatePortableArtifactExporter(service, files, authentication, json);
    }
}
