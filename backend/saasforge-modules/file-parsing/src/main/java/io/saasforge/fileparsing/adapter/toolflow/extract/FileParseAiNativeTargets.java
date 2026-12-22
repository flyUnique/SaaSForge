package io.saasforge.fileparsing.adapter.toolflow.extract;

import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiInputModality;
import io.saasforge.ai.core.AiNativeModelCall;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.ai.core.AiUseCase;
import io.saasforge.ai.port.AiModelProfileCatalogRepository;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiNativeModelTargetResolver;
import io.saasforge.ai.port.AiNativeProviderBinding;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.FileParseProductionPreprocessBindings;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicies;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceRegistration;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowImplementationManifest;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeTargetSource;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** APP execution policy qualification only. It never resolves File bytes, reserves a permit or sends a model request. */
public final class FileParseAiNativeTargets implements FileParseFlowNativeTargetSource {
    public record Resolved(AiNativeModelCall.Target target, FileParseResourcePolicy resource, ExpressionImplementationManifest implementation,
            String definitionDigest, AiUseCase useCase, AiPromptTemplate template) { }
    private record Provider(AiModelProvider instance, AiNativeProviderBinding binding, ExpressionImplementationManifest implementation) { }
    private final AiUseCaseRepository useCases;
    private final AiPromptTemplateRepository templates;
    private final AiModelProfileCatalogRepository catalog;
    private final AiNativeModelTargetResolver models;
    private final FileParseResourcePolicy cpu;
    private final ExpressionImplementationManifest base;
    private final List<FileParseResourceRegistration> registrations;
    private final FileParsingProperties properties;
    private final Map<String, Provider> providers = new ConcurrentHashMap<>();
    public FileParseAiNativeTargets(AiUseCaseRepository useCases, AiPromptTemplateRepository templates, AiModelProfileCatalogRepository catalog,
            AiNativeModelTargetResolver models, FileParseResourcePolicy cpu, ExpressionImplementationManifest base,
            List<FileParseResourceRegistration> registrations, FileParsingProperties properties) {
        this.useCases = Objects.requireNonNull(useCases); this.templates = Objects.requireNonNull(templates); this.catalog = Objects.requireNonNull(catalog);
        this.models = Objects.requireNonNull(models); this.cpu = Objects.requireNonNull(cpu); this.base = Objects.requireNonNull(base);
        this.registrations = List.copyOf(registrations); this.properties = Objects.requireNonNull(properties);
    }
    @Override public boolean supports(FileParseTool tool) { return tool.getClass() == MultimodalExtractTool.class; }
    public Resolved resolve(Long appId, Map<String, Object> parameters, FileParseTool tool) {
        require(appId != null && appId > 0 && supports(tool) && parameters.keySet().equals(Set.of("executionProfile")));
        var json = JsonContractSupport.strictMapper(); var selection = json.valueToTree(parameters).path("executionProfile");
        require(selection.isObject() && selection.size() == 2 && selection.path("code").isString() && selection.path("version").isString());
        var useCase = useCases.findByScope(appId, null, selection.path("code").asString()).orElseThrow(FileParseAiNativeTargets::unavailable);
        require(appId.equals(useCase.appId()) && useCase.tenantId() == null && useCase.useCaseCode().equals(selection.path("code").asString())
                && useCase.versionNo().toString().equals(selection.path("version").asString()) && useCase.enabled() && useCase.executionMode() == AiExecutionMode.SYNC);
        var template = templates.findByScope(appId, null, useCase.useCaseCode(), useCase.activeTemplateVersion()).orElseThrow(FileParseAiNativeTargets::unavailable);
        require(appId.equals(template.appId()) && template.tenantId() == null && useCase.useCaseCode().equals(template.useCaseCode())
                && template.templateVersion() == useCase.activeTemplateVersion() && template.status() == AiPromptTemplate.Status.ACTIVE);
        var model = catalog.find(appId, useCase.modelProfileCode()).orElseThrow(FileParseAiNativeTargets::unavailable);
        require(appId.equals(model.appId()) && useCase.modelProfileCode().equals(model.code()) && model.enabled());
        var binding = models.resolve(appId, model.code(), model.versionNo().toString()); var resolved = binding.resolved();
        require(resolved.profile().equals(model.settings().toProfile(model.code(), resolved.provider().providerCode()))
                && resolved.profile().inputModalities().contains(AiInputModality.IMAGE) && resolved.supportedCapabilities().contains(AiProviderCapability.STRUCTURED_OUTPUT)
                && template.maxOutputTokens() <= resolved.profile().maxOutputTokens());
        var providerBinding = resolved.provider().nativeBinding().orElseThrow(FileParseAiNativeTargets::unavailable);
        require(providerBinding.providerCode().equals(resolved.provider().providerCode()));
        var registered = providers.computeIfAbsent(providerBinding.providerCode(), ignored -> {
            var classes = new java.util.LinkedHashMap<String, Class<?>>(); classes.put("ai-actual-provider", resolved.provider().getClass());
            providerBinding.implementationDependencies().forEach((name, type) -> classes.put("ai-provider-sdk-" + name, type));
            return new Provider(resolved.provider(), providerBinding, FileParseFlowImplementationManifest.complete(base, classes, Map.of(), Map.of()));
        });
        require(registered.instance() == resolved.provider() && registered.binding().equals(providerBinding));
        cpu.authorize(appId);
        // The actual ordinary model profile pool remains shared across revisions and graph branches.
        var resource = FileParseResourcePolicies.resolve(appId, "ai", resolved.provider().providerCode(), model.code(), registrations, properties);
        var target = new AiNativeModelCall.Target(model.versionNo().toString(), resolved.profile(), binding.providerBindingDigest());
        String definition = digest(Map.of("useCase", useCase, "template", template, "model", Map.of(
                "id", model.id(), "appId", model.appId(), "versionNo", model.versionNo(), "targetDigest", target.bindingDigest())));
        var manifest = FileParseFlowImplementationManifest.complete(registered.implementation(), Map.of(), Map.of(), Map.of(
                "ai-use-case", "sha256:" + digest(useCase), "ai-prompt-template", "sha256:" + digest(template),
                "ai-model-profile", "sha256:" + target.bindingDigest(), "ai-resource-policy", "sha256:" + Sha256Digests.framed(resource.digest(), Long.toString(resource.generation())),
                "ai-generation-policy", "sha256:" + digest(properties.getAi()),
                "extraction-resource-policy", "sha256:" + Sha256Digests.framed(cpu.digest(), Long.toString(cpu.generation())),
                "extraction-native-limits", "sha256:" + FileParseProductionPreprocessBindings.configurationDigest(properties)));
        return new Resolved(target, resource, manifest, definition, useCase, template);
    }
    @Override public FileParseFlowToolTargetBinding qualify(FileParseFlowCompileRequest request, FileParseFlowNodeDefinition.Tool definition, FileParseTool tool) {
        Long app = switch (request.scope()) {
            case ExpressionScopeKey.App scoped -> scoped.appId();
            case ExpressionScopeKey.Tenant scoped -> scoped.appId();
            case ExpressionScopeKey.Global ignored -> throw new IllegalArgumentException("FLOW_NATIVE_TARGET_APP_REQUIRED");
        };
        var resolved = resolve(app, definition.parameters(), tool);
        return new FileParseFlowToolTargetBinding(app, tool.descriptor().code(), tool.descriptor().version(), digest(definition.parameters()),
                FileParseFlowToolTargetBinding.Kind.AI, resolved.target().profile().code(), resolved.target().profileVersion(), resolved.definitionDigest(),
                resolved.target().bindingDigest(), resolved.implementation());
    }
    private static String digest(Object value) { return CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(value)); }
    private static void require(boolean valid) { if (!valid) throw unavailable(); }
    private static IllegalArgumentException unavailable() { return new IllegalArgumentException("FLOW_AI_EXECUTION_PROFILE_UNAVAILABLE"); }
}
