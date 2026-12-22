package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.capability.FileParseTransformationProcessor;
import io.saasforge.fileparsing.application.flow.FileParseGroupProfileService;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.transform.FileParseTransformEngine;
import io.saasforge.fileparsing.port.FileParseDocumentProfilePort;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;


@AutoConfiguration(after = {FileParsingGeneralFlowAutoConfiguration.class, FileParsingExecutionUnitPersistenceAutoConfiguration.class, FileParsingRuntimeAutoConfiguration.class})
@ConditionalOnBean({FileParseExecutionUnitRepository.class, FileParseProfileRepository.class})
public class FileParsingGroupTransformationAutoConfiguration {
    @Bean @ConditionalOnMissingBean(FileParseDocumentProfilePort.class)
    FileParseDocumentProfilePort fileParseDocumentProfilePort(FileParseProfileRepository profiles, FileParseExecutionUnitRepository units) {
        return new FileParseGroupProfileService(profiles, units);
    }
    @Bean @ConditionalOnMissingBean(name = "fileParseCleanProcessor")
    FileParseTransformationProcessor fileParseCleanProcessor(io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry transforms, FileParseDocumentProfilePort profiles,
            FileParseExecutionUnitRepository units, ObjectMapper json,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.port.toolflow.FileParseProjectionStageFlowPort> flows) {
        return new FileParseTransformationProcessor("builtin.clean", "1", transforms, profiles, units, json, flows::getIfAvailable);
    }
    @Bean @ConditionalOnMissingBean(name = "fileParseMapProcessor")
    FileParseTransformationProcessor fileParseMapProcessor(io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry transforms, FileParseDocumentProfilePort profiles,
            FileParseExecutionUnitRepository units, ObjectMapper json,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.port.toolflow.FileParseProjectionStageFlowPort> flows) {
        return new FileParseTransformationProcessor("builtin.map", "1", transforms, profiles, units, json, flows::getIfAvailable);
    }
    @Bean @ConditionalOnMissingBean(name = "fileParseAggregateProcessor")
    FileParseTransformationProcessor fileParseAggregateProcessor(io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry transforms, FileParseDocumentProfilePort profiles,
            FileParseExecutionUnitRepository units, ObjectMapper json,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.port.toolflow.FileParseProjectionStageFlowPort> flows) {
        return new FileParseTransformationProcessor("builtin.aggregate", "1", transforms, profiles, units, json, flows::getIfAvailable);
    }
}
