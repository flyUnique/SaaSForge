package io.saasforge.app.metadatarelease.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.FileParseProfileMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.FileParseProfilePortableArtifactExporter;
import io.saasforge.fileparsing.application.profile.FileParseProfileInstallationService;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {FileParseProfileSourceConfiguration.class, MetadataReleaseJsonConfiguration.class})
@ConditionalOnBean({FileParseProfileInstallationService.class, FileParseProfilePortableArtifactExporter.class, InstallationMaterialRepository.class,
        PortableArtifactJson.class, ObjectMapper.class, Clock.class})
public class FileParseProfileContributorConfiguration {
    @Bean @ConditionalOnMissingBean
    FileParseProfileMetadataContributor fileParseProfileMetadataContributor(FileParseProfileInstallationService service,
            FileParseProfilePortableArtifactExporter exporter, InstallationMaterialRepository materials, PortableArtifactJson json, ObjectMapper mapper, Clock clock) {
        return new FileParseProfileMetadataContributor(service, exporter, materials, json, mapper, clock);
    }
}
