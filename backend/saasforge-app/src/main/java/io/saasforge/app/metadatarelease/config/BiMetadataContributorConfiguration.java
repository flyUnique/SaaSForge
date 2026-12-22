package io.saasforge.app.metadatarelease.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.BiDatasetApplicationContributor;
import io.saasforge.app.metadatarelease.adapter.BiDatasetMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.BiMetricApplicationContributor;
import io.saasforge.app.metadatarelease.adapter.BiMetricMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.ExchangePortableArtifactExporter;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.release.BiMetadataReleaseService;
import io.saasforge.bi.application.release.BiNativeApplicationService;
import io.saasforge.bi.autoconfigure.BiApplicationAutoConfiguration;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {BiApplicationAutoConfiguration.class, ExchangeSourceExportConfiguration.class, MetadataReleaseJsonConfiguration.class})
@ConditionalOnBean({BiNativeApplicationService.class, BiMetadataReleaseService.class, BiDatasetRepository.class, BiSemanticRepository.class, ExchangeQueryRepository.class, ExchangePortableArtifactExporter.class, PortableArtifactJson.class, ObjectMapper.class, Clock.class})
public class BiMetadataContributorConfiguration {
    @Bean
    @ConditionalOnMissingBean(BiDatasetMetadataContributor.class)
    BiDatasetMetadataContributor biDatasetMetadataContributor(BiMetadataReleaseService releases, ExchangePortableArtifactExporter exporter, PortableArtifactJson json, ObjectMapper mapper, Clock clock) {
        return new BiDatasetMetadataContributor(releases, exporter, json, mapper, clock);
    }
    @Bean
    @ConditionalOnMissingBean(BiMetricMetadataContributor.class)
    BiMetricMetadataContributor biMetricMetadataContributor(BiMetadataReleaseService releases, BiDatasetMetadataContributor datasets, PortableArtifactJson json, ObjectMapper mapper, Clock clock) {
        return new BiMetricMetadataContributor(releases, datasets, json, mapper, clock);
    }
    @Bean
    @ConditionalOnMissingBean(BiDatasetApplicationContributor.class)
    BiDatasetApplicationContributor biDatasetApplicationContributor(BiNativeApplicationService service, BiMetadataReleaseService releases, BiDatasetRepository datasets, ExchangeQueryRepository queries) {
        return new BiDatasetApplicationContributor(service, releases, datasets, queries);
    }
    @Bean
    @ConditionalOnMissingBean(BiMetricApplicationContributor.class)
    BiMetricApplicationContributor biMetricApplicationContributor(BiNativeApplicationService service, BiMetadataReleaseService releases, BiSemanticRepository semantics, BiDatasetRepository datasets) {
        return new BiMetricApplicationContributor(service, releases, semantics, datasets);
    }
}
