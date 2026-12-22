package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.core.transform.FileParseCleaningRules;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.application.GovernedModelTurnService;
import io.saasforge.ai.autoconfigure.AiSynchronousRuntimeAutoConfiguration;
import io.saasforge.ai.port.AiOutputValidator;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.port.AsyncJobWritebackUseCase;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.InternalProcessingBindingService;
import io.saasforge.file.autoconfigure.FileRuntimeAutoConfiguration;
import io.saasforge.fileparsing.adapter.asynctask.FileParseStageResultWritebackHandler;
import io.saasforge.fileparsing.adapter.asynctask.FileParseWaitingCallbackPreparationHook;
import io.saasforge.fileparsing.adapter.ai.AiModuleFileParseMultimodalAiService;
import io.saasforge.fileparsing.adapter.capability.BusinessHandlerMatchProcessor;
import io.saasforge.fileparsing.adapter.capability.BusinessHandlerValidateProcessor;
import io.saasforge.fileparsing.adapter.capability.BuiltinBuildCandidateProcessor;
import io.saasforge.fileparsing.adapter.capability.BuiltinInputValidateProcessor;
import io.saasforge.fileparsing.adapter.capability.BuiltinNormalizeProcessor;
import io.saasforge.fileparsing.adapter.capability.DocumentOcrExtractProcessor;
import io.saasforge.fileparsing.adapter.region.ConfiguredGridFileParseRegionDetector;
import io.saasforge.fileparsing.adapter.region.ConfiguredRectanglesFileParseRegionDetector;
import io.saasforge.fileparsing.core.region.FileParseRegionDetectorRegistry;
import io.saasforge.fileparsing.port.FileParseRegionDetector;
import io.saasforge.ocr.application.OcrExecutionProfileRegistry;
import io.saasforge.fileparsing.adapter.capability.BuiltinDocumentPreprocessProcessor;
import io.saasforge.fileparsing.adapter.capability.DemoFileParseBusinessHandler;
import io.saasforge.fileparsing.adapter.capability.FileParseImageNormalizer;
import io.saasforge.fileparsing.adapter.capability.FileParsePdfInspector;
import io.saasforge.fileparsing.adapter.capability.FileParseZipInspector;
import io.saasforge.fileparsing.adapter.capability.ImageFileParseInputAdapter;
import io.saasforge.fileparsing.adapter.capability.PdfShallowFileParseInputAdapter;
import io.saasforge.fileparsing.adapter.capability.WorkspaceArtifactExtractProcessor;
import io.saasforge.fileparsing.adapter.capability.ZipFileParseInputAdapter;
import io.saasforge.fileparsing.adapter.crypto.Sha256FileParseCandidateDigest;
import io.saasforge.fileparsing.adapter.concurrency.FileParseExecutionController;
import io.saasforge.fileparsing.adapter.concurrency.BoundedFileParseWorkloadGuard;
import io.saasforge.fileparsing.adapter.file.FileParseArtifactAdapter;
import io.saasforge.fileparsing.adapter.file.FileParseInputBindingAdapter;
import io.saasforge.fileparsing.adapter.file.FileParseRemoteArtifactFinalizer;
import io.saasforge.fileparsing.adapter.managedfunction.FileParseFunctionDefinitionProvider;
import io.saasforge.fileparsing.adapter.managedfunction.FileParseStageEnvelopeCodec;
import io.saasforge.fileparsing.adapter.managedfunction.ManagedFunctionFileParseExecutionPolicy;
import io.saasforge.fileparsing.adapter.managedfunction.ManagedFunctionStageExecutor;
import io.saasforge.fileparsing.adapter.metrics.MicrometerFileParseMetrics;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseStageReceiptMapper;
import io.saasforge.fileparsing.adapter.retention.FileParseArtifactRetentionContributor;
import io.saasforge.fileparsing.application.catalog.FileParseCapabilityCatalogQueryService;
import io.saasforge.fileparsing.application.checkpoint.FileParseCheckpointApplicationService;
import io.saasforge.fileparsing.application.debug.FileParseDebugDemoProfileDefinitionFactory;
import io.saasforge.fileparsing.application.debug.FileParseDebugDemoProfileService;
import io.saasforge.fileparsing.application.operation.FileParseOperationApplicationService;
import io.saasforge.fileparsing.application.operation.FileParseRecoveryEligibility;
import io.saasforge.fileparsing.application.operation.FileParseRecoveryReadiness;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.application.operation.FileParseLifecycleService;
import io.saasforge.fileparsing.application.pipeline.FileParsePipelineOrchestrator;
import io.saasforge.fileparsing.application.pipeline.FileParseStageTransactions;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteStageDispatchSubmitter;
import io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspaceLoader;
import io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspaceWriter;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteStageCompletionService;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteStagePreparationService;
import io.saasforge.fileparsing.application.pipeline.FileParseStageDispatcher;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteDispatchOwner;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteDispatchPublication;
import io.saasforge.fileparsing.application.profile.FileParseProfileBootstrap;
import io.saasforge.fileparsing.application.profile.FileParseProfileDefinitionValidator;
import io.saasforge.fileparsing.application.flow.FileParseRoutingConfiguration;
import io.saasforge.fileparsing.application.flow.FileParseDocumentRouter;
import io.saasforge.fileparsing.port.FileParseRoutingProvider;
import io.saasforge.fileparsing.application.profile.FileParseProfileManagementApplicationService;
import io.saasforge.fileparsing.application.profile.FileParseProfilePublisher;
import io.saasforge.fileparsing.application.query.FileParseQueryApplicationService;
import io.saasforge.fileparsing.application.review.FileParseReviewApplicationService;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinitionProvider;
import io.saasforge.fileparsing.core.stage.FileParseExecutionPolicyRegistry;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FixedTargetFileParseExecutionPolicy;
import io.saasforge.fileparsing.core.stage.FileParseInputAdapterRegistry;
import io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseArtifactRelationRepository;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseCandidateItemRepository;
import io.saasforge.fileparsing.port.FileParseCheckpointRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseInputItemRepository;
import io.saasforge.fileparsing.port.FileParseIssueRepository;
import io.saasforge.fileparsing.port.FileParseAiExecutionContextResolver;
import io.saasforge.security.AppContextResolver;
import io.saasforge.fileparsing.port.FileParseCandidateDigest;
import io.saasforge.fileparsing.port.FileParseInputAdapter;
import io.saasforge.fileparsing.port.FileParseMetrics;
import io.saasforge.fileparsing.port.FileParseCompletionPublisher;
import io.saasforge.fileparsing.port.FileParseMultimodalAiService;
import io.saasforge.fileparsing.port.FileParseWorkloadGuard;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseResultRepository;
import io.saasforge.fileparsing.port.FileParseReviewRepository;
import io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseExecutionPolicy;
import io.saasforge.fileparsing.port.ManagedFunctionStageExecutorPort;
import io.saasforge.fileparsing.port.SandboxStageExecutorPort;
import io.saasforge.managedfunction.application.ManagedFunctionService;
import io.saasforge.ocr.application.SynchronousOcrRecognitionService;
import io.saasforge.ocr.autoconfigure.OcrSynchronousRuntimeAutoConfiguration;
import io.saasforge.security.AuthorizationPort;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

