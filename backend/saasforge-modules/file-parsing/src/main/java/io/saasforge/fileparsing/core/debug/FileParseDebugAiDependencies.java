package io.saasforge.fileparsing.core.debug;

import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.ai.core.AiUseCase;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.core.quality.QualityJsonBounds;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** Server-owned, credential-free AI evaluation ABI. Persist inside the accepted side's evaluationDefinition. */
public record FileParseDebugAiDependencies(int version, Scope scope, String targetDigest, Mode mode,
        GenerationPolicy generationPolicy, List<Dependency> dependencies) {
    public static final String KEY = "aiDependencies";
    private static final JsonMapper JSON = io.saasforge.common.json.JsonContractSupport.strictMapper();
    public record GenerationPolicy(String contract, String imageTransferMode, long requestTimeoutMillis, String structuredTextUseCaseCode, int maximumTextChars, int maximumInlineImageBytes, int maximumInlineTotalBytes) {
        public GenerationPolicy {
            if (!"direct-final-v1".equals(contract) || !("URL".equals(imageTransferMode) || "INLINE".equals(imageTransferMode))
                    || requestTimeoutMillis < 1 || structuredTextUseCaseCode == null || structuredTextUseCaseCode.isBlank() || maximumTextChars < 1 || maximumInlineImageBytes < 1 || maximumInlineTotalBytes < maximumInlineImageBytes) throw invalid();
        }
    }
    public record Binding(AiModelProfile profile, List<AiProviderCapability> capabilities) {
        public Binding {
            Objects.requireNonNull(profile);
            capabilities = capabilities.stream().distinct().sorted().toList();
            if (!capabilities.contains(AiProviderCapability.STRUCTURED_OUTPUT)) throw invalid();
        }
    }
    public record Dependency(AiUseCase useCase, AiPromptTemplate template, String templateContentDigest, Binding binding) {
        public Dependency {
            Objects.requireNonNull(useCase); Objects.requireNonNull(template); Objects.requireNonNull(binding);
            FileParseDebugRecords.digest(templateContentDigest);
            if (!useCase.appId().equals(template.appId()) || !useCase.useCaseCode().equals(template.useCaseCode())
                    || !useCase.modelProfileCode().equals(binding.profile().code())
                    || template.status() == AiPromptTemplate.Status.DRAFT
                    || !templateContentDigest.equals(contentDigest(template))) throw invalid();
        }
        public FileParseDebugPlan.Route route() { return new FileParseDebugPlan.Route("ai",binding.profile().providerCode(),binding.profile().code()); }
    }
    public FileParseDebugAiDependencies {
        if (version != 1) throw invalid();
        Objects.requireNonNull(scope); Objects.requireNonNull(mode); Objects.requireNonNull(generationPolicy);
        FileParseDebugRecords.digest(targetDigest);
        dependencies = dependencies.stream().sorted(Comparator.comparing(value -> value.useCase().useCaseCode())).toList();
        if (dependencies.size() > 100 || dependencies.stream().map(value -> value.useCase().useCaseCode()).distinct().count() != dependencies.size()
                || mode == Mode.RULE_REPLAY && !dependencies.isEmpty()) throw invalid();
        for (var dependency : dependencies) {
            if (!scope.sourceAppId().equals(dependency.useCase().appId())
                    || dependency.useCase().tenantId() != null && !scope.tenantId().equals(dependency.useCase().tenantId())
                    || dependency.template().tenantId() != null && !scope.tenantId().equals(dependency.template().tenantId())) throw invalid();
        }
    }
    public Dependency require(String code) {
        return dependencies.stream().filter(value -> value.useCase().useCaseCode().equals(code)).findFirst().orElseThrow(FileParseDebugAiDependencies::invalid);
    }
    public List<FileParseDebugPlan.Route> routes() { return dependencies.stream().map(Dependency::route).distinct().sorted(Comparator.comparing(FileParseDebugPlan.Route::provider).thenComparing(FileParseDebugPlan.Route::profile)).toList(); }
    public JsonNode canonicalSnapshot() {
        ObjectNode value = JSON.valueToTree(this);
        for (var dependency : value.path("dependencies")) {
            ((ObjectNode) dependency.path("template")).remove("active");
            var profile = (ObjectNode) dependency.path("binding").path("profile");
            var sorted = JSON.createArrayNode();
            java.util.stream.StreamSupport.stream(profile.path("inputModalities").spliterator(),false)
                    .map(JsonNode::asText).sorted().forEach(sorted::add);
            profile.set("inputModalities",sorted);
        }
        return value;
    }
    public String digest() { return CanonicalJson.sha256Hex(canonicalSnapshot()); }
    public JsonNode evaluationDefinition() { return JSON.createObjectNode().set(KEY,canonicalSnapshot()); }
    public static FileParseDebugAiDependencies parse(JsonNode evaluationDefinition) {
        try {
            var value = evaluationDefinition.path(KEY);
            if (!value.isObject()) throw invalid();
            QualityJsonBounds.requireBounded(value,32,50_000,(int) FileParseDebugRecords.MAXIMUM_OUTPUT_BYTES);
            return JSON.treeToValue(value,FileParseDebugAiDependencies.class);
        } catch (RuntimeException failure) { throw invalid(); }
    }
    /** Publication state and maintenance counters may change; executable immutable content may not. */
    public static String contentDigest(AiPromptTemplate template) {
        var value = (ObjectNode) JSON.valueToTree(template);
        value.remove(List.of("status","active","versionNo","createdBy","updatedBy","createdAt","updatedAt"));
        value.set("variableSchemaJson",JSON.readTree(template.variableSchemaJson()));
        value.set("outputJsonSchema",JSON.readTree(template.outputJsonSchema()));
        return CanonicalJson.sha256Hex(value);
    }
    public static IllegalArgumentException invalid() { return new IllegalArgumentException("FILE_PARSE_DEBUG_AI_DEPENDENCIES_INVALID"); }
}
