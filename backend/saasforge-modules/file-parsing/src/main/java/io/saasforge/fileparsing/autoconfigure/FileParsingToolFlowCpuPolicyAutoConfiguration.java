package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.config.FileParsingProperties;
import java.time.Duration;
import java.util.Set;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/** Policy metadata precedes target qualification and executor factories; it allocates no resource. */
@AutoConfiguration
@EnableConfigurationProperties(FileParsingProperties.class)
public class FileParsingToolFlowCpuPolicyAutoConfiguration {
    @Bean("fileParseFlowCpuPolicy")
    @ConditionalOnMissingBean(name="fileParseFlowCpuPolicy")
    public FileParseResourcePolicy fileParseFlowCpuPolicy(FileParsingProperties properties) {
        return new FileParseResourcePolicy(false,Set.of(),"cpu:local:flow:local",properties.getResourceConcurrency(),properties.getResourceTenantConcurrency(),
                properties.getResourceAdmissionsPerMinute(),Duration.ofMinutes(1),Duration.ofSeconds(30),properties.getResourcePolicyGeneration());
    }
}
