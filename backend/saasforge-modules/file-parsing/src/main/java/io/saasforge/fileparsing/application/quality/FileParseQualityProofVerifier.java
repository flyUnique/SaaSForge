package io.saasforge.fileparsing.application.quality;

import io.saasforge.common.json.LongValueContract;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.quality.PostQualityConfiguration;
import io.saasforge.fileparsing.core.quality.PostQualityProjection;
import io.saasforge.fileparsing.core.quality.QualityJsonBounds;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.port.FileParseDocumentProfilePort;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/** Read-only final gate: persisted scoped stage proof and actual durable results are the authority. */
public final class FileParseQualityProofVerifier {
    public static final String PROOF_KEY = "_fileParseQualityProof";
    public static final String PENDING_KEY = "_fileParsePendingQuality";
    private final Supplier<FileParseStageReceiptRepository> receipts;
    private final Supplier<FileParseExecutionUnitRepository> units;
    private final FileParseDocumentProfilePort profiles;
    private final ObjectMapper mapper;
    private final PostQualityProjection projection;
    private final io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry transforms;
    private final FileParseStrategyProofVerifier strategyProofs;
    private final Supplier<FileParseQualityFlowProjectionService> flowProjections;

    public FileParseQualityProofVerifier(FileParseStageReceiptRepository receipts, FileParseExecutionUnitRepository units,
            FileParseDocumentProfilePort profiles, ObjectMapper mapper, FileParseStrategyProofVerifier strategyProofs) {
        this(() -> Objects.requireNonNull(receipts), () -> Objects.requireNonNull(units), profiles, mapper, strategyProofs);
    }

    public FileParseQualityProofVerifier(Supplier<FileParseStageReceiptRepository> receipts,
            Supplier<FileParseExecutionUnitRepository> units, FileParseDocumentProfilePort profiles, ObjectMapper mapper,
            FileParseStrategyProofVerifier strategyProofs) {
        this(receipts, units, profiles, mapper, strategyProofs,
                io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.builtins(mapper));
    }
    public FileParseQualityProofVerifier(Supplier<FileParseStageReceiptRepository> receipts,
            Supplier<FileParseExecutionUnitRepository> units, FileParseDocumentProfilePort profiles, ObjectMapper mapper,
            FileParseStrategyProofVerifier strategyProofs,
            io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry transforms) {
        this(receipts, units, profiles, mapper, strategyProofs, transforms, (FileParseQualityFlowProjectionService) null);
    }
    public FileParseQualityProofVerifier(Supplier<FileParseStageReceiptRepository> receipts,
            Supplier<FileParseExecutionUnitRepository> units, FileParseDocumentProfilePort profiles, ObjectMapper mapper,
            FileParseStrategyProofVerifier strategyProofs,
            io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry transforms,
            FileParseQualityFlowProjectionService flows) {
        this(receipts, units, profiles, mapper, strategyProofs, transforms, () -> flows);
    }
    public FileParseQualityProofVerifier(Supplier<FileParseStageReceiptRepository> receipts,
            Supplier<FileParseExecutionUnitRepository> units, FileParseDocumentProfilePort profiles, ObjectMapper mapper,
            FileParseStrategyProofVerifier strategyProofs,
            io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry transforms,
            Supplier<FileParseQualityFlowProjectionService> flows) {
        this.flowProjections = Objects.requireNonNull(flows);
        this.transforms = Objects.requireNonNull(transforms);
        this.receipts = Objects.requireNonNull(receipts);
        this.units = Objects.requireNonNull(units);
        this.profiles = Objects.requireNonNull(profiles);
        this.mapper = Objects.requireNonNull(mapper);
        this.projection = new PostQualityProjection(mapper, transforms);
        this.strategyProofs = Objects.requireNonNull(strategyProofs);
    }

    public void verifyForBuild(FileParseProcessorContext context, Long groupId, JsonNode candidate, FileParseProfileVersion target) {
        var scope = new FileParseExecutionScope(context.tenantId(), context.sourceAppId(), context.requestId());
        JsonNode verified = verify(scope, context.requireWorkspace().request(), groupId, target);
        if (verified == null) return;
        if (context.requireWorkspace().issues().stream().anyMatch(issue -> issue.blocking())
                || candidate == null || !CanonicalJson.sha256Hex(verified).equals(CanonicalJson.sha256Hex(candidate))) {
            throw rejected();
        }
    }

