package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.capability.DocumentRouteProcessor;
import io.saasforge.fileparsing.adapter.capability.DocumentStrategyExtractProcessor;
import io.saasforge.fileparsing.adapter.capability.DocumentExtractionAttemptProcessor;
import io.saasforge.fileparsing.adapter.capability.DocumentRoutedExtractProcessor;
import io.saasforge.fileparsing.application.flow.FileParseDocumentRouter;
import io.saasforge.fileparsing.application.flow.FileParseRoutingConfiguration;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.port.FileParseCheckpointRepository;
import io.saasforge.fileparsing.application.flow.FileParseUnitExecutionService;
import io.saasforge.fileparsing.application.flow.RegisteredFileParseUnitExecutor;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.stage.FileParseExecutionPolicyRegistry;
import io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry;
import io.saasforge.fileparsing.port.FileParseAiExecutionContextResolver;
import io.saasforge.fileparsing.port.FileParseDocumentProfilePort;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseUnitExecutor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

@AutoConfiguration(after = {FileParsingGroupTransformationAutoConfiguration.class, FileParsingExecutionUnitPersistenceAutoConfiguration.class, FileParsingRuntimeAutoConfiguration.class})
@ConditionalOnBean({FileParseExecutionUnitRepository.class, FileParseProfileRepository.class,
            FileParseBusinessHandlerRegistry.class, FileParseAiExecutionContextResolver.class})
public class FileParsingRoutingAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    FileParseDocumentRouter fileParseDocumentRouter(FileParseProfileRepository profiles, FileParseExecutionUnitRepository units,
            FileParseBusinessHandlerRegistry handlers, FileParseAiExecutionContextResolver contexts, ObjectMapper json,
            Clock clock, FileParseExecutionPolicyRegistry policies, FileParseRoutingConfiguration routing,
            AsyncJobRepository jobs, FileParseCheckpointRepository checkpoints) {
        return new FileParseDocumentRouter(profiles, units, handlers, contexts, json, clock, policies, routing, jobs, checkpoints);
    }
    @Bean @ConditionalOnMissingBean(FileParseUnitExecutor.class)
    FileParseUnitExecutor fileParseUnitExecutor(ObjectProvider<FileParseProcessorRegistry> processors, FileParseDocumentProfilePort profiles,
            FileParseBusinessHandlerRegistry handlers, FileParseAiExecutionContextResolver contexts, io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner planner) {
        return new RegisteredFileParseUnitExecutor(processors::getObject, profiles, handlers, contexts, planner);
    }
    @Bean @ConditionalOnMissingBean
    FileParseUnitExecutionService fileParseUnitExecutionService(FileParseExecutionUnitRepository units, FileParseUnitExecutor executor,
            ObjectMapper json, Clock clock, FileParsingProperties properties) {
        properties.validate();
        return new FileParseUnitExecutionService(units, executor, json, clock, properties.getExecution().getUnitParallelism());
    }
    @Bean @ConditionalOnMissingBean
    DocumentRouteProcessor documentRouteProcessor(FileParseDocumentRouter router) { return new DocumentRouteProcessor(router); }
    @Bean @ConditionalOnMissingBean
    DocumentRoutedExtractProcessor documentRoutedExtractProcessor(FileParseUnitExecutionService execution,
            FileParseExecutionUnitRepository units, ObjectMapper json) {
        return new DocumentRoutedExtractProcessor(execution, units, json);
    }

    @Bean @ConditionalOnMissingBean
    DocumentStrategyExtractProcessor documentStrategyExtractProcessor(FileParseUnitExecutionService execution,
            FileParseExecutionUnitRepository units, ObjectMapper json, Clock clock,
            io.saasforge.fileparsing.application.quality.FileParseStrategyProofVerifier proofs) {
        return new DocumentStrategyExtractProcessor(execution, units, json, clock, proofs);
    }

    @Bean @ConditionalOnMissingBean
    DocumentExtractionAttemptProcessor documentExtractionAttemptProcessor(ObjectProvider<FileParseProcessorRegistry> processors,
            FileParseExecutionUnitRepository units, ObjectMapper json, Clock clock,
            io.saasforge.fileparsing.application.quality.FileParseStrategyProofVerifier proofs) {
        return new DocumentExtractionAttemptProcessor(processors::getObject, units, json, clock, proofs);
    }

}
