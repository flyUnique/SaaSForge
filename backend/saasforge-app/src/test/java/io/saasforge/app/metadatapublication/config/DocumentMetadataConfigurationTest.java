package io.saasforge.app.metadatapublication.config;

import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.document.application.DocumentTemplateContentCodec;
import io.saasforge.document.application.DocumentTemplatePublicationService;
import io.saasforge.document.port.DocumentTemplateRevisionRepository;
import io.saasforge.metadatachange.port.MetadataVersionProvider;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

class DocumentMetadataConfigurationTest {
    @Test void oneNativeProviderRegistersBothHistoryAndPublicationWithTheSharedSnapshotCodec() {
        var snapshots = spy(new MetadataSnapshotCodec());
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(DocumentMetadataConfiguration.class))
                .withBean(DocumentTemplateRevisionRepository.class, () -> mock(DocumentTemplateRevisionRepository.class))
                .withBean(DocumentTemplatePublicationService.class, () -> mock(DocumentTemplatePublicationService.class))
                .withBean(DocumentTemplateContentCodec.class, () -> new DocumentTemplateContentCodec(new tools.jackson.databind.json.JsonMapper()))
                .withBean(MetadataSnapshotCodec.class, () -> snapshots)
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(MetadataVersionProvider.class)
                            .hasSingleBean(MetadataPublicationProvider.class);
                    verify(snapshots).withMaximumBytes(MetadataSnapshotCodec.MAXIMUM_PROJECTION_BYTES);
                });
    }
    @Test void noDocumentModuleDoesNotExposeEmptyPublisher() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(DocumentMetadataConfiguration.class))
                .run(c -> assertThat(c).hasNotFailed().doesNotHaveBean(MetadataPublicationProvider.class));
    }
}
