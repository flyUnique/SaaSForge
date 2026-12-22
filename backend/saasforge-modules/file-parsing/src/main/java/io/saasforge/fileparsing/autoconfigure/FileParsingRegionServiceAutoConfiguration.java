package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.region.ChainFileParseRegionDetector;
import io.saasforge.fileparsing.adapter.region.HttpFileParseRegionDetector;
import io.saasforge.fileparsing.core.region.FileParseRegionDetectorRegistry;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

/** Runs after Runtime declares its artifact port; local mechanisms assemble independently before Runtime. */
@AutoConfiguration(after = FileParsingRuntimeAutoConfiguration.class)
@EnableConfigurationProperties(FileParsingRegionProperties.class)
public class FileParsingRegionServiceAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    @ConditionalOnBean({FileParseArtifactPort.class, ObjectMapper.class})
    HttpFileParseRegionDetector httpFileParseRegionDetector(FileParsingRegionProperties properties, ObjectMapper mapper, FileParseArtifactPort artifacts) {
        return new HttpFileParseRegionDetector(properties.services(), mapper, artifacts);
    }

    @Bean @ConditionalOnMissingBean
    @ConditionalOnBean({FileParseArtifactPort.class, ObjectMapper.class})
    ChainFileParseRegionDetector chainFileParseRegionDetector(ObjectProvider<FileParseRegionDetectorRegistry> registry,
            ObjectMapper mapper, FileParseArtifactPort artifacts) {
        return new ChainFileParseRegionDetector(registry::getObject, mapper, artifacts);
    }
}
