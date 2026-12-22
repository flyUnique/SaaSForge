package io.saasforge.fileparsing.core.debug;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.transform.FileParseProjectionBounds;
import io.saasforge.fileparsing.core.transform.FileParseProjectionDescriptor;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.util.List;
import java.util.Objects;

/** Semantic evaluation identity. Source identities are references, never claimed debug execution identities. */
public record FileParseDebugTechnicalPlan(int version, FileParseDebugRecords.Mode mode, String sourceDigest,
        String targetDigest, String implementationDigest, FileParseProjectionDescriptor.Limits limits, JsonNode outputSchema, List<StageDefinition> stages,
        List<Root> roots) {
    public static final String KEY = "technicalPlan";
    public record Input(Long artifactId, Long producerUnitId, FileParseArtifactRole role, List<Long> sourceArtifactIds) {
        public Input { positive(artifactId); Objects.requireNonNull(role); if (producerUnitId != null) positive(producerUnitId);
            else if (role != FileParseArtifactRole.NATIVE_TEXT) throw invalid(); sourceArtifactIds = ids(sourceArtifactIds); }
    }
    public record Call(String location, List<Long> inputArtifactIds, StageDefinition extraction, FileParsePreprocessRecipe inputRecipe,
            JsonNode outputSchema, List<FileParseDebugPlan.Route> routes,
            io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration.Strategy strategy, Integer pageIndex) {
        public Call(String location, List<Long> inputArtifactIds, StageDefinition extraction, FileParsePreprocessRecipe inputRecipe,
                JsonNode outputSchema, List<FileParseDebugPlan.Route> routes) {
            this(location,inputArtifactIds,extraction,inputRecipe,outputSchema,routes,null,null);
        }
        public Call(String location, List<Long> inputArtifactIds, StageDefinition extraction, FileParsePreprocessRecipe inputRecipe,
                JsonNode outputSchema, List<FileParseDebugPlan.Route> routes,
                io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration.Strategy strategy) {
            this(location,inputArtifactIds,extraction,inputRecipe,outputSchema,routes,strategy,null);
        }
        public Call {
            if (pageIndex != null && (pageIndex < 0 || pageIndex >= 10000 || inputArtifactIds.size() != 1)) throw invalid();
            if (location == null || !location.matches("[A-Za-z0-9_.:-]{1,200}")) throw invalid();
            inputArtifactIds = ids(inputArtifactIds); Objects.requireNonNull(extraction);
            if (outputSchema == null || !outputSchema.isObject()) throw invalid();
            outputSchema = outputSchema.deepCopy(); routes = List.copyOf(routes);
            if (routes.stream().distinct().count() != routes.size()) throw invalid();
        }
        public Call withStrategy(io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration.Strategy value) {
            return new Call(location,inputArtifactIds,extraction,inputRecipe,outputSchema,routes,value,pageIndex);
        }
        @Override public JsonNode outputSchema() { return outputSchema.deepCopy(); }
        public String digest() { return CanonicalJson.sha256Hex(new JsonMapper().valueToTree(this)); }
    }
    public record Root(String rootCode, Long sourceGroupId, Long sourceUnitId, List<Long> pageArtifactIds,
            List<Input> replayInputs, List<FileParseVerifiedDebugSource.Preprocess> sourceRecipes, List<Call> calls) {
        public Root {
            if (rootCode == null || !rootCode.matches("[A-Za-z0-9_.:-]{1,160}")) throw invalid();
            if (sourceGroupId != null) positive(sourceGroupId);
            if (sourceUnitId != null) positive(sourceUnitId);
            if ((sourceGroupId == null) != (sourceUnitId == null)) throw invalid();
            pageArtifactIds = ids(pageArtifactIds); replayInputs = List.copyOf(replayInputs);
            sourceRecipes = List.copyOf(sourceRecipes); calls = List.copyOf(calls);
            if (calls.isEmpty() || calls.size() > 20_000 || calls.stream().map(Call::location).distinct().count() != calls.size()) throw invalid();
        }
        public Call require(CallSelection selected) {
            if (!rootCode.equals(selected.rootCode())) throw invalid();
            var call = calls.stream().filter(value -> value.location().equals(selected.location())).findFirst().orElseThrow(FileParseDebugTechnicalPlan::invalid);
            if (!call.digest().equals(selected.callDigest())) throw invalid();
            return call;
        }
    }
    public record CallSelection(FileParseDebugPlan.Selection side, String rootCode, String location, String callDigest) {
        public CallSelection { Objects.requireNonNull(side); Objects.requireNonNull(rootCode); Objects.requireNonNull(location); FileParseDebugRecords.digest(callDigest); }
    }
    public FileParseDebugTechnicalPlan {
        if (version != 1 || mode == null || limits == null || outputSchema == null || !outputSchema.isObject()) throw invalid();
        FileParseDebugRecords.digest(sourceDigest); FileParseDebugRecords.digest(targetDigest); FileParseDebugRecords.digest(implementationDigest);
        outputSchema = outputSchema.deepCopy(); stages = List.copyOf(stages); roots = List.copyOf(roots);
        if (roots.isEmpty() || roots.size() > 4096 || roots.stream().map(Root::rootCode).distinct().count() != roots.size()) throw invalid();
        if (mode == FileParseDebugRecords.Mode.RULE_REPLAY && roots.stream().anyMatch(root -> root.replayInputs().isEmpty()
                || root.calls().stream().anyMatch(call -> !call.routes().isEmpty()))) throw invalid();
    }
    @Override public JsonNode outputSchema() { return outputSchema.deepCopy(); }
    public String digest() { return CanonicalJson.sha256Hex(new JsonMapper().valueToTree(this)); }
    public Call require(CallSelection selection) { return roots.stream().filter(root -> root.rootCode().equals(selection.rootCode()))
            .findFirst().orElseThrow(FileParseDebugTechnicalPlan::invalid).require(selection); }
    public static FileParseDebugTechnicalPlan parse(FileParseDebugPlan plan) {
        var node = plan.evaluationDefinition().path(KEY);
        FileParseProjectionBounds.requireEnvelope(node, FileParseProjectionDescriptor.Limits.DEFAULT);
        var result = new JsonMapper().treeToValue(node,FileParseDebugTechnicalPlan.class);
        if (!result.sourceDigest().equals(plan.sourceDigest()) || !result.targetDigest().equals(plan.target().digest())) throw invalid();
        return result;
    }
    private static List<Long> ids(List<Long> values) {
        values = List.copyOf(values);
        if (values.isEmpty() || values.size() > 20_000 || values.stream().distinct().count() != values.size()) throw invalid();
        values.forEach(FileParseDebugTechnicalPlan::positive); return values;
    }
    private static void positive(Long value) { if (value == null || value < 1) throw invalid(); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("FILE_PARSE_DEBUG_TECHNICAL_PLAN_INVALID"); }
}
