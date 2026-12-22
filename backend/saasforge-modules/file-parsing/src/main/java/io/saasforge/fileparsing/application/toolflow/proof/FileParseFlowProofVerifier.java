package io.saasforge.fileparsing.application.toolflow.proof;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowReducer;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowToolPreparation;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowExpressionResult;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.proof.VerifiedFlowResult;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowState;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofMetadataPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Reconstructs authority from native retained facts. No live claim, File bytes, supplier call or quota mutation. */
public final class FileParseFlowProofVerifier {
    private final FileParseFlowProofRepository facts;
    private final FileParseFlowPlanResolver plans;
    private final FileParseToolRegistry tools;
    private final FileParseFlowProofMetadataPort metadata;
    private final tools.jackson.databind.ObjectMapper json;

    public FileParseFlowProofVerifier(FileParseFlowProofRepository facts, FileParseFlowPlanResolver plans,
            FileParseToolRegistry tools, FileParseFlowProofMetadataPort metadata, tools.jackson.databind.ObjectMapper json) {
        this.facts = Objects.requireNonNull(facts); this.plans = Objects.requireNonNull(plans);
        this.tools = Objects.requireNonNull(tools); this.metadata = Objects.requireNonNull(metadata);
        this.json = Objects.requireNonNull(json);
    }

    public VerifiedFlowResult verify(FileParseFlowOwner owner, FileParseFlowProof proof) {
        require(owner.equals(proof.owner()));
        var ref = new FileParseFlowRunRef(owner.scope(), proof.flowRunId());
        var snapshot = facts.read(owner, ref); var run = snapshot.run();
        require(run.owner().equals(owner) && run.id().equals(proof.flowRunId()) && run.planDigest().equals(proof.planDigest())
                && run.inputDigest().equals(proof.inputDigest()) && Objects.equals(run.resultDigest(), proof.outputDigest()));
        var verified = prove(owner, ref, snapshot);
        var expected = verified.proof();
        require(expected.version() == proof.version() && expected.flowRunId().equals(proof.flowRunId())
                && expected.planDigest().equals(proof.planDigest()) && expected.inputDigest().equals(proof.inputDigest())
                && expected.outputDigest().equals(proof.outputDigest()));
        exact(expected.nodes(), proof.nodes()); exact(expected.decisions(), proof.decisions()); exact(expected.dependencies(), proof.dependencies());
        return verified;
    }

