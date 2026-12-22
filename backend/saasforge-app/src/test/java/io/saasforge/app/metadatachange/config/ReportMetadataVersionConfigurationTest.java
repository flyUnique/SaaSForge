package io.saasforge.app.metadatachange.config;

import io.saasforge.app.metadatachange.adapter.ReportMetadataVersionProvider;
import io.saasforge.metadatachange.autoconfigure.MetadataChangeRuntimeAutoConfiguration;
import io.saasforge.metadatachange.core.MetadataResourceRegistry;
import io.saasforge.metadatachange.port.MetadataRevisionReader;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import java.time.Clock;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ReportMetadataVersionConfigurationTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ReportMetadataVersionConfiguration.class,
                    MetadataChangeRuntimeAutoConfiguration.class))
            .withBean(MetadataRevisionRepository.class, () -> mock(MetadataRevisionRepository.class))
            .withBean(Clock.class, Clock::systemUTC);

    @Test void applicationAssemblyExposesReportThroughTheCommonReaderWithoutSchemaRegistration() {
        context.withBean(ReportDefinitionRepository.class, () -> mock(ReportDefinitionRepository.class))
                .withBean(ReportVersionRepository.class, () -> mock(ReportVersionRepository.class))
                .withBean(ReportCanonicalJson.class, ReportCanonicalJson::new)
                .run(c -> {
                    assertThat(c).hasNotFailed().hasSingleBean(ReportMetadataVersionProvider.class)
                            .hasSingleBean(MetadataRevisionReader.class);
                    assertThat(c.getBean(MetadataResourceRegistry.class).nativeProvider("REPORT"))
                            .contains(c.getBean(ReportMetadataVersionProvider.class));
                });
    }

    @Test void noMetadataRuntimeDoesNotLeaveAnUnsatisfiedCodecDependency() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ReportMetadataVersionConfiguration.class,
                        MetadataChangeRuntimeAutoConfiguration.class))
                .withBean(ReportDefinitionRepository.class, () -> mock(ReportDefinitionRepository.class))
                .withBean(ReportVersionRepository.class, () -> mock(ReportVersionRepository.class))
                .withBean(ReportCanonicalJson.class, ReportCanonicalJson::new)
                .run(c -> assertThat(c).hasNotFailed().doesNotHaveBean(ReportMetadataVersionProvider.class));
    }

    @Test void reportingUnavailableDoesNotClaimItsVersionSource() {
        context.run(c -> {
            assertThat(c).hasNotFailed().doesNotHaveBean(ReportMetadataVersionProvider.class);
            assertThat(c.getBean(MetadataResourceRegistry.class).nativeProvider("REPORT")).isEmpty();
        });
    }
}
