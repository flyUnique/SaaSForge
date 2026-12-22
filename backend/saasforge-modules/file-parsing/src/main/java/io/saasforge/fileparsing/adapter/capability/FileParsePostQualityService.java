package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.application.flow.FileParseUnitExecutionService;
import io.saasforge.common.json.JsonValues;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.quality.FileParseQualityAssessment;
import io.saasforge.fileparsing.core.quality.PostQualityConfiguration;
import io.saasforge.fileparsing.core.quality.PostQualityProjection;
import io.saasforge.fileparsing.core.stage.FileParseArtifactRelationWrite;
import io.saasforge.fileparsing.core.stage.FileParseArtifactWrite;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseIssue;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseDocumentProfilePort;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.StoreFileParseArtifactCommand;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/** Runs bounded quality repair before the ordinary business match; no business writes occur here. */
public final class FileParsePostQualityService {
    public static final String PROOF = "_fileParseQualityProof";
    public static final String PENDING = "_fileParsePendingQuality";
    private final Supplier<FileParseExecutionUnitRepository> units;
    private final Supplier<FileParseUnitExecutionService> execution;
    private final FileParseDocumentProfilePort profiles;
    private final Supplier<FileParseProcessorRegistry> processors;
    private final Supplier<FileParseArtifactPort> artifacts;
    private final ObjectMapper mapper;
    private final PostQualityProjection projection;
    private final io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner planner;
    private final io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry transforms;
    private final Supplier<io.saasforge.fileparsing.application.quality.FileParseQualityFlowProjectionService> flowProjections;

    public FileParsePostQualityService(FileParseExecutionUnitRepository units, FileParseUnitExecutionService execution,
            FileParseDocumentProfilePort profiles, Supplier<FileParseProcessorRegistry> processors,
            FileParseArtifactPort artifacts, ObjectMapper mapper) {
        this(() -> units, () -> execution, profiles, processors, () -> artifacts, mapper);
        Objects.requireNonNull(units);
        Objects.requireNonNull(execution);
        Objects.requireNonNull(artifacts);
    }

    public FileParsePostQualityService(Supplier<FileParseExecutionUnitRepository> units,
            Supplier<FileParseUnitExecutionService> execution, FileParseDocumentProfilePort profiles,
            Supplier<FileParseProcessorRegistry> processors, Supplier<FileParseArtifactPort> artifacts, ObjectMapper mapper) {
        this(units, execution, profiles, processors, artifacts, mapper,
                io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.builtins(mapper));
    }
    public FileParsePostQualityService(Supplier<FileParseExecutionUnitRepository> units,
            Supplier<FileParseUnitExecutionService> execution, FileParseDocumentProfilePort profiles,
            Supplier<FileParseProcessorRegistry> processors, Supplier<FileParseArtifactPort> artifacts, ObjectMapper mapper,
            io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry transforms) {
        this(units, execution, profiles, processors, artifacts, mapper, transforms, null);
    }
    public FileParsePostQualityService(Supplier<FileParseExecutionUnitRepository> units,
            Supplier<FileParseUnitExecutionService> execution, FileParseDocumentProfilePort profiles,
            Supplier<FileParseProcessorRegistry> processors, Supplier<FileParseArtifactPort> artifacts, ObjectMapper mapper,
            io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry transforms, io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner planner) {
        this(units, execution, profiles, processors, artifacts, mapper, transforms, planner, (io.saasforge.fileparsing.application.quality.FileParseQualityFlowProjectionService) null);
    }
    public FileParsePostQualityService(Supplier<FileParseExecutionUnitRepository> units,
            Supplier<FileParseUnitExecutionService> execution, FileParseDocumentProfilePort profiles,
            Supplier<FileParseProcessorRegistry> processors, Supplier<FileParseArtifactPort> artifacts, ObjectMapper mapper,
            io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry transforms,
            io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner planner,
            io.saasforge.fileparsing.application.quality.FileParseQualityFlowProjectionService flows) {
        this(units, execution, profiles, processors, artifacts, mapper, transforms, planner, () -> flows);
    }
    public FileParsePostQualityService(Supplier<FileParseExecutionUnitRepository> units,
            Supplier<FileParseUnitExecutionService> execution, FileParseDocumentProfilePort profiles,
            Supplier<FileParseProcessorRegistry> processors, Supplier<FileParseArtifactPort> artifacts, ObjectMapper mapper,
            io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry transforms,
            io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner planner,
            Supplier<io.saasforge.fileparsing.application.quality.FileParseQualityFlowProjectionService> flows) {
        this.flowProjections = Objects.requireNonNull(flows);
        this.planner = planner;
        this.transforms = Objects.requireNonNull(transforms);
        this.units = Objects.requireNonNull(units);
        this.execution = Objects.requireNonNull(execution);
        this.profiles = Objects.requireNonNull(profiles);
        this.processors = Objects.requireNonNull(processors);
        this.artifacts = Objects.requireNonNull(artifacts);
        this.mapper = Objects.requireNonNull(mapper);
        this.projection = new PostQualityProjection(mapper, transforms);
    }

