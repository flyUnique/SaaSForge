package io.saasforge.fileparsing.adapter.ai;

import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiInputModality;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.ai.core.AiUseCase;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.ai.port.AiResolvedModelProfile;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugAiDependencies;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseDebugAiDependenciesTest {
    static final JsonMapper JSON = new JsonMapper();
    static final Scope SCOPE = new Scope(7L,10L);
    final AiUseCaseRepository useCases = mock(AiUseCaseRepository.class);
    final AiPromptTemplateRepository templates = mock(AiPromptTemplateRepository.class);
    final AiModelProfileCapabilityResolver models = mock(AiModelProfileCapabilityResolver.class);
    final AiModelProvider provider = mock(AiModelProvider.class);
    final FileParsingProperties.Ai settings = new FileParsingProperties.Ai();
    final AiModuleFileParseDebugAiDependencies service = new AiModuleFileParseDebugAiDependencies(useCases,templates,models,settings);
    @BeforeEach void setup() {
        when(provider.providerCode()).thenReturn("gateway");
        var resolved = resolved("model-a",Set.of(AiProviderCapability.STRUCTURED_OUTPUT));
        when(models.resolve(10L,"vision")).thenReturn(resolved);
        when(useCases.findEffectiveEnabled(10L,7L,"extract")).thenReturn(Optional.of(useCase(1,true)));
        when(templates.findEffectiveActive(10L,7L,"extract",1)).thenReturn(Optional.of(template(1,AiPromptTemplate.Status.ACTIVE,"old prompt")));
        when(templates.findExactById(10L,null,"extract",101L)).thenReturn(Optional.of(template(1,AiPromptTemplate.Status.ACTIVE,"old prompt")));
    }
    @Test void freezeUsesActualNativeReferencesAndRetainsOlderPublishedContentAfterHeadMoves() {
        var target = target(FileParseDebugTarget.Kind.PUBLISHED);
        var proof = service.freeze(SCOPE,target,Mode.PARSE_COMPARE,List.of());
        assertThat(proof.dependencies().getFirst().template().id()).isEqualTo(101L);
        assertThat(proof.dependencies().getFirst().template().systemPromptTemplate()).isEqualTo("old prompt");
        when(useCases.findEffectiveEnabled(10L,7L,"extract")).thenReturn(Optional.of(useCase(2,true)));
        when(templates.findExactById(10L,null,"extract",101L)).thenReturn(Optional.of(template(1,AiPromptTemplate.Status.RETIRED,"old prompt")));
        service.revalidate(SCOPE,target,proof);
        assertThat(FileParseDebugAiDependencies.parse(proof.evaluationDefinition()).digest()).isEqualTo(proof.digest());
        when(templates.findExactById(10L,null,"extract",101L)).thenReturn(Optional.of(template(1,AiPromptTemplate.Status.RETIRED,"corrupted")));
        assertThatThrownBy(() -> service.revalidate(SCOPE,target,proof)).hasMessageContaining("AI_DEPENDENCIES");
    }
    @Test void disabledOrChangedModelFailsClosedIncludingFinalResolvedBinding() {
        var target=target(FileParseDebugTarget.Kind.PUBLISHED);
        var proof=service.freeze(SCOPE,target,Mode.PARSE_COMPARE,List.of());
        assertThatThrownBy(() -> service.requireResolved(proof.require("extract"),resolved("model-b",Set.of(AiProviderCapability.STRUCTURED_OUTPUT))))
                .hasMessageContaining("AI_DEPENDENCIES");
        var changed = resolved("model-b",Set.of(AiProviderCapability.STRUCTURED_OUTPUT));
        when(models.resolve(10L,"vision")).thenReturn(changed);
        assertThatThrownBy(() -> service.revalidate(SCOPE,target,proof)).hasMessageContaining("AI_DEPENDENCIES");
        setup(); when(useCases.findEffectiveEnabled(10L,7L,"extract")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.revalidate(SCOPE,target,proof)).hasMessageContaining("AI_DEPENDENCIES");
    }
    @Test void exactOlderTemplateSelectionAndDraftTargetHaveRealIdentitiesAndScope() {
        when(useCases.findEffectiveEnabled(10L,7L,"extract")).thenReturn(Optional.of(useCase(2,true)));
        var target=target(FileParseDebugTarget.Kind.DRAFT_SNAPSHOT);
        var proof=service.freeze(SCOPE,target,Mode.PARSE_COMPARE,List.of(new AiModuleFileParseDebugAiDependencies.TemplateSelection("extract",101L,null)));
        assertThat(proof.targetDigest()).isEqualTo(target.digest());
        assertThatThrownBy(() -> service.revalidate(new Scope(8L,10L),target,proof)).hasMessageContaining("AI_DEPENDENCIES");
        assertThatThrownBy(() -> service.revalidate(new Scope(7L,11L),target,proof)).hasMessageContaining("AI_DEPENDENCIES");
        assertThatThrownBy(() -> service.freeze(SCOPE,target,Mode.PARSE_COMPARE,List.of(new AiModuleFileParseDebugAiDependencies.TemplateSelection("injected",101L,null))))
                .hasMessageContaining("AI_DEPENDENCIES");
    }
    @Test void ruleReplayFreezesNoAiAndDoesNotDiscoverArbitraryNestedKeys() {
        var proof=service.freeze(SCOPE,target(FileParseDebugTarget.Kind.PUBLISHED),Mode.RULE_REPLAY,List.of());
        assertThat(proof.dependencies()).isEmpty();
        assertThatThrownBy(() -> proof.require("extract")).hasMessageContaining("AI_DEPENDENCIES");
        var original=target(FileParseDebugTarget.Kind.PUBLISHED);
        var stage=new FileParseProfileDefinition.StageDefinition(FileParseStageCode.MAP,"builtin.map","1","default",100,false,Map.of("mapping",Map.of("aiUseCaseCode","injected")));
        var definition=original.definition().withStage(0,stage);
        var target=new FileParseDebugTarget(original.kind(),30L,31L,0,null,original.originalContentHash(),definition);
        assertThat(service.freeze(SCOPE,target,Mode.PARSE_COMPARE,List.of()).dependencies()).isEmpty();
    }
    @Test void knownAiProcessorCannotDisappearFromProofThroughUnrecognizedVersion() {
        var original=target(FileParseDebugTarget.Kind.PUBLISHED); var stage=original.definition().stages().getFirst();
        var changed=original.definition().withStage(0,new FileParseProfileDefinition.StageDefinition(stage.stageCode(),stage.processorCode(),"999",stage.routePolicyCode(),stage.weight(),false,stage.safeParameters()));
        var target=new FileParseDebugTarget(original.kind(),30L,31L,0,null,original.originalContentHash(),changed);
        assertThatThrownBy(() -> service.freeze(SCOPE,target,Mode.PARSE_COMPARE,List.of())).hasMessageContaining("AI_DEPENDENCIES");
    }
    @Test void validatedStrategyAndRepairPositionsAreDiscoveredAndPolicyIsFrozen() {
        var original=target(FileParseDebugTarget.Kind.PUBLISHED); var delegate=original.definition().stages().getFirst();
        Map<String,Object> strategy=Map.of("strategies",List.of(Map.of("code","first","processorCode",delegate.processorCode(),"processorVersion","1",
                "parameters",delegate.safeParameters(),"quality",Map.of("minimumFieldCount",1))));
        var definition=original.definition().withStage(0,new FileParseProfileDefinition.StageDefinition(FileParseStageCode.EXTRACT,"document.strategy-extract","1","default",100,false,strategy));
        var target=new FileParseDebugTarget(original.kind(),30L,31L,0,null,original.originalContentHash(),definition);
        var proof=service.freeze(SCOPE,target,Mode.PARSE_COMPARE,List.of());
        assertThat(proof.dependencies()).hasSize(1);
        Map<String,Object> repair=Map.of("repair",Map.of("rounds",List.of(Map.of("code","repair","processorCode",delegate.processorCode(),"processorVersion","1","parameters",delegate.safeParameters()))));
        definition=original.definition().withStage(0,new FileParseProfileDefinition.StageDefinition(FileParseStageCode.BUSINESS_MATCH,"business-handler.match","2","default",100,false,repair));
        var repairTarget=new FileParseDebugTarget(original.kind(),30L,31L,0,null,original.originalContentHash(),definition);
        assertThat(service.freeze(SCOPE,repairTarget,Mode.PARSE_COMPARE,List.of()).dependencies()).hasSize(1);
        settings.setRequestTimeout(java.time.Duration.ofSeconds(2));
        assertThatThrownBy(() -> service.revalidate(SCOPE,target,proof)).hasMessageContaining("AI_DEPENDENCIES");
    }
    @Test void capabilityAndModalitySetOrderDoesNotChangeCanonicalProof() {
        var target=target(FileParseDebugTarget.Kind.PUBLISHED);
        var first=resolved("model-a",new java.util.LinkedHashSet<>(List.of(AiProviderCapability.MULTI_MESSAGE,AiProviderCapability.STRUCTURED_OUTPUT)));
        when(models.resolve(10L,"vision")).thenReturn(first);
        var proof=service.freeze(SCOPE,target,Mode.PARSE_COMPARE,List.of());
        var profile=first.profile();
        var reversed=new AiResolvedModelProfile(new AiModelProfile(profile.code(),profile.providerCode(),profile.modelName(),profile.maxInputTokens(),profile.maxOutputTokens(),
                new java.util.LinkedHashSet<>(List.of(AiInputModality.IMAGE,AiInputModality.TEXT)),profile.imageInputTokenReserve(),profile.audioInputTokenReserve()),provider,
                new java.util.LinkedHashSet<>(List.of(AiProviderCapability.STRUCTURED_OUTPUT,AiProviderCapability.MULTI_MESSAGE)));
        when(models.resolve(10L,"vision")).thenReturn(reversed);
        assertThat(service.freeze(SCOPE,target,Mode.PARSE_COMPARE,List.of()).digest()).isEqualTo(proof.digest());
    }
    @Test void structuredTextDependencyComesFromServerRegistrationNotClientKey() {
        settings.setStructuredTextUseCaseCode("extract");
        var original=target(FileParseDebugTarget.Kind.PUBLISHED);
        var definition=original.definition().withStage(0,new FileParseProfileDefinition.StageDefinition(FileParseStageCode.EXTRACT,"structured-text.ai-extract","1","default",100,false,Map.of()));
        var target=new FileParseDebugTarget(original.kind(),30L,31L,0,null,original.originalContentHash(),definition);
        var proof=service.freeze(SCOPE,target,Mode.PARSE_COMPARE,List.of());
        assertThat(proof.require("extract").template().id()).isEqualTo(101L);
        settings.setStructuredTextUseCaseCode("different-registration");
        assertThatThrownBy(() -> service.revalidate(SCOPE,target,proof)).hasMessageContaining("AI_DEPENDENCIES");
    }
    static FileParseDebugTarget target(FileParseDebugTarget.Kind kind) {
        var definition=new FileParseProfileDefinition(10L,"target","Target",1,"handler",
                new FileParseProfileDefinition.InputPolicy(Set.of("image/png"),1000,2,1000),
                List.of(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.EXTRACT,"builtin.document-multimodal-ai-extract-v1","1","default",100,false,Map.of("aiUseCaseCode","extract","outputSchema",Map.of("type","object")))),
                JSON.createObjectNode().put("type","object"),new FileParseProfileDefinition.QualityPolicy(0),new FileParseProfileDefinition.ReviewPolicy(false),new FileParseProfileDefinition.RetentionPolicy(1));
        return new FileParseDebugTarget(kind,30L,31L,0,kind==FileParseDebugTarget.Kind.PUBLISHED?null:9L,CanonicalJson.sha256Hex(definition.toSnapshotJson(JSON)),definition);
    }
    static AiUseCase useCase(int active,boolean enabled) {
        return new AiUseCase(100L,10L,null,"extract",AiExecutionMode.SYNC,false,null,"vision",active,enabled,9L,9L,Instant.EPOCH,Instant.EPOCH,0L);
    }
    static AiPromptTemplate template(int version,AiPromptTemplate.Status status,String text) {
        return new AiPromptTemplate(100L+version,10L,null,"extract",version,text,"read {{locale}}","{\"type\":\"object\"}","{\"type\":\"object\"}",BigDecimal.ZERO,100,status,9L,9L,Instant.EPOCH,Instant.EPOCH,0L);
    }
    AiResolvedModelProfile resolved(String name,Set<AiProviderCapability> capabilities) {
        return new AiResolvedModelProfile(new AiModelProfile("vision","gateway",name,1000,500,Set.of(AiInputModality.TEXT,AiInputModality.IMAGE),100,100),provider,capabilities);
    }
}
