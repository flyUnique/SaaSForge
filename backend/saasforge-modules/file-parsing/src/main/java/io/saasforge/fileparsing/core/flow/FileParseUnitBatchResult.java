package io.saasforge.fileparsing.core.flow;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public sealed interface FileParseUnitBatchResult {
    record Complete(List<FileParseUnitSnapshot> units) implements FileParseUnitBatchResult {
        public Complete {
            units = List.copyOf(units);
            if (units.stream().anyMatch(unit -> unit.state() != FileParseUnitSnapshot.State.SUCCEEDED))
                throw new IllegalArgumentException("batch completion requires all successful units");
        }
    }
    record Pending(List<FileParseUnitSnapshot> completed, List<FileParseUnitSnapshot> waiting,
            Instant nextRunAt) implements FileParseUnitBatchResult {
        public Pending {
            completed = List.copyOf(completed); waiting = List.copyOf(waiting); Objects.requireNonNull(nextRunAt);
            if (waiting.isEmpty() || waiting.stream().anyMatch(unit -> unit.state() != FileParseUnitSnapshot.State.WAITING_NODES)
                    || completed.stream().anyMatch(unit -> unit.state() != FileParseUnitSnapshot.State.SUCCEEDED))
                throw new IllegalArgumentException("pending batch requires the actual suspended units");
        }
    }
    /** An already-frozen native frontier, anchored by actual opened Flow rows, without claiming the remaining units. */
    record Frontier(List<FileParseUnitSnapshot> completed,List<FileParseUnitSnapshot> waiting,List<FileParseUnitSnapshot> unstarted,
            List<io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef> flows,Instant nextRunAt) implements FileParseUnitBatchResult {
        public Frontier {
            completed=List.copyOf(completed);waiting=List.copyOf(waiting);unstarted=List.copyOf(unstarted);flows=List.copyOf(flows);Objects.requireNonNull(nextRunAt);
            if(unstarted.isEmpty() || flows.isEmpty() || flows.size()>50000 || completed.stream().anyMatch(unit->unit.state()!=FileParseUnitSnapshot.State.SUCCEEDED)
                    || waiting.stream().anyMatch(unit->unit.state()!=FileParseUnitSnapshot.State.WAITING_NODES))throw new IllegalArgumentException("frontier requires actual native pending work and opened Flow anchors");
            var scope=unstarted.getFirst().scope();var ids=new java.util.HashSet<Long>();
            for(var list:List.of(completed,waiting,unstarted))for(var unit:list)if(!scope.equals(unit.scope()) || !ids.add(unit.unitId()))throw new IllegalArgumentException("native frontier identities conflict");
            var flowIds=new java.util.HashSet<Long>();
            for(var ref:flows)if(!scope.tenantId().equals(ref.scope().tenantId()) || !scope.sourceAppId().equals(ref.scope().sourceAppId()) || !flowIds.add(ref.runId()))throw new IllegalArgumentException("native frontier Flow scope conflicts");
        }
    }

}
