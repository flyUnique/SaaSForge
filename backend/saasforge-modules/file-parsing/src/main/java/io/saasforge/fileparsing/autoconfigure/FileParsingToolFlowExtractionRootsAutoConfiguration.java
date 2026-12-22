package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.capability.DocumentRoutedExtractProcessor;
import io.saasforge.fileparsing.application.flow.FileParseUnitExecutionService;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseUnroutedFlowRoots;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

@AutoConfiguration(after={FileParsingRoutingAutoConfiguration.class,FileParsingToolFlowUnitAdmissionAutoConfiguration.class,FileParsingToolFlowUnitProofAutoConfiguration.class},
        before=FileParsingToolFlowHostAutoConfiguration.class)
@ConditionalOnBean({FileParseUnitExecutionService.class,DocumentRoutedExtractProcessor.class,FileParseExecutionUnitRepository.class,FileParseProfileRepository.class,io.saasforge.fileparsing.application.quality.FileParseFlowUnitProofVerifier.class})
public class FileParsingToolFlowExtractionRootsAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseUnroutedFlowRoots.class)
    public FileParseUnroutedFlowRoots fileParseUnroutedFlowRoots(FileParseExecutionUnitRepository units,FileParseProfileRepository profiles,ObjectMapper json) {
        return new FileParseUnroutedFlowRoots(units,profiles,json);
    }
}
