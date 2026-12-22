package io.saasforge.app.context;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.application.AiExecutionService;
import io.saasforge.ai.application.AiInvocationLifecycleService;
import io.saasforge.ai.application.GovernedModelTurnService;
import io.saasforge.ai.application.SynchronousStructuredAiService;
import io.saasforge.ai.port.AiInvocationRetentionPolicy;
import io.saasforge.ai.port.AiInvocationRepository;
import io.saasforge.ai.port.AiInvocationPayloadCodec;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture;
import io.saasforge.app.credential.upgrade.HttpProviderAdoptionFixture;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.InternalProcessingBindingService;
import io.saasforge.file.port.GetObjectResponse;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.PresignedAccessRequest;
import io.saasforge.file.port.PresignedAccessResponse;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PresignedUploadResponse;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.fileparsing.adapter.asynctask.FileParseAsyncJobHandler;
import io.saasforge.fileparsing.adapter.capability.DocumentOcrExtractProcessor;
import io.saasforge.fileparsing.adapter.retention.FileParseArtifactRetentionContributor;
import io.saasforge.fileparsing.application.pipeline.FileParsePipelineOrchestrator;
import io.saasforge.fileparsing.application.profile.FileParseProfileManagementApplicationService;
import io.saasforge.fileparsing.application.query.FileParseQueryApplicationService;
import io.saasforge.fileparsing.application.request.FileParseBatchBusinessSubmissionService;
import io.saasforge.fileparsing.application.request.FileParseBusinessSubmissionService;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.fileparsing.application.request.FileParseSubmissionBatchService;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.transform.FileParseProjectionDescriptor;
import io.saasforge.fileparsing.port.FileParseCandidateDigest;
import io.saasforge.fileparsing.port.FileParseCandidateCursorRepository;
import io.saasforge.fileparsing.port.FileParseMetrics;
import io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec;
import io.saasforge.fileparsing.port.FileParseSubmissionBatchRepository;
import io.saasforge.ocr.application.OcrApplicationService;
import io.saasforge.ocr.application.OcrProviderRegistry;
import io.saasforge.ocr.adapter.asynctask.OcrAsyncJobHandler;
import io.saasforge.ocr.application.SynchronousOcrRecognitionService;
import io.saasforge.ocr.port.OcrRecognitionRepository;
import io.saasforge.ocr.adapter.provider.volcengine.VolcengineOcrProvider;
import io.saasforge.ocr.adapter.provider.aliyun.AliyunOcrProvider;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@Testcontainers(disabledWithoutDocker = true)
class FileParsingCapabilityContextSmokeTest {

