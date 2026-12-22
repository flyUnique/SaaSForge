package io.saasforge.app.metadatarelease.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.BiDatasetMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.BiDimensionApplicationContributor;
import io.saasforge.app.metadatarelease.adapter.BiDimensionMetadataContributor;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.release.BiDimensionInstallationService;
import io.saasforge.bi.autoconfigure.BiApplicationAutoConfiguration;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {BiApplicationAutoConfiguration.class, BiMetadataContributorConfiguration.class})
@ConditionalOnBean({BiDimensionInstallationService.class, BiDatasetMetadataContributor.class, BiDatasetRepository.class, BiSemanticRepository.class, PortableArtifactJson.class, ObjectMapper.class, Clock.class})
public class BiDimensionContributorConfiguration {
    @Bean
    @ConditionalOnMissingBean(BiDimensionMetadataContributor.class)
    BiDimensionMetadataContributor biDimensionMetadataContributor(BiDimensionInstallationService service, BiDatasetMetadataContributor datasets, PortableArtifactJson json, ObjectMapper mapper, Clock clock) {
        return new BiDimensionMetadataContributor(service, datasets, json, mapper, clock);
    }
    @Bean
    @ConditionalOnMissingBean(BiDimensionApplicationContributor.class)
    BiDimensionApplicationContributor biDimensionApplicationContributor(BiDimensionInstallationService service, BiDatasetRepository datasets, BiSemanticRepository semantics) {
        return new BiDimensionApplicationContributor(service, datasets, semantics);
    }
}