    public Prepared prepare(FileParseProcessorContext context,
            Function<AssessmentInput, List<GroupDecision>> assessor) {
        var scope = new FileParseExecutionScope(context.tenantId(), context.sourceAppId(), context.requestId());
        Map<String, FileParseUnitSnapshot> roots = new LinkedHashMap<>();
        for (var unit : units.get().findByRequest(scope).stream().sorted(java.util.Comparator.comparing(value -> value.plan().unitCode())).toList()) {
            if (!scope.equals(unit.scope()) || unit.plan().kind() != FileParseUnitKind.ROOT
                    || unit.state() != FileParseUnitSnapshot.State.SUCCEEDED
                    || !CanonicalJson.sha256Hex(unit.result()).equals(unit.resultDigest())
                    || roots.putIfAbsent(unit.plan().unitCode(), unit) != null) {
                throw new IllegalArgumentException("post-quality requires exact successful scoped root units");
            }
        }
        if (roots.size() > FileParseExecutionUnitRepository.MAXIMUM_FREEZE_BATCH_SIZE)
            throw new IllegalArgumentException("post-quality root budget exceeded");
        var request = context.requireWorkspace().request();
        var rootProfile = profiles.resolve(scope, null, request.profileVersionId());
        requireProfile(scope, rootProfile, request.profileVersionId());
        var targets = profiles.resolveForGroups(scope, roots.values().stream().map(value -> value.plan().groupId()).distinct().toList(),
                request.profileVersionId());
        for (var root : roots.values()) {
            var target = targets.get(root.plan().groupId());
            requireProfile(scope, target, root.plan().profileVersionId());
            if (!root.plan().businessHandlerCode().equals(target.businessHandlerCode()))
                throw new IllegalArgumentException("post-quality target Handler changed");
        }
        boolean repairConfigured = PostQualityConfiguration.required(rootProfile)
                || targets.values().stream().anyMatch(PostQualityConfiguration::required);
        if (!repairConfigured || roots.isEmpty()) {
            var decisions = List.copyOf(assessor.apply(new AssessmentInput(context.safeInputs(), roots, List.of())));
            for (var decision : decisions) {
                var allowed = roots.entrySet().stream().filter(entry -> Objects.equals(decision.groupId(), entry.getValue().plan().groupId()))
                        .map(Map.Entry::getKey).collect(java.util.stream.Collectors.toSet());
                decision.assessment().requireAllowedRoots(allowed);
                if (decision.assessment().decision() != FileParseQualityAssessment.Decision.ACCEPT || repairConfigured)
                    throw new FileParseStageExecutionException("FILE_PARSE_POST_QUALITY_REJECTED", false);
            }
            if (decisions.isEmpty()) throw new IllegalArgumentException("quality assessment must cover candidates");
            return new Prepared(context.safeInputs(), List.of());
        }
        PostQualityConfiguration.validateReplayStages(rootProfile, transforms);
        Map<Long, List<PostQualityConfiguration.Round>> policies = new LinkedHashMap<>();
        for (var entry : targets.entrySet()) {
            var rounds = PostQualityConfiguration.parse(PostQualityConfiguration.matchParameters(entry.getValue(), rootProfile), mapper);
            for (var round : rounds) validateDelegate(round);
            policies.put(entry.getKey(), rounds);
        }
        requireSources(context, roots);
        Map<String, FileParseUnitSnapshot> selected = new LinkedHashMap<>(roots);
        Map<Long, Integer> usedRounds = new LinkedHashMap<>();
        Set<Long> created = new LinkedHashSet<>();
        List<Map<String, Object>> history = new ArrayList<>();
        recoverFrozen(context, scope, roots, policies, selected, usedRounds, created);
        for (int iteration = 0; iteration <= 2 * targets.size(); iteration++) {
            PostQualityProjection.Result projected;
            if (io.saasforge.fileparsing.application.quality.FileParseQualityFlowProjectionService.required(rootProfile, targets, transforms)) {
                var flows = flowProjections.get();
                if (flows == null) throw new IllegalArgumentException("FLOW_QUALITY_PROJECTION_UNAVAILABLE");
                projected = flows.generate(context, rootProfile, targets, roots, selected);
            } else projected = projection.projectWithRoots(rootProfile, targets, selected, roots, null);
            Map<String, Object> payload = projectedPayload(context, selected, projected);
            var decisions = List.copyOf(assessor.apply(new AssessmentInput(payload, selected, projected.pending())));
            Map<Long, LinkedHashMap<String, String>> requested = new LinkedHashMap<>();
            Set<Long> seen = new HashSet<>();
            boolean rejected = false;
            for (var decision : decisions) {
                if (!targets.containsKey(decision.groupId()) || !seen.add(decision.groupId()))
                    throw new IllegalArgumentException("quality decisions must cover exact frozen groups once");
                Set<String> allowed = roots.entrySet().stream().filter(entry -> decision.groupId().equals(entry.getValue().plan().groupId()))
                        .map(Map.Entry::getKey).collect(java.util.stream.Collectors.toSet());
                decision.assessment().requireAllowedRoots(allowed);
                rejected |= decision.assessment().decision() == FileParseQualityAssessment.Decision.REJECT;
                var repairs = requested.computeIfAbsent(decision.groupId(), ignored -> new LinkedHashMap<>());
                decision.assessment().repairs().forEach(repair -> repairs.put(repair.unitCode(), repair.reasonCode()));
            }
            if (!seen.equals(targets.keySet())) throw new IllegalArgumentException("quality assessment omitted a frozen group");
            for (var finding : projected.pending()) requested.get(finding.groupId()).putIfAbsent(finding.unitCode(), "MAPPING_CONVERSION_INVALID");
            boolean blocking = !projected.problems().isEmpty() || context.requireWorkspace().issues().stream().anyMatch(FileParseIssue::blocking)
                    || selected.values().stream().anyMatch(this::blockingUnitIssues);
            Map<String, Object> decisionEvidence = new LinkedHashMap<>();
            decisionEvidence.put("iteration", iteration);
            decisionEvidence.put("decisions", mapper.valueToTree(decisions));
            decisionEvidence.put("pending", pendingPayload(projected.pending()));
            decisionEvidence.put("blocking", blocking);
            decisionEvidence.put("selected", selectedReferences(selected));
            decisionEvidence.put("candidateDigest", CanonicalJson.sha256Hex(mapper.valueToTree(payload.get(FileParseCandidateGroupPayloads.NORMALIZED))));
            Long decisionArtifactId = storeDecision(context, roots, decisionEvidence);
            created.add(decisionArtifactId);
            history.add(Map.of("iteration", iteration, "evidenceArtifactId", decisionArtifactId.toString(),
                    "decisionDigest", CanonicalJson.sha256Hex(mapper.valueToTree(decisionEvidence))));
            if (rejected) throw new FileParseStageExecutionException("FILE_PARSE_POST_QUALITY_REJECTED", false);
            if (blocking) throw new FileParseStageExecutionException("FILE_PARSE_POST_QUALITY_BLOCKED", false);
            requested.values().removeIf(Map::isEmpty);
            if (requested.isEmpty()) {
                payload.put(PROOF, proof(targets, selected, projected));
                payload.put("_fileParseQualityHistory", List.copyOf(history));
                return new Prepared(payload, List.copyOf(created));
            }
            List<FileParseUnitPlan> plans = new ArrayList<>();
            for (var group : requested.entrySet()) {
                int roundIndex = usedRounds.getOrDefault(group.getKey(), 0);
                var rounds = policies.get(group.getKey());
                if (roundIndex >= rounds.size()) throw new FileParseStageExecutionException("FILE_PARSE_POST_QUALITY_EXHAUSTED", false);
                var round = rounds.get(roundIndex);
                for (String code : group.getValue().keySet()) plans.add(repairPlan(roots.get(code), round, context));
                usedRounds.put(group.getKey(), roundIndex + 1);
            }
            // Repository transactions freeze/claim/complete; recognition runs outside those transactions.
            var repaired = io.saasforge.fileparsing.application.flow.FileParseUnitBatches.requireComplete(execution.get().execute(context, plans));
            acceptRepairs(scope, plans, repaired, selected, created);
        }
        throw new FileParseStageExecutionException("FILE_PARSE_POST_QUALITY_EXHAUSTED", false);
    }

