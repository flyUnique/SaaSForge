package io.saasforge.document.autoconfigure;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.document.application.DocumentTemplateContentCodec;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.document.port.DocumentInstallationPublicationFiles;
import io.saasforge.document.port.DocumentInstallationValidator;
import io.saasforge.document.port.DocumentTemplateInstallationRepository;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@AutoConfiguration(after = {DocumentInstallationPersistenceAutoConfiguration.class, DocumentPublicationAutoConfiguration.class},
        afterName = "io.saasforge.metadatarelease.autoconfigure.NativeInstallationJournalAutoConfiguration")
@ConditionalOnBean({DocumentTemplateInstallationRepository.class, MetadataOwnerAuthorizationPort.class, NativeInstallationJournal.class,
        DocumentTemplateContentCodec.class, DocumentInstallationValidator.class, DocumentInstallationPublicationFiles.class, PlatformTransactionManager.class})
public class DocumentInstallationServicesAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    DocumentTemplateInstallationService documentTemplateInstallationService(DocumentTemplateInstallationRepository repository,
            MetadataOwnerAuthorizationPort authority, NativeInstallationJournal journal, DocumentTemplateContentCodec codec,
            DocumentInstallationValidator validator, DocumentInstallationPublicationFiles files, PlatformTransactionManager manager, Clock clock) {
        return new DocumentTemplateInstallationService(repository, authority, journal, codec, validator, files, new TransactionTemplate(manager), clock, MybatisPlusIdGenerator::nextId);
    }
}