    /** Reviewed JSON is intentionally absent: authorized human edits still receive current schema/business validation. */
    public void verifyForAdoption(FileParseExecutionScope scope, FileParseRequestSnapshot request, Long groupId, FileParseProfileVersion target) {
        verify(scope, request, groupId, target);
    }

    private JsonNode verify(FileParseExecutionScope scope, FileParseRequestSnapshot request, Long groupId, FileParseProfileVersion suppliedTarget) {
        try {
            var flows = flowProjections.get();
            if (!scope.equals(new FileParseExecutionScope(request.tenantId(), request.sourceAppId(), request.requestId()))) throw rejected();
            var rootProfile = profiles.resolve(scope, null, request.profileVersionId());
            requireProfile(rootProfile, scope, request.profileVersionId());
            if (!request.profileCode().equals(rootProfile.profileCode()) || !request.businessHandlerCode().equals(rootProfile.businessHandlerCode())) throw rejected();
            var target = groupId == null ? rootProfile : profiles.resolve(scope, groupId, request.profileVersionId());
            requireProfile(target, scope, target == null ? null : target.profileVersionId());
            if (suppliedTarget != null && (!target.profileVersionId().equals(suppliedTarget.profileVersionId())
                    || !target.appId().equals(suppliedTarget.appId()) || !target.contentHash().equals(suppliedTarget.contentHash())
                    || !target.businessHandlerCode().equals(suppliedTarget.businessHandlerCode()))) throw rejected();
            // Strategy authority is independent of whether post-quality repair is configured.
            boolean strategyRequired = strategyProofs.required(target);
            if (strategyRequired) strategyProofs.verifyGroup(scope, groupId, target, request.versionNo());
            if (!PostQualityConfiguration.required(rootProfile) && !PostQualityConfiguration.required(target)) {
                boolean transformRequired = rootProfile.stageConfig().stream().anyMatch(stage -> !stage.skipped()
                        && (io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.STAGES.contains(stage.stageCode()) || stage.stageCode()==FileParseStageCode.NORMALIZE));
                if (!strategyRequired && !transformRequired) return null;
                Map<String, FileParseUnitSnapshot> selected = new LinkedHashMap<>();
                for (var unit : units.get().findByRequest(scope).stream()
                        .filter(unit -> Objects.equals(groupId, unit.plan().groupId()))
                        .sorted(Comparator.comparing(unit -> unit.plan().unitCode())).toList()) {
                    succeeded(unit, scope, request.versionNo());
                    if (selected.putIfAbsent(unit.plan().unitCode(), unit) != null) throw rejected();
                }
                if (selected.isEmpty() && transformRequired) return verifyStandaloneTransforms(scope, request, rootProfile, target, groupId);
                PostQualityProjection.Result projected;
                if (FileParseQualityFlowProjectionService.requiredInitial(rootProfile, Map.of(groupId, target), transforms)) {
                    if (flows == null) throw rejected();
                    projected = flows.verifyInitial(scope, request, rootProfile, Map.of(groupId, target), selected);
                } else projected = projection.project(rootProfile, Map.of(groupId, target), selected);
                if (!projected.pending().isEmpty() || projected.problems().stream().anyMatch(problem -> problem.blocking())
                        || !projected.candidates().containsKey(groupId)) throw rejected();
                if (transformRequired) {
                    var saved = payload(authoritativeTransformReceipt(scope, rootProfile), request.profileVersionId());
                    var subset = ((tools.jackson.databind.node.ObjectNode) saved).deepCopy();
                    var facts = subset.putArray("_fileParseTransformExecutions");
                    for (JsonNode fact : saved.path("_fileParseTransformExecutions")) {
                        boolean relevant = false;
                        for (JsonNode code : fact.path("roots")) relevant |= selected.containsKey(code.asText());
                        if (relevant) facts.add(fact);
                    }
                    verifyExecutions(subset, projected);
                    if (!CanonicalJson.sha256Hex(candidate(saved, groupId, saved.has("normalizedCandidateGroups")
                            ? saved.path("normalizedCandidateGroups").size() : 1)).equals(CanonicalJson.sha256Hex(projected.candidates().get(groupId)))) throw rejected();
                }
                return projected.candidates().get(groupId);
            }
            if (groupId == null) throw rejected();
            PostQualityConfiguration.validateReplayStages(rootProfile, transforms);
            var receipt = authoritativeReceipt(scope);
            JsonNode payload = payload(receipt, request.profileVersionId());
            if (payload.has(PENDING_KEY) && (!payload.path(PENDING_KEY).isArray() || !payload.path(PENDING_KEY).isEmpty())) throw rejected();
            JsonNode proof = payload.path(PROOF_KEY);
            QualityJsonBounds.requireBounded(proof, 16, 100000, 1_048_576);
            keys(proof, Set.of("version", "decision", "groups"));
            if (!proof.path("version").isString() || !"1".equals(proof.path("version").stringValue())
                    || !proof.path("decision").isString() || !"ACCEPT".equals(proof.path("decision").stringValue())
                    || !proof.path("groups").isArray() || proof.path("groups").isEmpty() || proof.path("groups").size() > 200) throw rejected();
            Map<String, FileParseUnitSnapshot> roots = new LinkedHashMap<>();
            Map<Long, FileParseProfileVersion> targetProfiles = new LinkedHashMap<>();
            for (var root : units.get().findByRequest(scope)) {
                succeeded(root, scope, receipt.requestGeneration());
                var plan = root.plan();
                if (plan.kind() != FileParseUnitKind.ROOT || plan.parentUnitCode() != null || plan.repairSource() != null
                        || roots.putIfAbsent(plan.unitCode(), root) != null) throw rejected();
                var bound = targetProfiles.computeIfAbsent(plan.groupId(), id -> profiles.resolve(scope, id, request.profileVersionId()));
                requireProfile(bound, scope, plan.profileVersionId());
                if (!bound.businessHandlerCode().equals(plan.businessHandlerCode())) throw rejected();
            }
            if (roots.isEmpty() || roots.size() > 4096 || !targetProfiles.containsKey(groupId)) throw rejected();
            Map<String, FileParseUnitSnapshot> selected = new LinkedHashMap<>();
            Map<Long, JsonNode> acceptedCandidates = new LinkedHashMap<>();
            for (JsonNode group : proof.path("groups")) {
                keys(group, Set.of("groupId", "profileVersionId", "candidateDigest", "selected"));
                Long id = id(group.path("groupId"));
                var bound = targetProfiles.get(id);
                if (bound == null || !bound.profileVersionId().equals(id(group.path("profileVersionId")))
                        || !group.path("selected").isArray() || group.path("selected").isEmpty() || group.path("selected").size() > 4096) throw rejected();
                JsonNode persistedCandidate = candidate(payload, id, targetProfiles.size());
                if (!digest(group.path("candidateDigest")).equals(CanonicalJson.sha256Hex(persistedCandidate))
                        || acceptedCandidates.putIfAbsent(id, persistedCandidate) != null) throw rejected();
                for (JsonNode selection : group.path("selected")) {
                    keys(selection, Set.of("rootUnitCode", "unitCode", "resultDigest"));
                    String rootCode = code(selection.path("rootUnitCode"));
                    var root = roots.get(rootCode);
                    if (root == null || !id.equals(root.plan().groupId()) || selected.containsKey(rootCode)) throw rejected();
                    String selectedCode = code(selection.path("unitCode"));
                    FileParseUnitSnapshot actual = root;
                    if (!selectedCode.equals(rootCode)) {
                        var attempts = units.get().findAttempts(scope, rootCode).stream().filter(unit -> selectedCode.equals(unit.plan().unitCode())).toList();
                        if (attempts.size() != 1) throw rejected();
                        actual = attempts.getFirst();
                        repair(actual, root, scope, receipt.requestGeneration(), rootProfile, bound);
                    }
                    if (!digest(selection.path("resultDigest")).equals(actual.resultDigest())) throw rejected();
                    selected.put(rootCode, actual);
                }
            }
            if (!selected.keySet().equals(roots.keySet()) || !acceptedCandidates.keySet().equals(targetProfiles.keySet())) throw rejected();
            PostQualityProjection.Result recomputed;
            if (FileParseQualityFlowProjectionService.required(rootProfile, targetProfiles, transforms)) {
                if (flows == null) throw rejected();
                recomputed = flows.verify(scope, request, receipt, rootProfile, targetProfiles, roots, selected,
                        payload.path(FileParseQualityFlowProjectionService.PROOFS));
            } else {
                if (payload.has(FileParseQualityFlowProjectionService.PROOFS)
                        && (!payload.path(FileParseQualityFlowProjectionService.PROOFS).isArray() || !payload.path(FileParseQualityFlowProjectionService.PROOFS).isEmpty())) throw rejected();
                recomputed = projection.projectWithRoots(rootProfile, targetProfiles, selected, roots, null);
            }
            if (!recomputed.pending().isEmpty() || recomputed.problems().stream().anyMatch(problem -> problem.blocking())
                    || !recomputed.candidates().keySet().equals(acceptedCandidates.keySet())) throw rejected();
            if (payload.has("_fileParseTransformExecutions") || targetProfiles.values().stream().anyMatch(bound -> customTransforms(rootProfile, bound))) verifyExecutions(payload, recomputed);
            for (var entry : acceptedCandidates.entrySet()) {
                if (!CanonicalJson.sha256Hex(entry.getValue()).equals(CanonicalJson.sha256Hex(recomputed.candidates().get(entry.getKey())))) throw rejected();
            }
            return recomputed.candidates().get(groupId).deepCopy();
        } catch (IllegalArgumentException invalid) {
            var failure = rejected(); failure.initCause(invalid); throw failure;
        }
    }

