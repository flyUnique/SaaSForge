package io.saasforge.ledger;

import io.saasforge.bi.application.dataset.PublishedBiReadService;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.ledger.adapter.bi.BiLedgerSource;
import io.saasforge.ledger.autoconfigure.LedgerBiAutoConfiguration;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class LedgerBiAutoConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(LedgerBiAutoConfiguration.class))
            .withBean(PublishedBiReadService.class, () -> mock(PublishedBiReadService.class))
            .withBean(BiDatasetRepository.class, () -> mock(BiDatasetRepository.class))
            .withBean(BiDatasetQueryPort.class, () -> mock(BiDatasetQueryPort.class));

    @Test
    void usesConfiguredPublicReadPortWithoutConstructingAnAdapter() {
        var configured = mock(ReportBiReadPort.class);
        runner.withBean(ReportBiReadPort.class, () -> configured).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(BiLedgerSource.class);
            assertThat(ReflectionTestUtils.getField(context.getBean(BiLedgerSource.class), "adapter"))
                    .isSameAs(configured);
        });
    }

    @Test
    void doesNotInventAnUnconfiguredReportingPort() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(BiLedgerSource.class));
    }
}
