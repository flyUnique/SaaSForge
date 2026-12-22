package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.capability.BuiltinInitializationProcessor;
import io.saasforge.fileparsing.adapter.capability.DocumentPreparseProcessor;
import io.saasforge.fileparsing.core.transform.FileParseTransformEngine;
import io.saasforge.fileparsing.port.FileParseAiExecutionContextResolver;
import io.saasforge.fileparsing.port.FileParseInitializationContributor;
import io.saasforge.fileparsing.port.FileParseMultimodalAiService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

@AutoConfiguration(after = {FileParsingRuntimeAutoConfiguration.class, FileParsingAiProcessorsAutoConfiguration.class,
        FileParsingExecutionUnitPersistenceAutoConfiguration.class})
@org.springframework.context.annotation.Import(FileParsingProjectionTransformAutoConfiguration.class)
public class FileParsingGeneralFlowAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    public BuiltinInitializationProcessor builtinInitializationProcessor(List<FileParseInitializationContributor> contributors) {
        return new BuiltinInitializationProcessor(contributors);
    }
    @Bean @ConditionalOnMissingBean
    public FileParseTransformEngine fileParseTransformEngine(ObjectMapper json) { return new FileParseTransformEngine(json); }

    @Bean @ConditionalOnMissingBean
    @ConditionalOnBean({FileParseMultimodalAiService.class, FileParseAiExecutionContextResolver.class})
    public DocumentPreparseProcessor documentPreparseProcessor(FileParseMultimodalAiService ai,
            FileParseAiExecutionContextResolver contexts, ObjectMapper json) {
        return new DocumentPreparseProcessor(ai, contexts, json);
    }

}
