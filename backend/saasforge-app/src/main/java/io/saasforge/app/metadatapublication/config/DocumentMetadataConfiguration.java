package io.saasforge.app.metadatapublication.config;

import io.saasforge.app.metadatapublication.adapter.document.DocumentTemplateMetadataProvider;
import io.saasforge.document.application.DocumentTemplateContentCodec;
import io.saasforge.document.application.DocumentTemplatePublicationService;
import io.saasforge.document.autoconfigure.DocumentPublicationAutoConfiguration;
import io.saasforge.document.port.DocumentTemplateRevisionRepository;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = DocumentPublicationAutoConfiguration.class,
        beforeName = {"io.saasforge.metadatachange.autoconfigure.MetadataChangeRuntimeAutoConfiguration",
                "io.saasforge.app.metadatapublication.config.MetadataPublicationConfiguration"})
@ConditionalOnBean({DocumentTemplateRevisionRepository.class, DocumentTemplatePublicationService.class})
public class DocumentMetadataConfiguration {
    @Bean DocumentTemplateMetadataProvider documentTemplateMetadataProvider(DocumentTemplateRevisionRepository revisions,
            DocumentTemplatePublicationService publications, DocumentTemplateContentCodec codec,
            ObjectProvider<MetadataSnapshotCodec> snapshots) {
        return new DocumentTemplateMetadataProvider(revisions, publications, codec,
                snapshots.getIfAvailable(MetadataSnapshotCodec::new));
    }
}