    private JsonNode verifyStandaloneTransforms(FileParseExecutionScope scope, FileParseRequestSnapshot request,
            FileParseProfileVersion root, FileParseProfileVersion target, Long groupId) {
        var flows = flowProjections.get();
        var stages = root.stageConfig().stream().filter(stage -> !stage.skipped()
                && (io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.STAGES.contains(stage.stageCode())
                    || stage.stageCode() == FileParseStageCode.NORMALIZE))
                .sorted(Comparator.comparingInt(stage -> stage.stageCode().ordinal())).toList();
        boolean hasNormalize = stages.stream().anyMatch(stage -> stage.stageCode() == FileParseStageCode.NORMALIZE);
        var receipt = hasNormalize ? authoritativeStageReceipt(scope, stages.getLast()) : authoritativeTransformReceipt(scope, root);
        if (receipt.requestGeneration() > request.versionNo()) throw rejected();
        JsonNode saved = payload(receipt, request.profileVersionId());
        var facts = saved.path("_fileParseTransformExecutions");
        if (!facts.isArray()) {
            if (hasNormalize && facts.isMissingNode() && stages.stream().noneMatch(stage -> io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.STAGES.contains(stage.stageCode())))
                facts = mapper.createArrayNode();
            else throw rejected();
        }
        String rootCode = groupId == null ? "request" : "group-" + groupId;
        JsonNode current = null;
        FileParseStageReceiptSnapshot previousReceipt = null;
        List<JsonNode> verifiedFacts = new java.util.ArrayList<>();
        for (var stage : stages) {
            FileParseStageReceiptSnapshot actual = null;
            JsonNode stagePayload = null;
            if (hasNormalize) {
                actual = authoritativeStageReceipt(scope, stage);
                if (previousReceipt == null && stage.stageCode() == FileParseStageCode.NORMALIZE) {
                    var preceding = root.stageConfig().stream().filter(value -> !value.skipped() && value.stageCode().ordinal() < stage.stageCode().ordinal())
                            .max(Comparator.comparingInt(value -> value.stageCode().ordinal()));
                    if (preceding.isPresent()) previousReceipt = authoritativeStageReceipt(scope, preceding.orElseThrow());
                }
                if (actual.requestGeneration() > request.versionNo()
                        || previousReceipt != null && (!actual.inputDigest().equals(previousReceipt.outputDigest())
                            || actual.stageOrder() <= previousReceipt.stageOrder()
                            || actual.requestGeneration() < previousReceipt.requestGeneration()
                            || !actual.asyncJobId().equals(previousReceipt.asyncJobId()))) throw rejected();
                stagePayload = payload(actual, request.profileVersionId());
            }
            if (stage.stageCode() == FileParseStageCode.NORMALIZE) {
                // NORMALIZE is an ordinary stage, not a pure-plugin replay. Its exact successful receipt
                // and incoming receipt digest are the authority for this legitimate intermediate change.
                requireRetainedFacts(stagePayload, verifiedFacts, rootCode);
                var overrides=target.stageConfig().stream().filter(value->!value.skipped() && value.stageCode()==FileParseStageCode.NORMALIZE).toList();
                if(overrides.size()>1)throw rejected();var effective=overrides.isEmpty()?stage:overrides.getFirst();
                if(io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.isHost(effective)) {
                    if(flows==null || groupId==null)throw rejected();
                    var incoming=current==null && previousReceipt!=null?precedingCandidate(payload(previousReceipt,request.profileVersionId()),groupId):current;
                    var accepted=flows.verifyStandaloneNormalization(scope,request,root,target,effective,groupId,incoming,verifiedFacts);
                    current=accepted.candidate();
                    if(!CanonicalJson.sha256Hex(current).equals(CanonicalJson.sha256Hex(stageCandidate(stagePayload,groupId))))throw rejected();
                } else current = stageCandidate(stagePayload, groupId);
                previousReceipt = actual;
                continue;
            }
            var effective = transforms.effectiveStage(stage, target);
            if (io.saasforge.fileparsing.core.transform.FileParseCleaningRules.isRuleClean(effective)) throw rejected();
            if (io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.isHost(effective)) {
                if (flows == null) throw rejected();
                var accepted = flows.verifyStandalone(scope, request, root, target, effective, groupId, current, verifiedFacts);
                current = accepted.candidate(); verifiedFacts.clear(); verifiedFacts.addAll(accepted.executions());
                if (actual == null) { actual = authoritativeStageReceipt(scope, stage); stagePayload = payload(actual, request.profileVersionId()); }
                requireRetainedFacts(stagePayload, verifiedFacts, rootCode);
                if (!CanonicalJson.sha256Hex(current).equals(CanonicalJson.sha256Hex(stageCandidate(stagePayload, groupId)))) throw rejected();
                if (hasNormalize) previousReceipt = actual;
                continue;
            }
            var matches = relevantFacts(facts, rootCode).stream()
                    .filter(fact -> fact.path("binding").path("stage").asText().equals(stage.stageCode().name())).toList();
            if (matches.size() != 1) throw rejected();
            var fact = matches.getFirst();
            keys(fact, Set.of("binding", "input", "roots", "inputDigest", "resultDigest"));
            if (!CanonicalJson.sha256Hex(mapper.valueToTree(transforms.binding(effective))).equals(CanonicalJson.sha256Hex(fact.path("binding")))) throw rejected();
            var input = mapper.convertValue(fact.path("input"), io.saasforge.fileparsing.core.transform.FileParseProjectionInput.class);
            if (input.candidates().size() != 1 || !rootCode.equals(input.candidates().getFirst().rootCode())
                    || !CanonicalJson.sha256Hex(mapper.valueToTree(input)).equals(digest(fact.path("inputDigest")))) throw rejected();
            if (current != null) {
                JsonNode expected = current;
                JsonNode collectAt = mapper.valueToTree(effective.safeParameters()).path("rules").path("collectAt");
                if (stage.stageCode() == FileParseStageCode.AGGREGATE && collectAt.isString()) {
                    var wrapper = mapper.createObjectNode();
                    io.saasforge.fileparsing.core.transform.TransformRules.set(wrapper, collectAt.asText(), mapper.createArrayNode().add(current));
                    expected = wrapper;
                }
                if (!CanonicalJson.sha256Hex(expected).equals(CanonicalJson.sha256Hex(input.candidates().getFirst().value()))) throw rejected();
            }
            var result = transforms.execute(effective, input);
            if (!CanonicalJson.sha256Hex(mapper.valueToTree(result)).equals(digest(fact.path("resultDigest")))
                    || result.problems().stream().anyMatch(problem -> problem.blocking() || problem.repair() != null)) throw rejected();
            current = result.value();
            verifiedFacts.add(fact);
            if (hasNormalize) {
                requireRetainedFacts(stagePayload, verifiedFacts, rootCode);
                if (!CanonicalJson.sha256Hex(current).equals(CanonicalJson.sha256Hex(stageCandidate(stagePayload, groupId)))) throw rejected();
                previousReceipt = actual;
            }
        }
        requireRetainedFacts(saved, verifiedFacts, rootCode);
        if (current == null || !CanonicalJson.sha256Hex(current).equals(CanonicalJson.sha256Hex(stageCandidate(saved, groupId)))) throw rejected();
        return current;
    }

