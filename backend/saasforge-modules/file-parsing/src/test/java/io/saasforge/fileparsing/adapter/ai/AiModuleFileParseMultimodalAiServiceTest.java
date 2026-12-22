package io.saasforge.fileparsing.adapter.ai;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.application.ExecuteGovernedModelTurnCommand;
import io.saasforge.ai.application.GovernedModelTurnResult;
import io.saasforge.ai.application.GovernedModelTurnService;
import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.ai.core.AiUseCase;
import io.saasforge.ai.port.AiContentPartType;
import io.saasforge.ai.port.AiMessageRole;
import io.saasforge.ai.port.AiOutputValidator;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiStopReason;
import io.saasforge.ai.port.AiToolChoiceMode;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.file.application.CreateInternalFileProcessingUrlCommand;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileProcessingUrl;
import io.saasforge.file.application.InternalFileContent;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.file.application.ReadInternalFileContentCommand;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.port.ExecuteFileParseMultimodalAiCommand;
import io.saasforge.fileparsing.port.FileParseAiBusinessContextResolver;
import io.saasforge.fileparsing.port.FileParseMultimodalAiResult;
import io.saasforge.fileparsing.port.FileParseWorkloadGuard;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiModuleFileParseMultimodalAiServiceTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Instant NOW = Instant.parse("2026-09-01T00:00:00Z");
    private static final String DIGEST = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @Test
    void unmarkedLegacyRequestCannotCreateANewInvocationEvenWhenItsOldOutcomeIsUnknown() {
        var requests=mock(io.saasforge.fileparsing.port.FileParseRequestRepository.class);
        var jobs=mock(io.saasforge.asynctask.port.AsyncJobRepository.class);
        var request=mock(io.saasforge.fileparsing.port.FileParseRequestSnapshot.class);
        when(requests.findSnapshotById(7L,10L,100L)).thenReturn(Optional.of(request)); when(request.asyncJobId()).thenReturn(200L);
        var payload=new io.saasforge.fileparsing.application.pipeline.FileParsePipelineJobPayload(100L,"profile",300L,1,"handler","file","digest","GENERIC","source").toMap();
        var old=io.saasforge.asynctask.core.AsyncJob.create(new io.saasforge.asynctask.core.SubmitAsyncJobCommand(7L,10L,
                io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService.JOB_TYPE,"GENERIC","source",payload,3,"old",
                io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED,0,java.time.Duration.ofMinutes(10)),200L,
                io.saasforge.asynctask.core.AsyncJobRequester.system(),null,NOW);
        when(jobs.findById(7L,10L,200L)).thenReturn(Optional.of(old));
        var acceptance=new io.saasforge.fileparsing.application.scheduling.FileParseMediaIdentityAcceptance(requests,jobs);
        var modelTurns=mock(GovernedModelTurnService.class); var files=mock(FileApplicationService.class);
        var useCases=mock(AiUseCaseRepository.class); var templates=mock(AiPromptTemplateRepository.class);
        var quotas=mock(io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls.class);
        var artifacts=mock(io.saasforge.fileparsing.port.FileParseArtifactRepository.class);
        var service=new AiModuleFileParseMultimodalAiService(useCases,templates,modelTurns,files,mock(AiOutputValidator.class),OBJECT_MAPPER,List.of(),new FileParsingProperties.Ai())
                .withResourceCalls(quotas,artifacts,acceptance);
        assertThatThrownBy(() -> service.execute(FileParseVerifiedAiMediaTest.source())).hasMessage("MEDIA_IDENTITY_RECONCILIATION_REQUIRED");
        org.mockito.Mockito.verifyNoInteractions(modelTurns,files,useCases,templates,quotas,artifacts);
        assertThat(old.payload()).doesNotContainKey("mediaIdentityContractVersion");
    }

    private static io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Selection debugSelection() {
        return new io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Selection(
                io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Side.CANDIDATE, "a".repeat(64));
    }

    @Test
    void debugMediaRequiresItsGenuineOwnerBeforeResolvingOrSigningSource() {
        var source = FileParseVerifiedAiMediaTest.source();
        var run = new io.saasforge.fileparsing.application.debug.FileParseDebugExecution(
                new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope(7L,10L),800L,801L,802L,0,1,"token", 1);
        var models = mock(GovernedModelTurnService.class);
        var files = mock(FileApplicationService.class);
        var service = new AiModuleFileParseMultimodalAiService(mock(AiUseCaseRepository.class),mock(AiPromptTemplateRepository.class),models,files,mock(AiOutputValidator.class),OBJECT_MAPPER);
        assertThatThrownBy(() -> service.executeDebug(source,run,debugSelection())).hasMessageContaining("DEBUG_RUN");
        org.mockito.Mockito.verifyNoInteractions(models,files);
    }

    @Test
    void actualSignedUrlRefreshKeepsTheGovernedResourceCallIdentity() {
        var source = FileParseVerifiedAiMediaTest.source();
        var command = new ExecuteFileParseMultimodalAiCommand(source.context(),source.tenantId(),source.sourceAppId(),source.requestId(),source.groupId(),
                "file-parse.generic-multimodal-v1",Map.of("locale","zh-HK","documentFamily","financial"),source.orderedArtifacts(),source.outputSchema(),source.idempotencyKey());
        var useCases=mock(AiUseCaseRepository.class); var templates=mock(AiPromptTemplateRepository.class);
        var modelTurns=mock(GovernedModelTurnService.class); var files=mock(FileApplicationService.class);
        var artifacts=mock(io.saasforge.fileparsing.port.FileParseArtifactRepository.class);
        when(useCases.findEffectiveEnabled(10L,7L,"file-parse.generic-multimodal-v1")).thenReturn(Optional.of(useCase()));
        when(templates.findEffectiveActive(10L,7L,"file-parse.generic-multimodal-v1",3)).thenReturn(Optional.of(template()));
        when(artifacts.findByRequestId(7L,10L,100L)).thenReturn(source.orderedArtifacts());
        when(files.describeInternalFile(any())).thenReturn(new io.saasforge.file.application.InternalFileDescriptor("page","page.png","image/png",10L,"a".repeat(64)));
        var sequence=new java.util.concurrent.atomic.AtomicInteger();
        when(files.createInternalProcessingUrl(any(CreateInternalFileProcessingUrlCommand.class),any(InternalFileExecutionContext.class)))
                .thenAnswer(invocation -> new InternalFileProcessingUrl(URI.create("https://files.test/page?sign="+sequence.incrementAndGet()),"page.png","image/png",NOW.plusSeconds(60)));
        when(modelTurns.executeWithVerifiedMedia(any(),any(),any(),any())).thenReturn(GovernedModelTurnResult.finalOutput(9001L,OBJECT_MAPPER.readTree("{\"answer\":\"ok\"}"),"one",1,1,AiStopReason.COMPLETED,false));
        var settings=new FileParsingProperties.Ai(); settings.setImageTransferMode(FileParsingProperties.ImageTransferMode.URL);
        var service=new AiModuleFileParseMultimodalAiService(useCases,templates,modelTurns,files,mock(AiOutputValidator.class),OBJECT_MAPPER,List.of(),settings)
                .withResourceCalls(mock(io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls.class),artifacts,mock(io.saasforge.fileparsing.application.scheduling.FileParseMediaIdentityAcceptance.class));
        service.execute(command); service.execute(command);
        var captured=ArgumentCaptor.forClass(ExecuteGovernedModelTurnCommand.class);
        verify(modelTurns,times(2)).executeWithVerifiedMedia(captured.capture(),any(),any(),any());
        assertThat(captured.getAllValues().get(0).idempotencyKey()).isEqualTo(captured.getAllValues().get(1).idempotencyKey());
        assertThat(captured.getAllValues().get(0).messages()).isNotEqualTo(captured.getAllValues().get(1).messages());
    }

    @Test
    void debugModelIdentityExcludesAttemptButSigningUsesActualExecutionOwner() {
        var source = FileParseVerifiedAiMediaTest.source();
        var command = new ExecuteFileParseMultimodalAiCommand(source.context(),source.tenantId(),source.sourceAppId(),source.requestId(),source.groupId(),
                "file-parse.generic-multimodal-v1",Map.of("locale","zh-HK","documentFamily","financial"),source.orderedArtifacts(),source.outputSchema(),source.idempotencyKey());
        var useCases=mock(AiUseCaseRepository.class); var templates=mock(AiPromptTemplateRepository.class);
        var modelTurns=mock(GovernedModelTurnService.class); var files=mock(FileApplicationService.class);
        var artifacts=mock(io.saasforge.fileparsing.port.FileParseArtifactRepository.class);
        when(useCases.findEffectiveEnabled(10L,7L,"file-parse.generic-multimodal-v1")).thenReturn(Optional.of(useCase()));
        when(templates.findEffectiveActive(10L,7L,"file-parse.generic-multimodal-v1",3)).thenReturn(Optional.of(template()));
        when(artifacts.findByRequestId(7L,10L,100L)).thenReturn(source.orderedArtifacts());
        when(files.describeInternalFile(any())).thenReturn(new io.saasforge.file.application.InternalFileDescriptor("page","page.png","image/png",10L,"a".repeat(64)));
        var sequence=new java.util.concurrent.atomic.AtomicInteger();
        when(files.createInternalProcessingUrl(any(CreateInternalFileProcessingUrlCommand.class),any(InternalFileExecutionContext.class)))
                .thenAnswer(invocation -> new InternalFileProcessingUrl(URI.create("https://files.test/page?sign="+sequence.incrementAndGet()),"page.png","image/png",NOW.plusSeconds(60)));
        when(modelTurns.executeWithVerifiedMedia(any(),any(),any(),any())).thenReturn(GovernedModelTurnResult.finalOutput(9001L,OBJECT_MAPPER.readTree("{\"answer\":\"ok\"}"),"one",1,1,AiStopReason.COMPLETED,false));
        var settings=new FileParsingProperties.Ai(); settings.setImageTransferMode(FileParsingProperties.ImageTransferMode.URL);
        var service=new AiModuleFileParseMultimodalAiService(useCases,templates,modelTurns,files,mock(AiOutputValidator.class),OBJECT_MAPPER,List.of(),settings)
                .withResourceCalls(mock(io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls.class),artifacts,mock(io.saasforge.fileparsing.application.scheduling.FileParseMediaIdentityAcceptance.class));
        var first = new io.saasforge.fileparsing.application.debug.FileParseDebugExecution(
                new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope(7L,10L),800L,801L,802L,0,1,"first", 1);
        var retry = new io.saasforge.fileparsing.application.debug.FileParseDebugExecution(first.scope(),800L,801L,802L,0,2,"retry", 1);
        var missingProofCommand = command;
        assertThatThrownBy(() -> service.executeDebug(missingProofCommand,first,debugSelection())).hasMessageContaining("AI_DEPENDENCIES");
        var fixture = new FileParseDebugAiDependenciesTest(); fixture.setup();
        var target = FileParseDebugAiDependenciesTest.target(io.saasforge.fileparsing.core.debug.FileParseDebugTarget.Kind.PUBLISHED);
        var proof = fixture.service.freeze(first.scope(),target,io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode.PARSE_COMPARE,List.of());
        var owners = mock(io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner.class);
        var plan = new io.saasforge.fileparsing.core.debug.FileParseDebugPlan(io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Side.CANDIDATE,
                100L,"a".repeat(64),List.of(101L),target,proof.evaluationDefinition(),proof.routes());
        when(owners.requireProvider(any(),any())).thenReturn(new io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner.AcceptedPlan(null,plan));
        service.withDebugDependencies(fixture.service,owners);
        command = new ExecuteFileParseMultimodalAiCommand(command.context(),command.tenantId(),command.sourceAppId(),command.requestId(),command.groupId(),
                "extract",command.contextVariables(),command.orderedArtifacts(),command.outputSchema(),command.idempotencyKey());
        service.executeDebug(command,first,debugSelection()); service.executeDebug(command,retry,debugSelection());
        var contexts = ArgumentCaptor.forClass(InternalFileExecutionContext.class);
        verify(files,times(2)).createInternalProcessingUrl(any(),contexts.capture());
        assertThat(contexts.getAllValues()).allSatisfy(context -> assertThat(context.executionReference()).isEqualTo(first.executionReference()));
        var captured=ArgumentCaptor.forClass(ExecuteGovernedModelTurnCommand.class);
        verify(modelTurns,times(2)).executeWithVerifiedMedia(captured.capture(),any(),any(),any());
        assertThat(captured.getAllValues().get(0).idempotencyKey()).isEqualTo(captured.getAllValues().get(1).idempotencyKey());
        assertThat(captured.getAllValues().get(0).bizType()).isEqualTo("FILE_PARSE_DEBUG_RUN");
        assertThat(captured.getAllValues().get(0).bizId()).isEqualTo("800");
        assertThat(captured.getAllValues().get(0).messages()).isNotEqualTo(captured.getAllValues().get(1).messages());
    }

    @Test
    void versionsModelTurnIdempotencyByEffectiveAiRequestConfiguration() throws Exception {
        AiUseCaseRepository useCases = mock(AiUseCaseRepository.class);
        AiPromptTemplateRepository templates = mock(AiPromptTemplateRepository.class);
        GovernedModelTurnService modelTurns = mock(GovernedModelTurnService.class);
        FileApplicationService files = mock(FileApplicationService.class);
        JsonNode outputSchema = OBJECT_MAPPER.readTree("{\"type\":\"object\",\"additionalProperties\":true}");
        JsonNode output = OBJECT_MAPPER.readTree("{\"documentType\":\"generic\"}");
        when(useCases.findEffectiveEnabled(11L, 7L, "file-parse.generic-multimodal-v1"))
                .thenReturn(Optional.of(useCase()));
        when(templates.findEffectiveActive(11L, 7L, "file-parse.generic-multimodal-v1", 3))
                .thenReturn(
                        Optional.of(template(6000, 0L)),
                        Optional.of(template(6000, 0L)),
                        Optional.of(template(12000, 1L))
                );
        when(files.readInternalContentBounded(any(), any(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(new InternalFileContent("page", "page.png", "image/png", 3L, null, new byte[]{1, 2, 3}));
        when(modelTurns.execute(any(ExecuteGovernedModelTurnCommand.class)))
                .thenReturn(GovernedModelTurnResult.finalOutput(
                        9001L, output, "provider-1", 120, 30, AiStopReason.COMPLETED, false
                ));
        FileParsingProperties.Ai settings = new FileParsingProperties.Ai();
        settings.setImageTransferMode(FileParsingProperties.ImageTransferMode.INLINE);
        AiModuleFileParseMultimodalAiService service = new AiModuleFileParseMultimodalAiService(
                useCases, templates, modelTurns, files, mock(AiOutputValidator.class), OBJECT_MAPPER,
                List.of(), settings
        );
        ExecuteFileParseMultimodalAiCommand command = new ExecuteFileParseMultimodalAiCommand(
                securityContext(), 7L, 11L, 301L, 401L,
                "file-parse.generic-multimodal-v1",
                Map.of("locale", "zh-HK", "documentFamily", "financial"),
                List.of(pageArtifact(201L, "PAGE-201")),
                outputSchema,
                "file-parse-multimodal-ai:stable-business-input"
        );

        service.execute(command);
        service.execute(command);
        service.execute(command);

        ArgumentCaptor<ExecuteGovernedModelTurnCommand> commandCaptor =
                ArgumentCaptor.forClass(ExecuteGovernedModelTurnCommand.class);
        verify(modelTurns, times(3)).execute(commandCaptor.capture());
        List<String> idempotencyKeys = commandCaptor.getAllValues().stream()
                .map(ExecuteGovernedModelTurnCommand::idempotencyKey)
                .toList();
        assertThat(idempotencyKeys.get(0)).startsWith("file-parse-ai:v2:").hasSizeLessThanOrEqualTo(256);
        assertThat(idempotencyKeys.get(1)).startsWith("file-parse-ai:v2:").hasSizeLessThanOrEqualTo(256);
        assertThat(idempotencyKeys.get(2)).startsWith("file-parse-ai:v2:").hasSizeLessThanOrEqualTo(256);
        assertThat(idempotencyKeys.get(0)).isEqualTo(idempotencyKeys.get(1));
        assertThat(idempotencyKeys.get(1)).isNotEqualTo(idempotencyKeys.get(2));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(FileParsingProperties.ImageTransferMode.class)
    void resolvesUseCaseAndPromptTemplateThenInvokesGovernedModelTurnWithoutTools(FileParsingProperties.ImageTransferMode mode) throws Exception {
        AiUseCaseRepository useCases = mock(AiUseCaseRepository.class);
        AiPromptTemplateRepository templates = mock(AiPromptTemplateRepository.class);
        GovernedModelTurnService modelTurns = mock(GovernedModelTurnService.class);
        FileApplicationService files = mock(FileApplicationService.class);
        AiOutputValidator validator = mock(AiOutputValidator.class);
        JsonNode outputSchema = OBJECT_MAPPER.readTree("{\"type\":\"object\",\"additionalProperties\":true}");
        JsonNode output = OBJECT_MAPPER.readTree("{\"documentType\":\"generic\"}");
        when(useCases.findEffectiveEnabled(11L, 7L, "file-parse.generic-multimodal-v1"))
                .thenReturn(Optional.of(useCase()));
        when(templates.findEffectiveActive(11L, 7L, "file-parse.generic-multimodal-v1", 3))
                .thenReturn(Optional.of(template()));
        when(files.createInternalProcessingUrl(
                any(CreateInternalFileProcessingUrlCommand.class),
                any(InternalFileExecutionContext.class)
        ))
                .thenAnswer(invocation -> {
                    CreateInternalFileProcessingUrlCommand command = invocation.getArgument(0);
                    return new InternalFileProcessingUrl(
                            URI.create("https://storage.example.test/" + command.fileCode() + "?sign=ok"),
                            "page.png",
                            "image/png",
                            NOW.plusSeconds(300)
                    );
                });
        when(files.readInternalContent(any(ReadInternalFileContentCommand.class), any()))
                .thenThrow(new AssertionError("multimodal file parsing must pass processing URLs to AI"));
        when(modelTurns.execute(any(ExecuteGovernedModelTurnCommand.class)))
                .thenReturn(GovernedModelTurnResult.finalOutput(
                        9001L,
                        output,
                        "provider-1",
                        120,
                        30,
                        AiStopReason.COMPLETED,
                        false
                ));
        when(files.readInternalContentBounded(any(), any(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(new InternalFileContent("page", "page.png", "image/png", 3L, null, new byte[]{1, 2, 3}));
        FileParsingProperties.Ai settings = new FileParsingProperties.Ai();
        settings.setImageTransferMode(mode);
        RecordingWorkloadGuard workloadGuard = new RecordingWorkloadGuard();
        AiModuleFileParseMultimodalAiService service = new AiModuleFileParseMultimodalAiService(
                useCases,
                templates,
                modelTurns,
                files,
                validator,
                OBJECT_MAPPER,
                List.of(new FileParseAiBusinessContextResolver() {
                    @Override
                    public Map<String, Object> resolve(Long tenantId, Long appId, Long requestId) {
                        throw new AssertionError("AI service must pass the executing use case to business context resolvers");
                    }

                    @Override
                    public Map<String, Object> resolve(
                            Long tenantId, Long appId, Long requestId, String aiUseCaseCode
                    ) {
                        assertThat(tenantId).isEqualTo(7L);
                        assertThat(appId).isEqualTo(11L);
                        assertThat(requestId).isEqualTo(301L);
                        assertThat(aiUseCaseCode).isEqualTo("file-parse.generic-multimodal-v1");
                        return Map.of("referenceName", "Verified Company");
                    }
                }),
                settings,
                workloadGuard
        );

        FileParseMultimodalAiResult result = service.execute(new ExecuteFileParseMultimodalAiCommand(
                securityContext(),
                7L,
                11L,
                301L,
                401L,
                "file-parse.generic-multimodal-v1",
                Map.of("locale", "zh-HK", "documentFamily", "financial"),
                List.of(pageArtifact(201L, "PAGE-201"), pageArtifact(202L, "PAGE-202")),
                outputSchema,
                "file-parse-multimodal-ai:idem"
        ));

        assertThat(result.invocationId()).isEqualTo(9001L);
        assertThat(result.providerRequestId()).isEqualTo("provider-1");
        assertThat(result.output()).isEqualTo(output);
        assertThat(result.safeMetrics())
                .containsEntry("promptTokens", 120)
                .containsEntry("completionTokens", 30)
                .doesNotContainKeys("signedUrl", "token", "secret");
        assertThat(result.rawResponsePayload().toString()).doesNotContain("https://signed.internal");
        assertThat(workloadGuard.aiCalls).hasValue(1);
        assertThat(workloadGuard.lastTenantId).isEqualTo(7L);

        ArgumentCaptor<ExecuteGovernedModelTurnCommand> modelCommandCaptor =
                ArgumentCaptor.forClass(ExecuteGovernedModelTurnCommand.class);
        verify(modelTurns).execute(modelCommandCaptor.capture());
        ExecuteGovernedModelTurnCommand modelCommand = modelCommandCaptor.getValue();
        assertThat(modelCommand.modelProfileCode()).isEqualTo("vision-profile");
        assertThat(modelCommand.toolChoiceMode()).isEqualTo(AiToolChoiceMode.NONE);
        assertThat(modelCommand.tools()).isEmpty();
        assertThat(modelCommand.responseJsonSchema()).isEqualTo(outputSchema);
        assertThat(modelCommand.messages()).hasSize(2);
        assertThat(modelCommand.messages().get(0).role()).isEqualTo(AiMessageRole.SYSTEM);
        assertThat(modelCommand.messages().get(0).textContent()).isEqualTo("system zh-HK");
        assertThat(modelCommand.messages().get(1).role()).isEqualTo(AiMessageRole.USER);
        assertThat(modelCommand.messages().get(1).contentParts().get(1).text()).contains("Verified Company", "reference data");
        assertThat(modelCommand.messages().get(1).contentParts().get(0).text()).isEqualTo("extract financial");
        assertThat(modelCommand.messages().get(1).contentParts())
                .filteredOn(part -> part.type() == AiContentPartType.IMAGE_URL)
                .hasSize(2);
        assertThat(modelCommand.messages().get(1).contentParts())
                .filteredOn(part -> part.type() == AiContentPartType.IMAGE_URL)
                .extracting(part -> part.url().toString())
                .containsExactly(
                        mode == FileParsingProperties.ImageTransferMode.URL ? "https://storage.example.test/PAGE-201?sign=ok" : "data:image/png;base64,AQID",
                        mode == FileParsingProperties.ImageTransferMode.URL ? "https://storage.example.test/PAGE-202?sign=ok" : "data:image/png;base64,AQID"
                );
        assertThat(modelCommand.idempotencyKey())
                .startsWith("file-parse-ai:v2:")
                .hasSizeLessThanOrEqualTo(256);
        assertThat(modelCommand.requestTimeout()).isEqualTo(java.time.Duration.ofMinutes(3));

        if (mode == FileParsingProperties.ImageTransferMode.URL) {
            ArgumentCaptor<CreateInternalFileProcessingUrlCommand> fileCommandCaptor =
                    ArgumentCaptor.forClass(CreateInternalFileProcessingUrlCommand.class);
            ArgumentCaptor<InternalFileExecutionContext> executionContextCaptor =
                    ArgumentCaptor.forClass(InternalFileExecutionContext.class);
            verify(files, org.mockito.Mockito.times(2)).createInternalProcessingUrl(
                    fileCommandCaptor.capture(),
                    executionContextCaptor.capture()
            );
            verify(files, org.mockito.Mockito.never()).readInternalContent(
                    any(ReadInternalFileContentCommand.class), any());
            assertThat(fileCommandCaptor.getAllValues())
                    .extracting(CreateInternalFileProcessingUrlCommand::fileCode)
                    .containsExactly("PAGE-201", "PAGE-202");
            assertThat(fileCommandCaptor.getAllValues()).allSatisfy(command -> {
                assertThat(command.purpose()).isEqualTo("file-parse-multimodal-ai");
                assertThat(command.expectedBinding().bizType()).isEqualTo("FILE_PARSE_REQUEST");
                assertThat(command.expectedBinding().bizId()).isEqualTo("301");
                assertThat(command.expectedBinding().bizRole()).isEqualTo(FileParseArtifactRole.PREPROCESS_PAGE.name());
            });
            assertThat(executionContextCaptor.getAllValues()).allSatisfy(executionContext -> {
                assertThat(executionContext.appContext()).isEqualTo(securityContext().appContext());
                assertThat(executionContext.executionReference())
                        .isEqualTo("FILE_PARSE_REQUEST:301:file-parse-multimodal-ai");
            });
        } else {
            verify(files, org.mockito.Mockito.never()).createInternalProcessingUrl(
                    any(CreateInternalFileProcessingUrlCommand.class),
                    any(InternalFileExecutionContext.class)
            );
            verify(files, org.mockito.Mockito.times(2)).readInternalContentBounded(any(),
                    org.mockito.ArgumentMatchers.eq(securityContext()), org.mockito.ArgumentMatchers.anyInt());
        }
        verify(validator).validate(
                org.mockito.ArgumentMatchers.argThat(node -> node.path("locale").asText().equals("zh-HK")),
                org.mockito.ArgumentMatchers.contains("\"locale\"")
        );
    }

    @Test
    void normalizesDeclaredAliasesBeforeSchemaValidationAndPreservesRawResponse() throws Exception {
        var useCases = mock(AiUseCaseRepository.class);
        var templates = mock(AiPromptTemplateRepository.class);
        var modelTurns = mock(GovernedModelTurnService.class);
        when(useCases.findEffectiveEnabled(11L, 7L, "file-parse.generic-multimodal-v1")).thenReturn(Optional.of(useCase()));
        when(templates.findEffectiveActive(11L, 7L, "file-parse.generic-multimodal-v1", 3)).thenReturn(Optional.of(template()));
        var raw = OBJECT_MAPPER.readTree("{\"documents\":[{\"direction\":\" 收入 \"},{\"direction\":\"支出\"},{\"direction\":\" INCOME \"},{\"direction\":\"EXPENSE\"}],\"label\":\" 收入 \"}");
        when(modelTurns.execute(any())).thenAnswer(invocation -> {
            var codec = new io.saasforge.ai.application.AiPlannerEnvelopeCodec(OBJECT_MAPPER,
                    new io.saasforge.ai.adapter.schema.NetworkntAiOutputValidator(OBJECT_MAPPER));
            var envelope = OBJECT_MAPPER.createObjectNode().put("outcome", "FINAL");
            envelope.set("assistant", raw);
            return codec.decodeProviderOutput(invocation.getArgument(0), 9001L,
                    new io.saasforge.ai.port.AiModelResponse("provider-1", envelope, 120, 30), false);
        });
        var schema = OBJECT_MAPPER.readTree("""
                {"type":"object","properties":{"documents":{"type":"array","items":{"type":"object",
                 "properties":{"direction":{"type":"string","enum":["income","expense"],
                 "x-file-parse-value-aliases":{"收入":"income","支出":"expense"}}}}}}}
                """);
        var files = mock(FileApplicationService.class);
        when(files.createInternalProcessingUrl(
                any(CreateInternalFileProcessingUrlCommand.class),
                any(InternalFileExecutionContext.class)
        )).thenReturn(new InternalFileProcessingUrl(
                URI.create("https://storage.example.test/page"), "page.png", "image/png", NOW.plusSeconds(300)));
        var service = new AiModuleFileParseMultimodalAiService(useCases, templates, modelTurns,
                files, new io.saasforge.ai.adapter.schema.NetworkntAiOutputValidator(OBJECT_MAPPER), OBJECT_MAPPER);
        var command = new ExecuteFileParseMultimodalAiCommand(securityContext(), 7L, 11L, 301L, 401L,
                "file-parse.generic-multimodal-v1", Map.of("locale", "zh-HK", "documentFamily", "financial"),
                List.of(pageArtifact(201L, "PAGE-201")), schema, "test-aliases");
        var result = service.execute(command);
        assertThat(result.output().path("documents")).extracting(node -> node.path("direction").asText())
                .containsExactly("income", "expense", "income", "expense");
        assertThat(result.output().path("label").asText()).isEqualTo(" 收入 ");
        assertThat(result.rawResponsePayload().path("output")).isEqualTo(raw);
        assertThat(raw.at("/documents/0/direction").asText()).isEqualTo(" 收入 ");
        ((tools.jackson.databind.node.ObjectNode) raw.at("/documents/0")).put("direction", "refund");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.execute(command))
                .isInstanceOf(io.saasforge.ai.application.AiPlannerEnvelopeCodec.ValidationFailure.class)
                .hasFieldOrPropertyWithValue("safeErrorCode", "AI_FINAL_OUTPUT_SCHEMA_INVALID");
        Instant retryAt = NOW.plusSeconds(30);
        org.mockito.Mockito.doReturn(GovernedModelTurnResult.failed(9001L, "AI_FINAL_OUTPUT_SCHEMA_INVALID", true, false,
                List.of(new io.saasforge.ai.application.AiOutputValidationIssue(
                        "/properties/documents/items/properties/direction/enum", "enum")), retryAt))
                .when(modelTurns).execute(any());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.execute(command))
                .isInstanceOfSatisfying(io.saasforge.fileparsing.core.stage.FileParseOutputValidationException.class, failure -> {
                    assertThat(failure.getMessage()).isEqualTo("AI_FINAL_OUTPUT_SCHEMA_INVALID");
                    assertThat(failure.retryable()).isTrue();
                    assertThat(failure.retryAt()).isEqualTo(retryAt);
                    assertThat(failure.validationIssues()).containsExactly(Map.of(
                            "schemaPath", "/properties/documents/items/properties/direction/enum", "keyword", "enum"));
                });
    }

    @Test
    void preservesRetryabilityOfGovernedModelFailure() throws Exception {
        var useCases = mock(AiUseCaseRepository.class);
        var templates = mock(AiPromptTemplateRepository.class);
        var modelTurns = mock(GovernedModelTurnService.class);
        when(useCases.findEffectiveEnabled(11L, 7L, "file-parse.generic-multimodal-v1"))
                .thenReturn(Optional.of(useCase()));
        when(templates.findEffectiveActive(11L, 7L, "file-parse.generic-multimodal-v1", 3))
                .thenReturn(Optional.of(template()));
        Instant retryAt = NOW.plusSeconds(30);
        when(modelTurns.execute(any())).thenReturn(
                GovernedModelTurnResult.failed(9001L, "AI_PROVIDER_TIMEOUT", true, false, retryAt));
        var files = mock(FileApplicationService.class);
        when(files.createInternalProcessingUrl(
                any(CreateInternalFileProcessingUrlCommand.class),
                any(InternalFileExecutionContext.class)
        )).thenReturn(new InternalFileProcessingUrl(
                URI.create("https://storage.example.test/page"), "page.png", "image/png", NOW.plusSeconds(300)));
        var service = new AiModuleFileParseMultimodalAiService(
                useCases, templates, modelTurns, files, mock(AiOutputValidator.class), OBJECT_MAPPER);

        var command = new ExecuteFileParseMultimodalAiCommand(
                securityContext(), 7L, 11L, 301L, 401L,
                "file-parse.generic-multimodal-v1",
                Map.of("locale", "zh-HK", "documentFamily", "financial"),
                List.of(pageArtifact(201L, "PAGE-201")),
                OBJECT_MAPPER.readTree("{\"type\":\"object\",\"additionalProperties\":true}"),
                "test-provider-timeout"
        );

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.execute(command))
                .isInstanceOfSatisfying(FileParseStageExecutionException.class, failure -> {
                    assertThat(failure).hasMessage("AI_PROVIDER_TIMEOUT");
                    assertThat(failure.retryable()).isTrue();
                    assertThat(failure.retryAt()).isEqualTo(retryAt);
                });
    }

    private static AiUseCase useCase() {
        return new AiUseCase(io.saasforge.common.id.MybatisPlusIdGenerator.nextId(), 11L,
                7L,
                "file-parse.generic-multimodal-v1",
                AiExecutionMode.SYNC,
                false,
                null,
                "vision-profile",
                3,
                true,
                1L,
                1L,
                NOW,
                NOW,
                0L);
    }

    private static AiPromptTemplate template() {
        return template(2000, 0L);
    }

    private static AiPromptTemplate template(int maxOutputTokens, long versionNo) {
        return new AiPromptTemplate(io.saasforge.common.id.MybatisPlusIdGenerator.nextId(),
                11L,
                7L,
                "file-parse.generic-multimodal-v1",
                3,
                "system {{ locale }}",
                "extract {{ documentFamily }}",
                """
                        {
                          "type": "object",
                          "required": ["locale", "documentFamily"],
                          "properties": {
                            "locale": {"type": "string"},
                            "documentFamily": {"type": "string"}
                          },
                          "additionalProperties": false
                        }
                        """,
                "{\"type\":\"object\",\"additionalProperties\":true}",
                new BigDecimal("0.1"),
                maxOutputTokens,
                AiPromptTemplate.Status.ACTIVE,
                1L,
                1L,
                NOW,
                NOW.plusSeconds(versionNo),
                versionNo
        );
    }

    private static FileParseArtifact pageArtifact(Long artifactId, String fileCode) {
        return new FileParseArtifact(
                artifactId,
                7L,
                11L,
                301L,
                1001L,
                6001L,
                FileParseArtifactRole.PREPROCESS_PAGE,
                fileCode,
                "image/png",
                100L,
                DIGEST,
                0,
                "1",
                1200,
                1600,
                true,
                true,
                Map.of(),
                "SYSTEM",
                null,
                "stage:preprocess",
                NOW
        );
    }

    private static SecurityContext securityContext() {
        return new SecurityContext(
                new TenantContext(7L, "tenant-7", "TCSP", "Tenant", 0L),
                new AppContext(11L, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 100L, "file parse ai executor", "INTERNAL"),
                Set.of("OPS"),
                Set.of("ai:use-case:invoke-sensitive"),
                List.of(),
                "trace-file-parse-ai"
        );
    }

    private static final class RecordingWorkloadGuard implements FileParseWorkloadGuard {

        private final AtomicInteger aiCalls = new AtomicInteger();
        private Long lastTenantId;

        @Override
        public <T> T withAiPermit(Long tenantId, Supplier<T> operation) {
            lastTenantId = tenantId;
            aiCalls.incrementAndGet();
            return operation.get();
        }

        @Override
        public PdfRenderPermit acquirePdfRenderPermit() {
            return () -> { };
        }
    }
}
