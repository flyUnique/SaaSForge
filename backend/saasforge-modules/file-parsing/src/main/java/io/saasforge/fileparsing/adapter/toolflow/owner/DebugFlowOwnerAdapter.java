package io.saasforge.fileparsing.adapter.toolflow.owner;

import io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan;
import io.saasforge.fileparsing.core.quality.PostQualityConfiguration;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowOwner;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseDebugFlowAuthorityPort;
import io.saasforge.security.SecurityContext;
import java.time.Clock;
import java.util.List;
import java.util.Objects;

/** Golden-specific authority. A child never impersonates a production request or a synchronous parent lease. */
public final class DebugFlowOwnerAdapter {
    private final FileParseDebugFlowAuthorityPort authority;
    private final FileParseDebugRepository repository;
    private final FileParseDebugAuthorization authorization;
    private final Clock clock;
    public DebugFlowOwnerAdapter(FileParseDebugFlowAuthorityPort authority,FileParseDebugRepository repository,
            FileParseDebugAuthorization authorization,Clock clock) {
        this.authority=Objects.requireNonNull(authority); this.repository=Objects.requireNonNull(repository);
        this.authorization=Objects.requireNonNull(authorization); this.clock=Objects.requireNonNull(clock);
    }
    public record PreclaimSelection(io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowPreclaim current,Selected selected) { }
    public PreclaimSelection prepare(io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef ref,io.saasforge.asynctask.core.AsyncJob job) {
        var current=authority.requirePreclaim(ref,job);
        return new PreclaimSelection(current,qualify(current.flowRun(),current.debugRun(),current.runCase(),current.owner(),current.executionRef()));
    }
    public io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowPreclaim requirePreclaim(
            io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef ref,io.saasforge.asynctask.core.AsyncJob job) {
        return prepare(ref,job).current();
    }
    public io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowPreclaim requireProviderPreclaim(
            io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef ref,io.saasforge.asynctask.core.AsyncJob job) {
        var current=requirePreclaim(ref,job);
        if(current.debugRun().mode()!=FileParseDebugRecords.Mode.PARSE_COMPARE)throw new IllegalStateException("RULE_REPLAY forbids provider calls");
        return current;
    }
    public VerifiedDebugFlowOwner requireFlowChild(FileParseFlowNodeLease lease) {
        var current=authority.requireCurrent(lease); qualify(current); return current;
    }
    public VerifiedDebugFlowOwner requireProvider(FileParseFlowNodeLease lease) {
        var current=requireFlowChild(lease);
        if (current.debugRun().mode()!=FileParseDebugRecords.Mode.PARSE_COMPARE)
            throw new IllegalStateException("RULE_REPLAY forbids provider calls");
        return current;
    }
    public record Selected(FileParseDebugRecords.Revision revision,FileParseDebugPlan plan,
            FileParseDebugTechnicalPlan.Root root,List<io.saasforge.fileparsing.core.debug.FileParseDebugTarget> targets) {
        public Selected { targets=List.copyOf(targets); }
    }
    /** Metadata-only admission for a registered factory. This never grants a physical invocation lease. */
    public Selected metadata(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.FlowRunSnapshot flow) {
        return metadata(flow,true);
    }
    /** Historical metadata only: a completed graph needs no live execution lease and grants no new execution right. */
    public Selected metadataForProof(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.FlowRunSnapshot flow) {
        return metadata(flow,false);
    }
    private Selected metadata(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.FlowRunSnapshot flow,boolean active) {
        if(!(flow.owner() instanceof FileParseFlowOwner.DebugOwner owner)
                || active && flow.state().terminal() || !active && flow.state()!=io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowState.SUCCEEDED
                || flow.definition().kind()!=io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.DefinitionKind.DEBUG_SNAPSHOT
                || flow.activeReceiptId()!=null)throw mismatch();
        var scope=new FileParseDebugRecords.Scope(owner.scope().tenantId(),owner.scope().sourceAppId());
        var run=repository.findRun(scope,owner.runId()).orElseThrow(DebugFlowOwnerAdapter::mismatch);
        if(!scope.equals(run.scope()) || !owner.runId().equals(run.runId()) || flow.ownerGeneration()>run.generation()
                || !flow.parentJobId().equals(run.asyncJobId()) || !flow.deadline().equals(run.deadline())
                || !flow.definition().debugSnapshotDigest().equals(run.frozenDigest())
                || !"SYS_USER".equals(flow.requester().actorType()) || !run.requestedBy().equals(flow.requester().actorId()))throw mismatch();
        if(active && (run.cancelledAt()!=null || flow.ownerGeneration()!=run.generation()
                || !List.of(FileParseDebugRecords.RunState.RUNNING,FileParseDebugRecords.RunState.WAITING_NODES).contains(run.state())))throw mismatch();
        var rows=repository.pageRunCases(scope,run.runId(),0,100).stream().filter(item->owner.runCaseId().equals(item.runCaseId())).toList();
        if(rows.size()!=1)throw mismatch();var item=rows.getFirst();
        if(!scope.equals(item.scope()) || !run.runId().equals(item.runId()) || active
                && !List.of(FileParseDebugRecords.CaseState.RUNNING,FileParseDebugRecords.CaseState.WAITING_NODES).contains(item.state()))throw mismatch();
        return qualify(flow,run,item,owner,flow.executionRef(),active);
    }
    public Selected selected(FileParseFlowNodeLease lease) { return qualify(authority.requireCurrent(lease)); }
    public SecurityContext currentContext(FileParseFlowNodeLease lease) {
        var current=authority.requireCurrent(lease); var selected=qualify(current);
        return Objects.requireNonNull(authorization.forExecutionTargets(current.debugRun().scope(),current.debugRun().requestedBy(),
                lease.executionRef(),selected.plan().sourceRequestId(),selected.targets()));
    }
    private Selected qualify(VerifiedDebugFlowOwner current) {
        if(!current.lease().authority().leaseUntil().isAfter(clock.instant()))throw mismatch();
        return qualify(current.flowRun(),current.debugRun(),current.runCase(),current.owner(),current.lease().executionRef());
    }
    private Selected qualify(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.FlowRunSnapshot flow,
            FileParseDebugRecords.Run run,FileParseDebugRecords.RunCase item,FileParseFlowOwner.DebugOwner owner,String origin) {
        return qualify(flow,run,item,owner,origin,true);
    }
    private Selected qualify(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.FlowRunSnapshot flow,
            FileParseDebugRecords.Run run,FileParseDebugRecords.RunCase item,FileParseFlowOwner.DebugOwner owner,String origin,boolean active) {
        if (active && !run.deadline().isAfter(clock.instant()) || !flow.definition().debugSnapshotRef().equals("debug-run:"+run.runId())) throw mismatch();
        var revision=repository.findRevision(run.scope(),item.revisionId()).orElseThrow(DebugFlowOwnerAdapter::mismatch);
        var frozen=FileParseDebugPlan.frozenCase(run,item,revision);
        var side=frozen.plans().stream().filter(plan -> plan.side().name().equals(owner.side().name())
                && plan.digest().equals(owner.sidePlanDigest())).findFirst().orElseThrow(DebugFlowOwnerAdapter::mismatch);
        var technical=FileParseDebugTechnicalPlan.parse(side);
        if (technical.mode()!=run.mode()) throw mismatch();
        var root=technical.roots().stream().filter(value -> value.rootCode().equals(owner.rootCode())).findFirst().orElseThrow(DebugFlowOwnerAdapter::mismatch);
        var pins=repository.pinnedDependencies(run.scope(),FileParseDebugRecords.OwnerType.RUN,run.runId());
        for (Long sourceId:root.pageArtifactIds()) if (pins.stream().noneMatch(pin -> pin.kind()==FileParseDebugRecords.DependencyKind.ARTIFACT
                && pin.sourceRequestId().equals(side.sourceRequestId()) && pin.dependencyId().equals(sourceId))) throw mismatch();
        if (owner.purpose()==FileParseFlowOwner.Purpose.REPAIR && side.target().definition().stages().stream()
                .flatMap(stage -> PostQualityConfiguration.rounds(stage).stream()).noneMatch(round -> round.code().equals(owner.repairRoundCode()))) throw mismatch();
        var targets=frozen.plans().stream().map(FileParseDebugPlan::target).distinct().toList();
        authorization.forExecutionTargets(run.scope(),run.requestedBy(),origin,side.sourceRequestId(),targets);
        return new Selected(revision,side,root,targets);
    }
    private static IllegalStateException mismatch() { return new IllegalStateException("DEBUG_FLOW_PLAN_MISMATCH"); }
}