    /** A frozen child is the durable selection of a round; business reads cannot choose it again. */
    private void recoverFrozen(FileParseProcessorContext context, FileParseExecutionScope scope,
            Map<String, FileParseUnitSnapshot> roots, Map<Long, List<PostQualityConfiguration.Round>> policies,
            Map<String, FileParseUnitSnapshot> selected, Map<Long, Integer> usedRounds, Set<Long> created) {
        Map<Long, Map<Integer, List<FileParseUnitSnapshot>>> frozen = new java.util.TreeMap<>();
        Set<String> seen = new HashSet<>();
        for (var root : roots.values()) {
            var rounds = policies.get(root.plan().groupId());
            for (var child : units.get().findAttempts(scope, root.plan().unitCode())) {
                if (child.plan().kind() == FileParseUnitKind.STRATEGY) continue;
                int roundIndex = -1;
                for (int index = 0; index < rounds.size(); index++) {
                    if (!io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner.originalRepair(root, rounds.get(index), mapper)
                            .unitCode().equals(child.plan().unitCode())) continue;
                    if (samePlan(repairPlan(root, rounds.get(index), null), child.plan())) {
                        roundIndex = index;
                        break;
                    }
                }
                if (child.plan().kind() != FileParseUnitKind.REPAIR || !scope.equals(child.scope()) || roundIndex < 0
                        || !seen.add(child.plan().unitCode())
                        || child.attempt() > 0 && !Objects.equals(child.parentAttempt(), child.plan().repairSource().parentAttempt())
                        || child.state() == FileParseUnitSnapshot.State.SUCCEEDED
                            && !CanonicalJson.sha256Hex(child.result()).equals(child.resultDigest())) {
                    throw new IllegalArgumentException("persisted repair changed its exact frozen round, root source or result");
                }
                frozen.computeIfAbsent(root.plan().groupId(), ignored -> new java.util.TreeMap<>())
                        .computeIfAbsent(roundIndex, ignored -> new ArrayList<>()).add(child);
            }
        }
        // Validate the complete history before issuing any remote call. A later same-group round
        // is only reachable after every selected child of the earlier round has succeeded.
        for (var group : frozen.entrySet()) {
            int highest = Collections.max(group.getValue().keySet());
            for (int index = 0; index <= highest; index++) {
                var children = group.getValue().get(index);
                if (children == null || children.isEmpty() || index < highest && children.stream()
                        .anyMatch(child -> child.state() != FileParseUnitSnapshot.State.SUCCEEDED)) {
                    throw new IllegalArgumentException("persisted repair rounds have a gap or an incomplete predecessor");
                }
            }
            usedRounds.put(group.getKey(), highest + 1);
        }
        for (int roundIndex = 0; roundIndex < 2; roundIndex++) {
            List<FileParseUnitPlan> incomplete = new ArrayList<>();
            for (var group : frozen.values()) {
                for (var child : group.getOrDefault(roundIndex, List.of())) {
                    if (child.state() == FileParseUnitSnapshot.State.SUCCEEDED) {
                        selected.put(child.plan().parentUnitCode(), child);
                        created.addAll(child.createdArtifactIds());
                    } else incomplete.add(child.plan());
                }
            }
            if (!incomplete.isEmpty()) acceptRepairs(scope, incomplete, io.saasforge.fileparsing.application.flow.FileParseUnitBatches.requireComplete(execution.get().execute(context, incomplete)), selected, created);
        }
    }

