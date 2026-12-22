package io.saasforge.app.bi.share;

import io.saasforge.bi.application.dashboard.BiDashboardShareAuthorityService;
import io.saasforge.bi.application.dashboard.PublishedDashboardQueryService;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiShareIssuerContextPort;
import io.saasforge.bi.application.port.BiShareQueryAuthorityPort;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class BiDashboardShareConfigurationTest {
    @Test
    void assemblesAuthorityAndItsPortsWithoutSelfConditionalRegistration() {
        new ApplicationContextRunner().withUserConfiguration(BiDashboardShareConfiguration.class)
                .withBean(PublishedDashboardQueryService.class, () -> mock(PublishedDashboardQueryService.class))
                .withBean(BiChartRepository.class, () -> mock(BiChartRepository.class))
                .withBean(BiDatasetRepository.class, () -> mock(BiDatasetRepository.class))
                .withBean(PublishedExchangeQueryReadService.class, () -> mock(PublishedExchangeQueryReadService.class))
                .withBean(IamAuthenticationService.class, () -> mock(IamAuthenticationService.class))
                .withBean(AppContextResolver.class, () -> mock(AppContextResolver.class))
                .withBean(Clock.class, Clock::systemUTC)
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(BiDashboardShareAuthorityService.class);
                    assertThat(context.getBean(BiShareIssuerContextPort.class)).isInstanceOf(IamBiShareIssuerContextAdapter.class);
                    assertThat(context.getBean(BiShareQueryAuthorityPort.class)).isInstanceOf(ExchangeBiShareQueryAuthorityAdapter.class);
                });
    }
}
