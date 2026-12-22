package io.saasforge.app.metadatarelease.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.BiChartApplicationContributor;
import io.saasforge.app.metadatarelease.adapter.BiChartMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.BiDatasetMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.BiDimensionMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.BiMetricMetadataContributor;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.release.BiChartInstallationService;
import io.saasforge.bi.autoconfigure.BiApplicationAutoConfiguration;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {BiApplicationAutoConfiguration.class, BiDimensionContributorConfiguration.class})
@ConditionalOnBean({BiChartInstallationService.class, BiDatasetMetadataContributor.class, BiDimensionMetadataContributor.class, BiMetricMetadataContributor.class, BiDatasetRepository.class, BiSemanticRepository.class, BiChartRepository.class, PortableArtifactJson.class, ObjectMapper.class, Clock.class})
public class BiChartContributorConfiguration {
    @Bean
    @ConditionalOnMissingBean(BiChartMetadataContributor.class)
    BiChartMetadataContributor biChartMetadataContributor(BiChartInstallationService service, BiDatasetMetadataContributor datasets, BiDimensionMetadataContributor dimensions, BiMetricMetadataContributor metrics, PortableArtifactJson json, ObjectMapper mapper, Clock clock) {
        return new BiChartMetadataContributor(service, datasets, dimensions, metrics, json, mapper, clock);
    }
    @Bean
    @ConditionalOnMissingBean(BiChartApplicationContributor.class)
    BiChartApplicationContributor biChartApplicationContributor(BiChartInstallationService service, BiDatasetRepository datasets, BiSemanticRepository semantics, BiChartRepository charts) {
        return new BiChartApplicationContributor(service, datasets, semantics, charts);
    }
}
