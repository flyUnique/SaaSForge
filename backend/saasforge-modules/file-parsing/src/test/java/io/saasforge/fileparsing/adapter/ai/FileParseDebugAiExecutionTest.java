package io.saasforge.fileparsing.adapter.ai;

import io.saasforge.ai.adapter.payload.JsonAiInvocationPayloadCodec;
import io.saasforge.ai.application.AiInvocationLifecycleService;
import io.saasforge.ai.application.AiPlannerEnvelopeCodec;
import io.saasforge.ai.application.GovernedModelTurnResult;
import io.saasforge.ai.application.GovernedModelTurnService;
import io.saasforge.ai.core.AiInvocation;
import io.saasforge.ai.core.AiInvocationStatus;
import io.saasforge.ai.core.AiInvocationType;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.ai.port.AiInvocationDebugRepository;
import io.saasforge.ai.port.AiInvocationRepository;
import io.saasforge.ai.port.AiInvocationRetentionPolicy;
import io.saasforge.ai.port.AiInvocationSearchCriteria;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.ai.port.AiResolvedModelProfile;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileDescriptor;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.file.application.InternalFileProcessingUrl;
import io.saasforge.fileparsing.application.debug.FileParseDebugExecution;
import io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner;
import io.saasforge.fileparsing.application.scheduling.FileParseMediaIdentityAcceptance;
import io.saasforge.fileparsing.application.scheduling.FileParseHttpProviderAttempt;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.core.debug.FileParseDebugAiDependencies;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.port.ExecuteFileParseMultimodalAiCommand;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import static io.saasforge.fileparsing.adapter.ai.FileParseDebugAiDependenciesTest.JSON;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Real fileparse adapter -> verified media -> governed model lifecycle -> controlled provider. */
class FileParseDebugAiExecutionTest {
    final FileParseDebugAiDependenciesTest metadata=new FileParseDebugAiDependenciesTest();
    final Rows rows=new Rows();
    final List<AiModelRequest> sent=new ArrayList<>();
    final AtomicInteger quota=new AtomicInteger();
    final AtomicInteger signatures=new AtomicInteger();
    final FileParseDebugExecutionOwner owners=mock(FileParseDebugExecutionOwner.class);
    final FileParseResourceCalls resources=mock(FileParseResourceCalls.class);
    final FileParseHttpProviderAttempt attempt=mock(FileParseHttpProviderAttempt.class);
    final FileParseDebugExecution execution=new FileParseDebugExecution(FileParseDebugAiDependenciesTest.SCOPE,800L,801L,802L,0,1,"lease", 1);
    FileParseDebugPlan plan;
    FileParseDebugAiDependencies proof;
    AiModuleFileParseMultimodalAiService service;
    GovernedModelTurnService turnService;
    ExecuteFileParseMultimodalAiCommand command;
    Runnable afterQuota=() -> { };
    String resolvedModel="model-a";
    @BeforeEach void setup() {
        metadata.setup(); metadata.settings.setImageTransferMode(io.saasforge.fileparsing.config.FileParsingProperties.ImageTransferMode.URL);
        var target=FileParseDebugAiDependenciesTest.target(FileParseDebugTarget.Kind.PUBLISHED);
        proof=metadata.service.freeze(execution.scope(),target,Mode.PARSE_COMPARE,List.of());
        var source=FileParseVerifiedAiMediaTest.source();
        command=new ExecuteFileParseMultimodalAiCommand(source.context(),source.tenantId(),source.sourceAppId(),source.requestId(),source.groupId(),
                "extract",Map.of("locale","zh"),source.orderedArtifacts(),source.outputSchema(),source.idempotencyKey());
        plan=new FileParseDebugPlan(FileParseDebugPlan.Side.CANDIDATE,command.requestId(),"a".repeat(64),
                command.orderedArtifacts().stream().map(value -> value.artifactId()).toList(),target,proof.evaluationDefinition(),proof.routes());
        var run=mock(io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Run.class);
        when(run.requestedBy()).thenAnswer(call -> command.context().actor().actorId());
        when(owners.requireProvider(any(),any())).thenAnswer(call -> new FileParseDebugExecutionOwner.AcceptedPlan(run,plan));
        var files=mock(FileApplicationService.class); var artifacts=mock(FileParseArtifactRepository.class);
        when(artifacts.findByRequestId(7L,10L,100L)).thenReturn(command.orderedArtifacts());
        when(files.describeInternalFile(any())).thenReturn(new InternalFileDescriptor("page","page.png","image/png",10L,"a".repeat(64)));
        when(files.createInternalProcessingUrl(any(),any(InternalFileExecutionContext.class))).thenAnswer(call ->
                new InternalFileProcessingUrl(URI.create("https://files.test/page?sign="+signatures.incrementAndGet()),"page.png","image/png",Instant.now().plusSeconds(60)));
        var provider=new AiModelProvider() {
            public String providerCode() { return "gateway"; }
            public Set<AiProviderCapability> capabilities() { return Set.of(AiProviderCapability.STRUCTURED_OUTPUT); }
            public AiModelResponse generate(AiModelRequest request) { sent.add(request); return new AiModelResponse("one",JSON.readTree("{\"answer\":\"ok\"}"),1,1); }
        };
        var lifecycle=new AiInvocationLifecycleService(rows,new JsonAiInvocationPayloadCodec(JSON),new AiInvocationRetentionPolicy(Duration.ofDays(30)),
                Clock.fixed(Instant.parse("2026-10-28T00:00:00Z"),ZoneOffset.UTC),mock(AiInvocationDebugRepository.class),null);
        turnService=new GovernedModelTurnService((app,code) -> {
            var frozen=proof.require("extract").binding().profile();
            return new AiResolvedModelProfile(new AiModelProfile(frozen.code(),frozen.providerCode(),resolvedModel,frozen.maxInputTokens(),frozen.maxOutputTokens(),frozen.inputModalities(),frozen.imageInputTokenReserve(),frozen.audioInputTokenReserve()),provider,provider.capabilities());
        },lifecycle,new AiPlannerEnvelopeCodec(JSON,(v,s) -> { }),JSON,Duration.ofSeconds(30));
        when(resources.executeDebugAiOwned(any(),any(),any(),any(),any(),any(),any(),any(),any())).thenAnswer(call -> {
            quota.incrementAndGet();
            afterQuota.run();
            Function<FileParseHttpProviderAttempt, GovernedModelTurnResult> operation = call.getArgument(7);
            return operation.apply(attempt);
        });
        service=new AiModuleFileParseMultimodalAiService(metadata.useCases,metadata.templates,turnService,files,(v,s) -> { },JSON,List.of(),metadata.settings)
                .withResourceCalls(resources,artifacts,mock(FileParseMediaIdentityAcceptance.class)).withDebugDependencies(metadata.service,owners);
    }
    @Test void frozenMessagesReachProviderAfterPublicationChangesAndSuccessAndUnknownNeverResend() {
        when(metadata.useCases.findEffectiveEnabled(10L,7L,"extract")).thenReturn(Optional.of(FileParseDebugAiDependenciesTest.useCase(2,true)));
        when(metadata.templates.findExactById(10L,null,"extract",101L)).thenReturn(Optional.of(FileParseDebugAiDependenciesTest.template(1,AiPromptTemplate.Status.RETIRED,"old prompt")));
        var first=service.executeDebug(command,execution,plan.selection());
        assertThat(sent).hasSize(1);
        assertThat(sent.getFirst().messages().getFirst().contentParts().getFirst().text()).isEqualTo("old prompt");
        assertThat(sent.getFirst().messages().get(1).contentParts().getFirst().text()).isEqualTo("read zh");
        assertThat(sent.getFirst().modelName()).isEqualTo("model-a");
        assertThat(sent.getFirst().maxOutputTokens()).isEqualTo(100);
        assertThat(sent.getFirst().temperature()).isZero();
        assertThat(service.executeDebug(command,execution,plan.selection()).idempotent()).isTrue();
        assertThat(quota).hasValue(1); assertThat(sent).hasSize(1);
        var saved=rows.values.get(first.invocationId());
        assertThat(saved.requestPayload().payload()).contains("urn:ai-media:").doesNotContain("sign=");
        rows.values.put(saved.id(),saved.failed("AI_STREAM_OUTCOME_UNKNOWN","{}",Instant.now()));
        assertThatThrownBy(() -> service.executeDebug(command,execution,plan.selection())).hasMessage("AI_STREAM_OUTCOME_UNKNOWN");
        assertThat(quota).hasValue(1); assertThat(sent).hasSize(1); assertThat(rows.values).hasSize(1);
    }
    @Test void actualConsumerSettingsMustMatchFrozenGenerationPolicy() {
        metadata.settings.setRequestTimeout(Duration.ofSeconds(42));
        proof=metadata.service.freeze(execution.scope(),plan.target(),Mode.PARSE_COMPARE,List.of());
        plan=new FileParseDebugPlan(plan.side(),plan.sourceRequestId(),plan.sourceDigest(),plan.artifactIds(),plan.target(),proof.evaluationDefinition(),proof.routes());
        assertThatThrownBy(() -> service.executeDebug(command,execution,plan.selection())).hasMessageContaining("AI_DEPENDENCIES");
        assertThat(quota).hasValue(0); assertThat(signatures).hasValue(0); assertThat(sent).isEmpty();
    }
    @Test void inlineLimitsAreFrozenEvenWhenProviderRouteIsUnchanged() {
        metadata.settings.setMaximumInlineImageBytes(1024);
        assertThatThrownBy(() -> service.executeDebug(command,execution,plan.selection())).hasMessageContaining("AI_DEPENDENCIES");
        assertThat(quota).hasValue(0); assertThat(signatures).hasValue(0); assertThat(sent).isEmpty();
    }
    @Test void changedActualFinalResolverIsRejectedBeforeQuotaOrClaim() {
        resolvedModel="model-b";
        assertThatThrownBy(() -> service.executeDebug(command,execution,plan.selection())).hasMessageContaining("AI_DEPENDENCIES");
        assertThat(quota).hasValue(0); assertThat(rows.values).isEmpty(); assertThat(sent).isEmpty();
    }
    @Test void dependencyRevokedInsideResourceAdmissionIsRejectedBeforeClaimAndProvider() {
        afterQuota=() -> when(metadata.useCases.findEffectiveEnabled(10L,7L,"extract")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.executeDebug(command,execution,plan.selection())).hasMessageContaining("AI_DEPENDENCIES");
        assertThat(rows.values).isEmpty(); assertThat(sent).isEmpty();
    }
    @Test void missingOrRuleReplayProofCannotDispatch() {
        plan=new FileParseDebugPlan(plan.side(),plan.sourceRequestId(),plan.sourceDigest(),plan.artifactIds(),plan.target(),JSON.createObjectNode(),plan.routes());
        assertThatThrownBy(() -> service.executeDebug(command,execution,plan.selection())).hasMessageContaining("AI_DEPENDENCIES");
        assertThat(sent).isEmpty(); assertThat(signatures).hasValue(0);
        var replay=metadata.service.freeze(execution.scope(),plan.target(),Mode.RULE_REPLAY,List.of());
        plan=new FileParseDebugPlan(plan.side(),plan.sourceRequestId(),plan.sourceDigest(),plan.artifactIds(),plan.target(),replay.evaluationDefinition(),List.of());
        assertThatThrownBy(() -> service.executeDebug(command,execution,plan.selection())).hasMessageContaining("AI_DEPENDENCIES");
        assertThat(sent).isEmpty(); assertThat(quota).hasValue(0);
    }
    @Test void structuredTextUsesFrozenTemplateAndRealTextSourceWithZeroImagesAndReusesSuccess() {
        var definition=plan.target().definition().withStage(0,new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition(
                io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,"structured-text.ai-extract","1","default",100,false,Map.of()));
        var target=new FileParseDebugTarget(FileParseDebugTarget.Kind.PUBLISHED,30L,31L,0,null,plan.target().originalContentHash(),definition);
        metadata.settings.setStructuredTextUseCaseCode("extract");
        var original=FileParseDebugAiDependenciesTest.template(1,AiPromptTemplate.Status.ACTIVE,"frozen text system");
        var template=new AiPromptTemplate(original.id(),original.appId(),original.tenantId(),original.useCaseCode(),original.templateVersion(),original.systemPromptTemplate(),
                "read {{documentText}}",original.variableSchemaJson(),original.outputJsonSchema(),original.temperature(),original.maxOutputTokens(),original.status(),
                original.createdBy(),original.updatedBy(),original.createdAt(),original.updatedAt(),original.versionNo());
        when(metadata.templates.findEffectiveActive(10L,7L,"extract",1)).thenReturn(Optional.of(template));
        when(metadata.templates.findExactById(10L,null,"extract",101L)).thenReturn(Optional.of(template));
        proof=metadata.service.freeze(execution.scope(),target,Mode.PARSE_COMPARE,List.of());
        plan=new FileParseDebugPlan(plan.side(),plan.sourceRequestId(),plan.sourceDigest(),plan.artifactIds(),target,proof.evaluationDefinition(),proof.routes());
        var frozen=mock(io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource.class);
        when(frozen.scope()).thenReturn(execution.scope()); when(frozen.sourceDigest()).thenReturn(plan.sourceDigest());
        when(frozen.selection()).thenReturn(new io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection(100L,List.of(new io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection.Root(null,null,plan.artifactIds(),List.of()))));
        var image=command.orderedArtifacts().getFirst();
        var textBytes="hello".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var artifact=new io.saasforge.fileparsing.core.workspace.FileParseArtifact(image.artifactId(),7L,10L,100L,image.inputItemId(),image.stageReceiptId(),
                io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.NATIVE_TEXT,"text","text/plain",5,io.saasforge.common.crypto.Sha256Digests.bytes(textBytes),0,"1",null,null,true,true,Map.of(),"SYS_USER",88L,null,Instant.EPOCH);
        when(frozen.artifacts()).thenReturn(List.of(artifact));
        var sources=mock(io.saasforge.fileparsing.application.debug.FileParseDebugSourceService.class);
        when(sources.readExecution(any(),any(),any(),any(),any(),any())).thenReturn(new io.saasforge.fileparsing.port.FileParseArtifactContent("text","text.txt","text/plain",5,io.saasforge.common.crypto.Sha256Digests.bytes(textBytes),textBytes));
        var texts=new AiModuleFileParseDebugTextAiService(metadata.service,owners,sources,turnService,resources,(v,s) -> { },JSON);
        var selection=new AiModuleFileParseDebugTextAiService.TextSelection(artifact.artifactId(),0,5);
        assertThat(texts.executeDebugText(command.context(),frozen,selection,execution,plan.selection()).finalOutput().path("answer").asText()).isEqualTo("ok");
        assertThat(sent).hasSize(1); assertThat(sent.getFirst().messages()).allSatisfy(message ->
                assertThat(message.contentParts()).allSatisfy(part -> assertThat(part.type()).isEqualTo(io.saasforge.ai.port.AiContentPartType.TEXT)));
        assertThat(sent.getFirst().messages().get(1).contentParts().getFirst().text()).isEqualTo("read hello");
        assertThat(texts.executeDebugText(command.context(),frozen,selection,execution,plan.selection()).idempotent()).isTrue();
        assertThat(quota).hasValue(1); assertThat(sent).hasSize(1); assertThat(signatures).hasValue(0);
        assertThatThrownBy(() -> texts.executeDebugText(command.context(),frozen,new AiModuleFileParseDebugTextAiService.TextSelection(999L,0,5),execution,plan.selection())).hasMessageContaining("AI_DEPENDENCIES");
        var saved=rows.values.values().iterator().next();
        rows.values.put(saved.id(),saved.failed("AI_STREAM_OUTCOME_UNKNOWN","{}",Instant.now()));
        assertThatThrownBy(() -> texts.executeDebugText(command.context(),frozen,selection,execution,plan.selection())).hasMessage("AI_STREAM_OUTCOME_UNKNOWN");
        assertThat(quota).hasValue(1); assertThat(sent).hasSize(1); assertThat(rows.values).hasSize(1);
    }
    static final class Rows implements AiInvocationRepository {
        final Map<Long,AiInvocation> values=new LinkedHashMap<>();
        public void insert(AiInvocation value) { values.put(value.id(),value); }
        public Optional<AiInvocation> findById(Long a,Long t,Long id) { return Optional.ofNullable(values.get(id)).filter(v -> v.sourceAppId().equals(a)&&v.tenantId().equals(t)); }
        public Optional<AiInvocation> findByIdForUpdate(Long a,Long t,Long id) { return findById(a,t,id); }
        public Optional<AiInvocation> findByIdempotencyKey(Long a,Long t,AiInvocationType type,String u,String bt,String bi,String key) { return values.values().stream().filter(v -> v.sourceAppId().equals(a)&&v.tenantId().equals(t)&&v.invocationType()==type&&v.bizType().equals(bt)&&v.bizId().equals(bi)&&v.idempotencyKey().equals(key)).findFirst(); }
        public boolean updateIfVersionMatches(AiInvocation value,long expected) { if (values.get(value.id()).versionNo()!=expected) return false; values.put(value.id(),value); return true; }
        public Optional<AiInvocation> findByAsyncJobId(Long a,Long t,Long job) { return Optional.empty(); }
        public List<AiInvocation> findByBusinessReference(Long a,Long t,AiInvocationType type,String bt,String bi,List<AiInvocationStatus> s,int l) { return List.of(); }
        public List<AiInvocation> findByUseCaseAndBizIdPrefix(Long a,Long t,AiInvocationType type,String u,String bt,String bi,List<AiInvocationStatus> s,int l) { return List.of(); }
        public List<AiInvocation> findPage(Long a,Long t,int o,int l) { return List.of(); }
        public long countByScope(Long a,Long t) { return 0; }
        public List<AiInvocation> findPage(Long a,Long t,AiInvocationSearchCriteria c,int o,int l) { return List.of(); }
        public long countByScope(Long a,Long t,AiInvocationSearchCriteria c) { return 0; }
    }
}
