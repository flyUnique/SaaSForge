package io.saasforge.fileparsing.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.application.AiExecutionService;
import io.saasforge.ai.application.GovernedModelTurnService;
import io.saasforge.ai.application.SynchronousStructuredAiService;
import io.saasforge.ai.port.AiOutputValidator;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.asynctask.port.AsyncJobExecutionLane;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobResultWritebackHandler;
import io.saasforge.asynctask.port.AsyncJobWaitingCallbackPreparationHook;
import io.saasforge.asynctask.port.AsyncJobWritebackUseCase;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalProcessingBindingService;
import io.saasforge.fileparsing.adapter.asynctask.FileParseAsyncJobHandler;
import io.saasforge.fileparsing.adapter.asynctask.FileParseAsyncJobLifecycleHook;
import io.saasforge.fileparsing.adapter.asynctask.FileParseRemoteStageDispatchAsyncJobHandler;
import io.saasforge.fileparsing.adapter.asynctask.FileParseRemoteStageDispatchJobSubmitter;
import io.saasforge.fileparsing.adapter.asynctask.FileParseStageResultWritebackHandler;
import io.saasforge.fileparsing.adapter.asynctask.FileParseWaitingCallbackPreparationHook;
import io.saasforge.fileparsing.adapter.ai.AiModuleFileParseMultimodalAiService;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.adapter.capability.BusinessHandlerMatchProcessor;
import io.saasforge.fileparsing.adapter.capability.BusinessHandlerValidateProcessor;
import io.saasforge.fileparsing.adapter.capability.BuiltinBuildCandidateProcessor;
import io.saasforge.fileparsing.adapter.capability.BuiltinInputValidateProcessor;
import io.saasforge.fileparsing.adapter.capability.BuiltinNormalizeProcessor;
import io.saasforge.fileparsing.adapter.capability.DocumentMultimodalAiExtractProcessor;
import io.saasforge.fileparsing.adapter.capability.DocumentOcrExtractProcessor;
import io.saasforge.fileparsing.adapter.capability.BuiltinDocumentPreprocessProcessor;
import io.saasforge.fileparsing.adapter.capability.DemoFileParseBusinessHandler;
import io.saasforge.fileparsing.adapter.capability.FileParseImageNormalizer;
import io.saasforge.fileparsing.adapter.capability.FileParsePdfInspector;
import io.saasforge.fileparsing.adapter.capability.FileParseZipInspector;
import io.saasforge.fileparsing.adapter.capability.ImageFileParseInputAdapter;
import io.saasforge.fileparsing.adapter.capability.PdfShallowFileParseInputAdapter;
import io.saasforge.fileparsing.adapter.capability.StructuredTextAiExtractProcessor;
import io.saasforge.fileparsing.adapter.capability.WorkspaceArtifactExtractProcessor;
import io.saasforge.fileparsing.adapter.capability.ZipFileParseInputAdapter;
import io.saasforge.fileparsing.adapter.concurrency.FileParseExecutionController;
import io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec;
import io.saasforge.fileparsing.adapter.crypto.Sha256FileParseCandidateDigest;
import io.saasforge.fileparsing.adapter.file.FileParseArtifactAdapter;
import io.saasforge.fileparsing.adapter.file.FileParseInputBindingAdapter;
import io.saasforge.fileparsing.adapter.file.FileParseRemoteArtifactFinalizer;
import io.saasforge.fileparsing.adapter.managedfunction.FileParseFunctionDefinitionProvider;
import io.saasforge.fileparsing.adapter.managedfunction.ManagedFunctionFileParseExecutionPolicy;
import io.saasforge.fileparsing.adapter.managedfunction.ManagedFunctionStageExecutor;
import io.saasforge.fileparsing.adapter.metrics.MicrometerFileParseMetrics;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseCandidateItemMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseRequestMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseResultMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseReviewMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseStageReceiptMapper;
import io.saasforge.fileparsing.adapter.retention.FileParseArtifactRetentionContributor;
import io.saasforge.retention.port.RetentionCleanupContributor;
import io.saasforge.fileparsing.application.catalog.FileParseCapabilityCatalogQueryService;
import io.saasforge.fileparsing.application.checkpoint.FileParseCheckpointApplicationService;
import io.saasforge.fileparsing.application.debug.FileParseDebugDemoProfileDefinitionFactory;
import io.saasforge.fileparsing.application.debug.FileParseDebugDemoProfileService;
import io.saasforge.fileparsing.application.operation.FileParseOperationApplicationService;
import io.saasforge.fileparsing.application.pipeline.FileParsePipelineOrchestrator;
import io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspaceLoader;
import io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspaceWriter;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteStageCompletionService;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteStagePreparationService;
import io.saasforge.fileparsing.application.pipeline.FileParseStageDispatcher;
import io.saasforge.fileparsing.application.profile.FileParseProfileManagementApplicationService;
import io.saasforge.fileparsing.application.profile.FileParseProfilePublisher;
import io.saasforge.fileparsing.application.query.FileParseQueryApplicationService;
import io.saasforge.fileparsing.application.review.FileParseReviewApplicationService;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinitionProvider;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseSummaryProjection;
import io.saasforge.fileparsing.core.business.FileParseSummaryColumn;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.security.SecurityContext;
import io.saasforge.fileparsing.core.stage.FileParseExecutionPlan;
import io.saasforge.fileparsing.core.stage.FileParseExecutionPolicyRegistry;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseInputAdapterRegistry;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseArtifactRelationRepository;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseCandidateItemRepository;
import io.saasforge.fileparsing.port.FileParseCheckpointRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseInputItemRepository;
import io.saasforge.fileparsing.port.FileParseIssueRepository;
import io.saasforge.fileparsing.port.FileParseAiExecutionContextResolver;
import io.saasforge.fileparsing.port.FileParseCandidateDigest;
import io.saasforge.fileparsing.port.FileParseInputBindingPort;
import io.saasforge.fileparsing.port.FileParseMetrics;
import io.saasforge.fileparsing.port.FileParseMultimodalAiService;
import io.saasforge.fileparsing.port.FileParseWorkloadGuard;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseResultRepository;
import io.saasforge.fileparsing.port.FileParseReviewRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.ManagedFunctionStageExecutorPort;
import io.saasforge.managedfunction.application.ManagedFunctionService;
import io.saasforge.ocr.application.SynchronousOcrRecognitionService;
import io.saasforge.ocr.autoconfigure.OcrProviderAutoConfiguration;
import io.saasforge.ocr.autoconfigure.OcrSynchronousRuntimeAutoConfiguration;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.port.OcrProvider;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.PermissionDecision;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;

class FileParsingRuntimeAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeReadiness.class, () -> (scope,requestId) -> true)
            .withBean(io.saasforge.fileparsing.application.scheduling.FileParseMediaIdentityAcceptance.class, () -> mock(io.saasforge.fileparsing.application.scheduling.FileParseMediaIdentityAcceptance.class))
            .withBean(FileParseArtifactRepository.class, () -> mock(FileParseArtifactRepository.class))
            .withBean(io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls.class,
                    () -> mock(io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls.class))
            .withBean(FileParseArtifactRelationRepository.class, () -> mock(FileParseArtifactRelationRepository.class))
            .withBean(io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository.class, () -> mock(io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository.class))
            .withConfiguration(AutoConfigurations.of(
                    FileParsingFoundationAutoConfiguration.class,
                    OcrProviderAutoConfiguration.class,
                    OcrSynchronousRuntimeAutoConfiguration.class,
                    FileParsingPreprocessAutoConfiguration.class, FileParsingRuntimeAutoConfiguration.class, io.saasforge.fileparsing.autoconfigure.FileParsingAiProcessorsAutoConfiguration.class,
                    FileParsingAsyncJobHandlerAutoConfiguration.class,
                    FileParsingLayoutAutoConfiguration.class
            ));

    @Test
    void registersExactNativeContentOperationForOrdinaryPreprocessing() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry.class)
                    .require(io.saasforge.fileparsing.adapter.preprocess.LocalNativeContentPreprocessOperation.descriptor()))
                    .isInstanceOf(io.saasforge.fileparsing.adapter.preprocess.LocalNativeContentPreprocessOperation.class);
        });
    }

    @Test void duplicatePurePluginIdentityFailsAtStartup() {
        runner.withBean("firstTransform", io.saasforge.fileparsing.port.FileParseProjectionTransform.class,
                        io.saasforge.fileparsing.core.transform.CustomMoneyTransform::new)
                .withBean("secondTransform", io.saasforge.fileparsing.port.FileParseProjectionTransform.class,
                        io.saasforge.fileparsing.core.transform.CustomMoneyTransform::new)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasRootCauseMessage("duplicate pure transform: custom.money@1");
                });
    }

    @Test
    void activatesRuleCleanOnlyWhenRouteRootStorageExists() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(FileParseProcessorRegistry.class).find("document.rule-clean", "1")).isEmpty();
        });
        runner.withBean(io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class,
                        () -> mock(io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var processor = context.getBean(FileParseProcessorRegistry.class)
                            .require("document.rule-clean", "1", FileParseExecutionTarget.IN_PROCESS);
                    assertThat(processor.descriptor().stageCode()).isEqualTo(FileParseStageCode.CLEAN);
                });
    }

    @Test void registeredPurePluginHasAnOrdinaryExecutableStageAdapter() {
        runner.withBean(io.saasforge.fileparsing.port.FileParseProjectionTransform.class,
                        io.saasforge.fileparsing.core.transform.CustomMoneyTransform::new)
                .withBean(io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class,
                        () -> mock(io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var registry = context.getBean(FileParseProcessorRegistry.class);
                    var adapter = registry.require("custom.money", "1", FileParseExecutionTarget.IN_PROCESS);
                    assertThat(adapter).isInstanceOf(io.saasforge.fileparsing.adapter.capability.FileParseTransformationProcessor.class);
                    assertThat(adapter.descriptor().stageCode()).isEqualTo(FileParseStageCode.MAP);
                    assertThat(context.getBean(io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.class)
                            .require("custom.money", "1").implementationDigest()).isEqualTo("a".repeat(64));
                });
    }

    @Test
    void leavesDebugBusinessHandlerAndPolicyDisabledByDefault() {
        runner
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(DemoFileParseBusinessHandler.class);
                    assertThat(context).doesNotHaveBean(FileParseDebugDemoProfileDefinitionFactory.class);
                    assertThat(context).doesNotHaveBean(FileParseDebugDemoProfileService.class);
                    assertThat(context).hasSingleBean(io.saasforge.fileparsing.adapter.capability.FileParsePostQualityService.class);
                    assertThat(context).hasSingleBean(io.saasforge.fileparsing.application.quality.FileParseQualityProofVerifier.class);
                    assertThat(context.getBean(BusinessHandlerMatchProcessor.class).processorVersion()).isEqualTo("2");
                    var processors = context.getBean(FileParseProcessorRegistry.class);
                    assertThat(processors.require("business-handler.match", "2", FileParseExecutionTarget.IN_PROCESS))
                            .isInstanceOf(BusinessHandlerMatchProcessor.class);
                    assertThatThrownBy(() -> processors.require("business-handler.match", "1", FileParseExecutionTarget.IN_PROCESS))
                            .isInstanceOf(IllegalArgumentException.class);
                });
    }

    @Test
    void customWorkloadGuardOverridesTheDefaultWithoutDisablingTheVirtualThreadLane() {
        FileParseWorkloadGuard customGuard = FileParseWorkloadGuard.unlimited();

        runner.withPropertyValues(validEnabledProperties())
                .withBean(FileParseWorkloadGuard.class, () -> customGuard)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(FileParseWorkloadGuard.class);
                    assertThat(context.getBean(FileParseWorkloadGuard.class)).isSameAs(customGuard);
                    assertThat(context).hasSingleBean(FileParseExecutionController.class);
                    assertThat(context).hasSingleBean(AsyncJobExecutionLane.class);
                });
    }

    @Test
    void profileListUsesTheRegisteredBusinessSummaryDeclaration() {
        var repository = mock(FileParseProfileRepository.class);
        var security = mock(SecurityContext.class);
        when(security.appId()).thenReturn(42L);
        when(security.actor()).thenReturn(new io.saasforge.security.SecurityActor(
                io.saasforge.security.PrincipalType.SYS_USER, 501L, "Admin", "INTERNAL"));
        when(repository.listStoredProfiles(42L)).thenReturn(List.of(new FileParseProfileRepository.StoredProfile(
                new FileParseProfile(10L, 42L, "sample", "Sample", "sample-handler", null,
                        FileParseProfile.Status.DRAFT), 0)));
        var handler = mock(FileParseBusinessHandler.class);
        when(handler.handlerCode()).thenReturn("sample-handler");
        when(handler.summaryProjection()).thenReturn(new FileParseSummaryProjection(
                List.of("label"), List.of(""), List.of(new FileParseSummaryColumn("label", "Label", 120))));
        runner.withPropertyValues(validEnabledProperties())
                .withBean(FileParseProfileRepository.class, () -> repository)
                .withBean(FileParseBusinessHandler.class, () -> handler)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(FileParseProfileManagementApplicationService.class).list(security))
                            .singleElement().satisfies(profile -> assertThat(profile.summaryColumns())
                                    .extracting(FileParseSummaryColumn::key).containsExactly("label"));
                });
    }

    @Test
    void registersRuntimePipelineBeansWhenEnabledAndDependenciesExist() {
        runner.withPropertyValues(validEnabledProperties())
                .withBean(FileParseProfileRepository.class, () -> mock(FileParseProfileRepository.class))
                .withBean(FileParseRequestRepository.class, () -> mock(FileParseRequestRepository.class))
                .withBean(FileParseStageReceiptRepository.class, () -> mock(FileParseStageReceiptRepository.class))
                .withBean(FileParseResultRepository.class, () -> mock(FileParseResultRepository.class))
                .withBean(FileParseInputItemRepository.class, () -> mock(FileParseInputItemRepository.class))
                .withBean(FileParseGroupRepository.class, () -> mock(FileParseGroupRepository.class))
                .withBean(FileParseCandidateItemRepository.class, () -> mock(FileParseCandidateItemRepository.class))
                .withBean(FileParseIssueRepository.class, () -> mock(FileParseIssueRepository.class))
                .withBean(FileParseCheckpointRepository.class, () -> mock(FileParseCheckpointRepository.class))
                .withBean(FileParseReviewRepository.class, () -> mock(FileParseReviewRepository.class))
                .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "test-app", "Test App", 0L))
                .withBean(io.saasforge.fileparsing.port.FileParseResourceAdmission.class,
                        () -> mock(io.saasforge.fileparsing.port.FileParseResourceAdmission.class))
                .withBean(io.saasforge.fileparsing.port.FileParseDocumentProfilePort.class,
                        () -> mock(io.saasforge.fileparsing.port.FileParseDocumentProfilePort.class))
                .withBean(io.saasforge.fileparsing.port.FileParseCompletionPublisher.class,
                        () -> mock(io.saasforge.fileparsing.port.FileParseCompletionPublisher.class))
                .withBean(FileParseRequestMapper.class, () -> mock(FileParseRequestMapper.class))
                .withBean(FileParseResultMapper.class, () -> mock(FileParseResultMapper.class))
                .withBean(FileParseReviewMapper.class, () -> mock(FileParseReviewMapper.class))
                .withBean(FileParseCandidateItemMapper.class, () -> mock(FileParseCandidateItemMapper.class))
                .withBean(FileParseStageReceiptMapper.class, () -> mock(FileParseStageReceiptMapper.class))
                .withBean(InternalArtifactApplicationService.class, () -> mock(InternalArtifactApplicationService.class))
                .withBean(AuthorizationPort.class, () -> (context, request) -> PermissionDecision.allowed())
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
                .withBean(AsyncJobControlService.class, () -> new AsyncJobControlService(
                        mock(AsyncJobRepository.class),
                        Clock.systemUTC(),
                        io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
                ))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(FileParsePayloadJsonCodec.class);
                    assertThat(context).hasSingleBean(FileParseExecutionController.class);
                    assertThat(context).hasSingleBean(AsyncJobExecutionLane.class);
                    assertThat(context).hasSingleBean(io.saasforge.fileparsing.application.pipeline.FileParseStageTransactions.class);
                    assertThat(context.getBean(FileParsePayloadJsonCodec.class))
                            .isInstanceOf(FileParsePayloadJsonCodec.class);
                    assertThat(context).hasSingleBean(FileParseCandidateDigest.class);
                    assertThat(context.getBean(FileParseCandidateDigest.class))
                            .isInstanceOf(Sha256FileParseCandidateDigest.class);
                    assertThat(context).hasSingleBean(ImageFileParseInputAdapter.class);
                    assertThat(context).hasSingleBean(PdfShallowFileParseInputAdapter.class);
                    assertThat(context).hasSingleBean(ZipFileParseInputAdapter.class);
                    assertThat(context).hasSingleBean(FileParseInputAdapterRegistry.class);
                    assertThat(context).hasSingleBean(FileParseBusinessHandlerRegistry.class);
                    assertThat(context).hasSingleBean(DemoFileParseBusinessHandler.class);
                    assertThat(context).doesNotHaveBean("fileParseDebugFileBusinessAccessPolicy");
                    assertThat(context).doesNotHaveBean("fileParseNativeFileBusinessAccessPolicy");
                    assertThat(context.getBean(FileParseBusinessHandlerRegistry.class)
                            .find(DemoFileParseBusinessHandler.HANDLER_CODE))
                            .isPresent();
                    assertThat(context).hasSingleBean(FileParseArtifactPort.class);
                    assertThat(context).hasSingleBean(FileParseArtifactAdapter.class);
                    assertThat(context).hasSingleBean(FileParseZipInspector.class);
                    assertThat(context).hasSingleBean(FileParsePdfInspector.class);
                    assertThat(context).hasSingleBean(FileParseImageNormalizer.class);
                    assertThat(context).hasSingleBean(BuiltinInputValidateProcessor.class);
                    assertThat(context).hasSingleBean(BuiltinDocumentPreprocessProcessor.class);
                    assertThat(context).doesNotHaveBean(DocumentOcrExtractProcessor.class);
                    assertThat(context).doesNotHaveBean(StructuredTextAiExtractProcessor.class);
                    assertThat(context).hasSingleBean(WorkspaceArtifactExtractProcessor.class);
                    assertThat(context).doesNotHaveBean(FileParseMultimodalAiService.class);
                    assertThat(context).doesNotHaveBean(DocumentMultimodalAiExtractProcessor.class);
                    assertThat(context).hasSingleBean(BuiltinNormalizeProcessor.class);
                    assertThat(context).hasSingleBean(BusinessHandlerMatchProcessor.class);
                    assertThat(context).hasSingleBean(BusinessHandlerValidateProcessor.class);
                    assertThat(context).hasSingleBean(BuiltinBuildCandidateProcessor.class);
                    assertThat(context).hasSingleBean(FileParseProfilePublisher.class);
                    assertThat(context).hasSingleBean(FileParseProfileManagementApplicationService.class);
                    assertThat(context).hasSingleBean(FileParseDebugDemoProfileDefinitionFactory.class);
                    assertThat(context).hasSingleBean(FileParseDebugDemoProfileService.class);
                    assertThat(context).hasSingleBean(FileParseCapabilityCatalogQueryService.class);
                    assertThat(context).hasSingleBean(FileParseQueryApplicationService.class);
                    assertThat(context).hasSingleBean(FileParseReviewApplicationService.class);
                    assertThat(context).hasSingleBean(FileParseOperationApplicationService.class);
                    assertThat(context).hasSingleBean(io.saasforge.fileparsing.application.operation.FileParseRecoveryReadiness.class);
                    var recovery = context.getBean(io.saasforge.fileparsing.application.operation.FileParseRecoveryEligibility.class);
                    assertThat(org.springframework.test.util.ReflectionTestUtils.getField(
                            context.getBean(FileParseQueryApplicationService.class), "recoveryEligibility")).isSameAs(recovery);
                    assertThat(org.springframework.test.util.ReflectionTestUtils.getField(
                            context.getBean(FileParseOperationApplicationService.class), "recoveryEligibility")).isSameAs(recovery);
                    assertThat(context).hasSingleBean(FileParseCheckpointApplicationService.class);
                    assertThat(context).hasSingleBean(FileParseMetrics.class);
                    assertThat(context.getBeansOfType(RetentionCleanupContributor.class).values())
                            .singleElement().satisfies(contributor -> {
                                assertThat(contributor.resourceTargetCode()).isEqualTo("file-parse-request");
                                assertThat(contributor.policy().action().name()).isEqualTo("DELETE");
                            });
                    assertThat(context).hasSingleBean(FileParseArtifactRetentionContributor.class);
                    assertThat(context).hasSingleBean(FileParseExecutionPolicyRegistry.class);
                    assertThat(context).hasSingleBean(FileParseFunctionDefinitionProvider.class);
                    assertThat(context).hasSingleBean(ManagedFunctionFileParseExecutionPolicy.class);
                    assertThat(context).hasSingleBean(FileParseRemoteStagePreparationService.class);
                    assertThat(context).hasSingleBean(FileParseWaitingCallbackPreparationHook.class);
                    assertThat(context).hasSingleBean(AsyncJobWaitingCallbackPreparationHook.class);
                    assertThat(context).hasSingleBean(FileParseRemoteArtifactFinalizer.class);
                    assertThat(context).doesNotHaveBean(ManagedFunctionStageExecutor.class);
                    assertThat(context).doesNotHaveBean(ManagedFunctionStageExecutorPort.class);
                    assertThat(context).hasSingleBean(FileParseRemoteStageCompletionService.class);
                    assertThat(context).hasSingleBean(FileParseStageResultWritebackHandler.class);
                    assertThat(context).hasSingleBean(AsyncJobResultWritebackHandler.class);
                    FileParseExecutionPlan localPlan = context.getBean(FileParseExecutionPolicyRegistry.class)
                            .require("local-only-v1")
                            .resolve(new FileParseProcessorContext(
                                    7L,
                                    1L,
                                    301L,
                                    FileParseStageCode.INPUT_VALIDATE,
                                    Map.of()
                    ));
                    assertThat(localPlan.target()).isEqualTo(FileParseExecutionTarget.IN_PROCESS);
                    assertThatThrownBy(() -> context.getBean(FileParseExecutionPolicyRegistry.class).require("local"))
                            .isInstanceOf(IllegalArgumentException.class);
                    FileParseExecutionPlan managedPlan = context.getBean(FileParseExecutionPolicyRegistry.class)
                            .require("managed-function-auto-v1")
                            .resolve(new FileParseProcessorContext(
                                    7L,
                                    1L,
                                    301L,
                                    FileParseStageCode.PREPROCESS,
                                    Map.of("inputContentType", "application/pdf")
                            ));
                    assertThat(managedPlan.target()).isEqualTo(FileParseExecutionTarget.MANAGED_FUNCTION);
                    assertThat(context).hasSingleBean(FileParseProcessorRegistry.class);
                    assertThat(context).hasSingleBean(FileParseStageWorkspaceLoader.class);
                    assertThat(context).hasSingleBean(FileParseStageWorkspaceWriter.class);
                    assertThat(context).hasSingleBean(FileParsePipelineOrchestrator.class);
                    assertThat(context).hasSingleBean(FileParseAsyncJobHandler.class);
                    assertThat(context).hasSingleBean(AsyncJobHook.class);
                    assertThat(context.getBean(AsyncJobHook.class)).isInstanceOf(FileParseAsyncJobLifecycleHook.class);
                });
    }

    @Test
    void bootstrapsProfileDefinitionsWhenApplicationStarts() {
        FileParseProfileDefinition definition = bootstrapDefinition();
        FileParseProfilePublisher publisher = mock(FileParseProfilePublisher.class);

        runner.withPropertyValues(validEnabledProperties())
                .withBean(FileParseProfilePublisher.class, () -> publisher)
                .withBean(FileParseProfileDefinitionProvider.class, () -> () -> List.of(definition))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    context.getBean("fileParseProfileBootstrapRunner", ApplicationRunner.class)
                            .run(null);

                    verify(publisher).publish(definition, io.saasforge.fileparsing.port.FileParseProfilePublication.system(
                            definition.appId(), "file-parse-profile-bootstrap:" + definition.appId()
                                    + ":" + definition.profileCode() + ":" + definition.versionNo()));
                });
    }

    @Test
    void registersJsonPayloadCodecWhenFileParsingIsEnabled() {
        runner.withPropertyValues(validEnabledProperties())
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(FileParsePayloadJsonCodec.class);
                    assertThat(context.getBean(FileParsePayloadJsonCodec.class))
                            .isInstanceOf(FileParsePayloadJsonCodec.class);
                    assertThat(context).hasSingleBean(FileParseCandidateDigest.class);
                    assertThat(context.getBean(FileParseCandidateDigest.class))
                            .isInstanceOf(Sha256FileParseCandidateDigest.class);
                });
    }

    @Test
    void registersRemoteStageDispatcherWhenCloudAndFileDependenciesExist() {
        runner.withPropertyValues(validEnabledProperties())
                .withBean(FileParseStageReceiptRepository.class, () -> mock(FileParseStageReceiptRepository.class))
                .withBean(FileParseStageReceiptMapper.class, () -> mock(FileParseStageReceiptMapper.class))
                .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app", "App", 1L))
                .withBean(InternalArtifactApplicationService.class, () -> mock(InternalArtifactApplicationService.class))
                .withBean(ManagedFunctionService.class, () -> mock(ManagedFunctionService.class))
                .withBean(AsyncJobWritebackUseCase.class, () -> mock(AsyncJobWritebackUseCase.class))
                .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class))
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
                .withBean(FileParseRequestRepository.class, () -> mock(FileParseRequestRepository.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ManagedFunctionStageExecutorPort.class);
                    assertThat(context).hasSingleBean(FileParseStageDispatcher.class);
                    assertThat(context).hasSingleBean(io.saasforge.managedfunction.port.ManagedFunctionOwnedAsyncAuthority.class);
                    assertThat(context).hasSingleBean(FileParseRemoteStageDispatchAsyncJobHandler.class);
                    assertThat(context).hasSingleBean(FileParseRemoteStageDispatchJobSubmitter.class);
                });
    }

    @Test
    void registersRemoteDispatchAsyncJobComponentsWhenRemoteDispatchDisabled() {
        runner.withPropertyValues(validEnabledProperties())
                .withPropertyValues("saasforge.file-parsing.remote-dispatch.enabled=false")
                .withBean(FileParseStageReceiptRepository.class, () -> mock(FileParseStageReceiptRepository.class))
                .withBean(FileParseStageReceiptMapper.class, () -> mock(FileParseStageReceiptMapper.class))
                .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app", "App", 1L))
                .withBean(InternalArtifactApplicationService.class, () -> mock(InternalArtifactApplicationService.class))
                .withBean(ManagedFunctionService.class, () -> mock(ManagedFunctionService.class))
                .withBean(AsyncJobWritebackUseCase.class, () -> mock(AsyncJobWritebackUseCase.class))
                .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class))
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
                .withBean(FileParseRequestRepository.class, () -> mock(FileParseRequestRepository.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(FileParseStageDispatcher.class);
                    assertThat(context).hasSingleBean(FileParseRemoteStageDispatchAsyncJobHandler.class);
                    assertThat(context).hasSingleBean(FileParseRemoteStageDispatchJobSubmitter.class);
                });
    }

    @Test
    void registersFileParseArtifactAdapterWhenFileApplicationServiceExists() {
        runner.withPropertyValues(validEnabledProperties())
                .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app", "App", 1L))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(FileParseArtifactAdapter.class);
                    assertThat(context).hasSingleBean(FileParseArtifactPort.class);
                    assertThat(context).doesNotHaveBean(BuiltinDocumentPreprocessProcessor.class);
                });
    }

    @Test
    void registersFileParseInputBindingAdapterWhenFileServicesExist() {
        runner.withPropertyValues(validEnabledProperties())
                .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
                .withBean(InternalProcessingBindingService.class, () -> mock(InternalProcessingBindingService.class))
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app", "App", 1L))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(FileParseInputBindingAdapter.class);
                    assertThat(context).hasSingleBean(FileParseInputBindingPort.class);
                });
    }

    @Test
    void registersStructuredTextAiProcessorWhenGovernedAiResolverExists() {
        runner.withPropertyValues(validEnabledProperties())
                .withPropertyValues(
                        "saasforge.file-parsing.ai.structured-text-use-case-code=file-parse.test-v1",
                        "saasforge.file-parsing.ai.maximum-text-chars=2000"
                )
                .withBean(SynchronousStructuredAiService.class, () -> new SynchronousStructuredAiService(
                        mock(AiUseCaseRepository.class),
                        mock(AiExecutionService.class)
                ))
                .withBean(FileParseAiExecutionContextResolver.class, () -> context -> null)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(StructuredTextAiExtractProcessor.class);
                    assertThat(org.springframework.test.util.ReflectionTestUtils.getField(
                            context.getBean(StructuredTextAiExtractProcessor.class), "resourceCalls"))
                            .isSameAs(context.getBean(io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls.class));
                });
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(FileParsingProperties.ImageTransferMode.class)
    void registersMultimodalAiAdapterAndProcessorWhenGovernedAiDependenciesExist(FileParsingProperties.ImageTransferMode mode) {
        runner.withPropertyValues(validEnabledProperties())
                .withPropertyValues("saasforge.file-parsing.ai.image-transfer-mode=" + mode,
                        "saasforge.file-parsing.ai.maximum-inline-image-bytes=1024",
                        "saasforge.file-parsing.ai.maximum-inline-total-bytes=2048")
                .withBean(io.saasforge.fileparsing.port.FileParseAiBusinessContextResolver.class, () -> (tenant, app, request) -> Map.of("reference", "verified"))
                .withBean(AiUseCaseRepository.class, () -> mock(AiUseCaseRepository.class))
                .withBean(AiPromptTemplateRepository.class, () -> mock(AiPromptTemplateRepository.class))
                .withBean(GovernedModelTurnService.class, () -> mock(GovernedModelTurnService.class))
                .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app", "App", 1L))
                .withBean(AiOutputValidator.class, () -> mock(AiOutputValidator.class))
                .withBean(FileParseAiExecutionContextResolver.class, () -> context -> null)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(FileParseMultimodalAiService.class);
                    assertThat(org.springframework.test.util.ReflectionTestUtils.getField(context.getBean(FileParseMultimodalAiService.class), "businessContextResolvers"))
                            .asList().hasSize(1);
                    assertThat(context.getBean(FileParseMultimodalAiService.class))
                            .isInstanceOf(AiModuleFileParseMultimodalAiService.class);
                    Object imageResolver = org.springframework.test.util.ReflectionTestUtils.getField(
                            context.getBean(FileParseMultimodalAiService.class), "imageContentResolver");
                    assertThat(org.springframework.test.util.ReflectionTestUtils.getField(imageResolver, "mode")).isEqualTo(mode);
                    assertThat(org.springframework.test.util.ReflectionTestUtils.getField(imageResolver, "maximumImageBytes")).isEqualTo(1024);
                    assertThat(org.springframework.test.util.ReflectionTestUtils.getField(imageResolver, "maximumTotalBytes")).isEqualTo(2048);
                    assertThat(context).hasSingleBean(FileParseArtifactAdapter.class);
                    assertThat(context).hasSingleBean(DocumentMultimodalAiExtractProcessor.class);
                });
    }

    @Test
    void registersDocumentOcrExtractProcessorWhenOcrAutoConfigurationCreatesSynchronousService() {
        runner.withPropertyValues(validEnabledProperties())
                .withPropertyValues("saasforge.ocr.enabled=true")
                .withBean(OcrProvider.class, NoopOcrProvider::new)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(SynchronousOcrRecognitionService.class);
                    assertThat(context).hasSingleBean(DocumentOcrExtractProcessor.class);
                    assertThat(context).hasBean("documentLayoutExtractProcessor");
                    assertThat(context).hasBean("fileParseRegionDetectorRegistry");
                });
    }

    @Test
    void wiresOcrRegionDetectorWithScopedEvidenceAndResourceAdmission() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(FileParsingLayoutAutoConfiguration.class))
                .withBean(ObjectMapper.class, tools.jackson.databind.json.JsonMapper::new)
                .withBean(SynchronousOcrRecognitionService.class, () -> mock(SynchronousOcrRecognitionService.class))
                .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
                .withBean(io.saasforge.security.AppContextResolver.class, () -> mock(io.saasforge.security.AppContextResolver.class))
                .withBean(FileParseArtifactPort.class, () -> mock(FileParseArtifactPort.class))
                .withBean(FileParseArtifactRelationRepository.class, () -> mock(FileParseArtifactRelationRepository.class))
                .withBean(io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls.class,
                        () -> mock(io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(io.saasforge.fileparsing.adapter.region.OcrLayoutFileParseRegionDetector.class);
                });
    }

    @Test
    void registersMicrometerFileParseMetricsWhenMeterRegistryExists() {
        runner.withPropertyValues(validEnabledProperties())
                .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(FileParseMetrics.class);
                    assertThat(context).hasSingleBean(MicrometerFileParseMetrics.class);
                });
    }

    private static String[] validEnabledProperties() {
        return new String[]{
                "saasforge.file-parsing.debug.enabled=true"
        };
    }

    private static FileParseProfileDefinition bootstrapDefinition() {
        return new FileParseProfileDefinition(
                2L,
                "app-b.invoice.v1",
                "Secondary App Invoice",
                1,
                "app-b.invoice",
                new FileParseProfileDefinition.InputPolicy(Set.of("application/pdf"), 1024, 1, 1000),
                List.of(),
                new tools.jackson.databind.json.JsonMapper().createObjectNode(),
                new FileParseProfileDefinition.QualityPolicy(70),
                new FileParseProfileDefinition.ReviewPolicy(true),
                new FileParseProfileDefinition.RetentionPolicy(30)
        );
    }

    private static final class NoopOcrProvider implements OcrProvider {

        @Override
        public String providerCode() {
            return "noop";
        }

        @Override
        public OcrProviderResult recognize(OcrProviderRequest request) {
            return new OcrProviderResult(
                    "noop-request",
                    "general",
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of()
            );
        }
    }
}
