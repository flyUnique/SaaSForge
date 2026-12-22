package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.toolflow.stage.BusinessStageContract;
import io.saasforge.fileparsing.adapter.toolflow.stage.CandidateStageContract;
import io.saasforge.fileparsing.adapter.toolflow.stage.InitializationStageContract;
import io.saasforge.fileparsing.adapter.toolflow.stage.InputStageContract;
import io.saasforge.fileparsing.adapter.toolflow.stage.PreprocessStageContract;
import io.saasforge.fileparsing.adapter.toolflow.stage.RoutingStageContract;
import io.saasforge.fileparsing.adapter.capability.BuiltinBuildCandidateProcessor;
import io.saasforge.fileparsing.adapter.capability.BuiltinDocumentPreprocessProcessor;
import io.saasforge.fileparsing.adapter.capability.BuiltinInitializationProcessor;
import io.saasforge.fileparsing.adapter.capability.BuiltinInputValidateProcessor;
import io.saasforge.fileparsing.adapter.capability.BusinessHandlerMatchProcessor;
import io.saasforge.fileparsing.adapter.capability.BusinessHandlerValidateProcessor;
import io.saasforge.fileparsing.adapter.capability.DocumentRouteProcessor;
import io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspaceLoader;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseStageContractRegistry;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageAdmissionPort;
import io.saasforge.fileparsing.port.toolflow.FileParseStageContract;
import java.util.List;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/** Native mandatory actions are independently installed; a missing action never acquires a substitute. */
@AutoConfiguration(after={FileParsingToolFlowStageAdmissionAutoConfiguration.class,FileParsingPreprocessAutoConfiguration.class,
        FileParsingGeneralFlowAutoConfiguration.class,FileParsingRoutingAutoConfiguration.class,FileParsingRuntimeAutoConfiguration.class,
        FileParsingToolFlowStageExportsAutoConfiguration.class,FileParsingToolFlowExtractionOutputsAutoConfiguration.class})
@ConditionalOnBean(FileParseFlowStageAdmissionPort.class)
public class FileParsingToolFlowContractsAutoConfiguration {
    @Bean("fileParseFlowInputValidateContract")
    @ConditionalOnBean({BuiltinInputValidateProcessor.class})
    @ConditionalOnMissingBean(name="fileParseFlowInputValidateContract")
    public InputStageContract fileParseFlowInputValidateContract(FileParseFlowStageAdmissionPort admission, BuiltinInputValidateProcessor action) {
        return new InputStageContract(admission, action);
    }
    @Bean("fileParseFlowPreprocessContract")
    @ConditionalOnBean({BuiltinDocumentPreprocessProcessor.class,FileParseStageWorkspaceLoader.class,io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageExports.class})
    @ConditionalOnMissingBean(name="fileParseFlowPreprocessContract")
    public PreprocessStageContract fileParseFlowPreprocessContract(FileParseFlowStageAdmissionPort admission, BuiltinDocumentPreprocessProcessor action, FileParseStageWorkspaceLoader workspaces,
            io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageExports exports) {
        return new PreprocessStageContract(admission, action, workspaces,exports);
    }
    @Bean("fileParseFlowPreparseContract")
    @ConditionalOnBean(io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionStageInputs.class)
    @ConditionalOnMissingBean(name="fileParseFlowPreparseContract")
    public io.saasforge.fileparsing.adapter.toolflow.stage.PreparseStageContract fileParseFlowPreparseContract(FileParseFlowStageAdmissionPort admission,
            io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionStageInputs inputs,tools.jackson.databind.ObjectMapper json) {
        var outputs=new io.saasforge.fileparsing.application.toolflow.stage.FileParsePreparseStageOutputs(inputs,json);
        return new io.saasforge.fileparsing.adapter.toolflow.stage.PreparseStageContract(admission,outputs,outputs::validateConfiguration);
    }
    @Bean("fileParseFlowExtractContract")
    @ConditionalOnBean(io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionExtractionOutputs.class)
    @ConditionalOnMissingBean(name="fileParseFlowExtractContract")
    public io.saasforge.fileparsing.adapter.toolflow.stage.ExtractionStageContract fileParseFlowExtractContract(FileParseFlowStageAdmissionPort admission,
            io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionExtractionOutputs outputs) {
        return new io.saasforge.fileparsing.adapter.toolflow.stage.ExtractionStageContract(admission,outputs);
    }
    @Bean("fileParseFlowInitializeContract")
    @ConditionalOnBean({BuiltinInitializationProcessor.class})
    @ConditionalOnMissingBean(name="fileParseFlowInitializeContract")
    public InitializationStageContract fileParseFlowInitializeContract(FileParseFlowStageAdmissionPort admission, BuiltinInitializationProcessor action) {
        return new InitializationStageContract(admission, action);
    }
    @Bean("fileParseFlowRouteContract")
    @ConditionalOnBean({DocumentRouteProcessor.class})
    @ConditionalOnMissingBean(name="fileParseFlowRouteContract")
    public RoutingStageContract fileParseFlowRouteContract(FileParseFlowStageAdmissionPort admission, DocumentRouteProcessor action) {
        return new RoutingStageContract(admission, action);
    }
    @Bean("fileParseFlowBusinessMatchContract")
    @ConditionalOnBean({BusinessHandlerMatchProcessor.class})
    @ConditionalOnMissingBean(name="fileParseFlowBusinessMatchContract")
    public BusinessStageContract fileParseFlowBusinessMatchContract(FileParseFlowStageAdmissionPort admission, BusinessHandlerMatchProcessor action) {
        return new BusinessStageContract(FileParseStageCode.BUSINESS_MATCH, admission, action);
    }
    @Bean("fileParseFlowBusinessValidateContract")
    @ConditionalOnBean({BusinessHandlerValidateProcessor.class})
    @ConditionalOnMissingBean(name="fileParseFlowBusinessValidateContract")
    public BusinessStageContract fileParseFlowBusinessValidateContract(FileParseFlowStageAdmissionPort admission, BusinessHandlerValidateProcessor action) {
        return new BusinessStageContract(FileParseStageCode.BUSINESS_VALIDATE, admission, action);
    }
    @Bean("fileParseFlowBuildCandidateContract")
    @ConditionalOnBean({BuiltinBuildCandidateProcessor.class})
    @ConditionalOnMissingBean(name="fileParseFlowBuildCandidateContract")
    public CandidateStageContract fileParseFlowBuildCandidateContract(FileParseFlowStageAdmissionPort admission, BuiltinBuildCandidateProcessor action) {
        return new CandidateStageContract(admission, action);
    }
    @Bean
    @ConditionalOnMissingBean(FileParseStageContractRegistry.class)
    public FileParseStageContractRegistry fileParseStageContractRegistry(List<FileParseStageContract> contracts) {
        return new FileParseStageContractRegistry(contracts);
    }
}
