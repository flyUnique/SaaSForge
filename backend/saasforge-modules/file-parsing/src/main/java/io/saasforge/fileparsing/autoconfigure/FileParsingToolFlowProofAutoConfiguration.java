package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofMetadataRegistry;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofMetadataPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository;
import java.util.List;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

@AutoConfiguration(after={FileParsingToolFlowProductionProofAutoConfiguration.class, FileParsingToolFlowNativeExecutionAutoConfiguration.class,
        FileParsingToolFlowNativePlanAutoConfiguration.class})
@ConditionalOnBean({FileParseFlowProofRepository.class, FileParseFlowPlanResolver.class, FileParseToolRegistry.class})
public class FileParsingToolFlowProofAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseFlowProofMetadataPort.class)
    public FileParseFlowProofMetadataPort fileParseFlowProofMetadata(List<FileParseFlowProofMetadataPort.Registration> sources) {
        return new FileParseFlowProofMetadataRegistry(sources);
    }
    @Bean
    @ConditionalOnMissingBean(FileParseFlowProofVerifier.class)
    public FileParseFlowProofVerifier fileParseFlowProofVerifier(FileParseFlowProofRepository facts, FileParseFlowPlanResolver plans,
            FileParseToolRegistry tools, FileParseFlowProofMetadataPort metadata, ObjectMapper json) {
        return new FileParseFlowProofVerifier(facts, plans, tools, metadata, json);
    }
}