    private void acceptRepairs(FileParseExecutionScope scope, List<FileParseUnitPlan> plans,
            List<FileParseUnitSnapshot> repaired, Map<String, FileParseUnitSnapshot> selected, Set<Long> created) {
        if (repaired.size() != plans.size()) throw new IllegalArgumentException("repair results omitted frozen plans");
        Map<String, FileParseUnitPlan> expected = plans.stream().collect(java.util.stream.Collectors.toMap(FileParseUnitPlan::unitCode, value -> value));
        for (var child : repaired) {
            var plan = expected.remove(child.plan().unitCode());
            if (plan == null || !samePlan(plan, child.plan()) || !scope.equals(child.scope())
                    || child.state() != FileParseUnitSnapshot.State.SUCCEEDED
                    || !CanonicalJson.sha256Hex(child.result()).equals(child.resultDigest())
                    || !Objects.equals(child.parentAttempt(), plan.repairSource().parentAttempt())) {
                throw new IllegalArgumentException("repair result changed its frozen identity or source facts");
            }
            selected.put(plan.parentUnitCode(), child);
            created.addAll(child.createdArtifactIds());
        }
    }

    private boolean samePlan(FileParseUnitPlan expected, FileParseUnitPlan actual) {
        return CanonicalJson.sha256Hex(mapper.valueToTree(expected)).equals(CanonicalJson.sha256Hex(mapper.valueToTree(actual)));
    }

