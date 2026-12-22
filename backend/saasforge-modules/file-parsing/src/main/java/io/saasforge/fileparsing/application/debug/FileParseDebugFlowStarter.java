package io.saasforge.fileparsing.application.debug;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** Freezes a server-prepared Golden frontier and its stable supervision in one transaction, before dispatch. */
public final class FileParseDebugFlowStarter {
    /** Internal native binding, never accepted as an HTTP command or as a claim of an execution owner. */
    public record Slot(FileParseDebugPlan.Selection side,String rootCode,FileParseStageCode stage,FileParseFlowOwner.Purpose purpose,
            String repairRoundCode,String repairSourceDigest,JsonNode input) {
        public Slot {
            Objects.requireNonNull(side);Objects.requireNonNull(stage);Objects.requireNonNull(purpose);
            input=FileParseFlowContracts.json(input,20*1024*1024);
        }
        @Override public JsonNode input(){return input.deepCopy();}
    }
    private record Prepared(FileParseFlowOwner.DebugOwner owner,FileParseFlowPlan plan,FileParseFlowInputSnapshot input) { }
    private final FileParseDebugRepository repository;
    private final FileParseDebugExecutionOwner owners;
    private final FileParseDebugOutputService outputs;
    private final FileParseDebugSourceService sources;
    private final FileParseFlowRunRepository flows;
    private final FileParseFlowPublicationAdmission admission;
    private final TransactionTemplate transactions;
    private final Clock clock;
    public FileParseDebugFlowStarter(FileParseDebugRepository repository,FileParseDebugExecutionOwner owners,FileParseDebugOutputService outputs,
            FileParseDebugSourceService sources,FileParseFlowRunRepository flows,FileParseFlowPublicationAdmission admission,TransactionTemplate transactions,Clock clock) {
        this.repository=Objects.requireNonNull(repository);this.owners=Objects.requireNonNull(owners);this.outputs=Objects.requireNonNull(outputs);
        this.sources=Objects.requireNonNull(sources);this.flows=Objects.requireNonNull(flows);this.admission=Objects.requireNonNull(admission);
        this.transactions=Objects.requireNonNull(transactions);this.clock=Objects.requireNonNull(clock);
    }
    public FileParseDebugRepository.DebugFlowSupervision start(FileParseDebugRecords.Lease lease,AsyncJob actualParent,List<Slot> slots) {
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("DEBUG_FLOW_START_OWNS_TRANSACTION");
        if(slots==null || slots.isEmpty() || slots.size()>FileParseDebugRepository.MAXIMUM_FLOW_SLOTS
                || slots.stream().distinct().count()!=slots.size())throw new IllegalArgumentException("DEBUG_FLOW_FRONTIER_INVALID");
        slots=List.copyOf(slots);
        var item=lease.runCase();var run=owners.requireParent(actualParent);
        var execution=new FileParseDebugExecution(item.scope(),item.runId(),item.runCaseId(),run.asyncJobId(),lease.generation(),lease.attempt(),
                item.leaseToken(),actualParent.attempts());
        if(!owners.requireActive(execution).equals(run))throw new IllegalStateException("DEBUG_FLOW_START_OWNER_CHANGED");
        var material=outputs.material(run,item.runCaseId());
        var selected=FileParseDebugPlan.frozenCase(run,item,material.revision());
        var scope=new FileParseFlowScope(run.scope().tenantId(),run.scope().sourceAppId());
        var definition=new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.DEBUG_SNAPSHOT,null,
                "debug-run:"+run.runId(),run.frozenDigest());
        var prepared=new ArrayList<Prepared>();
        for(var slot:slots) {
            var side=selected.plans().stream().filter(plan -> plan.selection().equals(slot.side())).findFirst().orElseThrow(FileParseDebugFlowStarter::mismatch);
            var technical=FileParseDebugTechnicalPlan.parse(side);
            if(technical.mode()!=run.mode() || technical.roots().stream().noneMatch(root -> root.rootCode().equals(slot.rootCode())))throw mismatch();
            FileParseFlowPlan plan;
            if(slot.purpose()==FileParseFlowOwner.Purpose.REPAIR) {
                var round=side.target().definition().stages().stream().flatMap(stage -> io.saasforge.fileparsing.core.quality.PostQualityConfiguration.rounds(stage).stream())
                        .filter(value -> value.code().equals(slot.repairRoundCode())).findFirst().orElseThrow(FileParseDebugFlowStarter::mismatch);
                plan=admission.verifyDebugRepair(side.target().definition(),round);
            } else {
                var stage=side.target().definition().stages().stream().filter(value -> value.stageCode()==slot.stage() && !value.skipped())
                        .findFirst().orElseThrow(FileParseDebugFlowStarter::mismatch);
                plan=admission.verifyDebugStage(side.target().definition(),stage);
            }
            var owner=new FileParseFlowOwner.DebugOwner(scope,run.runId(),item.runCaseId(),FileParseFlowOwner.Side.valueOf(side.side().name()),
                    slot.rootCode(),slot.stage(),slot.purpose(),slot.repairRoundCode(),side.digest(),slot.repairSourceDigest());
            if(plan.stageCode()!=owner.toolStage())throw mismatch();
            plan.inputSchema().validateValue(slot.input());
            prepared.add(new Prepared(owner,plan,new FileParseFlowInputSnapshot(definition,new FileParseFlowRuntimeRecords.Payload(slot.input(),20*1024*1024))));
        }
        if(prepared.stream().map(Prepared::owner).map(FileParseFlowOwner.DebugOwner::slot).distinct().count()!=prepared.size())throw mismatch();
        return transactions.execute(status -> {
            repository.lockSourceRequests(run.scope(),material.source().pinDependencies().stream().map(FileParseDebugRecords.Dependency::sourceRequestId).distinct().sorted().toList());
            repository.lockCase(run.scope(),material.revision().caseId()).orElseThrow(FileParseDebugFlowStarter::mismatch);
            var current=owners.lockActive(execution);
            if(!current.equals(run))throw mismatch();
            sources.requireMetadataFreshExecutionInTransaction(run.scope(),run.requestedBy(),execution.executionReference(),material.source(),material.targets());
            var previous=repository.flowSupervision(run.scope(),run.runId(),item.runCaseId());
            int number=previous.map(value -> Math.addExact(value.executionWindowNo(),1)).orElse(1);
            if(previous.isPresent() && !repository.flowDrained(previous.orElseThrow()))throw new IllegalStateException("DEBUG_FLOW_PREVIOUS_FRONTIER_PENDING");
            var window=new FileParseFlowExecutionWindow(run.generation(),actualParent.jobId(),null,number,run.deadline(),lease.generation(),lease.attempt(),
                    "async-job:"+actualParent.jobId()+"/attempt:"+actualParent.attempts());
            var refs=new ArrayList<FileParseFlowRunRef>();
            for(var entry:prepared)refs.add(new FileParseFlowRunRef(scope,flows.freeze(entry.owner(),entry.plan(),entry.input(),window).id()));
            return repository.suspendCaseForFlow(lease,refs,clock.instant());
        });
    }
    private static IllegalStateException mismatch(){return new IllegalStateException("DEBUG_FLOW_START_PLAN_MISMATCH");}
}
