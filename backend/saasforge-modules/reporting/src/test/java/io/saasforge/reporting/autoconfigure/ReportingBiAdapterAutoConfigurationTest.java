package io.saasforge.reporting.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiMetrics;
import io.saasforge.bi.application.port.BiQueryCache;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.dataset.PublishedBiReadService;
import io.saasforge.bi.autoconfigure.BiRuntimeAutoConfiguration;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportDatasetLoadRequest;
import io.saasforge.reporting.application.port.ReportDatasetReleasePort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class ReportingBiAdapterAutoConfigurationTest {

    @Test
    void installedDatasetReadUsesTheApplicationReleaseResolver() {
        ReportDatasetReleasePort resolver = (security, bindingId, datasetVersionId) -> {
            assertThat(bindingId).isEqualTo(700L);
            assertThat(datasetVersionId).isEqualTo(101L);
            throw new IllegalStateException("release-resolver-called");
        };
        contextRunner
                .withBean(PublishedBiReadService.class, () -> mock(PublishedBiReadService.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(ReportDatasetReleasePort.class, () -> resolver)
                .run(context -> assertThatThrownBy(() -> context.getBean(ReportBiReadPort.class)
                        .loadPinnedDataset(null, new ReportDatasetLoadRequest(101L, Map.of(), false, 25, 700L)))
                        .hasMessage("release-resolver-called"));
    }

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
                .withBean(io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity.class,
                        () -> new io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity("report-test-node"))
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
            .withConfiguration(AutoConfigurations.of(ReportingBiAdapterAutoConfiguration.class))
            ;

    @Test
    void adapterIsAbsentWithoutPublishedBiReadService() {
        contextRunner.run(context -> assertThat(context).doesNotHaveBean(ReportBiReadPort.class));
    }

    @Test
    void adapterIsAbsentWhenBiEnabledButPublishedBiReadServiceIsMissing() {
        contextRunner
                .run(context -> assertThat(context).doesNotHaveBean(ReportBiReadPort.class));
    }

    @Test
    void adapterIsPresentWithPublishedBiReadService() {
        contextRunner
                .withBean(PublishedBiReadService.class, () -> mock(PublishedBiReadService.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(context -> assertThat(context).hasSingleBean(ReportBiReadPort.class));
    }

    @Test
    void adapterSeesPublishedBiReadServiceCreatedByBiRuntimeAutoConfiguration() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity.class,
                        () -> new io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity("report-test-node"))
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
                .withConfiguration(AutoConfigurations.of(
                        ReportingBiAdapterAutoConfiguration.class,
                        BiRuntimeAutoConfiguration.class))

                .withBean(BiDatasetRepository.class, () -> mock(BiDatasetRepository.class))
                .withBean(BiSemanticRepository.class, () -> mock(BiSemanticRepository.class))
                .withBean(BiDatasetQueryPort.class, () -> mock(BiDatasetQueryPort.class))
                .withBean(BiQueryCache.class, () -> mock(BiQueryCache.class))
                .withBean(BiMetrics.class, () -> mock(BiMetrics.class))
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(context -> assertThat(context)
                        .hasSingleBean(PublishedBiReadService.class)
                        .hasSingleBean(ReportBiReadPort.class));
    }
}
