package io.saasforge.app.metadatarelease;

import io.saasforge.app.metadatarelease.adapter.ExchangeInstallationWorkbookAdapter;
import io.saasforge.app.metadatarelease.config.ExchangeInstallationFileConfiguration;
import io.saasforge.metadatarelease.core.ReleaseAttachmentService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class ExchangeInstallationFileConfigurationTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ExchangeInstallationFileConfiguration.class));

    @Test
    void requiresTheRealSharedAttachmentServiceAndDoesNotReadFilesDuringAssembly() {
        context.run(result -> assertThat(result).doesNotHaveBean(ExchangeInstallationWorkbookAdapter.class));
        var attachments = mock(ReleaseAttachmentService.class);
        context.withBean(ReleaseAttachmentService.class, () -> attachments).run(result -> {
            assertThat(result).hasSingleBean(ExchangeInstallationWorkbookAdapter.class);
            verifyNoInteractions(attachments);
        });
    }
}