    /** The same verifier produces the envelope that is subsequently persisted by the owning Stage/UNIT. */
    public VerifiedFlowResult prove(FileParseFlowOwner owner, FileParseFlowRunRef ref) {
        return prove(owner, ref, facts.read(owner, ref));
    }
    private VerifiedFlowResult prove(FileParseFlowOwner owner, FileParseFlowRunRef ref, FileParseFlowProofRepository.Snapshot snapshot) {
        require(owner.scope().equals(ref.scope()));
        var run = snapshot.run();
        require(run.owner().equals(owner) && run.id().equals(ref.runId()) && run.state() == FileParseFlowState.SUCCEEDED
                && run.inputDigest().equals(CanonicalJson.sha256Hex(run.inputPayload().json())));
        metadata.verifyOwner(run);
        var resolved = plans.resolve(run); var plan = resolved.plan();
        require(plan.digest().equals(run.planDigest()) && plan.stageCode() == owner.toolStage());
        var attempts = new HashMap<Long, FileParseFlowRuntimeRecords.AttemptSnapshot>();
        var nodes = new HashMap<Long, FileParseFlowRuntimeRecords.NodeFact>();
        snapshot.facts().nodes().values().forEach(value -> require(nodes.putIfAbsent(value.node().id(), value) == null));
        for (var attempt : snapshot.attempts()) {
            require(attempts.putIfAbsent(attempt.id(), attempt) == null && attempt.scope().equals(owner.scope())
                    && attempt.flowRunId().equals(run.id()) && nodes.containsKey(attempt.nodeId())
                    && attempt.ownerKind() == owner.kind() && attempt.ownerId().equals(owner.ownerId())
                    && attempt.ownerGeneration() <= run.ownerGeneration() && attempt.flowGeneration() <= run.generation()
                    && attempt.executionWindowNo() <= run.executionWindowNo()
                    && attempt.outcome() != FileParseFlowRuntimeRecords.AttemptOutcome.RUNNING);
        }
        var decisions = new HashMap<Long, FileParseFlowRuntimeRecords.DecisionSnapshot>();
        var evaluations = new LinkedHashMap<>(snapshot.facts().evaluations());
        for (var decision : snapshot.decisions()) {
            require(decisions.putIfAbsent(decision.id(), decision) == null && decision.scope().equals(owner.scope())
                    && decision.flowRunId().equals(run.id()) && nodes.containsKey(decision.nodeId())
                    && decision.flowGeneration() <= run.generation()
                    && decision.evidenceDigest().equals(CanonicalJson.sha256Hex(decision.evidence().json())));
            if (decision.type() == FileParseFlowRuntimeRecords.DecisionType.EXPRESSION_EVAL
                    && "RESULT".equals(decision.evidence().json().path("kind").asString()))
                evaluations.put(decision.slot(), FileParseFlowExpressionResult.parse(decision.evidence().json().path("result")));
        }
        for (var decision : decisions.values()) if (decision.reuseSourceDecisionId() != null
                && decision.type() != FileParseFlowRuntimeRecords.DecisionType.REUSE) {
            var original = decisions.get(decision.reuseSourceDecisionId());
            if (decision.type() == FileParseFlowRuntimeRecords.DecisionType.NATIVE_CONFIRMATION) {
                require(original != null && original.type() == FileParseFlowRuntimeRecords.DecisionType.NATIVE_PREPARATION
                        && original.nodeId().equals(decision.nodeId()) && original.attemptId().equals(decision.originalAttemptId())
                        && original.flowGeneration() <= decision.flowGeneration() && original.inputDigest().equals(decision.inputDigest())
                        && original.ruleDigest().equals(decision.ruleDigest())
                        && original.evidence().json().path("nativeReference").equals(decision.evidence().json().path("nativeReference"))
                        && original.evidence().json().path("callIdentity").equals(decision.evidence().json().path("callIdentity")));
                continue;
            }
            require(original != null && original.flowGeneration() < decision.flowGeneration() && original.nodeId().equals(decision.nodeId())
                    && original.type() == decision.type() && original.slot().equals(decision.slot())
                    && Objects.equals(original.selectedCode(), decision.selectedCode()) && original.inputDigest().equals(decision.inputDigest())
                    && original.ruleDigest().equals(decision.ruleDigest()) && original.evidenceDigest().equals(decision.evidenceDigest()));
        }
        for (var decision : decisions.values()) if (decision.type() == FileParseFlowRuntimeRecords.DecisionType.REUSE && decision.attemptId() == null
                && "NATIVE_ACCEPTANCE_RECOVERY".equals(decision.evidence().json().path("kind").asString())) {
            var original = attempts.get(decision.originalAttemptId()); var preparation = decisions.get(decision.reuseSourceDecisionId());
            require(original != null && preparation != null && preparation.type() == FileParseFlowRuntimeRecords.DecisionType.NATIVE_PREPARATION
                    && original.nodeId().equals(decision.nodeId()) && original.id().equals(preparation.attemptId())
                    && original.id().toString().equals(decision.evidence().json().path("originalAttemptId").asString())
                    && original.inputDigest().equals(decision.inputDigest()) && original.toolDigest().equals(decision.ruleDigest()));
        }
        for (var decision : decisions.values()) if (decision.type() == FileParseFlowRuntimeRecords.DecisionType.EXPRESSION_EVAL
                && "RESULT".equals(decision.evidence().json().path("kind").asString())) {
            var evidence = decision.evidence().json();
            var reservation = decisions.get(Long.valueOf(evidence.path("reservationId").asString()));
            require(reservation != null && reservation.type() == decision.type() && reservation.nodeId().equals(decision.nodeId())
                    && "RESERVATION".equals(reservation.evidence().json().path("kind").asString())
                    && reservation.inputDigest().equals(decision.inputDigest()) && reservation.ruleDigest().equals(decision.ruleDigest())
                    && reservation.evidence().json().path("evaluationKey").asString().equals(decision.slot())
                    && reservation.evidence().json().path("expressionSlot").equals(evidence.path("expressionSlot")));
            var node = nodes.get(decision.nodeId()).node(); var expression = plan.expressions().get(evidence.path("expressionSlot").asString());
            require(expression != null);
            var value = FileParseFlowExpressionResult.parse(evidence.path("result"));
            io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowExpressionEvidence.require(expression, value, decision.inputDigest());
            if (node.kind() != FileParseFlowNodeDefinition.Kind.TOOL) {
                String originalKey = io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowEvaluationIdentity.key(node.instanceKey(),
                        evidence.path("expressionSlot").asString(), decision.inputDigest(), reservation.flowGeneration(), 0);
                require(originalKey.equals(decision.slot()));
                if (decision.flowGeneration() == run.generation()) {
                    String currentKey = io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowEvaluationIdentity.key(node.instanceKey(),
                            evidence.path("expressionSlot").asString(), decision.inputDigest(), run.generation(), 0);
                    var previous = evaluations.putIfAbsent(currentKey, value);
                    require(previous == null || previous.resultDigest().equals(value.resultDigest()));
                }
            } else require(attempts.values().stream().anyMatch(attempt -> attempt.nodeId().equals(node.id())
                    && io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowEvaluationIdentity.key(node.instanceKey(),
                        evidence.path("expressionSlot").asString(), decision.inputDigest(), reservation.flowGeneration(), attempt.attemptNo()).equals(decision.slot())));
        }
        var runtime = snapshot.facts();
        var historical = new FileParseFlowRuntimeRecords.FlowRuntimeSnapshot(runtime.versionNo(), runtime.now(), runtime.nodes(), runtime.manifests(),
                runtime.decisions(), evaluations, resolved.emptyCollectionAllowed(), resolved.collectOutcomesAllowed(), runtime.unknownNodes());
        var dependencyFacts = new ArrayList<FileParseFlowProof.Dependency>();
        for (var dependency : snapshot.dependencies()) {
            require(dependency.scope().equals(owner.scope()) && dependency.flowRunId().equals(run.id()) && attempts.containsKey(dependency.attemptId()));
            dependencyFacts.add(new FileParseFlowProof.Dependency(dependency.referenceKind(), dependency.referenceId(), dependency.referenceRole(), dependency.contentDigest()));
        }
        var nodeFacts = new ArrayList<FileParseFlowProof.NodeFact>(); var artifactIds = new java.util.TreeSet<Long>();
        var issues = new ArrayList<io.saasforge.fileparsing.core.stage.FileParseIssueWrite>();
        FileParseFlowProofMetadataPort.Session nativeProofs = null;
        for(var receipt:decisions.values())if(receipt.type()==FileParseFlowRuntimeRecords.DecisionType.REUSE
                && "DEBUG_RETAINED_FILE".equals(receipt.evidence().json().path("kind").asString())) {
            require(owner instanceof FileParseFlowOwner.DebugOwner && receipt.attemptId()!=null);
            if(nativeProofs==null)nativeProofs=metadata.open(snapshot,plan);
            require(nativeProofs!=null);
            dependencyFacts.addAll(nativeProofs.verifySourceReuse(receipt));
        }
        for (var fact : nodes.values()) {
            var node = fact.node(); if (node.kind() != FileParseFlowNodeDefinition.Kind.TOOL || fact.terminalAttemptId() == null) continue;
            var attempt = attempts.get(fact.terminalAttemptId()); require(attempt != null && attempt.nodeId().equals(node.id()));
            var work = new FileParseFlowToolPreparation().resolveAccepted(run, plan, historical, node, attempt);
            var tool = tools.require(work.definition().tool().code(), work.definition().tool().version()); var descriptor = tool.descriptor();
            require(attempt.toolDigest().equals(FileParseFlowCompiler.descriptorDigest(descriptor))
                    && plan.tools().stream().anyMatch(pin -> pin.code().equals(descriptor.code()) && pin.version().equals(descriptor.version())
                        && pin.implementationDigest().equals(descriptor.implementationDigest()) && pin.descriptorDigest().equals(attempt.toolDigest())));
            require(attempt.outputPayload() != null);
            var result = JsonContractSupport.readContract(attempt.outputPayload().json(), FileParseToolResult.class);
            var acceptedDigest = CanonicalJson.sha256Hex(result.value() == null ? attempt.outputPayload().json() : result.value());
            require(acceptedDigest.equals(attempt.outputDigest()) && (result.failure() == null)
                    == (attempt.outcome() == FileParseFlowRuntimeRecords.AttemptOutcome.SUCCEEDED));
            if (attempt.reusedFromAttemptId() != null) {
                var original = attempts.get(attempt.reusedFromAttemptId());
                require(original != null && original.nodeId().equals(node.id()) && original.attemptNo() < attempt.attemptNo()
                        && original.toolDigest().equals(attempt.toolDigest()) && original.inputDigest().equals(attempt.inputDigest()));
            }
            var input = work.input();
            if (descriptor.effectClass() == FileParseToolDescriptor.EffectClass.PURE) {
                require(attempt.nativeReference() == null && result.createdArtifactIds().isEmpty());
                var recomputed = tool.execute(input, new FileParseToolExecutionContext.Pure());
                require(CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(recomputed))
                        .equals(CanonicalJson.sha256Hex(attempt.outputPayload().json())));
            } else {
                require(plan.targetBindings().containsKey(work.definition().id()));
                if (nativeProofs == null) nativeProofs = metadata.open(snapshot, plan);
                var nativeFacts = nativeProofs.verifyInvocation(node, attempt, input, result);
                input = nativeFacts.input();
                require(input.values().equals(work.input().values()) && input.parameters().equals(work.input().parameters()));
                dependencyFacts.addAll(nativeFacts.dependencies());
            }
            require(CanonicalJson.sha256Hex(json.valueToTree(input)).equals(attempt.inputDigest()));
            new FileParseFlowPortSchema(descriptor.inputSchema()).validateValue(JsonContractSupport.strictMapper().valueToTree(input.values()));
            if (result.failure() == null) {
                new FileParseFlowPortSchema(descriptor.outputSchema()).validateValue(result.value());
                require(attempt.id().equals(node.acceptedAttemptId()) && attempt.outputDigest().equals(node.resultDigest())
                        && fact.output().json().equals(result.value()));
                nodeFacts.add(new FileParseFlowProof.NodeFact(node.id(), attempt.id(), attempt.inputDigest(), attempt.outputDigest(), attempt.toolDigest(), attempt.reusedFromAttemptId()));
            } else require(Objects.equals(fact.failure(), result.failure()));
            artifactIds.addAll(result.createdArtifactIds()); issues.addAll(result.issues());
        }
        var checked = new FileParseFlowReducer().verifyAccepted(run, plan, historical);
        require(run.resultDigest().equals(CanonicalJson.sha256Hex(checked.output().json())));
        nodeFacts.sort(java.util.Comparator.comparing(FileParseFlowProof.NodeFact::nodeId));
        var decisionFacts = snapshot.decisions().stream().map(d -> new FileParseFlowProof.DecisionFact(d.id(), d.type().name(), d.evidenceDigest()))
                .sorted(java.util.Comparator.comparing(FileParseFlowProof.DecisionFact::decisionId)).toList();
        var uniqueDependencies = dependencyFacts.stream().distinct().sorted(java.util.Comparator.comparing(FileParseFlowProof.Dependency::kind)
                .thenComparing(FileParseFlowProof.Dependency::referenceId).thenComparing(FileParseFlowProof.Dependency::role).thenComparing(FileParseFlowProof.Dependency::digest)).toList();
        var proof = new FileParseFlowProof(1, owner, run.id(), run.planDigest(), run.inputDigest(), run.resultDigest(), nodeFacts, decisionFacts, uniqueDependencies);
        return new VerifiedFlowResult(proof, plan, new FileParseToolResult(checked.output().json(), List.copyOf(artifactIds), issues, null), run.inputPayload().json());
    }
    private static <T> void exact(List<T> expected, List<T> actual) {
        require(actual.size() == new HashSet<>(actual).size() && expected.size() == actual.size() && new HashSet<>(expected).equals(new HashSet<>(actual)));
    }
    private static void require(boolean valid) { if (!valid) throw new IllegalArgumentException("FLOW_PROOF_INVALID"); }
}