    private void validateDelegate(PostQualityConfiguration.Round round) {
        var delegate = processors.get().require(round.processorCode(), round.processorVersion(), FileParseExecutionTarget.IN_PROCESS);
        if (delegate.stageCode() != FileParseStageCode.EXTRACT) throw new IllegalArgumentException("quality repair delegate must extract");
        var schema = com.networknt.schema.SchemaRegistry.withDialect(com.networknt.schema.dialect.Draft202012.getInstance())
                .getSchema(delegate.descriptor().safeParameterSchema());
        if (!schema.validate(mapper.valueToTree(round.parameters())).isEmpty())
            throw new IllegalArgumentException("quality repair delegate parameters violate registered schema");
    }

    private FileParseUnitPlan repairPlan(FileParseUnitSnapshot root, PostQualityConfiguration.Round round, FileParseProcessorContext preparation) {
        if (planner != null) return planner.repair(root, round, preparation);
        if (round.inputRecipe() != null) throw new IllegalArgumentException("derived input planner unavailable");
        return io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner.originalRepair(root, round, mapper);
    }

    private Map<String, Object> projectedPayload(FileParseProcessorContext context, Map<String, FileParseUnitSnapshot> selected,
            PostQualityProjection.Result projected) {
        Map<String, Object> result = new LinkedHashMap<>(context.safeInputs());
        for (String field : List.of(PROOF, PENDING, "_fileParseQualityHistory", "extractedCandidate", "normalizedCandidate",
                "candidate", "cleanedUnitCandidates", "mappedUnitCandidates", FileParseCandidateGroupPayloads.EXTRACTED)) result.remove(field);
        result.put(FileParseCandidateGroupPayloads.NORMALIZED, projected.candidates().entrySet().stream()
                .map(entry -> Map.of("groupId", entry.getKey().toString(), "candidate", entry.getValue())).toList());
        result.put("extractedUnitCandidates", selected.entrySet().stream().map(entry -> Map.of("unitCode", entry.getKey(),
                "groupId", entry.getValue().plan().groupId().toString(), "candidate", DocumentExtractionAttemptProcessor.candidate(
                        entry.getValue().result(), entry.getValue().plan().groupId()))).toList());
        result.put("transformationTraces", projected.traces());
        result.put("_fileParseTransformExecutions", projected.executions());
        result.remove(io.saasforge.fileparsing.application.quality.FileParseQualityFlowProjectionService.PROOFS);
        if (!projected.flowProofs().isEmpty()) result.put(io.saasforge.fileparsing.application.quality.FileParseQualityFlowProjectionService.PROOFS, projected.flowProofs());
        result.put(PENDING, pendingPayload(projected.pending()));
        Map<String, Integer> scores = new LinkedHashMap<>();
        selected.values().forEach(unit -> scores.merge(unit.plan().groupId().toString(),
                io.saasforge.fileparsing.core.business.FileParseCandidateMetadata.qualityScore(unit.result().get("qualityScore")), Math::min));
        result.put("groupQualityScores", scores);
        return result;
    }

