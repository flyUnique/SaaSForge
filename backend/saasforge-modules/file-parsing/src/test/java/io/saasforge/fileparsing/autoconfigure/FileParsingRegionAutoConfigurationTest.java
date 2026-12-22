package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.region.WhitespaceFileParseRegionDetector;
import io.saasforge.fileparsing.adapter.region.QrAnchorFileParseRegionDetector;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseRegionDetector;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingRegionAutoConfigurationTest {
    @Test void localMechanismsAssembleWithoutExternalResources() throws Exception {
        runner().run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(WhitespaceFileParseRegionDetector.class)
                    .hasSingleBean(QrAnchorFileParseRegionDetector.class);
        });
    }

    @Test void scopedHttpAndChainMechanismsAssembleWithArtifactBoundary() throws Exception {
        runner().withBean(ObjectMapper.class, JsonMapper::new)
                .withBean(FileParseArtifactPort.class, () -> mock(FileParseArtifactPort.class))
                .run(context -> assertThat(context.getBeansOfType(FileParseRegionDetector.class).values())
                        .extracting(FileParseRegionDetector::detectorCode)
                        .containsExactlyInAnyOrder("local.whitespace", "local.qr-anchor", "service.http", "strategy.chain"));
    }

    @Test void serverServicePropertiesBindExactAppAndVersionWithoutExposingCredentials() throws Exception {
        runner().withBean(ObjectMapper.class, JsonMapper::new)
                .withBean(FileParseArtifactPort.class, () -> mock(FileParseArtifactPort.class))
                .withPropertyValues("saasforge.file-parsing.regions.services[0].app-id=2",
                        "saasforge.file-parsing.regions.services[0].code=fixture", "saasforge.file-parsing.regions.services[0].version=1",
                        "saasforge.file-parsing.regions.services[0].endpoint=http://127.0.0.1:1/detect",
                        "saasforge.file-parsing.regions.services[0].bearer-token=fixture-secret",
                        "saasforge.file-parsing.regions.services[0].connect-timeout=1s", "saasforge.file-parsing.regions.services[0].request-timeout=2s",
                        "saasforge.file-parsing.regions.services[0].maximum-request-bytes=10000", "saasforge.file-parsing.regions.services[0].maximum-response-bytes=10000")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var properties = context.getBean(FileParsingRegionProperties.class);
                    assertThat(properties.services()).hasSize(1);
                    assertThat(properties.services().getFirst().appId()).isEqualTo(2L);
                    assertThat(properties.toString()).doesNotContain("fixture-secret");
                });
    }

    private static Class<?> serviceConfiguration() throws Exception {
        return Class.forName("io.saasforge.fileparsing.autoconfigure.FileParsingRegionServiceAutoConfiguration");
    }

    private static ApplicationContextRunner runner() throws Exception {
        Class<?> configuration = null;
        try { configuration = Class.forName("io.saasforge.fileparsing.autoconfigure.FileParsingRegionAutoConfiguration"); }
        catch (ClassNotFoundException ignored) { }
        assertThat(configuration).as("region default assembly").isNotNull();
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(configuration, serviceConfiguration()));
    }
}