@AutoConfiguration(after = {
        FileParsingPersistenceAutoConfiguration.class,
        FileParsingToolFlowPersistenceAutoConfiguration.class,
        FileParsingPreprocessPersistenceAutoConfiguration.class,
        FileParsingResourceAutoConfiguration.class,
        FileParsingDeliveryAutoConfiguration.class,
        FileRuntimeAutoConfiguration.class,
        AsyncTaskRuntimeAutoConfiguration.class,
        OcrSynchronousRuntimeAutoConfiguration.class,
        AiSynchronousRuntimeAutoConfiguration.class
})
@ConditionalOnClass(FileParsePipelineOrchestrator.class)
@org.springframework.context.annotation.Import(FileParsingProjectionTransformAutoConfiguration.class)
public class FileParsingRuntimeAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    FileParseExecutionController fileParseExecutionController(FileParsingProperties properties) {
        properties.validate();
        return new FileParseExecutionController(properties.getExecution(), job ->
                io.saasforge.fileparsing.adapter.asynctask.FileParseRemoteStageDispatchAsyncJobHandler.JOB_TYPE.equals(job.jobType()));
    }

    @Bean
    @ConditionalOnMissingBean(FileParseWorkloadGuard.class)
    FileParseWorkloadGuard fileParseWorkloadGuard(FileParsingProperties properties) {
        properties.validate();
        return new BoundedFileParseWorkloadGuard(properties.getExecution());
    }

    @Bean
    @ConditionalOnMissingBean
    FileParseStageTransactions fileParseStageTransactions() {
        return new FileParseStageTransactions();
    }

    @Bean
    @ConditionalOnBean(value = {
            FileParseRequestRepository.class,
            FileParseInputItemRepository.class,
            FileParseArtifactRepository.class,
            FileParseGroupRepository.class,
            FileParseCandidateItemRepository.class,
            FileParseIssueRepository.class,
            FileParseCheckpointRepository.class
    })
    @ConditionalOnMissingBean
    FileParseStageWorkspaceLoader fileParseStageWorkspaceLoader(
            FileParseRequestRepository requestRepository,
            FileParseInputItemRepository inputItemRepository,
            FileParseArtifactRepository artifactRepository,
            FileParseGroupRepository groupRepository,
            FileParseCandidateItemRepository candidateItemRepository,
            FileParseIssueRepository issueRepository,
            FileParseCheckpointRepository checkpointRepository
    ) {
        return new FileParseStageWorkspaceLoader(
                requestRepository,
                inputItemRepository,
                artifactRepository,
                groupRepository,
                candidateItemRepository,
                issueRepository,
                checkpointRepository
        );
    }

    @Bean
    @ConditionalOnBean(value = {
            FileParseArtifactRepository.class,
            FileParseArtifactRelationRepository.class,
            FileParseInputItemRepository.class,
            FileParseGroupRepository.class,
            FileParseCandidateItemRepository.class,
            FileParseIssueRepository.class,
            FileParseCheckpointRepository.class,
            Clock.class
    }, name = "fileParsingIdSupplier")
    @ConditionalOnMissingBean
    FileParseStageWorkspaceWriter fileParseStageWorkspaceWriter(
            FileParseArtifactRepository artifactRepository,
            FileParseArtifactRelationRepository artifactRelationRepository,
            FileParseInputItemRepository inputItemRepository,
            FileParseGroupRepository groupRepository,
            FileParseCandidateItemRepository candidateItemRepository,
            FileParseIssueRepository issueRepository,
            FileParseCheckpointRepository checkpointRepository,
            @Qualifier("fileParsingIdSupplier") Supplier<Long> idSupplier,
            Clock clock
    ) {
        return new FileParseStageWorkspaceWriter(
                artifactRepository,
                artifactRelationRepository,
                inputItemRepository,
                groupRepository,
                candidateItemRepository,
                issueRepository,
                checkpointRepository,
                idSupplier,
                clock
        );
    }

    @Bean
    @ConditionalOnMissingBean
    FileParseCandidateDigest fileParseCandidateDigest(FileParsingProperties properties) {
        properties.validate();
        return new Sha256FileParseCandidateDigest();
    }

    @Bean
    @ConditionalOnMissingBean
    ImageFileParseInputAdapter imageFileParseInputAdapter() {
        return new ImageFileParseInputAdapter();
    }

    @Bean
    @ConditionalOnMissingBean
    PdfShallowFileParseInputAdapter pdfShallowFileParseInputAdapter() {
        return new PdfShallowFileParseInputAdapter();
    }

    @Bean
    @ConditionalOnMissingBean
    ZipFileParseInputAdapter zipFileParseInputAdapter() {
        return new ZipFileParseInputAdapter();
    }

    @Bean
    @ConditionalOnMissingBean
    FileParseInputAdapterRegistry fileParseInputAdapterRegistry(List<FileParseInputAdapter> inputAdapters) {
        return new FileParseInputAdapterRegistry(inputAdapters);
    }

    @Bean
    @ConditionalOnProperty(prefix = "saasforge.file-parsing.debug", name = "enabled", havingValue = "true")
    @ConditionalOnMissingBean
    DemoFileParseBusinessHandler demoFileParseBusinessHandler() {
        return new DemoFileParseBusinessHandler();
    }

    @Bean
    @ConditionalOnMissingBean
    FileParseBusinessHandlerRegistry fileParseBusinessHandlerRegistry(List<FileParseBusinessHandler> handlers) {
        return new FileParseBusinessHandlerRegistry(handlers);
    }

    @Bean
    @ConditionalOnMissingBean
    FileParseRoutingConfiguration fileParseRoutingConfiguration(List<FileParseRoutingProvider> providers,
            ObjectProvider<FileParseProfileRepository> profiles, ObjectProvider<FileParseProcessorRegistry> processors,
            FileParseExecutionPolicyRegistry policies,
            io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry transforms, ObjectMapper mapper) {
        return new FileParseRoutingConfiguration(providers, profiles::getObject, processors::getObject, policies, transforms, mapper);
    }

    @Bean
    @ConditionalOnMissingBean
    FileParseProfileDefinitionValidator fileParseProfileDefinitionValidator(
            FileParseBusinessHandlerRegistry businessHandlerRegistry,
            FileParseProcessorRegistry processorRegistry,
            FileParseExecutionPolicyRegistry executionPolicyRegistry,
            FileParseInputAdapterRegistry inputAdapterRegistry,
            FileParsingProperties properties,
            io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry transforms,
            io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry preprocess,
            ObjectProvider<FileParseProfileRepository> recipeProfiles,
            ObjectProvider<io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission> flows,
            FileParseRoutingConfiguration routing
    ) {
        return new FileParseProfileDefinitionValidator(
                businessHandlerRegistry,
                processorRegistry,
                executionPolicyRegistry,
                inputAdapterRegistry,
                properties, transforms, preprocess, recipeProfiles::getObject, java.util.Optional.ofNullable(flows.getIfAvailable())
        ).withBusinessRouting(routing);
    }

    @Bean
    @ConditionalOnBean(value = {
            FileParseProfileRepository.class,
            ObjectMapper.class
    })
    @ConditionalOnMissingBean
    FileParseProfilePublisher fileParseProfilePublisher(
            FileParseProfileRepository profileRepository,
            FileParseProfileDefinitionValidator validator,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        return new FileParseProfilePublisher(profileRepository, validator, objectMapper, clock);
    }

    @Bean
    @ConditionalOnMissingBean(name = "fileParseProfileBootstrapRunner")
    ApplicationRunner fileParseProfileBootstrapRunner(
            ObjectProvider<FileParseProfileDefinitionProvider> providers,
            ObjectProvider<FileParseProfilePublisher> publisherProvider
    ) {
        return args -> {
            FileParseProfilePublisher publisher = publisherProvider.getIfAvailable();
            if (publisher == null) {
                return;
            }
            new FileParseProfileBootstrap(providers.orderedStream().toList(), publisher).bootstrap();
        };
    }

    @Bean
    @ConditionalOnBean(value = {
            FileParseProfileRepository.class,
            Clock.class,
            ObjectMapper.class
    })
    @ConditionalOnMissingBean
    FileParseProfileManagementApplicationService fileParseProfileManagementApplicationService(
            FileParseProfileRepository profileRepository,
            FileParseProfileDefinitionValidator validator,
            Clock clock,
            ObjectMapper objectMapper,
            FileParseBusinessHandlerRegistry businessHandlers
    ) {
        return new FileParseProfileManagementApplicationService(
                profileRepository,
                validator,
                clock,
                objectMapper,
                businessHandlers
        );
    }

    @Bean
    @ConditionalOnProperty(prefix = "saasforge.file-parsing.debug", name = "enabled", havingValue = "true")
    @ConditionalOnMissingBean
    FileParseDebugDemoProfileDefinitionFactory fileParseDebugDemoProfileDefinitionFactory() {
        return new FileParseDebugDemoProfileDefinitionFactory();
    }

    @Bean
    @ConditionalOnProperty(prefix = "saasforge.file-parsing.debug", name = "enabled", havingValue = "true")
    @ConditionalOnBean(value = {
            FileParseProfileRepository.class,
            ObjectMapper.class
    })
    @ConditionalOnMissingBean
    FileParseDebugDemoProfileService fileParseDebugDemoProfileService(
            FileParseDebugDemoProfileDefinitionFactory definitionFactory,
            FileParseProfilePublisher publisher
    ) {
        return new FileParseDebugDemoProfileService(definitionFactory, publisher);
    }

    @Bean
    @ConditionalOnMissingBean
    FileParseCapabilityCatalogQueryService fileParseCapabilityCatalogQueryService(
            FileParseBusinessHandlerRegistry businessHandlerRegistry,
            FileParseProcessorRegistry processorRegistry,
            FileParseExecutionPolicyRegistry executionPolicyRegistry,
            FileParseInputAdapterRegistry inputAdapterRegistry
    ) {
        return new FileParseCapabilityCatalogQueryService(
                businessHandlerRegistry,
                processorRegistry,
                executionPolicyRegistry,
                inputAdapterRegistry
        );
    }

    @Bean
    @ConditionalOnBean({FileApplicationService.class, AppContextResolver.class})
    @ConditionalOnMissingBean
    FileParseArtifactAdapter fileParseArtifactAdapter(
            FileApplicationService fileApplicationService,
            ObjectProvider<InternalArtifactApplicationService> internalArtifacts,
            AppContextResolver appContextResolver
    ) {
        return new FileParseArtifactAdapter(
                fileApplicationService,
                internalArtifacts.getIfAvailable(),
                appContextResolver
        );
    }

    @Bean
    @ConditionalOnBean(value = {
            FileApplicationService.class,
            InternalProcessingBindingService.class,
            AppContextResolver.class
    })
    @ConditionalOnMissingBean
    FileParseInputBindingAdapter fileParseInputBindingAdapter(
            FileApplicationService fileApplicationService,
            InternalProcessingBindingService processingBindingService,
            AppContextResolver appContextResolver
    ) {
        return new FileParseInputBindingAdapter(
                fileApplicationService,
                processingBindingService,
                appContextResolver
        );
    }

    @Bean
    @ConditionalOnMissingBean
    BuiltinInputValidateProcessor builtinInputValidateProcessor(
            FileParseInputAdapterRegistry inputAdapterRegistry,
            ObjectProvider<FileParseArtifactPort> artifactPort
    ) {
        return new BuiltinInputValidateProcessor(inputAdapterRegistry, artifactPort.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean
    ConfiguredGridFileParseRegionDetector configuredGridFileParseRegionDetector() {
        return new ConfiguredGridFileParseRegionDetector();
    }

    @Bean
    @ConditionalOnMissingBean
    ConfiguredRectanglesFileParseRegionDetector configuredRectanglesFileParseRegionDetector() {
        return new ConfiguredRectanglesFileParseRegionDetector();
    }

    @Bean
    @ConditionalOnMissingBean
    FileParseRegionDetectorRegistry fileParseRegionDetectorRegistry(List<FileParseRegionDetector> detectors) {
        return new FileParseRegionDetectorRegistry(detectors);
    }

    @Bean
    @ConditionalOnMissingBean
    io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry fileParsePreprocessRegistry(
            FileParseImageNormalizer images, FileParseZipInspector archives, FileParseWorkloadGuard guard,FileParsePdfInspector pdfs,
            ObjectProvider<io.saasforge.fileparsing.port.FileParsePreprocessOperation> extensions) {
        java.util.List<io.saasforge.fileparsing.port.FileParsePreprocessOperation> operations = new java.util.ArrayList<>(java.util.List.of(
                new io.saasforge.fileparsing.adapter.preprocess.LocalImagePreprocessOperation(images),
                new io.saasforge.fileparsing.adapter.preprocess.PdfInspectPreprocessOperation(pdfs),
                new io.saasforge.fileparsing.adapter.preprocess.PdfBoxPreprocessOperation(false, guard),
                new io.saasforge.fileparsing.adapter.preprocess.PdfBoxPreprocessOperation(true, guard),
                new io.saasforge.fileparsing.adapter.preprocess.ZipMemberPreprocessOperation(archives),
                new io.saasforge.fileparsing.adapter.preprocess.PdfBoxNativeTextPreprocessOperation(),
                new io.saasforge.fileparsing.adapter.preprocess.LocalNativeContentPreprocessOperation(),
                new io.saasforge.fileparsing.adapter.preprocess.LocalCropPreprocessOperation()));
        extensions.orderedStream().forEach(operations::add);
        return new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry(operations);
    }

    @Bean
    @ConditionalOnBean(SynchronousOcrRecognitionService.class)
    @ConditionalOnMissingBean
    DocumentOcrExtractProcessor documentOcrExtractProcessor(
            SynchronousOcrRecognitionService ocrRecognitionService,
            ObjectMapper objectMapper,
            ObjectProvider<FileApplicationService> fileApplicationService,
            ObjectProvider<AppContextResolver> appContextResolver,
            ObjectProvider<FileParseArtifactPort> artifactPort,
            ObjectProvider<OcrExecutionProfileRegistry> profiles,
            io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls resourceCalls,
            FileParseArtifactRelationRepository resourceRelations,
            ObjectProvider<io.saasforge.fileparsing.port.FileParsePublishedOcrSettlement> publishedOcr
    ) {
        AppContextResolver resolver = appContextResolver.getIfAvailable();
        return new DocumentOcrExtractProcessor(
                ocrRecognitionService,
                objectMapper,
                resolver == null ? null : fileApplicationService.getIfAvailable(),
                resolver,
                artifactPort.getIfAvailable(),
                profiles.getIfAvailable(OcrExecutionProfileRegistry::empty)
        ).withResourceCalls(resourceCalls, resourceRelations)
                .withPublishedOcrSettlement(publishedOcr.getIfAvailable(io.saasforge.fileparsing.port.FileParsePublishedOcrSettlement::none));
    }

    @Bean
    @ConditionalOnBean(FileParseArtifactPort.class)
    @ConditionalOnMissingBean
    WorkspaceArtifactExtractProcessor workspaceArtifactExtractProcessor(FileParseArtifactPort artifactPort) {
        return new WorkspaceArtifactExtractProcessor(artifactPort);
    }

    @Bean
    @ConditionalOnBean(value = {
            AiUseCaseRepository.class,
            AiPromptTemplateRepository.class,
            GovernedModelTurnService.class,
            FileApplicationService.class,
            AiOutputValidator.class
    })
    @ConditionalOnMissingBean
    FileParseMultimodalAiService fileParseMultimodalAiService(
            AiUseCaseRepository useCaseRepository,
            AiPromptTemplateRepository templateRepository,
            GovernedModelTurnService modelTurnService,
            FileApplicationService fileApplicationService,
            AiOutputValidator outputValidator,
            ObjectMapper objectMapper,
            FileParsingProperties properties,
            FileParseWorkloadGuard workloadGuard,
            io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls resourceCalls,
            FileParseArtifactRepository mediaArtifacts,
            io.saasforge.fileparsing.application.scheduling.FileParseMediaIdentityAcceptance mediaAcceptance,
            ObjectProvider<io.saasforge.fileparsing.port.FileParseAiBusinessContextResolver> businessContextResolvers,
            ObjectProvider<io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugAiDependencies> debugDependencies,
            ObjectProvider<io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner> debugOwners,
            ObjectProvider<io.saasforge.fileparsing.port.FormalFileParseAiAuthority> formalAuthority
    ) {
        var service = new AiModuleFileParseMultimodalAiService(
                useCaseRepository,
                templateRepository,
                modelTurnService,
                fileApplicationService,
                outputValidator,
                objectMapper,
                businessContextResolvers.orderedStream().toList(),
                properties.getAi(),
                workloadGuard
        ).withResourceCalls(resourceCalls, mediaArtifacts, mediaAcceptance);
        formalAuthority.ifAvailable(service::withFormalOutputAuthority);
        debugDependencies.ifAvailable(dependencies -> service.withDebugDependencies(dependencies,debugOwners::getObject));
        return service;
    }

    @Bean
    @ConditionalOnMissingBean
    BuiltinNormalizeProcessor builtinNormalizeProcessor(ObjectMapper objectMapper,ObjectProvider<io.saasforge.fileparsing.adapter.capability.FileParseNormalizationFlows> flows) {
        return new BuiltinNormalizeProcessor(objectMapper,flows::getIfAvailable);
    }

    @Bean
    @ConditionalOnMissingBean
    io.saasforge.fileparsing.adapter.capability.FileParsePostQualityService fileParsePostQualityService(
            ObjectProvider<io.saasforge.fileparsing.port.FileParseExecutionUnitRepository> units,
            ObjectProvider<io.saasforge.fileparsing.application.flow.FileParseUnitExecutionService> execution,
            ObjectProvider<io.saasforge.fileparsing.port.FileParseDocumentProfilePort> profiles,
            ObjectProvider<FileParseProcessorRegistry> processors,
            ObjectProvider<FileParseArtifactPort> artifacts, ObjectMapper mapper,
            io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry transforms,
            io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner planner,
            ObjectProvider<io.saasforge.fileparsing.application.quality.FileParseQualityFlowProjectionService> flows) {
        return new io.saasforge.fileparsing.adapter.capability.FileParsePostQualityService(units::getObject, execution::getObject,
                new io.saasforge.fileparsing.application.flow.DelegatingFileParseDocumentProfiles(profiles::getObject),
                processors::getObject, artifacts::getObject, mapper, transforms, planner, flows::getIfAvailable);
    }

    @Bean
    @ConditionalOnMissingBean
    io.saasforge.fileparsing.application.quality.FileParseQualityProofVerifier fileParseQualityProofVerifier(
            ObjectProvider<FileParseStageReceiptRepository> receipts,
            ObjectProvider<io.saasforge.fileparsing.port.FileParseExecutionUnitRepository> units,
            ObjectProvider<io.saasforge.fileparsing.port.FileParseDocumentProfilePort> profiles,
            ObjectMapper mapper, io.saasforge.fileparsing.application.quality.FileParseStrategyProofVerifier strategyProofs,
            io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry transforms,
            ObjectProvider<io.saasforge.fileparsing.application.quality.FileParseQualityFlowProjectionService> flows) {
        return new io.saasforge.fileparsing.application.quality.FileParseQualityProofVerifier(receipts::getObject, units::getObject,
                new io.saasforge.fileparsing.application.flow.DelegatingFileParseDocumentProfiles(profiles::getObject), mapper, strategyProofs, transforms, flows::getIfAvailable);
    }

    @Bean
    @ConditionalOnMissingBean
    BusinessHandlerMatchProcessor businessHandlerMatchProcessor(
            FileParseBusinessHandlerRegistry businessHandlerRegistry, ObjectMapper objectMapper,
            ObjectProvider<io.saasforge.fileparsing.port.FileParseDocumentProfilePort> profiles,
            ObjectProvider<FileParseAiExecutionContextResolver> contexts,
            io.saasforge.fileparsing.adapter.capability.FileParsePostQualityService quality
    ) {
        return new BusinessHandlerMatchProcessor(businessHandlerRegistry, objectMapper,
                new io.saasforge.fileparsing.application.flow.DelegatingFileParseDocumentProfiles(profiles::getObject),
                context -> contexts.getObject().resolve(context), quality);
    }

    @Bean
    @ConditionalOnMissingBean
    BusinessHandlerValidateProcessor businessHandlerValidateProcessor(
            FileParseBusinessHandlerRegistry businessHandlerRegistry, ObjectMapper objectMapper,
            ObjectProvider<io.saasforge.fileparsing.port.FileParseDocumentProfilePort> profiles,
            ObjectProvider<FileParseAiExecutionContextResolver> contexts
    ) {
        return new BusinessHandlerValidateProcessor(businessHandlerRegistry, objectMapper,
                new io.saasforge.fileparsing.application.flow.DelegatingFileParseDocumentProfiles(profiles::getObject),
                context -> contexts.getObject().resolve(context));
    }

    @Bean
    @ConditionalOnMissingBean
    BuiltinBuildCandidateProcessor builtinBuildCandidateProcessor(ObjectMapper objectMapper, FileParseBusinessHandlerRegistry handlers,
            ObjectProvider<io.saasforge.fileparsing.port.FileParseDocumentProfilePort> profiles,
            ObjectProvider<FileParseAiExecutionContextResolver> contexts,
            io.saasforge.fileparsing.application.quality.FileParseQualityProofVerifier qualityProof) {
        return new BuiltinBuildCandidateProcessor(objectMapper, handlers,
                new io.saasforge.fileparsing.application.flow.DelegatingFileParseDocumentProfiles(profiles::getObject),
                context -> contexts.getObject().resolve(context), qualityProof);
    }

    @Bean
    @ConditionalOnMissingBean
    FileParseStageEnvelopeCodec fileParseStageEnvelopeCodec(ObjectMapper objectMapper) {
        return new FileParseStageEnvelopeCodec(objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    FileParseFunctionDefinitionProvider fileParseFunctionDefinitionProvider(FileParseStageEnvelopeCodec codec) {
        return new FileParseFunctionDefinitionProvider(codec);
    }

    @Bean
    @ConditionalOnBean(value = {
            FileParseStageReceiptRepository.class,
            InternalArtifactApplicationService.class,
            FileParseRequestRepository.class
    }, name = "fileParsingIdSupplier")
    @ConditionalOnMissingBean
    FileParseRemoteStagePreparationService fileParseRemoteStagePreparationService(
            FileParseStageReceiptRepository receiptRepository,
            InternalArtifactApplicationService internalArtifacts,
            @Qualifier("fileParsingIdSupplier") Supplier<Long> idSupplier,
            ObjectProvider<FileParseRemoteStageDispatchSubmitter> dispatchSubmitter,
            FileParseRequestRepository requestRepository,
            ObjectProvider<FileParseProfileRepository> profileRepository
    ) {
        var service = new FileParseRemoteStagePreparationService(
                receiptRepository,
                internalArtifacts,
                idSupplier,
                dispatchSubmitter::getIfAvailable
        ).withRequests(requestRepository);
        profileRepository.ifAvailable(service::withProfiles);
        return service;
    }

    @Bean
    @ConditionalOnBean(value = {FileParseStageReceiptRepository.class, FileParseRequestRepository.class,
            InternalArtifactApplicationService.class}, name = "fileParsingIdSupplier")
    @ConditionalOnMissingBean(FileParseWaitingCallbackPreparationHook.class)
    FileParseWaitingCallbackPreparationHook fileParseWaitingCallbackPreparationHook(
            FileParseRemoteStagePreparationService preparationService
    ) {
        return new FileParseWaitingCallbackPreparationHook(preparationService);
    }

    @Bean
    @ConditionalOnBean(InternalArtifactApplicationService.class)
    @ConditionalOnMissingBean
    FileParseRemoteArtifactFinalizer fileParseRemoteArtifactFinalizer(
            InternalArtifactApplicationService internalArtifacts
    ) {
        return new FileParseRemoteArtifactFinalizer(internalArtifacts);
    }

    @Bean
    @ConditionalOnBean(value = {
            FileApplicationService.class,
            InternalArtifactApplicationService.class,
            ManagedFunctionService.class,
            Clock.class,
            AppContextResolver.class
    })
    @ConditionalOnMissingBean(ManagedFunctionStageExecutorPort.class)
    ManagedFunctionStageExecutorPort managedFunctionStageExecutor(
            FileApplicationService fileApplicationService,
            InternalArtifactApplicationService internalArtifacts,
            ManagedFunctionService managedFunctions,
            FileParseStageEnvelopeCodec codec,
            FileParseRemoteArtifactFinalizer artifactFinalizer,
            Clock clock,
            AppContextResolver appContextResolver
    ) {
        return new ManagedFunctionStageExecutor(
                fileApplicationService,
                internalArtifacts,
                managedFunctions,
                codec,
                artifactFinalizer,
                clock,
                appContextResolver
        );
    }

    @Bean
    @ConditionalOnBean(value = {
            FileParseStageReceiptRepository.class,
            InternalArtifactApplicationService.class,
            FileParseRequestRepository.class,
            FileParseCheckpointRepository.class,
            FileParseArtifactRepository.class,
            FileParseArtifactRelationRepository.class,
            FileParseInputItemRepository.class,
            FileParseGroupRepository.class,
            FileParseCandidateItemRepository.class,
            FileParseIssueRepository.class,
            ObjectMapper.class,
            Clock.class
    }, name = "fileParsingIdSupplier")
    @ConditionalOnMissingBean
    FileParseRemoteStageCompletionService fileParseRemoteStageCompletionService(
            FileParseStageReceiptRepository receiptRepository,
            FileParseRemoteArtifactFinalizer artifactFinalizer,
            FileParseRequestRepository requestRepository,
            FileParseCheckpointRepository checkpointRepository,
            @Qualifier("fileParsingIdSupplier") Supplier<Long> idSupplier,
            ObjectMapper objectMapper,
            Clock clock,
            FileParseStageWorkspaceWriter workspaceWriter,
            FileParsePayloadJsonCodec payloadJson,
            FileParseStageTransactions transactions
    ) {
        return new FileParseRemoteStageCompletionService(
                receiptRepository,
                artifactFinalizer,
                clock,
                requestRepository,
                checkpointRepository,
                idSupplier,
                objectMapper,
                payloadJson,
                transactions
        ).withWorkspaceWriter(workspaceWriter);
    }

    @Bean
    @ConditionalOnBean(value = {
            FileParseStageReceiptRepository.class, InternalArtifactApplicationService.class,
            FileParseRequestRepository.class, FileParseCheckpointRepository.class,
            FileParseArtifactRepository.class, FileParseArtifactRelationRepository.class,
            FileParseInputItemRepository.class, FileParseGroupRepository.class,
            FileParseCandidateItemRepository.class, FileParseIssueRepository.class,
            ObjectMapper.class, Clock.class
    }, name = "fileParsingIdSupplier")
    @ConditionalOnMissingBean(FileParseStageResultWritebackHandler.class)
    FileParseStageResultWritebackHandler fileParseStageResultWritebackHandler(
            FileParseRemoteStageCompletionService completionService,
            FileParseStageEnvelopeCodec codec
    ) {
        return new FileParseStageResultWritebackHandler(completionService, codec);
    }

    @Bean
    @ConditionalOnBean({AsyncJobRepository.class, FileParseRequestRepository.class, FileParseStageReceiptRepository.class,
            FileParseArtifactRepository.class, FileApplicationService.class, InternalArtifactApplicationService.class,
            Clock.class, AppContextResolver.class})
    @ConditionalOnMissingBean
    FileParseRemoteDispatchPublication fileParseRemoteDispatchPublication(AsyncJobRepository jobs,
            FileParseRequestRepository requests, FileParseStageReceiptRepository receipts, FileParseArtifactRepository artifacts,
            FileApplicationService files, InternalArtifactApplicationService uploads, AppContextResolver apps,
            FileParseStageTransactions transactions, Clock clock, FileParseStageEnvelopeCodec codec) {
        return new FileParseRemoteDispatchPublication(new FileParseRemoteDispatchOwner(jobs, requests, receipts, clock),
                receipts, artifacts, files, uploads, apps, transactions, clock, codec);
    }

    @Bean
    @ConditionalOnBean({AsyncJobRepository.class, FileParseRequestRepository.class, FileParseStageReceiptRepository.class,
            FileParseArtifactRepository.class, FileApplicationService.class, InternalArtifactApplicationService.class,
            ManagedFunctionService.class, AsyncJobWritebackUseCase.class, Clock.class, AppContextResolver.class})
    @ConditionalOnMissingBean
    FileParseStageDispatcher fileParseStageDispatcher(
            FileParseStageReceiptRepository receiptRepository,
            FileApplicationService fileApplicationService,
            InternalArtifactApplicationService internalArtifacts,
            ManagedFunctionService managedFunctions,
            AsyncJobWritebackUseCase writebackUseCase,
            FileParseStageEnvelopeCodec codec,
            Clock clock,
            AppContextResolver appContextResolver,
            FileParseRemoteDispatchPublication publication
    ) {
        return new FileParseStageDispatcher(
                receiptRepository,
                fileApplicationService,
                internalArtifacts,
                managedFunctions,
                writebackUseCase,
                codec,
                clock,
                appContextResolver,
                publication
        );
    }

    @Bean
    @ConditionalOnBean({FileParseInputItemRepository.class, FileParseArtifactRepository.class, FileApplicationService.class,
            AppContextResolver.class, FileParseResourceAdmission.class, io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeReadiness.class})
    @ConditionalOnMissingBean
    FileParseRecoveryReadiness fileParseRecoveryReadiness(FileParseInputItemRepository inputItems,
            FileParseArtifactRepository artifacts, FileApplicationService files, AppContextResolver apps,
            FileParseResourceAdmission admission,io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeReadiness nativeReadiness) {
        return new FileParseRecoveryReadiness(inputItems, artifacts, files, apps, admission,nativeReadiness);
    }

    @Bean
    @ConditionalOnBean({FileParseInputItemRepository.class, FileParseArtifactRepository.class, FileApplicationService.class,
            AppContextResolver.class, FileParseResourceAdmission.class, io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeReadiness.class})
    @ConditionalOnMissingBean
    FileParseRecoveryEligibility fileParseRecoveryEligibility(FileParseRecoveryReadiness readiness) {
        return new FileParseRecoveryEligibility(readiness::isReady);
    }

    @Bean
    @ConditionalOnBean(value = {
            FileParseProfileRepository.class,
            FileParseRequestRepository.class,
            FileParseStageReceiptRepository.class,
            FileParseResultRepository.class,
            FileParseCandidateItemRepository.class,
            FileParseArtifactRepository.class,
            FileParseGroupRepository.class,
            FileParseIssueRepository.class,
            FileParseCheckpointRepository.class,
            FileParseInputItemRepository.class,
            Clock.class,
            AsyncJobRepository.class,
            FileApplicationService.class,
            AppContextResolver.class,
            FileParseResourceAdmission.class
    })
    @ConditionalOnMissingBean
    FileParseQueryApplicationService fileParseQueryApplicationService(
            FileParseRequestRepository requestRepository,
            FileParseProfileRepository profileRepository,
            FileParseResultRepository resultRepository,
            FileParseStageReceiptRepository receiptRepository,
            FileParseCandidateItemRepository candidateItemRepository,
            FileParseArtifactRepository artifactRepository,
            FileParseGroupRepository groupRepository,
            FileParseIssueRepository issueRepository,
            FileParseCheckpointRepository checkpointRepository,
            FileParseInputItemRepository inputItemRepository,
            Clock clock,
            AsyncJobRepository asyncJobRepository,
            FileParseBusinessHandlerRegistry businessHandlerRegistry,
            ObjectProvider<FileApplicationService> fileApplicationService,
            io.saasforge.fileparsing.port.FileParseDocumentProfilePort documentProfiles,
            FileParseStageWorkspaceLoader workspaceLoader,
            FileParseRecoveryEligibility recoveryEligibility
    ) {
        return new FileParseQueryApplicationService(
                requestRepository,
                profileRepository,
                resultRepository,
                receiptRepository,
                candidateItemRepository,
                artifactRepository,
                groupRepository,
                issueRepository,
                checkpointRepository,
                asyncJobRepository,
                businessHandlerRegistry,
                clock,
                fileApplicationService.getIfAvailable(),
                inputItemRepository,
                documentProfiles,
                workspaceLoader
        ).withRecoveryEligibility(recoveryEligibility);
    }

    @Bean
    @ConditionalOnBean(value = {
            FileParseRequestRepository.class,
            FileParseReviewRepository.class,
            FileParseResultRepository.class,
            FileParseCandidateItemRepository.class,
            FileParseProfileRepository.class,
            Clock.class,
            ObjectMapper.class
    }, name = "fileParsingIdSupplier")
    @ConditionalOnMissingBean
    FileParseReviewApplicationService fileParseReviewApplicationService(
            FileParseRequestRepository requestRepository,
            FileParseReviewRepository reviewRepository,
            FileParseCandidateItemRepository candidateItemRepository,
            FileParseProfileRepository profileRepository,
            FileParseBusinessHandlerRegistry businessHandlerRegistry,
            FileParsePayloadJsonCodec payloadJson,
            FileParseCandidateDigest candidateDigest,
            @Qualifier("fileParsingIdSupplier") Supplier<Long> idSupplier,
            Clock clock,
            ObjectMapper objectMapper,
            io.saasforge.fileparsing.port.FileParseDocumentProfilePort documentProfiles,
            FileParseStageWorkspaceLoader workspaceLoader,
            io.saasforge.fileparsing.port.FileParseCompletionPublisher completionPublisher,
            FileParseResultRepository resultRepository,
            io.saasforge.fileparsing.application.quality.FileParseQualityProofVerifier qualityProof
    ) {
        return new FileParseReviewApplicationService(
                requestRepository,
                reviewRepository,
                candidateItemRepository,
                profileRepository,
                businessHandlerRegistry,
                payloadJson,
                candidateDigest,
                idSupplier,
                clock,
                objectMapper,
                documentProfiles,
                workspaceLoader,
                completionPublisher,
                resultRepository,
                qualityProof
        );
    }

    @Bean
    @ConditionalOnBean(value = {
            FileParseRequestRepository.class,
            FileParseCheckpointRepository.class,
            FileParseGroupRepository.class,
            FileParseStageReceiptRepository.class,
            InternalArtifactApplicationService.class,
            Clock.class
    })
    @ConditionalOnMissingBean
    FileParseLifecycleService fileParseLifecycleService(
            FileParseRequestRepository requestRepository,
            FileParseCheckpointRepository checkpointRepository,
            FileParseGroupRepository groupRepository,
            FileParseStageReceiptRepository receiptRepository,
            InternalArtifactApplicationService internalArtifacts,
            Clock clock,
            FileParseCompletionPublisher completionPublisher,
            AsyncJobRepository jobs
    ) {
        return new FileParseLifecycleService(
                requestRepository,
                checkpointRepository,
                groupRepository,
                receiptRepository,
                internalArtifacts,
                clock
        ).withCompletionPublisher(completionPublisher).withJobRepository(jobs);
    }

    @Bean
    @ConditionalOnBean(value = {
            FileParseRequestRepository.class,
            FileParseStageReceiptRepository.class,
            FileParseResultRepository.class,
            FileParseCheckpointRepository.class,
            FileParseGroupRepository.class,
            InternalArtifactApplicationService.class,
            AsyncJobRepository.class,
            AsyncJobControlService.class,
            Clock.class,
            FileParseInputItemRepository.class,
            FileParseArtifactRepository.class,
            FileApplicationService.class,
            AppContextResolver.class,
            FileParseResourceAdmission.class
    })
    @ConditionalOnMissingBean
    FileParseOperationApplicationService fileParseOperationApplicationService(
            FileParseRequestRepository requestRepository,
            FileParseResultRepository resultRepository,
            FileParseStageReceiptRepository receiptRepository,
            AsyncJobRepository asyncJobRepository,
            AsyncJobControlService asyncJobControlService,
            FileParseBusinessHandlerRegistry businessHandlerRegistry,
            FileParseLifecycleService lifecycleService,
            Clock clock,
            FileParseRecoveryEligibility recoveryEligibility
    ) {
        return new FileParseOperationApplicationService(
                requestRepository,
                resultRepository,
                receiptRepository,
                asyncJobRepository,
                asyncJobControlService,
                businessHandlerRegistry,
                lifecycleService,
                clock
        ).withRecoveryEligibility(recoveryEligibility);
    }

    @Bean
    @ConditionalOnBean(value = {
            FileParseRequestRepository.class,
            FileParseCheckpointRepository.class,
            FileParseGroupRepository.class,
            FileParseArtifactRepository.class,
            FileParseStageReceiptRepository.class,
            AsyncJobRepository.class,
            AsyncJobControlService.class,
            Clock.class
    }, name = "fileParsingIdSupplier")
    @ConditionalOnMissingBean
    FileParseCheckpointApplicationService fileParseCheckpointApplicationService(
            FileParseRequestRepository requestRepository,
            FileParseCheckpointRepository checkpointRepository,
            FileParseGroupRepository groupRepository,
            FileParseArtifactRepository artifactRepository,
            FileParseStageReceiptRepository receiptRepository,
            AsyncJobRepository asyncJobRepository,
            AsyncJobControlService asyncJobControlService,
            FileParseBusinessHandlerRegistry businessHandlerRegistry,
            @Qualifier("fileParsingIdSupplier") Supplier<Long> idSupplier,
            Clock clock, ObjectProvider<FileParseDocumentRouter> documentRouter
    ) {
        return new FileParseCheckpointApplicationService(
                requestRepository,
                checkpointRepository,
                groupRepository,
                artifactRepository,
                receiptRepository,
                asyncJobRepository,
                asyncJobControlService,
                businessHandlerRegistry,
                idSupplier,
                clock
        ).withDocumentRouter(documentRouter::getIfAvailable);
    }

    @Bean
    @ConditionalOnBean(MeterRegistry.class)
    @ConditionalOnMissingBean(FileParseMetrics.class)
    MicrometerFileParseMetrics micrometerFileParseMetrics(MeterRegistry meterRegistry) {
        return new MicrometerFileParseMetrics(meterRegistry);
    }

    @Bean
    @ConditionalOnMissingBean(FileParseMetrics.class)
    FileParseMetrics fileParseMetrics() {
        return FileParseMetrics.noop();
    }

    @Bean
    @ConditionalOnBean(value = {
            FileParseStageReceiptRepository.class,
            InternalArtifactApplicationService.class
    })
    @ConditionalOnMissingBean
    FileParseArtifactRetentionContributor fileParseArtifactRetentionContributor(
            FileParseStageReceiptMapper receiptMapper,
            InternalArtifactApplicationService internalArtifacts
    ) {
        return new FileParseArtifactRetentionContributor(receiptMapper, internalArtifacts);
    }

    @Bean
    @ConditionalOnMissingBean
    FileParseProcessorRegistry fileParseProcessorRegistry(
            List<FileParseStageProcessor> processors,
            ObjectProvider<SandboxStageExecutorPort> sandboxExecutor,
            io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry transforms,
            ObjectProvider<io.saasforge.fileparsing.port.FileParseDocumentProfilePort> profiles,
            ObjectProvider<io.saasforge.fileparsing.port.FileParseExecutionUnitRepository> units, ObjectMapper mapper,
            ObjectProvider<io.saasforge.fileparsing.port.toolflow.FileParseProjectionStageFlowPort> projectionFlows
    ) {
        var all = new java.util.ArrayList<>(processors);
        for (var descriptor : transforms.list()) {
            if (io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.isBuiltin(descriptor.code())) continue;
            boolean requiresRouteRoot = FileParseCleaningRules.isRuleClean(descriptor.code(), descriptor.exactVersion());
            var repository = requiresRouteRoot ? units.getIfAvailable() : units.getObject();
            if (repository == null) continue;
            all.add(new io.saasforge.fileparsing.adapter.capability.FileParseTransformationProcessor(descriptor.code(),
                    descriptor.exactVersion(), transforms, new io.saasforge.fileparsing.application.flow.DelegatingFileParseDocumentProfiles(profiles::getObject),
                    repository, mapper, projectionFlows::getIfAvailable));
        }
        return new FileParseProcessorRegistry(all, Optional.ofNullable(sandboxExecutor.getIfAvailable()));
    }

    @Bean
    @ConditionalOnMissingBean(name = "fileParseLocalOnlyV1ExecutionPolicy")
    FileParseExecutionPolicy fileParseLocalOnlyV1ExecutionPolicy() {
        return new FixedTargetFileParseExecutionPolicy("local-only-v1", FileParseExecutionTarget.IN_PROCESS);
    }

    @Bean
    @ConditionalOnMissingBean(name = "fileParseSandboxOnlyV1ExecutionPolicy")
    FileParseExecutionPolicy fileParseSandboxOnlyV1ExecutionPolicy() {
        return new FixedTargetFileParseExecutionPolicy("sandbox-only-v1", FileParseExecutionTarget.SANDBOX);
    }

    @Bean
    @ConditionalOnMissingBean(name = "fileParseManagedFunctionOnlyV1ExecutionPolicy")
    FileParseExecutionPolicy fileParseManagedFunctionOnlyV1ExecutionPolicy() {
        return new FixedTargetFileParseExecutionPolicy(
                "managed-function-only-v1",
                FileParseExecutionTarget.MANAGED_FUNCTION
        );
    }

    @Bean
    @ConditionalOnMissingBean(name = "managedFunctionFileParseExecutionPolicy")
    ManagedFunctionFileParseExecutionPolicy managedFunctionFileParseExecutionPolicy() {
        return new ManagedFunctionFileParseExecutionPolicy();
    }

    @Bean
    @ConditionalOnMissingBean
    FileParseExecutionPolicyRegistry fileParseExecutionPolicyRegistry(List<FileParseExecutionPolicy> policies) {
        return new FileParseExecutionPolicyRegistry(policies);
    }

    @Bean
    @ConditionalOnBean(value = {
            FileParseProfileRepository.class,
            FileParseRequestRepository.class,
            FileParseStageReceiptRepository.class,
            FileParseResultRepository.class,
            FileParseInputItemRepository.class,
            FileParseArtifactRepository.class,
            FileParseArtifactRelationRepository.class,
            FileParseGroupRepository.class,
            FileParseCandidateItemRepository.class,
            FileParseIssueRepository.class,
            FileParseCheckpointRepository.class,
            FileParseArtifactPort.class,
            Clock.class,
            ObjectMapper.class
    }, name = "fileParsingIdSupplier")
    @ConditionalOnMissingBean
    FileParsePipelineOrchestrator fileParsePipelineOrchestrator(
            FileParseProfileRepository profileRepository,
            FileParseRequestRepository requestRepository,
            FileParseStageReceiptRepository receiptRepository,
            FileParseResultRepository resultRepository,
            FileParseArtifactPort artifactPort,
            FileParseProcessorRegistry processorRegistry,
            FileParseExecutionPolicyRegistry executionPolicyRegistry,
            ObjectProvider<ManagedFunctionStageExecutorPort> managedFunctionExecutor,
            FileParsePayloadJsonCodec payloadJson,
            FileParseCandidateDigest candidateDigest,
            FileParseStageWorkspaceLoader workspaceLoader,
            FileParseStageWorkspaceWriter workspaceWriter,
            @Qualifier("fileParsingIdSupplier") Supplier<Long> idSupplier,
            Clock clock,
            ObjectMapper objectMapper,
            FileParseMetrics metrics,
            FileParseBusinessHandlerRegistry businessHandlers,
            FileParseStageTransactions transactions,
            FileParseCompletionPublisher completionPublisher,
            ObjectProvider<AsyncJobControlService> routeWaitControl
    ) {
        return new FileParsePipelineOrchestrator(
                profileRepository,
                requestRepository,
                receiptRepository,
                resultRepository,
                artifactPort,
                processorRegistry,
                executionPolicyRegistry,
                Optional.ofNullable(managedFunctionExecutor.getIfAvailable()),
                workspaceLoader,
                workspaceWriter,
                payloadJson,
                candidateDigest,
                idSupplier,
                clock,
                objectMapper,
                metrics,
                businessHandlers
        ).withTransactions(transactions).withCompletionPublisher(completionPublisher)
                .withRouteWaitControl(routeWaitControl::getIfAvailable);
    }

}
