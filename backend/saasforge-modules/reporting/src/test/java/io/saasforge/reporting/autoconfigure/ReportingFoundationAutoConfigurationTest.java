package io.saasforge.reporting.autoconfigure;

import io.saasforge.reporting.config.ReportingProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

class ReportingFoundationAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
                .withBean(io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity.class,
                        () -> new io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity("report-test-node"))
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
            .withConfiguration(AutoConfigurations.of(ReportingFoundationAutoConfiguration.class));

    @Test
    void defaultReportingRegistersDatasetExecutorWithoutModuleConfiguration() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasBean("reportingDatasetExecutor");
        });
    }

    @Test
    void enabledReportingRegistersFoundationRuntimeBeans() {
        contextRunner
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ReportingProperties.class);
                    assertThat(context).hasSingleBean(Clock.class);
                    assertThat(context).hasBean("reportingIdSupplier");
                    assertThat(context).hasBean("reportingDatasetExecutor");
                    assertThat(context.getBean("reportingIdSupplier")).isInstanceOf(Supplier.class);
                    assertThat(context.getBean("reportingDatasetExecutor"))
                            .isInstanceOf(ThreadPoolExecutor.class);
                    assertThat(((ThreadPoolExecutor) context.getBean("reportingDatasetExecutor"))
                            .getMaximumPoolSize()).isEqualTo(4);
                });
    }

    @Test
    void invalidEnabledConfigurationFailsWhenAllFoundationBeansAreCustom() {
        contextRunner
                .withPropertyValues(
                        "saasforge.reporting.runtime.dataset-concurrency=5"
                )
                .withBean(Clock.class, Clock::systemUTC)
                .withBean("reportingIdSupplier", Supplier.class, () -> (Supplier<Long>) () -> 1L)
                .withBean(
                        "reportingDatasetExecutor",
                        ThreadPoolExecutor.class,
                        () -> new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>())
                )
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasRootCauseMessage(
                            "runtime.datasetConcurrency must not exceed 4"
                    );
                });
    }

    @Test
    void contextCloseTerminatesDatasetExecutor() {
        ThreadPoolExecutor[] executor = new ThreadPoolExecutor[1];

        contextRunner
                .run(context -> executor[0] = context.getBean("reportingDatasetExecutor", ThreadPoolExecutor.class));

        assertThat(executor[0].isShutdown()).isTrue();
    }
}
