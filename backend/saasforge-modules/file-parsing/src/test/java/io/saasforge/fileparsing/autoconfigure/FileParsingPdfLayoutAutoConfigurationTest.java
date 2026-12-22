package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.port.FileParseWorkloadGuard;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingPdfLayoutAutoConfigurationTest {
    @Test
    void registersNativePdfLayoutWithoutOcr() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(FileParsingLayoutAutoConfiguration.class))
                .withBean(FileParseArtifactPort.class, () -> mock(FileParseArtifactPort.class))
                .withBean(FileParseWorkloadGuard.class, FileParseWorkloadGuard::unlimited)
                .withBean(ObjectMapper.class, JsonMapper::new)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBeansOfType(FileParseStageProcessor.class).values())
                            .extracting(FileParseStageProcessor::processorCode)
                            .containsExactly("document.pdf-layout-extract");
                });
    }
}
