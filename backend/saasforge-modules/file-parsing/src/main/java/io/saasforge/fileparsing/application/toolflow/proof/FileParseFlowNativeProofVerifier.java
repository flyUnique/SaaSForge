package io.saasforge.fileparsing.application.toolflow.proof;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowCallIdentity;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeInspectionRegistry;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Read-only per-slot source verification. One indexed snapshot is shared by every Tool in the final proof. */
public final class FileParseFlowNativeProofVerifier {
    public record Observation(FileParseFlowRuntimeRecords.AttemptSnapshot producer,
            FileParseFlowRecoveryRepository.NativePreparation preparation, NativeCallOutcome outcome) { }
    private final FileParseFlowProofRepository.Snapshot snapshot;
    private final FileParseFlowNativeInspectionRegistry inspection;
    private final java.util.function.Predicate<String> derivedInput;
    private final Map<Long, FileParseFlowRuntimeRecords.AttemptSnapshot> attempts = new HashMap<>();
    private final Map<Long, FileParseFlowRuntimeRecords.DecisionSnapshot> decisions = new HashMap<>();
    private final Map<Long, List<FileParseFlowRuntimeRecords.DecisionSnapshot>> preparations = new HashMap<>();
    private final Map<Long, List<FileParseFlowRuntimeRecords.DecisionSnapshot>> confirmations = new HashMap<>();
    private final Map<String, FileParseFlowRuntimeRecords.DecisionSnapshot> reuse = new HashMap<>();
    private final Map<Long, Observation> verified = new HashMap<>();
    private final Map<Long, List<FileParseFlowRuntimeRecords.DependencySnapshot>> dependencies = new HashMap<>();