    private static JsonNode stageCandidate(JsonNode payload, Long groupId) {
        return candidate(payload, groupId, payload.has("normalizedCandidateGroups") ? payload.path("normalizedCandidateGroups").size() : 1);
    }

    private static List<JsonNode> relevantFacts(JsonNode facts, String rootCode) {
        List<JsonNode> relevant = new java.util.ArrayList<>();
        for (var fact : facts) if (fact.path("roots").isArray() && fact.path("roots").size() == 1
                && rootCode.equals(fact.path("roots").path(0).asText())) relevant.add(fact);
        return relevant;
    }

    private static void requireRetainedFacts(JsonNode payload, List<JsonNode> verified, String rootCode) {
        var facts = payload.path("_fileParseTransformExecutions");
        if (verified.isEmpty()) {
            if (facts.isMissingNode() || facts.isArray() && facts.isEmpty()) return;
            throw rejected();
        }
        if (!facts.isArray() || !relevantFacts(facts, rootCode).stream().map(CanonicalJson::toCanonicalString).sorted().toList()
                .equals(verified.stream().map(CanonicalJson::toCanonicalString).sorted().toList())) throw rejected();
    }

    private boolean customTransforms(FileParseProfileVersion root, FileParseProfileVersion target) {
        return root.stageConfig().stream().filter(stage -> !stage.skipped()
                && io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.STAGES.contains(stage.stageCode()))
                .map(stage -> transforms.effectiveStage(stage, target))
                .anyMatch(stage -> !io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.isBuiltin(stage.processorCode()));
    }

