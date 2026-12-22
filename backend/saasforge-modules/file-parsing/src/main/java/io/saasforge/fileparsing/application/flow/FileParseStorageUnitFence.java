package io.saasforge.fileparsing.application.flow;

import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.stage.FileParseStorageProof;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;

/** Rechecks an in-process unit under the owning request lock before storage or supplier admission. */
public record FileParseStorageUnitFence(FileParseUnitPlan plan, FileParseUnitPlan parentPlan, Instant deadline) {
    public List<Long> sourceArtifactIds() {
        return plan.artifactIds();
    }

    public static FileParseStorageUnitFence require(FileParseExecutionUnitRepository units,
            FileParseStorageProof proof, Instant now) {
        var scope = new FileParseExecutionScope(proof.tenantId(), proof.sourceAppId(), proof.requestId());
        var witness = proof.unit();
        var unit = active(units, scope, witness, proof.requestGeneration(), now);
        var parentWitness = witness.parent();
        FileParseUnitPlan parentPlan = null;
        Instant deadline = unit.leaseUntil();
        if (parentWitness != null) {
            var parent = active(units, scope, parentWitness, proof.requestGeneration(), now);
            if (!parent.plan().unitCode().equals(unit.plan().parentUnitCode())
                    || !Objects.equals(parent.attempt(), unit.parentAttempt()) || parent.parentAttempt() != null)
                throw invalid();
            if (parent.leaseUntil().isBefore(deadline)) deadline = parent.leaseUntil();
            parentPlan = parent.plan();
        } else if (unit.parentAttempt() != null) {
            throw invalid();
        }
        return new FileParseStorageUnitFence(unit.plan(), parentPlan, deadline);
    }

    private static FileParseUnitSnapshot active(FileParseExecutionUnitRepository units, FileParseExecutionScope scope,
            FileParseStorageProof.PreparedUnit witness, long generation, Instant now) {
        var unit = units.findById(scope, witness.unitId()).orElseThrow(FileParseStorageUnitFence::invalid);
        if (!unit.scope().equals(scope) || unit.state() != FileParseUnitSnapshot.State.RUNNING
                || unit.generation() != generation || unit.attempt() != witness.attempt() || unit.plan().usesFlowHost()
                || unit.leaseUntil() == null || !unit.leaseUntil().isAfter(now)
                || !unit.leaseUntil().truncatedTo(ChronoUnit.MICROS).equals(witness.leaseUntil().truncatedTo(ChronoUnit.MICROS)))
            throw invalid();
        return unit;
    }

    private static IllegalStateException invalid() {
        return new IllegalStateException("File parse unit execution is stale");
    }
}
