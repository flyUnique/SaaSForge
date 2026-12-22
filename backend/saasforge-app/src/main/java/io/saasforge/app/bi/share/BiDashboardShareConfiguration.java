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
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
public class BiDashboardShareConfiguration {
    @Bean
    BiShareIssuerContextPort biShareIssuerContextPort(IamAuthenticationService authentication, AppContextResolver apps) {
        return new IamBiShareIssuerContextAdapter(authentication, apps);
    }

    @Bean
    BiShareQueryAuthorityPort biShareQueryAuthorityPort(PublishedExchangeQueryReadService queries) {
        return new ExchangeBiShareQueryAuthorityAdapter(queries);
    }

    @Bean
    BiDashboardShareAuthorityService biDashboardShareAuthorityService(PublishedDashboardQueryService dashboards,
            BiChartRepository charts, BiDatasetRepository datasets, BiShareQueryAuthorityPort queries,
            BiShareIssuerContextPort issuers, Clock clock) {
        return new BiDashboardShareAuthorityService(dashboards, charts, datasets, queries, issuers, clock);
    }
}