    private void verifyExecutions(JsonNode payload, PostQualityProjection.Result recomputed) {
        var saved = payload.path("_fileParseTransformExecutions");
        if (!saved.isArray()) throw rejected();
        var actual = new java.util.ArrayList<String>();
        saved.forEach(value -> actual.add(CanonicalJson.toCanonicalString(value)));
        var expected = recomputed.executions().stream().map(CanonicalJson::toCanonicalString).sorted().toList();
        if (!actual.stream().sorted().toList().equals(expected)) throw rejected();
    }

    private FileParseStageReceiptSnapshot authoritativeTransformReceipt(FileParseExecutionScope scope, FileParseProfileVersion root) {
        var stage = root.stageConfig().stream().filter(value -> !value.skipped()
                && (io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.STAGES.contains(value.stageCode()) || value.stageCode()==FileParseStageCode.NORMALIZE))
                .max(Comparator.comparingInt(value -> value.stageCode().ordinal())).orElseThrow(FileParseQualityProofVerifier::rejected);
        return authoritativeStageReceipt(scope, stage);
    }

    private FileParseStageReceiptSnapshot authoritativeStageReceipt(FileParseExecutionScope scope,
            io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition stage) {
        var matches = receipts.get().findByRequestId(scope.tenantId(), scope.sourceAppId(), scope.requestId()).stream()
                .filter(receipt -> receipt.stageCode() == stage.stageCode()).toList();
        var latest = matches.stream().max(Comparator.comparingInt(FileParseStageReceiptSnapshot::stageAttempt))
                .orElseThrow(FileParseQualityProofVerifier::rejected);
        if (matches.stream().filter(receipt -> receipt.stageAttempt() == latest.stageAttempt()).count() != 1) throw rejected();
        if (!scope.tenantId().equals(latest.tenantId()) || !scope.sourceAppId().equals(latest.sourceAppId())
                || !scope.requestId().equals(latest.requestId()) || latest.status() != FileParseStageReceiptStatus.SUCCEEDED
                || stage.stageCode() != FileParseStageCode.NORMALIZE && latest.executionTarget() != FileParseExecutionTarget.IN_PROCESS
                || !stage.processorCode().equals(latest.processorCode()) || !stage.processorVersion().equals(latest.processorVersion())
                || latest.outputRedactedAt() != null || latest.stageOutput() == null) throw rejected();
        return latest;
    }

