package io.saasforge.document.autoconfigure;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.document.application.DocumentPublishedContentReader;
import io.saasforge.document.application.DocumentTemplateContentCodec;
import io.saasforge.document.application.DocumentTemplatePublicationService;
import io.saasforge.document.adapter.transaction.SpringTransactionalDocumentTemplatePublicationFinalizer;
import io.saasforge.document.port.DocumentTemplateMappingRepository;
import io.saasforge.document.port.DocumentTemplateRenderer;
import io.saasforge.document.port.DocumentTemplateRepository;
import io.saasforge.document.port.DocumentTemplatePublicationFinalizer;
import io.saasforge.document.port.DocumentTemplateRevisionRepository;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.autoconfigure.FileRuntimeAutoConfiguration;
import io.saasforge.security.AuthorizationPort;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {DocumentContentAutoConfiguration.class, DocumentPersistenceAutoConfiguration.class, FileRuntimeAutoConfiguration.class},
        afterName = "io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration", before = DocumentRuntimeAutoConfiguration.class)
@ConditionalOnBean({DocumentTemplateRevisionRepository.class, DocumentTemplateRepository.class, DocumentTemplateMappingRepository.class, DocumentTemplateContentCodec.class})
public class DocumentPublicationAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    DocumentPublishedContentReader documentPublishedContentReader(DocumentTemplateRevisionRepository revisions, DocumentTemplateContentCodec codec) {
        return new DocumentPublishedContentReader(revisions, codec);
    }
    @Bean @ConditionalOnBean(AuthorizationPort.class) @ConditionalOnMissingBean(DocumentTemplatePublicationFinalizer.class)
    DocumentTemplatePublicationFinalizer documentTemplatePublicationFinalizer(DocumentTemplateRevisionRepository revisions,
            AuthorizationPort authorization, DocumentTemplateContentCodec codec, Clock clock) {
        return new SpringTransactionalDocumentTemplatePublicationFinalizer(revisions, authorization, codec, clock);
    }
    @Bean @ConditionalOnBean({FileApplicationService.class, AuthorizationPort.class}) @ConditionalOnMissingBean
    DocumentTemplatePublicationService documentTemplatePublicationService(DocumentTemplateRepository templates, DocumentTemplateMappingRepository mappings,
            DocumentTemplateRevisionRepository revisions, FileApplicationService files, AuthorizationPort authorization, DocumentTemplateContentCodec codec,
            Clock clock, ObjectProvider<DocumentTemplateRenderer> renderers, DocumentTemplatePublicationFinalizer finalizer) {
        return new DocumentTemplatePublicationService(templates, mappings, revisions, files, authorization, codec, MybatisPlusIdGenerator::nextId, clock,
                () -> renderers.orderedStream().toList(), finalizer);
    }
}