    public FileParseFlowNativeProofVerifier(FileParseFlowProofRepository.Snapshot snapshot, FileParseFlowNativeInspectionRegistry inspection) {
        this(snapshot, Objects.requireNonNull(inspection), inspection::hasDerivedInput);
    }
    private FileParseFlowNativeProofVerifier(FileParseFlowProofRepository.Snapshot snapshot,
            FileParseFlowNativeInspectionRegistry inspection, java.util.function.Predicate<String> derivedInput) {
        this.snapshot = Objects.requireNonNull(snapshot); this.inspection = inspection;
        this.derivedInput = Objects.requireNonNull(derivedInput);
        for (var attempt : snapshot.attempts()) require(attempts.putIfAbsent(attempt.id(), attempt) == null);
        for (var decision : snapshot.decisions()) {
            require(decisions.putIfAbsent(decision.id(), decision) == null && decision.scope().equals(snapshot.run().owner().scope())
                    && decision.flowRunId().equals(snapshot.run().id()) && decision.evidenceDigest().equals(CanonicalJson.sha256Hex(decision.evidence().json())));
            if (decision.attemptId() != null) switch (decision.type()) {
                case NATIVE_PREPARATION -> preparations.computeIfAbsent(decision.attemptId(), ignored -> new ArrayList<>()).add(decision);
                case NATIVE_CONFIRMATION -> confirmations.computeIfAbsent(decision.attemptId(), ignored -> new ArrayList<>()).add(decision);
                case REUSE -> require(reuse.putIfAbsent(decision.attemptId()+"/"+decision.slot(), decision) == null);
                default -> { }
            }
        }
        for (var dependency : snapshot.dependencies()) dependencies.computeIfAbsent(dependency.attemptId(), ignored -> new ArrayList<>()).add(dependency);
    }
    /** One immutable ancestry index for a recovery pass; resolving a producer performs no native inspection or confirmation. */
    public static java.util.function.BiFunction<FileParseFlowRecoveryRepository.Candidate,
            FileParseFlowRecoveryRepository.NativePreparation, FileParseFlowRecoveryRepository.Candidate> originalSources(
            FileParseFlowProofRepository.Snapshot snapshot, java.util.function.Predicate<String> derivedInput) {
        var index = new FileParseFlowNativeProofVerifier(snapshot, null, derivedInput);
        return (candidate, preparation) -> {
            require(candidate.run().equals(snapshot.run()) && candidate.attempt().equals(index.attempts.get(candidate.attempt().id())));
            var decision = index.decisions.get(preparation.decisionId());
            require(decision != null && preparation.equals(decode(decision)));
            var original = index.source(candidate.node(), candidate.attempt(), decision, new HashSet<>());
            return new FileParseFlowRecoveryRepository.Candidate(snapshot.run(), candidate.node(), original.producer(), List.of(original.preparation()));
        };
    }
    public List<Observation> verify(FileParseFlowRuntimeRecords.NodeSnapshot node, FileParseFlowRuntimeRecords.AttemptSnapshot attempt) {
        require(node.id().equals(attempt.nodeId()) && attempt.scope().equals(snapshot.run().owner().scope())
                && attempt.flowRunId().equals(snapshot.run().id()) && attempts.get(attempt.id()).equals(attempt));
        var result = new ArrayList<Observation>(); boolean primary = attempt.nativeReference() == null; var slots = new HashSet<String>();
        for (var decision : preparations.getOrDefault(attempt.id(), List.of())) {
            var original = source(node, attempt, decision, new HashSet<>()); var current = decode(decision);
            require(slots.add(current.plan().slot()));
            if (current.reference().equals(attempt.nativeReference())) primary = true;
            var candidate = new FileParseFlowRecoveryRepository.Candidate(snapshot.run(), node, original.producer(), List.of(original.preparation()));
            var fact = inspection.readOnly(candidate, original.preparation());
            require(!(fact instanceof NativeCallOutcome.Unknown) && fact.reference().equals(original.preparation().reference()));
            var outcome=fact.observeAs(current.reference());
            requireConfirmation(attempt, current, outcome);
            result.add(new Observation(original.producer(), current, outcome));
        }
        require(primary);
        return List.copyOf(result);
    }
    private Observation source(FileParseFlowRuntimeRecords.NodeSnapshot node, FileParseFlowRuntimeRecords.AttemptSnapshot attempt,
            FileParseFlowRuntimeRecords.DecisionSnapshot decision, HashSet<Long> visiting) {
        if (verified.containsKey(decision.id())) return verified.get(decision.id());
        require(visiting.size() < 3 && visiting.add(attempt.id()));
        var current = decode(decision); var plan = current.plan(); var reference = current.reference();
        require(decision.type() == FileParseFlowRuntimeRecords.DecisionType.NATIVE_PREPARATION && attempt.id().equals(decision.attemptId())
                && attempt.nodeId().equals(node.id()) && decision.nodeId().equals(node.id()) && decision.flowGeneration() == attempt.flowGeneration()
                && attempt.scope().equals(snapshot.run().owner().scope()) && attempt.flowRunId().equals(snapshot.run().id())
                && decision.inputDigest().equals(plan.inputDigest())
                && (plan.inputDigest().equals(attempt.inputDigest()) || derivedInput.test(reference.kind()))
                && decision.ruleDigest().equals(plan.targetBindingDigest()) && reference.targetBindingDigest().equals(plan.targetBindingDigest())
                && reference.kind().equals(plan.nativeKind()) && reference.slot().equals(plan.slot())
                && attempt.toolDigest().equals(decision.evidence().json().path("toolDigest").asString())
                && decision.slot().equals("native/"+attempt.id()+"/"+plan.purpose()+"/"+plan.ordinal())
                && dependencies.getOrDefault(attempt.id(), List.of()).stream().anyMatch(d -> d.referenceKind().equals(reference.kind())
                    && d.referenceId().equals(reference.id()) && d.referenceRole().equals("NATIVE_CALL") && d.contentDigest().equals(plan.digest())));
        Observation original;
        if (reference.use() == FileParseFlowRuntimeRecords.NativeUse.DISPATCH) {
            require(!plan.deadline().isAfter(attempt.leaseUntil()) && current.callIdentity().equals(FileParseFlowCallIdentity.of(snapshot.run().owner(), historicalLease(attempt), plan)));
            original = new Observation(attempt, current, null);
        } else {
            var proof = reuse.get(attempt.id()+"/"+decision.slot()); require(proof != null);
            var evidence = proof.evidence().json(); var sourceDecision = decisions.get(proof.reuseSourceDecisionId());
            var previous = attempts.get(proof.originalAttemptId());
            require(previous != null && sourceDecision != null && previous.nodeId().equals(node.id()) && previous.attemptNo() < attempt.attemptNo()
                    && previous.inputDigest().equals(attempt.inputDigest()) && previous.toolDigest().equals(attempt.toolDigest())
                    && previous.id().equals(sourceDecision.attemptId()) && proof.nodeId().equals(node.id())
                    && proof.flowGeneration() == attempt.flowGeneration() && proof.inputDigest().equals(attempt.inputDigest())
                    && proof.ruleDigest().equals(attempt.toolDigest()) && evidence.path("nativePlanDigest").asString().equals(plan.digest())
                    && evidence.path("preparationDecisionId").asString().equals(decision.id().toString())
                    && reference.equals(JsonContractSupport.readContract(evidence.path("nativeReference"), FileParseFlowRuntimeRecords.NativeReference.class)));
            var previousPreparation = decode(sourceDecision);
            require(previousPreparation.plan().equals(plan) && previousPreparation.callIdentity().equals(current.callIdentity())
                    && previousPreparation.reference().id().equals(reference.id()) && previousPreparation.reference().kind().equals(reference.kind())
                    && previousPreparation.reference().targetBindingDigest().equals(reference.targetBindingDigest()) && previousPreparation.reference().slot().equals(reference.slot()));
            original = source(node, previous, sourceDecision, visiting);
        }
        verified.put(decision.id(), original); return original;
    }
    private void requireConfirmation(FileParseFlowRuntimeRecords.AttemptSnapshot attempt, FileParseFlowRecoveryRepository.NativePreparation preparation,
            NativeCallOutcome outcome) {
        require(confirmations.getOrDefault(attempt.id(), List.of()).stream().anyMatch(decision -> {
            var evidence = decision.evidence().json();
            if (!decision.inputDigest().equals(preparation.plan().inputDigest()) || !decision.ruleDigest().equals(preparation.plan().targetBindingDigest())
                    || !decision.nodeId().equals(attempt.nodeId()) || decision.flowGeneration() != attempt.flowGeneration()
                    || !evidence.path("nativePlanDigest").asString().equals(preparation.plan().digest())
                    || !evidence.path("callIdentity").asString().equals(preparation.callIdentity())
                    || !preparation.reference().equals(JsonContractSupport.readContract(evidence.path("nativeReference"), FileParseFlowRuntimeRecords.NativeReference.class))) return false;
            return switch (outcome) {
                case NativeCallOutcome.KnownReturned returned -> "KNOWN_RETURNED".equals(evidence.path("outcome").asString())
                        && CanonicalJson.sha256Hex(returned.value()).equals(evidence.path("resultDigest").asString())
                        && io.saasforge.fileparsing.core.toolflow.nativecall.FileParseNativeQualityReceipt.matches(preparation.reference(),returned,evidence.path("nativeQuality"));
                case NativeCallOutcome.KnownFailure failed -> "KNOWN_FAILED".equals(evidence.path("outcome").asString())
                        && failed.failure().equals(JsonContractSupport.readContract(evidence.path("failure"), io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.Failure.class));
                case NativeCallOutcome.Unknown ignored -> false;
            };
        }));
    }
    private FileParseFlowNodeLease historicalLease(FileParseFlowRuntimeRecords.AttemptSnapshot attempt) {
        var authority = new FlowExecutionAuthority(attempt.ownerGeneration(), attempt.flowGeneration(), attempt.parentJobId(), attempt.executionWindowNo(),
                attempt.deadline(), attempt.jobId(), attempt.jobAttempt(), attempt.rootSupervisionGeneration(), attempt.rootSupervisionAttempt(),
                attempt.inputDigest(), attempt.toolDigest(), attempt.leaseUntil());
        return new FileParseFlowNodeLease(new FlowNodeRef(new FileParseFlowRunRef(attempt.scope(), attempt.flowRunId()), attempt.nodeId()),
                attempt.id(), attempt.attemptNo(), authority, attempt.leaseToken(), attempt.executionRef());
    }
    private static FileParseFlowRecoveryRepository.NativePreparation decode(FileParseFlowRuntimeRecords.DecisionSnapshot decision) {
        var evidence = decision.evidence().json();
        return new FileParseFlowRecoveryRepository.NativePreparation(decision.id(), JsonContractSupport.readContract(evidence.path("nativePlan"), NativeCallPlan.class),
                JsonContractSupport.readContract(evidence.path("nativeReference"), FileParseFlowRuntimeRecords.NativeReference.class), evidence.path("callIdentity").asString());
    }
    private static void require(boolean valid) { if (!valid) throw new IllegalArgumentException("FLOW_NATIVE_PROOF_INVALID"); }
}
