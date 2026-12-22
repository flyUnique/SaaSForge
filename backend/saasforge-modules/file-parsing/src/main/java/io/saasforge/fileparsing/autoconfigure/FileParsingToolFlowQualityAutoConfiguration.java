package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowOwnedQualityEvidence;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeQualitySource;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowQualityEvidencePort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowReadOnlyNativeInspection;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository;
import java.util.List;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={FileParsingToolFlowNativeInspectionAutoConfiguration.class,
        FileParsingToolFlowPersistenceAutoConfiguration.class,FileParsingToolFlowToolsAutoConfiguration.class})
@ConditionalOnBean({FileParseFlowRecoveryRepository.class,FileParseFlowReadOnlyNativeInspection.class,FileParseToolRegistry.class})
public class FileParsingToolFlowQualityAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseFlowQualityEvidencePort.class)
    public FileParseFlowQualityEvidencePort fileParseFlowQualityEvidence(FileParseFlowRecoveryRepository repository,
            FileParseFlowReadOnlyNativeInspection inspection,FileParseToolRegistry tools,List<FileParseFlowNativeQualitySource> observations) {
        return new FileParseFlowOwnedQualityEvidence(repository,inspection,tools,observations);
    }
}
