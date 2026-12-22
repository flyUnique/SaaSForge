package io.saasforge.app.notification.file;

import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.autoconfigure.FileRuntimeAutoConfiguration;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadatarelease.autoconfigure.MetadataReleasePersistenceAutoConfiguration;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.ReleaseAttachmentRepository;
import io.saasforge.notification.application.email.EmailTemplateConfigurationParser;
import io.saasforge.notification.autoconfigure.NotificationInstallationPersistenceAutoConfiguration;
import io.saasforge.notification.autoconfigure.NotificationRuntimeAutoConfiguration;
import io.saasforge.notification.port.MessageInstallationRepository;
import io.saasforge.notification.port.MessageTemplateInstallationFilePort;
import io.saasforge.notification.port.NotificationRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(before = io.saasforge.notification.autoconfigure.NotificationTemplateInstallationAutoConfiguration.class, after = {FileRuntimeAutoConfiguration.class, MetadataReleasePersistenceAutoConfiguration.class,
        NotificationInstallationPersistenceAutoConfiguration.class, NotificationRuntimeAutoConfiguration.class},
        afterName = "io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration")
@ConditionalOnBean({FileApplicationService.class, InstallationMaterialRepository.class, ReleaseAttachmentRepository.class,
        MessageInstallationRepository.class, NotificationRepository.class, MetadataOwnerAuthorizationPort.class, EmailTemplateConfigurationParser.class})
public class MessageTemplateInstallationFileAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    MessageTemplateInstallationFileAuthority messageTemplateInstallationFileAuthority(InstallationMaterialRepository materials,
            ReleaseAttachmentRepository transfers, MessageInstallationRepository publications, NotificationRepository templates,
            MetadataOwnerAuthorizationPort owners, EmailTemplateConfigurationParser email) {
        return new MessageTemplateInstallationFileAuthority(materials, transfers, publications, templates, owners, email);
    }
    @Bean @ConditionalOnMissingBean(MessageTemplateInstallationFilePort.class)
    MessageTemplateInstallationFilePort messageTemplateInstallationFilePort(MessageTemplateInstallationFileAuthority authority, FileApplicationService files) {
        return new MessageTemplateInstallationFileAdapter(authority, files);
    }
}
