package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.concurrency.FileParseExecutionLane;
import io.saasforge.fileparsing.application.scheduling.FileParseWorkload;
import io.saasforge.fileparsing.config.FileParsingProperties;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
@EnableConfigurationProperties(FileParsingProperties.class)
public class FileParsingSchedulingAutoConfiguration {
    @Bean(destroyMethod = "close")
    FileParseExecutionLane fileParseLightExecutionLane(FileParsingProperties properties) {
        properties.validate();
        return new FileParseExecutionLane(FileParseWorkload.LIGHT, properties.getLightExecutionCapacity(), properties.getExecution().getMaxConcurrentJobsPerTenant());
    }

    @Bean(destroyMethod = "close")
    FileParseExecutionLane fileParseHeavyExecutionLane(FileParsingProperties properties) {
        properties.validate();
        return new FileParseExecutionLane(FileParseWorkload.HEAVY, properties.getHeavyExecutionCapacity(), properties.getExecution().getMaxConcurrentJobsPerTenant());
    }
}
