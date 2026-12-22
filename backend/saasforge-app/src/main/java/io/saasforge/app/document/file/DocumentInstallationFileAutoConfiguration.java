package io.saasforge.app.document.file;

import io.saasforge.document.application.DocumentTemplateContentCodec;
import io.saasforge.document.autoconfigure.DocumentContentAutoConfiguration;
import io.saasforge.document.autoconfigure.DocumentInstallationPersistenceAutoConfiguration;
import io.saasforge.document.autoconfigure.DocumentInstallationServicesAutoConfiguration;
import io.saasforge.document.autoconfigure.DocumentRuntimeAutoConfiguration;
import io.saasforge.document.port.DocumentTemplateInstallationRepository;
import io.saasforge.document.port.DocumentTemplateRenderer;
import io.saasforge.document.port.DocumentTemplateRevisionRepository;
import io.saasforge.document.port.DocumentTemplateVariableExtractor;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.autoconfigure.FileRuntimeAutoConfiguration;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadatarelease.autoconfigure.MetadataReleasePersistenceAutoConfiguration;
import io.saasforge.metadatarelease.autoconfigure.NativeInstallationJournalAutoConfiguration;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.ReleaseAttachmentRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(before=DocumentInstallationServicesAutoConfiguration.class,
        after={DocumentContentAutoConfiguration.class,DocumentInstallationPersistenceAutoConfiguration.class,DocumentRuntimeAutoConfiguration.class,
                FileRuntimeAutoConfiguration.class,MetadataReleasePersistenceAutoConfiguration.class,NativeInstallationJournalAutoConfiguration.class},
        afterName="io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration")
@ConditionalOnBean({DocumentTemplateInstallationRepository.class,DocumentTemplateRevisionRepository.class,InstallationMaterialRepository.class,
        ReleaseAttachmentRepository.class,FileApplicationService.class,MetadataOwnerAuthorizationPort.class,DocumentTemplateContentCodec.class,NativeInstallationJournal.class})
public class DocumentInstallationFileAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    DocumentInstallationFileAdapter documentInstallationFileAdapter(DocumentTemplateInstallationRepository nativeRows,DocumentTemplateRevisionRepository revisions,
            InstallationMaterialRepository materials,ReleaseAttachmentRepository transfers,FileApplicationService files,MetadataOwnerAuthorizationPort owners,
            DocumentTemplateContentCodec codec,NativeInstallationJournal journal,ObjectProvider<DocumentTemplateRenderer> renderers,ObjectProvider<DocumentTemplateVariableExtractor> extractors) {
        return new DocumentInstallationFileAdapter(nativeRows,revisions,materials,transfers,files,owners,codec,journal,
                () -> renderers.orderedStream().toList(),() -> extractors.orderedStream().toList());
    }
}