    private static final String AI_PROVIDER_CODE = "test-ai";
    private static final String AI_BASE_URL = "http://127.0.0.1:9/v1";
    private static final String OCR_BASE_URL = "http://127.0.0.1:9/ocr";

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("saasforge.credential.keyring.active-version", () -> FileParseDeliveryAdoptionFixture.KEYRING_VERSION);
        registry.add("saasforge.credential.keyring.keys." + FileParseDeliveryAdoptionFixture.KEYRING_VERSION,
                () -> FileParseDeliveryAdoptionFixture.KEYRING_KEY);
    }

    @Nested
    @SpringBootTest(
            classes = SaaSForgeApplication.class,
            webEnvironment = SpringBootTest.WebEnvironment.NONE,
            properties = {
                    "spring.autoconfigure.exclude=io.saasforge.scheduledtask.autoconfigure.ScheduledTaskSpringSchedulerAutoConfiguration",
                    "saasforge.redis.enabled=false",
                    "saasforge.messaging.enabled=false",
                    "saasforge.file-parsing.max-input-bytes=52428800",
                    "saasforge.file-parsing.max-pages=200",
                    "saasforge.file-parsing.ai.image-transfer-mode=INLINE",
                    "saasforge.ocr.enabled=true",
                    "saasforge.ai.enabled=true",
                    "saasforge.ai.provider=" + AI_PROVIDER_CODE,
                    "saasforge.ai.protocol=openai-compatible",
                    "saasforge.ai.openai-compatible.base-url=" + AI_BASE_URL,
                    "saasforge.ai.openai-compatible.provider-id=" + HttpProviderAdoptionFixture.AI_ID,
                    "saasforge.ai.model-profiles.structured-default.model=test-model",
                    "saasforge.ai.model-profiles.structured-default.max-input-tokens=8000",
                    "saasforge.ai.model-profiles.structured-default.max-output-tokens=1000",
                    "saasforge.ocr.provider=custom-http",
                    "saasforge.ocr.custom-http.auth-mode=ANONYMOUS",
                    "saasforge.ocr.custom-http.base-url=" + OCR_BASE_URL
            }
    )
    @Import(SharedCapabilityTestConfiguration.class)
    @org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
    class EnabledCapabilities {
        @org.junit.jupiter.api.AfterAll
        static void closeBeforeDatabase(@Autowired org.springframework.context.ConfigurableApplicationContext context) {
            closeFixture(EnabledCapabilities.class, context);
        }

        @Autowired
        private ApplicationContext context;

        @Test
        void fileParsingUsesManagedThreadWakeupsInTheApplicationContext() {
            assertThat(context.getBeansOfType(io.saasforge.asynctask.adapter.trigger.AsyncJobWakeupTimer.class))
                    .hasSize(1);
            assertThat(context.getBeansOfType(java.util.concurrent.ScheduledExecutorService.class))
                    .isEmpty();
            assertThat(context.getBeansOfType(io.saasforge.asynctask.adapter.trigger.DeferredThreadAsyncJobTrigger.class))
                    .hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.asynctask.adapter.trigger.AsyncJobThreadRescheduleHook.class))
                    .hasSize(1);
            assertThat(context.getBean("asyncJobTrigger"))
                    .isInstanceOf(io.saasforge.asynctask.adapter.trigger.SpringTransactionAwareAsyncJobTrigger.class);
        }

        @Test
        void nativeRemoteToolSourceMechanismsArePresentWithoutOpeningRemoteHosts() {
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.remote.FileParseManagedFunctionToolTargets.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.remote.FileParseManagedFunctionToolExecution.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.remote.FileParseProductionRemoteBindings.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteToolFiles.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteArtifacts.class)).hasSize(1);
            assertThat(context.containsBean("fileParseProductionRemoteInvocationFactory")).isTrue();
            assertThat(context.getBeansOfType(io.saasforge.managedfunction.port.ManagedFunctionNativeInvocationRepository.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.managedfunction.application.ManagedFunctionNativeInvocationService.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.remote.FileParseToolEnvelopeCodec.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.remote.ManagedFunctionToolSource.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.toolflow.runtime.FileParseRemoteToolCompletionService.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.remote.ManagedFunctionNativeInspection.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.sandbox.port.SandboxNativeExecutionRepository.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.sandbox.port.SandboxNativeDispatchGuard.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.app.sandbox.fileparsing.FileParsingSandboxToolSource.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.app.sandbox.fileparsing.FileParsingSandboxNativeInspection.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.app.sandbox.fileparsing.FileParsingSandboxToolTargets.class))
                    .hasSize(context.getBeansOfType(io.saasforge.sandbox.application.execution.SandboxNativeExecutionService.class).isEmpty()?0:1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.quality.FileParseFlowUnitProofVerifier.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowAdmission.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionExtractionOutputs.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.stage.ExtractionStageContract.class)).hasSize(1);
            var invocation=context.getBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort.class);
            assertThat(invocation.supports(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Kind.PRODUCTION_UNIT,
                    new io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.ToolRef("document.native-extract","1"))).isTrue();
            assertThat(invocation.supports(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Kind.PRODUCTION_STAGE,
                    new io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.ToolRef("document.native-extract","1"))).isFalse();
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionNativeTargets.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.extract.FileParseAiNativeTargets.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.ai.FileParseAiNativeRequests.class)).hasSize(1);
            assertThat(invocation.supports(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Kind.PRODUCTION_UNIT,
                    new io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.ToolRef("document.ai-extract","1"))).isTrue();
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionProjectionTargets.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionStageAdmission.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.toolflow.stage.FileParseToolFlowHostProcessor.class).values())
                    .extracting(host->host.descriptor().stageCode()).contains(io.saasforge.fileparsing.core.stage.FileParseStageCode.PREPROCESS);
            assertThat(context.getBean(io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry.class).find("flow.preprocess","1")).isPresent();
            assertThat(context.getBean(io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry.class).find("flow.extract","1")).isPresent();
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowExtractProcessor.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.toolflow.query.FileParseFlowQueryService.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.retention.FileParseFlowDependencyGuard.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.retention.FileParseFlowFileMutationGuard.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.retention.FileParseFlowRetentionContributor.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeRetentionProbe.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.toolflow.FileParseFlowReadOnlyNativeInspection.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.toolflow.FileParseFlowQualityEvidencePort.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.extract.OcrNativeInspection.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.extract.AiNativeInspection.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeFileInspection.class)).hasSize(1);
            assertThat(context.getBean(io.saasforge.retention.port.RetentionResourceLock.class))
                    .isSameAs(context.getBean(io.saasforge.retention.application.RetentionExecutionLock.class));
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.toolflow.FileParseFlowReadAccess.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.toolflow.FileParseFlowReadRepository.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.toolflow.query.FileParseFlowAuthoringService.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.toolflow.FileParseFlowTargetBindingPort.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryPort.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier.class)).hasSize(1);
            assertThat(context.getBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowProofMetadataPort.class).supports(
                    io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Kind.DEBUG_CASE)).isTrue();
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.debug.FileParseDebugFlowCaseProgram.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.toolflow.FileParseFlowProofMetadataPort.class).values().iterator().next()
                    .supports(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Kind.PRODUCTION_STAGE)).isTrue();
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.toolflow.FileParseFlowProofMetadataPort.class).values().iterator().next()
                    .supports(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Kind.PRODUCTION_UNIT)).isTrue();
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.toolflow.FileParseFlowStageExecutionPort.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.toolflow.FileParseFlowManifestPort.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowExecutionService.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort.class).values().iterator().next().supports(
                    io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Kind.PRODUCTION_STAGE,
                    new io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.ToolRef("pdf.inspect","1"))).isTrue();
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNodeExecutionService.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.asynctask.FileParseFlowNodeAsyncJobHandler.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.toolflow.FileParseDebugFlowAuthorityPort.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolReader.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileReuse.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowInvocationBindings.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFileWriter.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFilePublication.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowExtractionInvocation.BindingResolver.class)).hasSize(1);
            assertThat(context.getBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort.class).supports(
                    io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Kind.DEBUG_CASE,
                    new io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.ToolRef("document.native-extract","1"))).isTrue();
            assertThat(context.getBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort.class).supports(
                    io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Kind.DEBUG_CASE,
                    new io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.ToolRef("pdf.inspect","1"))).isTrue();
            assertThat(context.getBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort.class).supports(
                    io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Kind.DEBUG_CASE,
                    new io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.ToolRef("region.crop","1"))).isTrue();
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.quality.FileParseQualityFlowProjectionService.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.toolflow.query.FileParseProjectionFlowQueryService.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.toolflow.proof.FileParseProjectionFlowReplayer.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.toolflow.FileParseFlowPureReplayBudget.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.toolflow.FileParseProjectionStageFlowPort.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowTransformationProcessor.class)).hasSize(3);
            var nativeAdmission=context.getBean(io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission.class);
            var nativeFlow=io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition.parse("""
                    {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"FOREACH","id":"sources","parallelism":2,"maximumItems":3,"failurePolicy":"REQUIRE_ALL",
                    "items":{"type":"REFERENCE","from":"STAGE_INPUT","pointer":"/sources"},"body":{"type":"TOOL","id":"inspect","tool":{"code":"pdf.inspect","version":"1"},
                    "inputs":{"source":{"type":"REFERENCE","from":"ITEM","pointer":"/source"}},"parameters":{},"retry":{"maxAttempts":1}}}}
                    """);
            for(Long app:List.of(21L,22L)) {
                var preview=nativeAdmission.preview(io.saasforge.expression.model.ExpressionScopeKey.app(app),"native-host",1,
                        io.saasforge.fileparsing.core.stage.FileParseStageCode.PREPROCESS,nativeFlow);
                assertThat(nativeAdmission.freeze(new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest(nativeFlow,
                        io.saasforge.fileparsing.core.stage.FileParseStageCode.PREPROCESS,preview.stageContract().input(),
                        io.saasforge.expression.model.ExpressionScopeKey.app(app),"native-host",1,
                        io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits.defaults(),
                        io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest.Mode.PUBLISH)).plan().targetBindings().get("inspect").consumerAppId()).isEqualTo(app);
            }
            for (var stage : List.of(io.saasforge.fileparsing.core.stage.FileParseStageCode.CLEAN,
                    io.saasforge.fileparsing.core.stage.FileParseStageCode.MAP, io.saasforge.fileparsing.core.stage.FileParseStageCode.AGGREGATE,
                    io.saasforge.fileparsing.core.stage.FileParseStageCode.NORMALIZE)) {
                String code = stage==io.saasforge.fileparsing.core.stage.FileParseStageCode.NORMALIZE?"candidate.normalize":"builtin." + stage.name().toLowerCase(java.util.Locale.ROOT);
                var graph = io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition.parse(context.getBean(ObjectMapper.class).valueToTree(Map.of(
                        "schemaVersion", "file-parse-tool-flow/v1", "body", Map.of("type", "TOOL", "id", "transform",
                        "tool", Map.of("code", code, "version", "1"), "inputs", Map.of("projection", Map.of("type", "REFERENCE", "from", "STAGE_INPUT", "pointer", "/projection")),
                        "parameters", Map.of(), "retry", Map.of("maxAttempts", 1)))));
                for (Long app : List.of(21L, 22L)) {
                    var preview = nativeAdmission.preview(io.saasforge.expression.model.ExpressionScopeKey.app(app), "group-host", 1, stage, graph);
                    assertThat(nativeAdmission.freeze(new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest(graph, stage, preview.stageContract().input(),
                            io.saasforge.expression.model.ExpressionScopeKey.app(app), "group-host", 1,
                            io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits.defaults(),
                            io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest.Mode.PUBLISH)).plan().stageCode()).isEqualTo(stage);
                    assertThat(context.getBean(FileParseProcessorRegistry.class).require("flow." + stage.name().toLowerCase(java.util.Locale.ROOT), "1", io.saasforge.fileparsing.core.stage.FileParseExecutionTarget.IN_PROCESS).descriptor().skippable()).isFalse();
                }
            }
            var extractionFlow=io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition.parse("""
                    {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"SEQUENCE","id":"extract","steps":[
                    {"type":"FOREACH","id":"pages","parallelism":2,"maximumItems":3,"failurePolicy":"REQUIRE_ALL",
                     "items":{"type":"REFERENCE","from":"STAGE_INPUT","pointer":"/pages"},"body":{"type":"TOOL","id":"native","tool":{"code":"document.native-extract","version":"1"},
                     "inputs":{"page":{"type":"REFERENCE","from":"ITEM","pointer":""}},"parameters":{},"retry":{"maxAttempts":1}}},
                    {"type":"TOOL","id":"collect","tool":{"code":"candidate.collect-pages","version":"1"},"inputs":{"pages":{"type":"REFERENCE","from":"NODE_OUTPUT","node":"pages","pointer":""}},"parameters":{},"retry":{"maxAttempts":1}}],
                    "yield":{"type":"REFERENCE","from":"NODE_OUTPUT","node":"collect","pointer":""}}}
                    """);
            for(Long app:List.of(21L,22L)) {
                var preview=nativeAdmission.preview(io.saasforge.expression.model.ExpressionScopeKey.app(app),"native-extraction-host",1,
                        io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,extractionFlow);
                var frozen=nativeAdmission.freeze(new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest(extractionFlow,
                        io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,preview.stageContract().input(),io.saasforge.expression.model.ExpressionScopeKey.app(app),"native-extraction-host",1,
                        io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits.defaults(),io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest.Mode.PUBLISH));
                assertThat(frozen.plan().targetBindings().get("native").consumerAppId()).isEqualTo(app);
                var definition=new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition(app,"native-extraction-host","Native extraction",1,"actual-handler",
                        new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.InputPolicy(java.util.Set.of("application/json"),1024,3,10000),
                        List.of(new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition(io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,"flow.extract","1","local-only-v1",90,false,java.util.Map.of("flow",extractionFlow.toJson())),
                                new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition(io.saasforge.fileparsing.core.stage.FileParseStageCode.AGGREGATE,"builtin.aggregate","1","local-only-v1",10,false,java.util.Map.of("rules",java.util.Map.of("version","1")))),
                        new tools.jackson.databind.json.JsonMapper().readTree("{\"type\":\"object\"}"),new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.QualityPolicy(0),
                        new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.ReviewPolicy(true),new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.RetentionPolicy(1));
                assertThat(context.getBean(io.saasforge.fileparsing.application.profile.FileParseProfileDefinitionValidator.class).freezeImplementations(definition).stages().getFirst().frozenFlow()).isNotNull();
            }
            assertThat(context.getBeansOfType(io.saasforge.ocr.port.OcrNativeRecognitionRepository.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.ai.port.AiNativeModelRepository.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.ai.port.AiNativeModelTargetResolver.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.ai.application.NativeAiModelTurnService.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.ocr.application.NativeOcrRecognitionService.class)).hasSize(1);
            var tools = context.getBean(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry.class).list();
            assertThat(tools).hasSize(17).allSatisfy(tool -> assertThat(tool.descriptor().version()).isEqualTo("1"));
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.tooldebug.ToolDebugService.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.tooldebug.ToolDebugOperationRegistry.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.tooldebug.ToolDebugRequesterResolver.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.file.ToolDebugFileMutationGuard.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.file.ToolDebugStagingCleanup.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.retention.ToolDebugJobRetentionGuard.class)).hasSize(1);
        }

        @Test
        void fileOcrAndAiLegacyAndSynchronousCapabilitiesCoexistInApplicationContext() {
            var transforms = context.getBean(io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.class);
            assertThat(transforms.list()).extracting(FileParseProjectionDescriptor::code)
                    .containsExactlyInAnyOrder("builtin.clean", "builtin.map", "builtin.aggregate", "document.rule-clean");
            assertThat(transforms.require("document.rule-clean", "1").stage()).isEqualTo(FileParseStageCode.CLEAN);
            assertThat(transforms.require("builtin.map", "1").implementationDigest()).matches("[a-f0-9]{64}");
            assertThat(context.containsBean("documentLayoutExtractProcessor")).isTrue();
            assertThat(context.containsBean("ocrLayoutFileParseRegionDetector")).isTrue();
            assertThat(context.containsBean("fileParseRegionDetectorRegistry")).isTrue();
            for (String code : java.util.List.of("document.layout-extract", "document.strategy-extract", "document.extraction-attempt")) {
                assertThat(context.getBean(FileParseProcessorRegistry.class).require(code, code.equals("document.layout-extract") ? "2" : "1",
                        io.saasforge.fileparsing.core.stage.FileParseExecutionTarget.IN_PROCESS).stageCode())
                        .isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT);
            }
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.asynctask.FileParseTerminalJobReconciler.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.preprocess.FileParsePreprocessService.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry.class)).hasSize(1);
            assertThat(context.getBean(io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry.class)
                    .require(io.saasforge.fileparsing.adapter.preprocess.LocalNativeContentPreprocessOperation.descriptor()))
                    .isInstanceOf(io.saasforge.fileparsing.adapter.preprocess.LocalNativeContentPreprocessOperation.class);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.FileParseDocumentProfilePort.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.FileParseCompletionPublisher.class)).hasSize(1);
            assertThat(context.getBean(FileParseProcessorRegistry.class)
                    .require("document.route", "1", io.saasforge.fileparsing.core.stage.FileParseExecutionTarget.IN_PROCESS).stageCode())
                    .isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageCode.ROUTE);
            for (String code : java.util.List.of("builtin.initialize", "builtin.clean", "builtin.map", "builtin.aggregate",
                    "document.preparse", "document.routed-extract")) {
                assertThat(context.getBean(FileParseProcessorRegistry.class).require(code, "1",
                        io.saasforge.fileparsing.core.stage.FileParseExecutionTarget.IN_PROCESS)).isNotNull();
            }
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.FileParseMultimodalAiService.class)).hasSize(1);
            assertThat(context.getBean(io.saasforge.fileparsing.config.FileParsingProperties.class).getAi().getImageTransferMode())
                    .isEqualTo(io.saasforge.fileparsing.config.FileParsingProperties.ImageTransferMode.INLINE);
            assertFileCapabilities(context);
            assertOcrCapabilities(context);
            assertAiCapabilities(context);
            assertThat(context.getBeansOfType(FileParseQueryApplicationService.class)).hasSize(1);
        }
    }

    @Nested
    @SpringBootTest(
            classes = SaaSForgeApplication.class,
            webEnvironment = SpringBootTest.WebEnvironment.NONE,
            properties = {
                    "spring.autoconfigure.exclude=io.saasforge.scheduledtask.autoconfigure.ScheduledTaskSpringSchedulerAutoConfiguration",
                    "saasforge.redis.enabled=false",
                    "saasforge.messaging.enabled=false",
                    "saasforge.ocr.enabled=false",
                    "saasforge.ai.enabled=true",
                    "saasforge.ai.provider=" + AI_PROVIDER_CODE,
                    "saasforge.ai.protocol=openai-compatible",
                    "saasforge.ai.openai-compatible.base-url=" + AI_BASE_URL,
                    "saasforge.ai.openai-compatible.provider-id=" + HttpProviderAdoptionFixture.AI_ID,
                    "saasforge.ai.model-profiles.structured-default.model=test-model",
                    "saasforge.ai.model-profiles.structured-default.max-input-tokens=8000",
                    "saasforge.ai.model-profiles.structured-default.max-output-tokens=1000",
                    "saasforge.ocr.provider=custom-http",
                    "saasforge.ocr.custom-http.auth-mode=ANONYMOUS",
                    "saasforge.ocr.custom-http.base-url=" + OCR_BASE_URL
            }
    )
    @Import(SharedCapabilityTestConfiguration.class)
    @org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
    class OcrDisabled {
        @org.junit.jupiter.api.AfterAll
        static void closeBeforeDatabase(@Autowired org.springframework.context.ConfigurableApplicationContext context) {
            closeFixture(OcrDisabled.class, context);
        }

        @Autowired
        private ApplicationContext context;

        @Test
        void disablingOcrRemovesOnlyOcrFacadesAndLeavesFileAndAiStartupIntact() {
            assertFileCapabilities(context);
            assertAiCapabilities(context);
            assertThat(context.getBeansOfType(OcrApplicationService.class)).isEmpty();
            assertThat(context.getBeansOfType(SynchronousOcrRecognitionService.class)).isEmpty();
            assertThat(context.getBeansOfType(OcrAsyncJobHandler.class)).isEmpty();
            assertThat(context.getBeansOfType(DocumentOcrExtractProcessor.class)).isEmpty();
            assertThat(context.containsBean("documentLayoutExtractProcessor")).isFalse();
            assertThat(context.containsBean("ocrLayoutFileParseRegionDetector")).isFalse();
            assertThat(context.containsBean("fileParseRegionDetectorRegistry")).isTrue();
        }
    }

    @Nested
    @SpringBootTest(
            classes = SaaSForgeApplication.class,
            webEnvironment = SpringBootTest.WebEnvironment.NONE,
            properties = {
                    "spring.autoconfigure.exclude=io.saasforge.scheduledtask.autoconfigure.ScheduledTaskSpringSchedulerAutoConfiguration",
                    "saasforge.redis.enabled=false",
                    "saasforge.messaging.enabled=false",
                    "saasforge.ocr.enabled=true",
                    "saasforge.ai.enabled=false",
                    "saasforge.ai.provider=" + AI_PROVIDER_CODE,
                    "saasforge.ai.protocol=openai-compatible",
                    "saasforge.ai.openai-compatible.base-url=" + AI_BASE_URL,
                    "saasforge.ai.openai-compatible.provider-id=" + HttpProviderAdoptionFixture.AI_ID,
                    "saasforge.ai.model-profiles.structured-default.model=test-model",
                    "saasforge.ocr.provider=custom-http",
                    "saasforge.ocr.custom-http.auth-mode=ANONYMOUS",
                    "saasforge.ocr.custom-http.base-url=" + OCR_BASE_URL
            }
    )
    @Import(SharedCapabilityTestConfiguration.class)
    @org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
    class AiDisabled {
        @org.junit.jupiter.api.AfterAll
        static void closeBeforeDatabase(@Autowired org.springframework.context.ConfigurableApplicationContext context) {
            closeFixture(AiDisabled.class, context);
        }

        @Autowired
        private ApplicationContext context;

        @Test
        void disablingAiRemovesOnlyAiFacadesAndLeavesFileAndOcrStartupIntact() {
            assertFileCapabilities(context);
            assertOcrCapabilities(context);
            assertThat(context.getBeansOfType(AiExecutionService.class)).isEmpty();
            assertThat(context.getBeansOfType(SynchronousStructuredAiService.class)).isEmpty();
        }
    }

    @Nested
    @SpringBootTest(
            classes = SaaSForgeApplication.class,
            webEnvironment = SpringBootTest.WebEnvironment.NONE,
            properties = {
                    "spring.autoconfigure.exclude=io.saasforge.scheduledtask.autoconfigure.ScheduledTaskSpringSchedulerAutoConfiguration",
                    "saasforge.redis.enabled=false",
                    "saasforge.messaging.enabled=false",
                    "saasforge.ocr.enabled=false",
                    "saasforge.ai.enabled=false",
                    "saasforge.file-parsing.max-input-bytes=52428800",
                    "saasforge.file-parsing.max-pages=200"
            }
    )
    @Import(SharedCapabilityTestConfiguration.class)
    @org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
    class FileParsingEnabled {
        @org.junit.jupiter.api.AfterAll
        static void closeBeforeDatabase(@Autowired org.springframework.context.ConfigurableApplicationContext context) {
            closeFixture(FileParsingEnabled.class, context);
        }

        @Autowired
        private ApplicationContext context;

        @Test
        void enablingFileParsingRegistersRequestSubmissionCapability() {
            assertFileCapabilities(context);
            assertThat(context.getBeansOfType(
                    io.saasforge.fileparsing.adapter.concurrency.FileParseExecutionController.class
            )).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.asynctask.port.AsyncJobExecutionLane.class))
                    .containsKeys("fileParseExecutionController", "fileParseHeavyExecutionLane", "fileParseLightExecutionLane");
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.concurrency.FileParseExecutionLane.class)).hasSize(2);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.FileParseWorkloadGuard.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.FileParseResourceAdmission.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.operation.FileParseRecoveryReadiness.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.operation.FileParseRecoveryEligibility.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.FileParseDebugRepository.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.file.FileParseDebugFileMutationGuard.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.debug.FileParseDebugTargetService.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.debug.FileParseDebugSourceService.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.debug.FileParseDebugPlanFactory.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.debug.FileParseDebugRunService.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.query.FileParseDiagnosticQueryService.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.debug.FileParseDebugSourceSelectionQuery.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.debug.FileParseDebugRunExecutor.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.asynctask.FileParseDebugAsyncJobHandler.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.debug.FileParseRuleReplayService.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.debug.FileParseDebugCompareService.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.debug.FileParseDebugTechnicalFiles.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.debug.FileParseDebugCaseService.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.debug.FileParseDebugOutputService.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.debug.FileParseDebugReuseService.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.debug.FileParseDebugRetentionService.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.retention.FileParseDebugRunRetentionContributor.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.retention.FileParseDebugExpectedRetentionContributor.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.retention.FileParseDebugJobRetentionGuard.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.retention.FileParseDebugStagingRetentionContributor.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.file.FileParseDebugStagingHoldGuard.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.debug.FileParseDebugReferenceService.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.port.FileParseDebugRequesterResolver.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.scheduling.FileParseMediaIdentityAcceptance.class)).hasSize(1);
            assertThat(context.getBeansOfType(FileParseRequestSubmissionService.class)).hasSize(1);
            assertThat(context.getBeansOfType(FileParseBusinessSubmissionService.class)).hasSize(1);
            assertThat(context.getBeansOfType(FileParseBatchBusinessSubmissionService.class)).hasSize(1);
            assertThat(context.getBeansOfType(FileParseSubmissionBatchService.class)).hasSize(1);
            assertThat(context.getBeansOfType(FileParseCandidateCursorRepository.class)).hasSize(1);
            assertThat(context.getBeansOfType(FileParseSubmissionBatchRepository.class)).hasSize(1);
            assertThat(context.getBeansOfType(FileParsePayloadJsonCodec.class)).hasSize(1);
            var payloadJson = context.getBean(FileParsePayloadJsonCodec.class);
            assertThat(payloadJson).isInstanceOf(
                    io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec.class);
            var privatePayload = context.getBean(ObjectMapper.class).createObjectNode()
                    .put("privateField", "test-private-value");
            var storedPayload = payloadJson.encode(privatePayload);
            assertThat(storedPayload).contains("privateField", "test-private-value");
            assertThat(payloadJson.decode(storedPayload)).isEqualTo(privatePayload);
            assertThat(context.getBeansOfType(FileParseCandidateDigest.class)).hasSize(1);
            assertThat(context.getBeansOfType(FileParseProcessorRegistry.class)).hasSize(1);
            assertThat(context.getBean(FileParseProcessorRegistry.class)
                    .resolve("document.pdf-layout-extract", "1", FileParseExecutionTarget.IN_PROCESS))
                    .hasValueSatisfying(processor -> assertThat(processor.stageCode()).isEqualTo(FileParseStageCode.EXTRACT));
            assertThat(context.getBeansOfType(FileParsePipelineOrchestrator.class)).hasSize(1);
            assertThat(context.getBeansOfType(FileParseProfileManagementApplicationService.class)).hasSize(1);
            var transactions = context.getBean(io.saasforge.fileparsing.application.pipeline.FileParseStageTransactions.class);
            assertThat(org.springframework.aop.support.AopUtils.isAopProxy(transactions)).isTrue();
            assertThat(transactions.execute(() -> org.springframework.transaction.support.TransactionSynchronizationManager
                    .isActualTransactionActive())).isTrue();
            assertThat(context.getBeansOfType(FileParseAsyncJobHandler.class)).hasSize(1);
            assertThat(context.getBeansOfType(FileParseMetrics.class)).hasSize(1);
            assertThat(context.getBeansOfType(FileParseArtifactRetentionContributor.class)).hasSize(1);
        }
    }

    private static void closeFixture(Class<?> testClass,org.springframework.context.ConfigurableApplicationContext context) {
        assertThat(POSTGRES.isRunning()).isTrue();
        var pool = context.getBean(com.zaxxer.hikari.HikariDataSource.class);
        assertThat(pool.getJdbcUrl()).isEqualTo(POSTGRES.getJdbcUrl());
        new org.springframework.test.context.TestContextManager(testClass).getTestContext()
                .markApplicationContextDirty(org.springframework.test.annotation.DirtiesContext.HierarchyMode.EXHAUSTIVE);
        assertThat(context.isActive()).isFalse();
        assertThat(pool.isClosed()).isTrue();
    }

    @Nested
    @SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
            properties = {
                    "spring.autoconfigure.exclude=io.saasforge.scheduledtask.autoconfigure.ScheduledTaskSpringSchedulerAutoConfiguration",
                    "saasforge.redis.enabled=false", "saasforge.messaging.enabled=false", "saasforge.ai.enabled=false",
                    "saasforge.ocr.enabled=true", "saasforge.ocr.provider=volcengine",
                    "saasforge.ocr.volcengine.access-key-id=test-access-id",
                    "saasforge.ocr.volcengine.secret-access-key=test-secret-key"
            })
    @Import(SharedCapabilityTestConfiguration.class)
    @org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
    class VolcengineEnabled {
        @org.junit.jupiter.api.AfterAll
        static void closeBeforeDatabase(@Autowired org.springframework.context.ConfigurableApplicationContext context) {
            closeFixture(VolcengineEnabled.class, context);
        }

        @Autowired
        private ApplicationContext context;

        @Test
        void nativeVolcengineProviderWiresBothOcrEntryPointsAndFileParsing() {
            assertFileCapabilities(context);
            assertOcrCapabilities(context);
            assertThat(context.getBean(OcrProviderRegistry.class).require("volcengine")).isInstanceOf(VolcengineOcrProvider.class);
            assertThat(context.getBean(OcrProviderRegistry.class).select(null).providerCode()).isEqualTo("volcengine");
        }
    }

    @Nested
    @SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
            properties = {
                    "spring.autoconfigure.exclude=io.saasforge.scheduledtask.autoconfigure.ScheduledTaskSpringSchedulerAutoConfiguration",
                    "saasforge.redis.enabled=false", "saasforge.messaging.enabled=false", "saasforge.ai.enabled=false",
                    "saasforge.ocr.enabled=true", "saasforge.ocr.provider=volcengine",
                    "saasforge.ocr.volcengine.access-key-id=test-access-id",
                    "saasforge.ocr.volcengine.secret-access-key=test-secret-key",
                    "saasforge.ocr.aliyun.access-key-id=test-access-id",
                    "saasforge.ocr.aliyun.access-key-secret=test-secret-key"
            })
    @Import(SharedCapabilityTestConfiguration.class)
    @org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
    class MultipleNativeProvidersEnabled {
        @org.junit.jupiter.api.AfterAll
        static void closeBeforeDatabase(@Autowired org.springframework.context.ConfigurableApplicationContext context) {
            closeFixture(MultipleNativeProvidersEnabled.class, context);
        }

        @Autowired
        private ApplicationContext context;

        @Test
        void nativeVendorsCoexistWithAsyncSyncAndFileParsingEntryPoints() {
            assertFileCapabilities(context);
            assertOcrCapabilities(context);
            var providers = context.getBean(OcrProviderRegistry.class);
            assertThat(providers.providerCodes()).containsExactlyInAnyOrder("volcengine", "aliyun");
            assertThat(providers.require("volcengine")).isInstanceOf(VolcengineOcrProvider.class);
            assertThat(providers.require("aliyun")).isInstanceOf(AliyunOcrProvider.class);
            assertThat(providers.select(null).providerCode()).isEqualTo("volcengine");
            assertThat(providers.select("aliyun").providerCode()).isEqualTo("aliyun");
        }
    }

    private static void assertFileCapabilities(ApplicationContext context) {
        assertThat(context.getBeansOfType(FileApplicationService.class)).hasSize(1);
        assertThat(context.getBeansOfType(InternalProcessingBindingService.class)).hasSize(1);
        assertThat(context.getBeansOfType(InternalArtifactApplicationService.class)).hasSize(1);
    }

    private static void assertOcrCapabilities(ApplicationContext context) {
        assertThat(context.getBeansOfType(OcrApplicationService.class)).hasSize(1);
        assertThat(context.getBeansOfType(SynchronousOcrRecognitionService.class)).hasSize(1);
        assertThat(context.getBeansOfType(OcrAsyncJobHandler.class)).hasSize(1);
        assertThat(context.getBeansOfType(DocumentOcrExtractProcessor.class)).hasSize(1);
        assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.quality.FileParseStrategyProofVerifier.class)).hasSize(1);
        assertThat(context.getBeansOfType(io.saasforge.fileparsing.application.quality.FileParseQualityProofVerifier.class)).hasSize(1);
    }

    private static void assertAiCapabilities(ApplicationContext context) {
        assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugAiDependencies.class)).hasSize(1);
        assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugTextAiService.class)).hasSize(1);
        assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugOwnedAiService.class)).hasSize(1);
        assertThat(org.springframework.test.util.ReflectionTestUtils.getField(context.getBean(io.saasforge.fileparsing.application.debug.FileParseDebugCompareService.class),"ai"))
                .isSameAs(context.getBean(io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugOwnedAiService.class));
        assertThat(context.getBeansOfType(AiInvocationPayloadCodec.class)).hasSize(1);
        assertThat(context.getBeansOfType(AiInvocationRetentionPolicy.class)).hasSize(1);
        assertThat(context.getBeansOfType(AiInvocationLifecycleService.class)).hasSize(1);
        assertThat(context.getBeansOfType(AiModelProfileCapabilityResolver.class)).hasSize(1);
        assertThat(context.getBeansOfType(AiExecutionService.class)).hasSize(1);
        assertThat(context.getBeansOfType(GovernedModelTurnService.class)).hasSize(1);
        assertThat(context.getBeansOfType(SynchronousStructuredAiService.class)).hasSize(1);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class SharedCapabilityTestConfiguration {

        @Bean
        FlywayMigrationStrategy prepareProvider() {
            return flyway -> HttpProviderAdoptionFixture.migrate(flyway, Map.of(
                    "AI_ENABLED", "true", "AI_PROVIDER", AI_PROVIDER_CODE,
                    "AI_OPENAI_COMPATIBLE_BASE_URL", AI_BASE_URL,
                    "AI_OPENAI_COMPATIBLE_API_KEY", "synthetic-smoke-only"));
        }

        @Bean
        ObjectStoragePort objectStoragePort() {
            return new ObjectStoragePort() {
                @Override
                public PresignedUploadResponse createPresignedUpload(PresignedUploadRequest request) {
                    return new PresignedUploadResponse(
                            URI.create("https://storage.test/upload"),
                            "PUT",
                            Map.of(),
                            request.expiresAt()
                    );
                }

                @Override
                public void putObject(PutObjectRequest request) {
                    // The context smoke test only needs a storage port bean.
                }

                @Override
                public GetObjectResponse getObject(String objectKey) {
                    return new GetObjectResponse(objectKey, "application/octet-stream", 0L, null, new byte[0]);
                }

                @Override
                public ObjectMetadata getObjectMetadata(String objectKey) {
                    return new ObjectMetadata(objectKey, "application/octet-stream", 0L, null);
                }

                @Override
                public PresignedAccessResponse createPresignedAccess(PresignedAccessRequest request) {
                    return new PresignedAccessResponse(
                            URI.create("https://storage.test/download"),
                            "GET",
                            Map.of(),
                            Instant.now()
                    );
                }

                @Override
                public void deleteObject(String objectKey) {
                    // No-op test storage.
                }
            };
        }

        @Bean
        OcrRecognitionRepository ocrRecognitionRepository() {
            return mock(OcrRecognitionRepository.class);
        }

        @Bean
        AiModelProvider aiModelProvider(ObjectMapper objectMapper) {
            return new AiModelProvider() {
                @Override
                public String providerCode() {
                    return AI_PROVIDER_CODE;
                }

                @Override
                public Set<AiProviderCapability> capabilities() {
                    return Set.of(
                            AiProviderCapability.MULTI_MESSAGE,
                            AiProviderCapability.STRUCTURED_OUTPUT
                    );
                }

                @Override
                public AiModelResponse generate(io.saasforge.ai.port.AiModelRequest request) {
                    return new AiModelResponse("ai-request", objectMapper.createObjectNode(), 0, 0);
                }
            };
        }

        @Bean
        AiUseCaseRepository aiUseCaseRepository() {
            return mock(AiUseCaseRepository.class);
        }

        @Bean
        AiPromptTemplateRepository aiPromptTemplateRepository() {
            return mock(AiPromptTemplateRepository.class);
        }

        @Bean
        AiInvocationRepository aiInvocationRepository() {
            return mock(AiInvocationRepository.class);
        }
    }
}
