package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionProjectionTargets;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/** Exact native metadata is independent of provider credentials and grants no execution capability. */
@AutoConfiguration(after={FileParsingPersistenceAutoConfiguration.class,FileParsingExecutionUnitPersistenceAutoConfiguration.class},
        before={FileParsingToolFlowProductionProofAutoConfiguration.class,FileParsingToolFlowStageAdmissionAutoConfiguration.class})
@ConditionalOnBean({FileParseGroupRepository.class,FileParseExecutionUnitRepository.class,FileParseProfileRepository.class})
public class FileParsingToolFlowProjectionTargetsAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseProductionProjectionTargets.class)
    public FileParseProductionProjectionTargets fileParseProductionProjectionTargets(FileParseGroupRepository groups,
            FileParseExecutionUnitRepository units,FileParseProfileRepository profiles) {
        return new FileParseProductionProjectionTargets(groups,units,profiles);
    }
}
