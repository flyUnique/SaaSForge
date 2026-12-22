package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.file.application.FileApplicationService;
import io.saasforge.fileparsing.adapter.capability.NativeFileParseInputAdapter;
import io.saasforge.fileparsing.adapter.capability.NativeDocumentPreparseProcessor;
import io.saasforge.fileparsing.adapter.capability.NativeDocumentExtractProcessor;
import io.saasforge.fileparsing.application.source.FileParseUrlSubmissionService;
import io.saasforge.fileparsing.application.request.FileParseBusinessSubmissionService;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseInputBindingPort;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseSourceIntakePort;
import io.saasforge.fileparsing.port.FileParseUrlDownloader;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import java.net.URI;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class FileParsingSourceCapabilitiesAutoConfigurationTest {
    @Test void nativeCapabilitiesAssembleWithRealPortAndRegisterAllFormats() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingNativeAutoConfiguration.class))
                .withBean(FileParseArtifactPort.class, () -> mock(FileParseArtifactPort.class)).run(context -> {
                    assertThat(context).hasSingleBean(NativeFileParseInputAdapter.class).hasSingleBean(NativeDocumentPreparseProcessor.class)
                            .hasSingleBean(NativeDocumentExtractProcessor.class);
                    assertThat(context.getBean(NativeFileParseInputAdapter.class).supportedContentTypes())
                            .containsExactlyInAnyOrder("text/plain", "application/json", "text/csv");
                });
    }

    @Test void urlIntakeAssemblesWithoutDependingOnItsOwnBeanConditionsAndDeniesUnregisteredHosts() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingSourceIntakeAutoConfiguration.class))
                .withBean(io.saasforge.file.port.FileRepository.class, () -> mock(io.saasforge.file.port.FileRepository.class))
                .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
                .withBean(FileParseInputBindingPort.class, () -> mock(FileParseInputBindingPort.class))
                .withBean(FileParseProfileRepository.class, () -> mock(FileParseProfileRepository.class))
                .withBean(FileParseBusinessHandlerRegistry.class, () -> new FileParseBusinessHandlerRegistry(List.of()))
                .withBean(FileParseBusinessSubmissionService.class, () -> mock(FileParseBusinessSubmissionService.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(FileParseSourceIntakePort.class).hasSingleBean(FileParseUrlSubmissionService.class)
                            .hasSingleBean(FileParseUrlDownloader.class);
                    assertThatThrownBy(() -> context.getBean(FileParseUrlDownloader.class).download(URI.create("https://unapproved.invalid/file")))
                            .hasMessageContaining("host");
                });
    }
}
