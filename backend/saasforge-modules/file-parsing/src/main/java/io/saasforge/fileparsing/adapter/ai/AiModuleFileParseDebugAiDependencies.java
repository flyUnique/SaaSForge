package io.saasforge.fileparsing.adapter.ai;

import io.saasforge.fileparsing.adapter.capability.DocumentMultimodalAiExtractProcessor;

import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.ai.core.AiUseCase;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiResolvedModelProfile;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.debug.FileParseDebugAiDependencies;
import io.saasforge.fileparsing.core.debug.FileParseDebugAiDependencies.Binding;
import io.saasforge.fileparsing.core.debug.FileParseDebugAiDependencies.Dependency;
import io.saasforge.fileparsing.core.debug.FileParseDebugAiDependencies.GenerationPolicy;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration;
import io.saasforge.fileparsing.core.quality.PostQualityConfiguration;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import tools.jackson.databind.json.JsonMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import static io.saasforge.fileparsing.core.debug.FileParseDebugAiDependencies.invalid;

/** Uses native APP/TENANT metadata semantics. No GLOBAL owner is inferred from a null tenant. */
public final class AiModuleFileParseDebugAiDependencies {
    private final AiUseCaseRepository useCases;
    private final AiPromptTemplateRepository templates;
    private final AiModelProfileCapabilityResolver models;
    private final FileParsingProperties.Ai settings;
    private final JsonMapper json = new JsonMapper();
    public AiModuleFileParseDebugAiDependencies(AiUseCaseRepository useCases, AiPromptTemplateRepository templates,
            AiModelProfileCapabilityResolver models, FileParsingProperties.Ai settings) {
        this.useCases=Objects.requireNonNull(useCases); this.templates=Objects.requireNonNull(templates);
        this.models=Objects.requireNonNull(models); this.settings=Objects.requireNonNull(settings);
    }
    /** Pure planning remains available without external AI capabilities. Any discovered AI dependency fails explicitly. */
    public static AiModuleFileParseDebugAiDependencies providerFree(FileParsingProperties.Ai settings) {
        return new AiModuleFileParseDebugAiDependencies(settings);
    }
    private AiModuleFileParseDebugAiDependencies(FileParsingProperties.Ai settings) {
        this.useCases=null; this.templates=null; this.models=null; this.settings=Objects.requireNonNull(settings);
    }
    /** Optional exact published native template, with an explicit native owner (null tenant means APP). */
    public record TemplateSelection(String useCaseCode, Long templateId, Long ownerTenantId) {
        public TemplateSelection {
            if (useCaseCode == null || useCaseCode.isBlank() || templateId == null || templateId < 1
                    || ownerTenantId != null && ownerTenantId < 1) throw invalid();
        }
    }
    /** Internal preparation only; the caller must authorize and revalidate the typed target before acceptance. */
    public FileParseDebugAiDependencies freeze(Scope scope, FileParseDebugTarget target, Mode mode, List<TemplateSelection> selections) {
        if (!scope.sourceAppId().equals(target.appId())) throw invalid();
        Set<String> codes = mode == Mode.RULE_REPLAY ? Set.of() : discover(target);
        if (selections.size() > 100 || selections.stream().map(TemplateSelection::useCaseCode).distinct().count() != selections.size()
                || selections.stream().anyMatch(value -> !codes.contains(value.useCaseCode())
                || value.ownerTenantId() != null && !scope.tenantId().equals(value.ownerTenantId()))) throw invalid();
        var dependencies = new ArrayList<Dependency>();
        for (String code : codes) {
            var useCase = current(scope,code);
            var choice = selections.stream().filter(value -> code.equals(value.useCaseCode())).findFirst();
            var template = choice.isPresent()
                    ? templates.findExactById(scope.sourceAppId(),choice.get().ownerTenantId(),code,choice.get().templateId()).orElseThrow(FileParseDebugAiDependencies::invalid)
                    : templates.findEffectiveActive(scope.sourceAppId(),scope.tenantId(),code,useCase.activeTemplateVersion()).orElseThrow(FileParseDebugAiDependencies::invalid);
            if (template.status() == AiPromptTemplate.Status.DRAFT) throw invalid();
            dependencies.add(new Dependency(useCase,template,FileParseDebugAiDependencies.contentDigest(template),binding(models.resolve(scope.sourceAppId(),useCase.modelProfileCode()))));
        }
        return new FileParseDebugAiDependencies(1,scope,target.digest(),mode,policy(),dependencies);
    }
    public void revalidate(Scope scope, FileParseDebugTarget target, FileParseDebugAiDependencies proof) {
        if (!scope.equals(proof.scope()) || !target.digest().equals(proof.targetDigest()) || !scope.sourceAppId().equals(target.appId())
                || !policy().equals(proof.generationPolicy())) throw invalid();
        var expected = proof.mode() == Mode.RULE_REPLAY ? Set.<String>of() : discover(target);
        if (!expected.equals(proof.dependencies().stream().map(value -> value.useCase().useCaseCode()).collect(java.util.stream.Collectors.toSet()))) throw invalid();
        for (var dependency : proof.dependencies()) {
            var frozen = dependency.useCase(); var current = current(scope,frozen.useCaseCode());
            if (!current.id().equals(frozen.id()) || !Objects.equals(current.tenantId(),frozen.tenantId())
                    || !current.modelProfileCode().equals(frozen.modelProfileCode()) || current.allowRawInput() != frozen.allowRawInput()
                    || !Objects.equals(current.requiredSensitivePermission(),frozen.requiredSensitivePermission())) throw invalid();
            var template = dependency.template();
            var actual = templates.findExactById(scope.sourceAppId(),template.tenantId(),template.useCaseCode(),template.id()).orElseThrow(FileParseDebugAiDependencies::invalid);
            if (actual.status() == AiPromptTemplate.Status.DRAFT || !dependency.templateContentDigest().equals(FileParseDebugAiDependencies.contentDigest(actual))) throw invalid();
            requireResolved(dependency,models.resolve(scope.sourceAppId(),frozen.modelProfileCode()));
        }
    }
    public void requireResolved(Dependency dependency, AiResolvedModelProfile actual) {
        if (!dependency.binding().equals(binding(actual))) throw invalid();
    }
    public record Accepted(io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Run run,
            io.saasforge.fileparsing.core.debug.FileParseDebugPlan plan, FileParseDebugAiDependencies proof, Dependency dependency) { }
    public Accepted require(io.saasforge.fileparsing.application.debug.FileParseDebugExecution execution,
            io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Selection selection,
            io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner owners,String code) {
        var accepted=owners.requireProvider(execution,selection);
        var proof=FileParseDebugAiDependencies.parse(accepted.plan().evaluationDefinition());
        if (proof.mode()!=Mode.PARSE_COMPARE || !accepted.plan().routes().containsAll(proof.routes())) throw invalid();
        revalidate(execution.scope(),accepted.plan().target(),proof);
        return new Accepted(accepted.run(),accepted.plan(),proof,proof.require(code));
    }
    /** This callback sees the actual governed resolver result, not a guessed provider route. */
    public io.saasforge.ai.application.AiResourceDispatch dispatch(
            io.saasforge.fileparsing.application.debug.FileParseDebugExecution execution,
            io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Selection selection,
            io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner owners,
            io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls resources,
            Accepted expected,String callIdentity,Runnable sourceCheck) {
        return (io.saasforge.ai.application.AiResourceDispatch.Owned) (resolved, timeout, call) -> {
            requireSame(execution,selection,owners,expected,resolved);
            return resources.executeDebugAiOwned(execution, selection, callIdentity, resolved.provider().providerCode(),
                    resolved.profile().code(), resolved.profile().modelName(), timeout, attempt -> {
                // Resource admission can wait. Check again before claim, with no new key or retry on drift.
                requireSame(execution,selection,owners,expected,resolved); sourceCheck.run();
                return call.apply(attempt);
            },result -> result.status()!=io.saasforge.ai.application.GovernedModelTurnResult.Status.FAILED);
        };
    }
    private void requireSame(io.saasforge.fileparsing.application.debug.FileParseDebugExecution execution,
            io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Selection selection,
            io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner owners,
            Accepted expected,AiResolvedModelProfile resolved) {
        var current=require(execution,selection,owners,expected.dependency().useCase().useCaseCode());
        if (!current.proof().digest().equals(expected.proof().digest())) throw invalid();
        requireResolved(expected.dependency(),resolved);
    }
    private static Binding binding(AiResolvedModelProfile resolved) {
        return new Binding(resolved.profile(),resolved.supportedCapabilities().stream().sorted().toList());
    }
    private GenerationPolicy policy() { return snapshotGenerationPolicy(settings); }
    static GenerationPolicy snapshotGenerationPolicy(FileParsingProperties.Ai settings) {
        settings.validate();
        return new GenerationPolicy("direct-final-v1",settings.getImageTransferMode().name(),settings.getRequestTimeout().toMillis(),
                settings.getStructuredTextUseCaseCode(),settings.getMaximumTextChars(),settings.getMaximumInlineImageBytes(),settings.getMaximumInlineTotalBytes());
    }
    private AiUseCase current(Scope scope,String code) {
        if (useCases==null) throw new IllegalArgumentException("FILE_PARSE_DEBUG_AI_CAPABILITY_UNAVAILABLE");
        var value=useCases.findEffectiveEnabled(scope.sourceAppId(),scope.tenantId(),code).orElseThrow(FileParseDebugAiDependencies::invalid);
        if (!value.enabled() || value.executionMode()!=AiExecutionMode.SYNC || !value.appId().equals(scope.sourceAppId())
                || !value.useCaseCode().equals(code) || value.tenantId()!=null && !value.tenantId().equals(scope.tenantId())) throw invalid();
        return value;
    }
    /** Only known validated processor positions are traversed; arbitrary JSON keys never create dependencies. */
    private Set<String> discover(FileParseDebugTarget target) {
        var codes = new TreeSet<String>();
        for (var stage : target.definition().stages()) {
            if (stage.skipped()) continue;
            if (stage.stageCode()==FileParseStageCode.EXTRACT || stage.stageCode()==FileParseStageCode.PREPARSE)
                delegate(stage.processorCode(),stage.processorVersion(),stage.safeParameters(),codes);
            if (stage.stageCode()==FileParseStageCode.PREPROCESS && "builtin.document-preprocess".equals(stage.processorCode())
                    && "1".equals(stage.processorVersion()) && stage.safeParameters().containsKey("preparseSummaryAiUseCaseCode"))
                add(stage.safeParameters().get("preparseSummaryAiUseCaseCode"),codes);
            if (stage.stageCode()==FileParseStageCode.BUSINESS_MATCH && "business-handler.match".equals(stage.processorCode())
                    && "2".equals(stage.processorVersion()) && stage.safeParameters().containsKey("repair"))
                PostQualityConfiguration.parse(stage.safeParameters(),json).forEach(round -> delegate(round.processorCode(),round.processorVersion(),round.parameters(),codes));
        }
        return Set.copyOf(codes);
    }
    private void delegate(String code,String version,Map<String,Object> parameters,Set<String> codes) {
        if (!"1".equals(version)) {
            if (Set.of(DocumentMultimodalAiExtractProcessor.PROCESSOR_CODE,"document.preparse","structured-text.ai-extract",ExtractionStrategyConfiguration.STRATEGY_PROCESSOR).contains(code)) throw invalid();
            return;
        }
        if ("structured-text.ai-extract".equals(code)) add(settings.getStructuredTextUseCaseCode(),codes);
        else if (DocumentMultimodalAiExtractProcessor.PROCESSOR_CODE.equals(code) || "document.preparse".equals(code)) add(parameters.get("aiUseCaseCode"),codes);
        else if (ExtractionStrategyConfiguration.STRATEGY_PROCESSOR.equals(code))
            ExtractionStrategyConfiguration.parse(parameters,json).forEach(strategy -> delegate(strategy.processorCode(),strategy.processorVersion(),strategy.parameters(),codes));
    }
    private static void add(Object value,Set<String> codes) {
        if (!(value instanceof String code) || code.isBlank() || code.length()>200 || !code.equals(code.trim())) throw invalid();
        codes.add(code);
    }
}
