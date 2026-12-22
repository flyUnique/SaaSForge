package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.toolflow.query.FileParseProjectionFlowQueryService;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowReadAccess;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

@AutoConfiguration(after={FileParsingPersistenceAutoConfiguration.class,FileParsingExecutionUnitPersistenceAutoConfiguration.class,
        FileParsingProjectionTransformAutoConfiguration.class,FileParsingToolFlowQueryAccessAutoConfiguration.class})
@ConditionalOnBean({FileParseRequestRepository.class,FileParseStageReceiptRepository.class,FileParseProfileRepository.class,
        FileParseExecutionUnitRepository.class,FileParseArtifactRepository.class,FileParseProjectionTransformRegistry.class,FileParseFlowReadAccess.class,ObjectMapper.class})
public class FileParsingProjectionFlowQueryAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseProjectionFlowQueryService.class)
    public FileParseProjectionFlowQueryService fileParseProjectionFlowQueryService(FileParseRequestRepository requests,FileParseStageReceiptRepository receipts,
            FileParseProfileRepository profiles,FileParseExecutionUnitRepository units,FileParseArtifactRepository artifacts,
            FileParseProjectionTransformRegistry transforms,FileParseFlowReadAccess access,ObjectMapper json) {
        return new FileParseProjectionFlowQueryService(requests,receipts,profiles,units,artifacts,transforms,access,json);
    }
}
