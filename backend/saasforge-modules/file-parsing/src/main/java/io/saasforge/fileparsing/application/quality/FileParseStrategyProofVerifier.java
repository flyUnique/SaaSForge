package io.saasforge.fileparsing.application.quality;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseUnitFailure;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration;
import io.saasforge.fileparsing.core.quality.ExtractionStrategyResults;
import io.saasforge.fileparsing.core.quality.FileParseContentFailureException;
import io.saasforge.fileparsing.core.quality.QualityJsonBounds;
import io.saasforge.fileparsing.core.quality.PostQualityConfiguration;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** Private complete-prefix proof; all execution and artifact authority is reloaded from the scoped repositories. */
public final class FileParseStrategyProofVerifier {
    public static final String PROOF_KEY = "_fileParseStrategyProof";
    private final Supplier<FileParseExecutionUnitRepository> units;
    private final FileParseContentFailureWitnesses witnesses;
    private final ObjectMapper mapper;
    private final io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner planner;
    private final FileParseFlowUnitProofVerifier flows;

    public FileParseStrategyProofVerifier(Supplier<FileParseExecutionUnitRepository> units,
            Supplier<FileParseArtifactRepository> artifacts, ObjectMapper mapper) {
        this(units, artifacts, mapper, null);
    }
    public FileParseStrategyProofVerifier(Supplier<FileParseExecutionUnitRepository> units,
            Supplier<FileParseArtifactRepository> artifacts, ObjectMapper mapper, io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner planner) {
        this(units, artifacts, mapper, planner, null);
    }
    public FileParseStrategyProofVerifier(Supplier<FileParseExecutionUnitRepository> units,
            Supplier<FileParseArtifactRepository> artifacts, ObjectMapper mapper,
            io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner planner, FileParseFlowUnitProofVerifier flows) {
        this.flows = flows;
        this.planner = planner;
        this.units = Objects.requireNonNull(units);
        this.mapper = Objects.requireNonNull(mapper);
        this.witnesses = new FileParseContentFailureWitnesses(artifacts, mapper);
    }

