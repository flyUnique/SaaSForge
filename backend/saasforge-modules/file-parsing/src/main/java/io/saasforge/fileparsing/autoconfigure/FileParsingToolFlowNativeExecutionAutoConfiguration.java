package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowNativeCallRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowProofRepository;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeRecoveryService;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeCallRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeInspectionPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowQualityEvidencePort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/** Original source protocols and historical reads exist independently of executable Stage Hosts. */
@AutoConfiguration(after={FileParsingToolFlowPersistenceAutoConfiguration.class,FileParsingToolFlowNativePlanAutoConfiguration.class,
        FileParsingToolFlowToolsAutoConfiguration.class,FileParsingToolFlowNativeInspectionAutoConfiguration.class,FileParsingToolFlowQualityAutoConfiguration.class})
@ConditionalOnBean({FileParseFlowPersistenceSupport.class,FileParseFlowPlanResolver.class,FileParseToolRegistry.class,
        FileParseFlowNativeInspectionPort.class,FileParseFlowQualityEvidencePort.class,FileParseFlowRecoveryRepository.class})
public class FileParsingToolFlowNativeExecutionAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseFlowNativeCallRepository.class)
    public FileParseFlowNativeCallRepository fileParseFlowNativeCallRepository(FileParseFlowPersistenceSupport persistence,
            FileParseFlowPlanResolver plans,FileParseToolRegistry tools) {
        return new MybatisFileParseFlowNativeCallRepository(persistence,plans,tools);
    }
    @Bean
    @ConditionalOnMissingBean(FileParseFlowNativeCallService.class)
    public FileParseFlowNativeCallService fileParseFlowNativeCallService(FileParseFlowNativeCallRepository repository) {
        return new FileParseFlowNativeCallService(repository);
    }
    @Bean
    @ConditionalOnMissingBean(FileParseFlowRecoveryPort.class)
    public FileParseFlowRecoveryPort fileParseFlowRecovery(FileParseFlowRecoveryRepository repository,FileParseFlowPlanResolver plans,
            FileParseToolRegistry tools,FileParseFlowNativeInspectionPort inspection,FileParseFlowProofRepository proofs) {
        return new FileParseFlowNativeRecoveryService(repository,plans,tools,inspection,proofs);
    }
    @Bean
    @ConditionalOnMissingBean(FileParseFlowProofRepository.class)
    public FileParseFlowProofRepository fileParseFlowProofRepository(FileParseFlowPersistenceSupport persistence,FileParseFlowQualityEvidencePort quality) {
        return new MybatisFileParseFlowProofRepository(persistence,quality);
    }
}