    private List<Map<String, Object>> pendingPayload(List<PostQualityProjection.Pending> pending) {
        return pending.stream().map(value -> value.payload(mapper)).toList();
    }

    private Map<String, Object> proof(Map<Long, FileParseProfileVersion> targets, Map<String, FileParseUnitSnapshot> selected,
            PostQualityProjection.Result projected) {
        List<Map<String, Object>> groups = new ArrayList<>();
        for (var group : projected.candidates().entrySet()) groups.add(Map.of("groupId", group.getKey().toString(),
                "profileVersionId", targets.get(group.getKey()).profileVersionId().toString(),
                "candidateDigest", CanonicalJson.sha256Hex(group.getValue()), "selected", selected.entrySet().stream()
                        .filter(entry -> group.getKey().equals(entry.getValue().plan().groupId()))
                        .map(entry -> Map.of("rootUnitCode", entry.getKey(), "unitCode", entry.getValue().plan().unitCode(),
                                "resultDigest", entry.getValue().resultDigest())).toList()));
        return Map.of("version", "1", "decision", "ACCEPT", "groups", List.copyOf(groups));
    }

    private List<Map<String, Object>> selectedReferences(Map<String, FileParseUnitSnapshot> selected) {
        return selected.entrySet().stream().map(entry -> Map.<String, Object>of("rootUnitCode", entry.getKey(),
                "unitCode", entry.getValue().plan().unitCode(), "resultDigest", entry.getValue().resultDigest())).toList();
    }

    private boolean blockingUnitIssues(FileParseUnitSnapshot unit) {
        JsonNode issues = unit.result().get("_fileParseUnitIssues");
        if (issues == null) return false;
        List<FileParseIssue> retained = mapper.convertValue(issues, new TypeReference<List<FileParseIssue>>() { });
        for (var issue : retained) if (!unit.scope().tenantId().equals(issue.tenantId())
                || !unit.scope().sourceAppId().equals(issue.sourceAppId()) || !unit.scope().requestId().equals(issue.requestId())
                || issue.groupId() != null && !unit.plan().groupId().equals(issue.groupId()))
            throw new IllegalArgumentException("quality unit issues changed scope");
        return retained.stream().anyMatch(FileParseIssue::blocking);
    }