    public io.saasforge.fileparsing.core.flow.FileParseUnitPlan expectedStrategy(FileParseUnitSnapshot root,
            ExtractionStrategyConfiguration.Strategy strategy, io.saasforge.fileparsing.core.stage.FileParseProcessorContext preparation) {
        if (planner != null) return planner.strategy(root, strategy, preparation);
        if (strategy.inputRecipe() != null) throw new IllegalArgumentException("derived input planner is unavailable");
        return ExtractionStrategyConfiguration.childPlan(root.plan(), strategy, mapper);
    }
    public io.saasforge.fileparsing.core.flow.FileParseUnitPlan expectedRepair(FileParseUnitSnapshot root,
            io.saasforge.fileparsing.core.quality.PostQualityConfiguration.Round round) {
        if (planner != null) return planner.repair(root, round, null);
        if (round.inputRecipe() != null) throw new IllegalArgumentException("derived input planner is unavailable");
        return io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner.originalRepair(root, round, mapper);
    }
    public FileParseUnitFailure captureFailure(FileParseUnitSnapshot root, FileParseUnitSnapshot child,
            FileParseContentFailureException claim) {
        var strategy = ExtractionStrategyConfiguration.parseFrozenRoot(root.plan(), mapper).stream()
                .filter(value -> ExtractionStrategyConfiguration.childPlan(root.plan(), value, mapper).unitCode().equals(child.plan().unitCode()))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("unknown failure strategy"));
        if (!samePlan(child, expectedStrategy(root, strategy, null))) throw new IllegalArgumentException("content failure input plan changed");
        return witnesses.capture(root, child, claim);
    }
    public void verifyFailure(FileParseUnitSnapshot root, FileParseUnitSnapshot child, ExtractionStrategyConfiguration.Strategy strategy) {
        if (strategy.onContentFailure().isEmpty() || child.contentFailure() == null
                || !strategy.onContentFailure().containsAll(child.contentFailure().evidence().reasons())
                || !samePlan(child, expectedStrategy(root, strategy, null)))
            throw new IllegalArgumentException("terminal content failure is not authorized by its frozen strategy");
        witnesses.verify(root, child);
    }

    public Map<String, Object> proof(FileParseUnitSnapshot root, List<FileParseUnitSnapshot> prefix) {
        if (prefix.isEmpty() || prefix.size() > 4) throw new IllegalArgumentException("strategy proof requires a complete prefix");
        return Map.of("version", "1", "scope", Map.of("tenantId", root.scope().tenantId().toString(),
                        "sourceAppId", root.scope().sourceAppId().toString(), "requestId", root.scope().requestId().toString()),
                "rootUnitId", root.unitId().toString(), "rootPlanDigest", CanonicalJson.sha256Hex(mapper.valueToTree(root.plan())),
                "selectedUnitCode", prefix.getLast().plan().unitCode(), "attempts", prefix.stream().map(this::entry).toList());
    }

    public boolean required(FileParseProfileVersion profile) {
        return required(profile, mapper);
    }
    public static boolean required(FileParseProfileVersion profile, ObjectMapper mapper) {
        if (profile.stageConfig().stream().anyMatch(stage -> !stage.skipped() &&
                io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.isHost(FileParseStageCode.EXTRACT,
                        stage.processorCode(), stage.processorVersion()))) return true;
        return profile.stageConfig().stream().filter(s -> !s.skipped() && s.stageCode() == FileParseStageCode.EXTRACT
                && ExtractionStrategyConfiguration.STRATEGY_PROCESSOR.equals(s.processorCode()) && "1".equals(s.processorVersion()))
                .anyMatch(s -> ExtractionStrategyConfiguration.parse(s.safeParameters(), mapper).stream().anyMatch(strategy -> !strategy.onContentFailure().isEmpty() || strategy.inputRecipe() != null));
    }

    public void verifyGroup(FileParseExecutionScope scope, Long groupId, FileParseProfileVersion target, long generation) {
        if (groupId == null || !scope.sourceAppId().equals(target.appId()))
            throw new IllegalArgumentException("strategy proof requires its scoped group");
        var stage = target.stageConfig().stream().filter(s -> !s.skipped() && s.stageCode() == FileParseStageCode.EXTRACT)
                .findFirst().orElseThrow(() -> new IllegalArgumentException("strategy extraction profile is missing"));
        var roots = units.get().findByRequest(scope).stream().filter(root -> groupId.equals(root.plan().groupId())).toList();
        if (roots.isEmpty() || roots.size() > 4096) throw new IllegalArgumentException("strategy proof has no bounded root set");
        if (io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.isHost(stage)) {
            if (flows == null) throw new IllegalStateException("Flow unit source proof verifier is unavailable");
            for (var root : roots) flows.verifyRoot(scope, root, target, generation);
            return;
        }
        for (var root : roots) {
            var plan = root.plan();
            var parameters = new LinkedHashMap<>(plan.parameters());
            parameters.remove("_fileParseDecision");
            if (!scope.equals(root.scope()) || root.generation() > generation || root.attempt() < 1
                    || plan.kind() != FileParseUnitKind.ROOT || plan.parentUnitCode() != null)
                throw new IllegalArgumentException("strategy root scope or generation is invalid");
            if (!target.profileVersionId().equals(plan.profileVersionId()) || !target.businessHandlerCode().equals(plan.businessHandlerCode()))
                throw new IllegalArgumentException("strategy root Profile or Handler binding changed");
            if (!stage.processorCode().equals(plan.processorCode()) || !stage.processorVersion().equals(plan.processorVersion()))
                throw new IllegalArgumentException("strategy root processor binding changed");
            if (!CanonicalJson.sha256Hex(mapper.valueToTree(stage.safeParameters())).equals(CanonicalJson.sha256Hex(mapper.valueToTree(parameters))))
                throw new IllegalArgumentException("strategy root parameters differ from its published group profile");
            witnesses.verifyInput(root, target.contentHash());
            verifyRoot(root);
        }
    }

    public void verifyRoot(FileParseUnitSnapshot root) {
        var strategies = ExtractionStrategyConfiguration.parseFrozenRoot(root.plan(), mapper);
        if (strategies.stream().allMatch(s -> s.onContentFailure().isEmpty() && s.inputRecipe() == null)) return;
        requireSucceeded(root);
        var proof = root.result().path(PROOF_KEY);
        QualityJsonBounds.requireBounded(proof, 8, 256, 16_384);
        QualityJsonBounds.requireObject(proof, Set.of("version", "scope", "rootUnitId", "rootPlanDigest", "selectedUnitCode", "attempts"));
        var entries = proof.path("attempts");
        if (!entries.isArray() || entries.isEmpty() || entries.size() > strategies.size())
            throw new IllegalArgumentException("strategy proof is incomplete");
        var attempts = units.get().findAttempts(root.scope(), root.plan().unitCode()).stream()
                .collect(Collectors.toMap(a -> a.plan().unitCode(), a -> a));
        var prefix = new java.util.ArrayList<FileParseUnitSnapshot>();
        for (int i = 0; i < entries.size(); i++) {
            var strategy = strategies.get(i);
            var expected = expectedStrategy(root, strategy, null);
            var child = attempts.get(expected.unitCode());
            if (child == null || !root.scope().equals(child.scope()) || !samePlan(child, expected)
                    || child.generation() > root.generation() || child.parentAttempt() == null || child.parentAttempt() > root.attempt())
                throw new IllegalArgumentException("strategy proof skipped an actual frozen attempt");
            boolean selected = i == entries.size() - 1;
            if (child.state() == FileParseUnitSnapshot.State.FAILED) {
                if (selected) throw new IllegalArgumentException("selected strategy must have succeeded");
                verifyFailure(root, child, strategy);
            } else {
                requireSucceeded(child);
                requireNoBlockingIssues(root, child.result());
                var accepted = ExtractionStrategyResults.decision(child.result(), root.plan().groupId(), strategy, mapper).accepted();
                if (accepted != selected) throw new IllegalArgumentException("strategy proof does not select the first accepted result");
                if (selected && !ExtractionStrategyResults.candidate(root.result(), root.plan().groupId())
                        .equals(ExtractionStrategyResults.candidate(child.result(), root.plan().groupId())))
                    throw new IllegalArgumentException("root candidate differs from its actual selected attempt");
            }
            prefix.add(child);
        }
        if (!mapper.valueToTree(proof(root, prefix)).equals(proof)) throw new IllegalArgumentException("strategy prefix proof identity changed");
    }

    public void verifyRepairFlow(FileParseUnitSnapshot root, FileParseUnitSnapshot repair, PostQualityConfiguration.Round round,
            FileParseProfileVersion policySource, long maximumGeneration) {
        if (!round.usesFlowHost()) return;
        if (flows == null) throw new IllegalStateException("Flow repair source proof verifier is unavailable");
        flows.verifyRepair(root.scope(), root, repair, policySource, round, maximumGeneration);
    }

    private Map<String, Object> entry(FileParseUnitSnapshot child) {
        String digest = child.state() == FileParseUnitSnapshot.State.SUCCEEDED ? child.resultDigest()
                : child.contentFailure() == null ? null : child.contentFailure().digest();
        if (digest == null) throw new IllegalArgumentException("strategy proof requires actual terminal facts");
        return Map.of("unitId", child.unitId().toString(), "unitCode", child.plan().unitCode(), "state", child.state().name(), "digest", digest);
    }
    private boolean samePlan(FileParseUnitSnapshot child, io.saasforge.fileparsing.core.flow.FileParseUnitPlan plan) {
        return CanonicalJson.sha256Hex(mapper.valueToTree(child.plan())).equals(CanonicalJson.sha256Hex(mapper.valueToTree(plan)));
    }
    private void requireSucceeded(FileParseUnitSnapshot unit) {
        if (unit.state() != FileParseUnitSnapshot.State.SUCCEEDED || unit.result() == null
                || !CanonicalJson.sha256Hex(unit.result()).equals(unit.resultDigest()))
            throw new IllegalArgumentException("strategy proof requires an intact successful unit");
    }
    private void requireNoBlockingIssues(FileParseUnitSnapshot root, JsonNode result) {
        var issues = result.path("_fileParseUnitIssues");
        if (issues.isMissingNode()) return;
        if (!issues.isArray()) throw new IllegalArgumentException("invalid persisted strategy issues");
        for (var issue : issues) {
            var value = mapper.treeToValue(issue, io.saasforge.fileparsing.core.workspace.FileParseIssue.class);
            if (!root.scope().tenantId().equals(value.tenantId()) || !root.scope().sourceAppId().equals(value.sourceAppId())
                    || !root.scope().requestId().equals(value.requestId()) || value.groupId() != null && !root.plan().groupId().equals(value.groupId())
                    || value.blocking()) throw new IllegalArgumentException("strategy proof contains a blocking or foreign issue");
        }
    }
}