    private FileParseStageReceiptSnapshot authoritativeReceipt(FileParseExecutionScope scope) {
        var matches = receipts.get().findByRequestId(scope.tenantId(), scope.sourceAppId(), scope.requestId()).stream()
                .filter(receipt -> receipt.stageCode() == FileParseStageCode.BUSINESS_MATCH).toList();
        var latest = matches.stream().max(Comparator.comparingInt(FileParseStageReceiptSnapshot::stageAttempt)).orElseThrow(FileParseQualityProofVerifier::rejected);
        if (matches.stream().filter(receipt -> receipt.stageAttempt() == latest.stageAttempt()).count() != 1
                || !scope.tenantId().equals(latest.tenantId()) || !scope.sourceAppId().equals(latest.sourceAppId())
                || !scope.requestId().equals(latest.requestId()) || latest.status() != FileParseStageReceiptStatus.SUCCEEDED
                || latest.executionTarget() != FileParseExecutionTarget.IN_PROCESS || !"business-handler.match".equals(latest.processorCode())
                || !"2".equals(latest.processorVersion()) || latest.outputRedactedAt() != null || latest.stageOutput() == null) throw rejected();
        return latest;
    }

    private JsonNode payload(FileParseStageReceiptSnapshot receipt, Long rootProfileId) {
        return new io.saasforge.fileparsing.application.pipeline.FileParseStageProofPayloads(mapper).read(receipt, rootProfileId);
    }