    private void requireProfile(FileParseExecutionScope scope, FileParseProfileVersion profile, Long id) {
        if (profile == null || !scope.sourceAppId().equals(profile.appId()) || !id.equals(profile.profileVersionId()))
            throw new IllegalArgumentException("quality Profile must be the exact frozen App binding");
    }

    private void requireSources(FileParseProcessorContext context, Map<String, FileParseUnitSnapshot> roots) {
        for (var root : roots.values()) for (Long id : root.plan().artifactIds()) {
            var source = context.requireWorkspace().artifacts().stream().filter(value -> id.equals(value.artifactId())).findFirst().orElseThrow();
            if (!context.tenantId().equals(source.tenantId()) || !context.sourceAppId().equals(source.sourceAppId())
                    || !context.requestId().equals(source.requestId()) || context.requireWorkspace().groupItems().stream().noneMatch(item ->
                    id.equals(item.artifactId()) && root.plan().groupId().equals(item.groupId())))
                throw new IllegalArgumentException("quality repair source is outside its frozen group");
        }
    }

    private Long storeDecision(FileParseProcessorContext context, Map<String, FileParseUnitSnapshot> roots, Map<String, Object> details) {
        var evidence = mapper.valueToTree(Map.of("version", "1", "requestGeneration", context.requireWorkspace().request().versionNo(),
                "quality", details));
        byte[] bytes = CanonicalJson.toCanonicalBytes(evidence);
        if (bytes.length > 4 * 1024 * 1024) throw new IllegalArgumentException("quality evidence byte budget exceeded");
        String digest = CanonicalJson.sha256Hex(evidence);
        var stored = artifacts.get().storeArtifact(new StoreFileParseArtifactCommand(context.tenantId(), context.sourceAppId(), context.requestId(),
                FileParseArtifactRole.EVIDENCE, "application/json", bytes, "post-quality:" + context.tenantId() + ":" + context.sourceAppId()
                + ":" + context.requestId() + ":" + digest));
        String actorRef = "file-parse-quality:" + context.stageReceiptId();
        var artifact = context.requireWorkspaceWriter().addArtifact(new FileParseArtifactWrite(context.tenantId(), context.sourceAppId(),
                context.requestId(), null, context.stageReceiptId(), FileParseArtifactRole.EVIDENCE, stored.fileCode(), stored.contentType(),
                stored.sizeBytes(), stored.checksumSha256(), null, null, null, null, false, true,
                Map.of("kind", "POST_QUALITY_DECISION", "canonicalDigest", digest), "SYSTEM", null, actorRef));
        roots.values().stream().flatMap(unit -> unit.plan().artifactIds().stream()).distinct().forEach(source ->
                context.requireWorkspaceWriter().addArtifactRelation(new FileParseArtifactRelationWrite(context.tenantId(), context.sourceAppId(),
                        context.requestId(), source, artifact.artifactId(), FileParseArtifactRelationType.EVIDENCE_OF, 0, "SYSTEM", null, actorRef)));
        return artifact.artifactId();
    }

    public record AssessmentInput(Map<String, Object> payload, Map<String, FileParseUnitSnapshot> selected,
            List<PostQualityProjection.Pending> pending) {
        public AssessmentInput {
            payload = JsonValues.immutableMap(payload, "quality assessment payload");
            selected = Collections.unmodifiableMap(new LinkedHashMap<>(selected));
            pending = List.copyOf(pending);
        }
    }
    public record GroupDecision(Long groupId, FileParseQualityAssessment assessment) {
        public GroupDecision { Objects.requireNonNull(assessment); }
    }
    public record Prepared(Map<String, Object> payload, List<Long> artifactIds) {
        public Prepared {
            payload = JsonValues.immutableMap(payload, "quality prepared payload");
            artifactIds = List.copyOf(artifactIds);
        }
    }
}
