package io.saasforge.app.metadatapublication.config;

import io.saasforge.metadatachange.port.MetadataRevisionReader;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationService;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MetadataPublicationConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(MetadataPublicationConfiguration.class));

    @Test void registersCoordinatorWithAuthoritativeReaderAndNoAuditOrTransactionDependency() {
        runner.run(context -> assertThat(context).doesNotHaveBean(MetadataPublicationService.class));
        ready().run(context -> assertThat(context).hasSingleBean(MetadataPublicationService.class));
    }

    @Test void duplicatePublicationOwnershipFailsAtStartup() {
        var first = mock(MetadataPublicationProvider.class);
        var second = mock(MetadataPublicationProvider.class);
        when(first.resourceType()).thenReturn("REPORT");
        when(second.resourceType()).thenReturn("REPORT");
        ready().withBean("first", MetadataPublicationProvider.class, () -> first)
                .withBean("second", MetadataPublicationProvider.class, () -> second)
                .run(context -> assertThat(context).hasFailed());
    }
    private ApplicationContextRunner ready() {
        return runner.withBean(MetadataRevisionReader.class, () -> mock(MetadataRevisionReader.class));
    }

}