    private void repair(FileParseUnitSnapshot child, FileParseUnitSnapshot root, FileParseExecutionScope scope, long maximumGeneration,
            FileParseProfileVersion rootProfile, FileParseProfileVersion target) {
        succeeded(child, scope, maximumGeneration);
        var plan = child.plan();
        var parent = root.plan();
        var source = plan.repairSource();
        if (plan.kind() != FileParseUnitKind.REPAIR || !parent.unitCode().equals(plan.parentUnitCode()) || source == null
                || !parent.groupId().equals(plan.groupId()) || !parent.profileVersionId().equals(plan.profileVersionId())
                || !parent.businessHandlerCode().equals(plan.businessHandlerCode())
                || child.generation() < root.generation()
                || plan.derivedInputBinding() != null && plan.derivedInputBinding().sources().stream().anyMatch(binding -> binding.generation() > child.generation())
                || child.parentAttempt() == null || child.parentAttempt() != root.attempt()
                || source.parentGeneration() != root.generation() || source.parentAttempt() != root.attempt()
                || !source.parentResultDigest().equals(root.resultDigest())) throw rejected();
        var rounds = PostQualityConfiguration.parse(PostQualityConfiguration.matchParameters(target, rootProfile), mapper);
        var exactRound = rounds.stream().filter(round -> io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner.originalRepair(root, round, mapper)
                .unitCode().equals(plan.unitCode()) && CanonicalJson.sha256Hex(mapper.valueToTree(strategyProofs.expectedRepair(root, round))).equals(CanonicalJson.sha256Hex(mapper.valueToTree(plan)))
                && plan.processorCode().equals(round.processorCode())
                && plan.processorVersion().equals(round.processorVersion())
                && CanonicalJson.sha256Hex(mapper.valueToTree(plan.parameters())).equals(CanonicalJson.sha256Hex(mapper.valueToTree(round.parameters())))
                && plan.unitCode().equals("repair-" + CanonicalJson.sha256Hex(mapper.valueToTree(List.of(parent.unitCode(), round.code(),
                        root.generation(), root.attempt(), root.resultDigest()))))).findFirst().orElseThrow(FileParseQualityProofVerifier::rejected);
        strategyProofs.verifyRepairFlow(root, child, exactRound, PostQualityConfiguration.matchSource(target, rootProfile), maximumGeneration);
    }

