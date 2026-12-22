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
import io.saasforge.fileparsing.adapter.asynctask.FileParseFlowNodeAsyncJobHandler;
import io.saasforge.fileparsing.adapter.toolflow.retention.FileParseFlowDependencyGuard;
import io.saasforge.fileparsing.adapter.toolflow.retention.FileParseFlowFileMutationGuard;
import io.saasforge.fileparsing.adapter.toolflow.retention.FileParseFlowRetentionContributor;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNodeExecutionService;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowHostDescriptors;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowHostReadiness;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageSchemas;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionStageInputs;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseStageContractRegistry;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseToolFlowHostProcessor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowHostAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeRetentionProbe;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofMetadataPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageAdmissionPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageExecutionPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/** Hosts exist only with complete native execution, independent proof and retained-source protection. */
@AutoConfiguration(after={FileParsingToolFlowContractsAutoConfiguration.class,FileParsingToolFlowStageExecutionAutoConfiguration.class,
        FileParsingToolFlowProofAutoConfiguration.class,FileParsingToolFlowNodeExecutionAutoConfiguration.class,
        FileParsingToolFlowRetentionStoreAutoConfiguration.class,FileParsingToolFlowRetentionAutoConfiguration.class,FileParsingToolFlowExtractionRootsAutoConfiguration.class,
        FileParsingToolFlowProjectionAutoConfiguration.class,FileParsingGroupTransformationAutoConfiguration.class,FileParsingToolFlowNormalizationAutoConfiguration.class})
@ConditionalOnBean({FileParseStageContractRegistry.class,FileParseFlowStageSchemas.class,FileParseProductionStageInputs.class,
        FileParseFlowStageAdmissionPort.class,FileParseFlowStageExecutionPort.class,FileParseFlowProofVerifier.class,FileParseFlowProofMetadataPort.class,
        FileParseToolRegistry.class,FileParseFlowToolInvocationPort.class,FileParseFlowNodeExecutionService.class,FileParseFlowNodeAsyncJobHandler.class,
        FileParseFlowDependencyGuard.class,FileParseFlowFileMutationGuard.class,FileParseFlowRetentionContributor.class,FileParseFlowNativeRetentionProbe.class})
public class FileParsingToolFlowHostAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseFlowHostAdmission.class)
    public FileParseFlowHostAdmission fileParseFlowHostAdmission(FileParseStageContractRegistry contracts,FileParseFlowStageSchemas schemas,
            FileParseToolRegistry tools,FileParseFlowToolInvocationPort invocations,FileParseFlowProofMetadataPort metadata,
            FileParseFlowProofVerifier proofs,FileParseProductionStageInputs inputs,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowExtractProcessor> extraction,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowTransformationProcessor> projections,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowNormalizationProcessor> normalization) {
        return new FileParseFlowHostReadiness(contracts,schemas,tools,invocations,metadata,proofs,
                stage -> {
                    if (stage == io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT) return extraction.getIfAvailable() != null;
                    if (stage == io.saasforge.fileparsing.core.stage.FileParseStageCode.NORMALIZE) return normalization.getIfAvailable()!=null;
                    if (io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.STAGES.contains(stage))
                        return projections.stream().anyMatch(host -> host.stageCode() == stage);
                    return inputs.supports(stage);
                });
    }
    @Bean("fileParseFlowInputValidateHost")
    @ConditionalOnBean(name="fileParseFlowInputValidateContract")
    @ConditionalOnMissingBean(name="fileParseFlowInputValidateHost")
    public FileParseToolFlowHostProcessor fileParseFlowInputValidateHost(@Qualifier("fileParseFlowInputValidateContract") InputStageContract contract,
            FileParseFlowStageExecutionPort execution,FileParseFlowProofVerifier proofs,BuiltinInputValidateProcessor action) {
        return new FileParseToolFlowHostProcessor(contract,execution,FileParseFlowHostDescriptors.of(action.descriptor()),proofs);
    }
    @Bean("fileParseFlowPreprocessHost")
    @ConditionalOnBean(name="fileParseFlowPreprocessContract")
    @ConditionalOnMissingBean(name="fileParseFlowPreprocessHost")
    public FileParseToolFlowHostProcessor fileParseFlowPreprocessHost(@Qualifier("fileParseFlowPreprocessContract") PreprocessStageContract contract,
            FileParseFlowStageExecutionPort execution,FileParseFlowProofVerifier proofs,BuiltinDocumentPreprocessProcessor action) {
        return new FileParseToolFlowHostProcessor(contract,execution,FileParseFlowHostDescriptors.of(action.descriptor()),proofs);
    }
    @Bean("fileParseFlowPreparseHost")
    @ConditionalOnBean(name="fileParseFlowPreparseContract")
    @ConditionalOnMissingBean(name="fileParseFlowPreparseHost")
    public FileParseToolFlowHostProcessor fileParseFlowPreparseHost(
            @Qualifier("fileParseFlowPreparseContract") io.saasforge.fileparsing.adapter.toolflow.stage.PreparseStageContract contract,
            FileParseFlowStageExecutionPort execution,FileParseFlowProofVerifier proofs) {
        return new FileParseToolFlowHostProcessor(contract,execution,io.saasforge.fileparsing.application.toolflow.stage.FileParsePreparseStageOutputs.descriptor(),proofs);
    }
    @Bean("fileParseFlowExtractHost")
    @ConditionalOnBean(value={io.saasforge.fileparsing.application.toolflow.stage.FileParseUnroutedFlowRoots.class,
            io.saasforge.fileparsing.adapter.capability.DocumentRoutedExtractProcessor.class},name="fileParseFlowExtractContract")
    @ConditionalOnMissingBean(name="fileParseFlowExtractHost")
    public io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowExtractProcessor fileParseFlowExtractHost(
            @Qualifier("fileParseFlowExtractContract") io.saasforge.fileparsing.adapter.toolflow.stage.ExtractionStageContract contract,
            FileParseFlowStageExecutionPort execution,FileParseFlowProofVerifier proofs,io.saasforge.fileparsing.application.toolflow.stage.FileParseUnroutedFlowRoots roots,
            io.saasforge.fileparsing.adapter.capability.DocumentRoutedExtractProcessor aggregation) {
        var unit=new FileParseToolFlowHostProcessor(contract,execution,FileParseFlowHostDescriptors.of(aggregation.descriptor()),proofs);
        return new io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowExtractProcessor(unit,roots,aggregation);
    }
    @Bean("fileParseFlowInitializeHost")
    @ConditionalOnBean(name="fileParseFlowInitializeContract")
    @ConditionalOnMissingBean(name="fileParseFlowInitializeHost")
    public FileParseToolFlowHostProcessor fileParseFlowInitializeHost(@Qualifier("fileParseFlowInitializeContract") InitializationStageContract contract,
            FileParseFlowStageExecutionPort execution,FileParseFlowProofVerifier proofs,BuiltinInitializationProcessor action) {
        return new FileParseToolFlowHostProcessor(contract,execution,FileParseFlowHostDescriptors.of(action.descriptor()),proofs);
    }
    @Bean("fileParseFlowRouteHost")
    @ConditionalOnBean(name="fileParseFlowRouteContract")
    @ConditionalOnMissingBean(name="fileParseFlowRouteHost")
    public FileParseToolFlowHostProcessor fileParseFlowRouteHost(@Qualifier("fileParseFlowRouteContract") RoutingStageContract contract,
            FileParseFlowStageExecutionPort execution,FileParseFlowProofVerifier proofs,DocumentRouteProcessor action) {
        return new FileParseToolFlowHostProcessor(contract,execution,FileParseFlowHostDescriptors.of(action.descriptor()),proofs);
    }
    @Bean("fileParseFlowBusinessMatchHost")
    @ConditionalOnBean(name="fileParseFlowBusinessMatchContract")
    @ConditionalOnMissingBean(name="fileParseFlowBusinessMatchHost")
    public FileParseToolFlowHostProcessor fileParseFlowBusinessMatchHost(@Qualifier("fileParseFlowBusinessMatchContract") BusinessStageContract contract,
            FileParseFlowStageExecutionPort execution,FileParseFlowProofVerifier proofs,BusinessHandlerMatchProcessor action) {
        return new FileParseToolFlowHostProcessor(contract,execution,FileParseFlowHostDescriptors.of(action.descriptor()),proofs);
    }
    @Bean("fileParseFlowBusinessValidateHost")
    @ConditionalOnBean(name="fileParseFlowBusinessValidateContract")
    @ConditionalOnMissingBean(name="fileParseFlowBusinessValidateHost")
    public FileParseToolFlowHostProcessor fileParseFlowBusinessValidateHost(@Qualifier("fileParseFlowBusinessValidateContract") BusinessStageContract contract,
            FileParseFlowStageExecutionPort execution,FileParseFlowProofVerifier proofs,BusinessHandlerValidateProcessor action) {
        return new FileParseToolFlowHostProcessor(contract,execution,FileParseFlowHostDescriptors.of(action.descriptor()),proofs);
    }
    @Bean("fileParseFlowBuildCandidateHost")
    @ConditionalOnBean(name="fileParseFlowBuildCandidateContract")
    @ConditionalOnMissingBean(name="fileParseFlowBuildCandidateHost")
    public FileParseToolFlowHostProcessor fileParseFlowBuildCandidateHost(@Qualifier("fileParseFlowBuildCandidateContract") CandidateStageContract contract,
            FileParseFlowStageExecutionPort execution,FileParseFlowProofVerifier proofs,BuiltinBuildCandidateProcessor action) {
        return new FileParseToolFlowHostProcessor(contract,execution,FileParseFlowHostDescriptors.of(action.descriptor()),proofs);
    }
    @Bean("fileParseFlowCleanHost")
    @ConditionalOnBean(value = io.saasforge.fileparsing.port.toolflow.FileParseProjectionStageFlowPort.class,
            name = {"fileParseFlowCleanContract", "fileParseCleanProcessor"})
    @ConditionalOnMissingBean(name = "fileParseFlowCleanHost")
    public io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowTransformationProcessor fileParseFlowCleanHost(
            @Qualifier("fileParseCleanProcessor") io.saasforge.fileparsing.adapter.capability.FileParseTransformationProcessor action) {
        return new io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowTransformationProcessor(action);
    }

    @Bean("fileParseFlowMapHost")
    @ConditionalOnBean(value = io.saasforge.fileparsing.port.toolflow.FileParseProjectionStageFlowPort.class,
            name = {"fileParseFlowMapContract", "fileParseMapProcessor"})
    @ConditionalOnMissingBean(name = "fileParseFlowMapHost")
    public io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowTransformationProcessor fileParseFlowMapHost(
            @Qualifier("fileParseMapProcessor") io.saasforge.fileparsing.adapter.capability.FileParseTransformationProcessor action) {
        return new io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowTransformationProcessor(action);
    }

    @Bean("fileParseFlowNormalizeHost")
    @ConditionalOnBean(value=io.saasforge.fileparsing.adapter.capability.FileParseNormalizationFlows.class,name="fileParseFlowNormalizeContract")
    @ConditionalOnMissingBean(name="fileParseFlowNormalizeHost")
    public io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowNormalizationProcessor fileParseFlowNormalizeHost(
            io.saasforge.fileparsing.adapter.capability.BuiltinNormalizeProcessor action) {
        return new io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowNormalizationProcessor(action);
    }

    @Bean("fileParseFlowAggregateHost")
    @ConditionalOnBean(value = io.saasforge.fileparsing.port.toolflow.FileParseProjectionStageFlowPort.class,
            name = {"fileParseFlowAggregateContract", "fileParseAggregateProcessor"})
    @ConditionalOnMissingBean(name = "fileParseFlowAggregateHost")
    public io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowTransformationProcessor fileParseFlowAggregateHost(
            @Qualifier("fileParseAggregateProcessor") io.saasforge.fileparsing.adapter.capability.FileParseTransformationProcessor action) {
        return new io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowTransformationProcessor(action);
    }

}
