package io.saasforge.app.metadatarelease.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.BiChartMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.BiDashboardApplicationContributor;
import io.saasforge.app.metadatarelease.adapter.BiDashboardMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.BiDimensionMetadataContributor;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRendererCatalogPort;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.release.BiDashboardInstallationService;
import io.saasforge.bi.autoconfigure.BiApplicationAutoConfiguration;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {BiApplicationAutoConfiguration.class, BiChartContributorConfiguration.class})
@ConditionalOnBean({BiDashboardInstallationService.class, BiChartMetadataContributor.class, BiDimensionMetadataContributor.class, BiDatasetRepository.class, BiSemanticRepository.class, BiChartRepository.class, BiDashboardRepository.class, BiDashboardRendererCatalogPort.class, PortableArtifactJson.class, ObjectMapper.class, Clock.class})
public class BiDashboardContributorConfiguration {
    @Bean
    @ConditionalOnMissingBean(BiDashboardMetadataContributor.class)
    BiDashboardMetadataContributor biDashboardMetadataContributor(BiDashboardInstallationService service, BiChartMetadataContributor charts, BiDimensionMetadataContributor dimensions, BiDashboardRendererCatalogPort renderers, PortableArtifactJson json, ObjectMapper mapper, Clock clock) {
        return new BiDashboardMetadataContributor(service, charts, dimensions, renderers, json, mapper, clock);
    }
    @Bean
    @ConditionalOnMissingBean(BiDashboardApplicationContributor.class)
    BiDashboardApplicationContributor biDashboardApplicationContributor(BiDashboardInstallationService service, BiDatasetRepository datasets, BiSemanticRepository semantics, BiChartRepository charts, BiDashboardRepository dashboards) {
        return new BiDashboardApplicationContributor(service, datasets, semantics, charts, dashboards);
    }
}
