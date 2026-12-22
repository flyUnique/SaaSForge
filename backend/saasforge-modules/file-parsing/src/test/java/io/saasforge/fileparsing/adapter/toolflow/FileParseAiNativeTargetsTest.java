package io.saasforge.fileparsing.adapter.toolflow;

import io.saasforge.ai.adapter.provider.openaicompatible.OpenAiCompatibleModelProvider;
import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiInputModality;
import io.saasforge.ai.core.AiManagedModelProfile;
import io.saasforge.ai.core.AiModelProfileSettings;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.ai.core.AiUseCase;
import io.saasforge.ai.port.AiModelProfileCatalogRepository;
import io.saasforge.ai.port.AiNativeModelTargetResolver;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiResolvedModelProfile;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseAiNativeTargets;
import io.saasforge.fileparsing.adapter.toolflow.extract.MultimodalExtractTool;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowImplementationManifest;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageSchemas;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import io.saasforge.metadata.MetadataScope;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseAiNativeTargetsTest {
    private final AiUseCaseRepository useCases = mock(AiUseCaseRepository.class);
    private final AiPromptTemplateRepository templates = mock(AiPromptTemplateRepository.class);
    private final AiModelProfileCatalogRepository catalog = mock(AiModelProfileCatalogRepository.class);
    private final AiNativeModelTargetResolver models = mock(AiNativeModelTargetResolver.class);
    private final OpenAiCompatibleModelProvider provider = OpenAiCompatibleModelProvider.forLocalFunction(OpenAiCompatibleModelProvider.PROTOCOL_CODE, HttpClient.newHttpClient(), new JsonMapper(),
            URI.create("https://synthetic.test/v1"), "synthetic-key");
    private final FileParseResourcePolicy cpu = new FileParseResourcePolicy(false, Set.of(), "cpu:preprocess", 2, 2, 100, Duration.ofMinutes(1), Duration.ofSeconds(30));
    private FileParseAiNativeTargets source() {
        return new FileParseAiNativeTargets(useCases, templates, catalog, models, cpu, FileParseFlowImplementationManifest.registeredProviders(List.of()), List.of(), new FileParsingProperties());
    }
    @Test void bothAppsFreezeActualUseCaseTemplateModelProviderAndResourceWithoutDispatch() {
        var source = source(); var definition = definition(); var call = (FileParseFlowNodeDefinition.Tool) definition.body();
        for (Long app : List.of(21L, 22L)) {
            bind(app);
            var request = new FileParseFlowCompileRequest(definition, FileParseStageCode.EXTRACT,
                    new FileParseFlowStageSchemas().require(FileParseStageCode.EXTRACT).input(), ExpressionScopeKey.app(app), "file-profile", 1,
                    FileParseFlowLimits.defaults(), FileParseFlowCompileRequest.Mode.VALIDATE);
            var pin = source.qualify(request, call, new MultimodalExtractTool());
            assertThat(pin.consumerAppId()).isEqualTo(app); assertThat(pin.kind()).isEqualTo(FileParseFlowToolTargetBinding.Kind.AI);
            assertThat(pin.targetCode()).isEqualTo("vision-model"); assertThat(pin.targetVersion()).isEqualTo("0");
            assertThat(pin.implementation().configuration()).containsKeys("ai-use-case", "ai-prompt-template", "ai-model-profile", "ai-resource-policy");
            var resolved = source.resolve(app, call.parameters(), new MultimodalExtractTool());
            assertThat(resolved.target().bindingDigest()).isEqualTo(pin.bindingDigest()); assertThat(resolved.useCase().appId()).isEqualTo(app);
            assertThat(pin.toString()).doesNotContain("synthetic-key", "https://synthetic.test");
        }
    }
    @Test void missingStaleAndTenantSpecificMetadataNeverFallBackToAnEffectiveOrLatestTemplate() {
        bind(21L); var source = source(); var params = ((FileParseFlowNodeDefinition.Tool) definition().body()).parameters();
        assertThatThrownBy(() -> source.resolve(21L, Map.of("executionProfile", Map.of("code", "vision", "version", "1")), new MultimodalExtractTool()))
                .isInstanceOf(IllegalArgumentException.class);
        when(templates.findByScope(21L, null, "vision", 1)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> source.resolve(21L, params, new MultimodalExtractTool())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> source.resolve(22L, params, new MultimodalExtractTool())).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void nativeRequestUsesFrozenPromptRealPageAndSemanticMediaWithoutTransportIo() {
        bind(21L); var source = source(); var params = ((FileParseFlowNodeDefinition.Tool) definition().body()).parameters();
        var resolved = source.resolve(21L, params, new MultimodalExtractTool()); var json = new JsonMapper();
        var artifact = new io.saasforge.fileparsing.core.workspace.FileParseArtifact(31L, 7L, 21L, 100L, null, 400L,
                io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.PREPROCESS_PAGE, "actual-page", "image/png", 1, "b".repeat(64), 0, null, 100, 200,
                false, true, Map.of(), "SYSTEM", null, "actual-child", Instant.EPOCH);
        var page = json.readTree("{\"pageIndex\":0}"); var schema = json.readTree("{\"type\":\"object\"}");
        var requests = new io.saasforge.fileparsing.adapter.ai.FileParseAiNativeRequests((value, contract) -> { }, json, new FileParsingProperties.Ai());
        var call = requests.prepare(resolved, artifact, page, schema, "actual-trace", () -> source.resolve(21L, params, new MultimodalExtractTool()));
        assertThat(call.executionProfileCode()).isEqualTo("vision"); assertThat(call.executionProfileVersion()).isEqualTo("0");
        assertThat(call.request().messages().getFirst().textContent()).isEqualTo("Extract this document");
        assertThat(call.request().messages().get(1).contentParts().getLast().url()).isEqualTo(call.media().getFirst().identity().semanticReference());
        assertThat(call.request().responseSchema()).isEqualTo(schema);
        var debugMedia=new io.saasforge.ai.port.AiVerifiedMediaIdentity(21L,7L,1901L,"c".repeat(64),"image/png",100,200);
        var debugCall=requests.prepare(resolved,debugMedia,123L,page,schema,null,()->source.resolve(21L,params,new MultimodalExtractTool()));
        assertThat(debugCall.media().getFirst().identity()).isEqualTo(debugMedia);
        assertThat(debugCall.request().invocationContext().sourceAppId()).isEqualTo(21L);
        assertThat(debugCall.request().messages().get(1).contentParts().getLast().url()).isEqualTo(debugMedia.semanticReference());
        var origin = new io.saasforge.ai.core.AiNativeModelCall.Origin(901L, 1, "actual-child", new io.saasforge.asynctask.core.AsyncJobRequester(io.saasforge.security.PrincipalType.SYS_USER, 1L));
        new io.saasforge.ai.core.AiNativeModelCall(7L, 21L, "actual-call", "a".repeat(64), io.saasforge.ai.core.AiNativeModelCall.requestDigest(call.request()),
                Instant.now().plusSeconds(60), origin, call.target(), call.media()).validateRequest(call.request());
        when(templates.findByScope(21L, null, "vision", 1)).thenReturn(Optional.empty());
        assertThatThrownBy(call.requireCurrentPolicy()::run).isInstanceOf(IllegalArgumentException.class);
    }
    private void bind(Long app) {
        var useCase = new AiUseCase(100L + app, app, null, "vision", AiExecutionMode.SYNC, false, null, "vision-model", 1, true, 1L, 1L, Instant.EPOCH, Instant.EPOCH, 0L);
        var template = new AiPromptTemplate(200L + app, app, null, "vision", 1, "Extract this document", "Return structured fields", "{\"type\":\"object\"}",
                "{\"type\":\"object\"}", BigDecimal.ZERO, 128, AiPromptTemplate.Status.ACTIVE, 1L, 1L, Instant.EPOCH, Instant.EPOCH, 0L);
        var model = new AiManagedModelProfile(300L + app, app, "vision-model", new AiModelProfileSettings("model", 4096, 512,
                Set.of(AiInputModality.TEXT, AiInputModality.IMAGE), 64, 64), true, 0L, 1L, 1L, Instant.EPOCH, Instant.EPOCH, MetadataScope.APP, null);
        when(useCases.findByScope(app, null, "vision")).thenReturn(Optional.of(useCase));
        when(templates.findByScope(app, null, "vision", 1)).thenReturn(Optional.of(template));
        when(catalog.find(app, "vision-model")).thenReturn(Optional.of(model));
        var binding = new AiNativeModelTargetResolver.Binding(new AiResolvedModelProfile(model.settings().toProfile(model.code(), provider.providerCode()), provider, provider.capabilities()), "a".repeat(64));
        when(models.resolve(app, "vision-model", "0")).thenReturn(binding);
    }
    private FileParseFlowDefinition definition() {
        return FileParseFlowDefinition.parse("""
                {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"TOOL","id":"vision","tool":{"code":"document.ai-extract","version":"1"},"inputs":{"page":{"type":"REFERENCE","from":"ITEM","pointer":""}},"parameters":{"executionProfile":{"code":"vision","version":"0"}},"retry":{"maxAttempts":1}}}
                """);
    }
}