    private static void succeeded(FileParseUnitSnapshot unit, FileParseExecutionScope scope, long maximumGeneration) {
        if (unit == null || !scope.equals(unit.scope()) || unit.state() != FileParseUnitSnapshot.State.SUCCEEDED || unit.attempt() < 1
                || unit.generation() > maximumGeneration || unit.result() == null || unit.resultDigest() == null
                || !unit.resultDigest().matches("[a-f0-9]{64}") || !unit.resultDigest().equals(CanonicalJson.sha256Hex(unit.result()))) throw rejected();
        JsonNode issues = unit.result().path("_fileParseUnitIssues");
        if (!issues.isMissingNode() && (!issues.isArray() || java.util.stream.StreamSupport.stream(issues.spliterator(), false)
                .anyMatch(issue -> !issue.isObject() || issue.path("blocking").asBoolean()))) throw rejected();
    }

    private static JsonNode precedingCandidate(JsonNode payload,Long groupId) {
        if(payload.has("normalizedCandidateGroups") || payload.has("normalizedCandidate"))return stageCandidate(payload,groupId);
        return candidate(payload,groupId,payload.has("extractedCandidateGroups")?payload.path("extractedCandidateGroups").size():1,"extractedCandidateGroups","extractedCandidate");
    }
    private static JsonNode candidate(JsonNode payload, Long groupId, int groupCount) {
        return candidate(payload,groupId,groupCount,"normalizedCandidateGroups","normalizedCandidate");
    }
    private static JsonNode candidate(JsonNode payload,Long groupId,int groupCount,String groupsField,String singleField) {
        if (payload.has(groupsField)) {
            JsonNode groups = payload.path(groupsField);
            if (!groups.isArray() || groups.size() != groupCount) throw rejected();
            JsonNode result = null;
            Set<Long> seen = new HashSet<>();
            for (JsonNode group : groups) {
                keys(group, Set.of("groupId", "candidate"));
                Long id = id(group.path("groupId"));
                if (!seen.add(id) || !group.path("candidate").isObject()) throw rejected();
                if (groupId.equals(id)) result = group.path("candidate");
            }
            if (result == null) throw rejected();
            return result;
        }
        if (groupCount != 1 || !payload.path(singleField).isObject()) throw rejected();
        return payload.path(singleField);
    }

    private static void requireProfile(FileParseProfileVersion profile, FileParseExecutionScope scope, Long expectedId) {
        if (profile == null || !scope.sourceAppId().equals(profile.appId()) || !Objects.equals(expectedId, profile.profileVersionId())
                || profile.status() != FileParseProfileVersion.Status.PUBLISHED) throw rejected();
    }
    private static void keys(JsonNode node, Set<String> keys) {
        if (node == null || !node.isObject() || !new HashSet<>(node.propertyNames()).equals(keys)) throw rejected();
    }
    private static Long id(JsonNode node) { return LongValueContract.positiveString(node.isString() ? node.stringValue() : null, "quality group/profile ID"); }
    private static String code(JsonNode node) {
        if (!node.isString() || !node.stringValue().matches("[A-Za-z0-9_.:-]{1,160}")) throw rejected();
        return node.stringValue();
    }
    private static String digest(JsonNode node) {
        if (!node.isString() || !node.stringValue().matches("[a-f0-9]{64}")) throw rejected();
        return node.stringValue();
    }
    private static IllegalStateException rejected() { return new IllegalStateException("file parse quality proof is missing, stale or does not match durable execution"); }
}
