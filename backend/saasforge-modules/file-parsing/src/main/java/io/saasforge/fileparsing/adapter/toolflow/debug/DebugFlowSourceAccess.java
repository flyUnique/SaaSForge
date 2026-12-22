package io.saasforge.fileparsing.adapter.toolflow.debug;

import io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization;
import io.saasforge.fileparsing.application.debug.FileParseDebugCaseService;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceService;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowOwner;
import io.saasforge.fileparsing.port.FileParseDebugFilePort;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseDebugFlowAuthorityPort;
import io.saasforge.security.SecurityContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Actual saved source verification, independent of the synchronous parent Case lease. */
public final class DebugFlowSourceAccess {
    public record Material(VerifiedDebugFlowOwner current, FileParseDebugRecords.Revision revision,
            FileParseVerifiedDebugSource source, List<FileParseDebugTarget> targets, SecurityContext requester) {
        public Material { targets=List.copyOf(targets); }
    }
    private final FileParseDebugFlowAuthorityPort authority;
    private final FileParseDebugRepository repository;
    private final FileParseDebugCaseService cases;
    private final FileParseDebugSourceService sources;
    private final FileParseDebugAuthorization authorization;
    private final FileParseDebugFilePort references;
    public DebugFlowSourceAccess(FileParseDebugFlowAuthorityPort authority,FileParseDebugRepository repository,
            FileParseDebugCaseService cases,FileParseDebugSourceService sources,FileParseDebugAuthorization authorization,
            FileParseDebugFilePort references) {
        this.authority=Objects.requireNonNull(authority); this.repository=Objects.requireNonNull(repository);
        this.cases=Objects.requireNonNull(cases); this.sources=Objects.requireNonNull(sources);
        this.authorization=Objects.requireNonNull(authorization); this.references=Objects.requireNonNull(references);
    }
    public record Preflight(io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowPreclaim current,
            FileParseDebugRecords.Revision revision,FileParseVerifiedDebugSource source,List<FileParseDebugTarget> targets,SecurityContext requester) {
        public Preflight { targets=List.copyOf(targets); }
    }
    private enum SourceCheck { CONTENT, METADATA }
    public record SourceMetadata(FileParseDebugRecords.Revision revision,FileParseVerifiedDebugSource source,
            List<FileParseDebugTarget> targets,SecurityContext requester) {
        public SourceMetadata {targets=List.copyOf(targets);}
    }
    /** Native records and current source authorization only; this never acquires an invocation lease. */
    public SourceMetadata sourceMetadata(FileParseDebugRecords.Run run,FileParseDebugRecords.RunCase item,String origin) {
        return selection(run,item,origin,SourceCheck.METADATA);
    }
    public Preflight preparePreclaim(io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef ref,
            io.saasforge.asynctask.core.AsyncJob job) {
        var current=authority.requirePreclaim(ref,job);
        var selected=selection(current.debugRun(),current.runCase(),current.executionRef(),SourceCheck.METADATA);
        authority.requirePreclaim(ref,job); // Native physical attempt/cancellation may change while metadata is read.
        return new Preflight(current,selected.revision(),selected.source(),selected.targets(),selected.requester());
    }
    public Material prepare(FileParseFlowNodeLease lease) {
        var current=authority.requireCurrent(lease);
        var selected=selection(current.debugRun(),current.runCase(),lease.executionRef(),SourceCheck.CONTENT);
        return new Material(current,selected.revision(),selected.source(),selected.targets(),selected.requester());
    }
    private SourceMetadata selection(FileParseDebugRecords.Run run,FileParseDebugRecords.RunCase item,String origin,SourceCheck check) {
        if(!run.scope().equals(item.scope()) || !run.runId().equals(item.runId()))throw new IllegalArgumentException("DEBUG_FLOW_SOURCE_OWNER_MISMATCH");
        var revision=repository.findRevision(run.scope(),item.revisionId()).orElseThrow();
        var selected=FileParseDebugPlan.frozenCase(run,item,revision);
        var targets=selected.plans().stream().map(FileParseDebugPlan::target).distinct().toList();
        var source=cases.frozen(revision);
        var context=authorization.forExecutionTargets(run.scope(),run.requestedBy(),origin,revision.sourceRequestId(),targets);
        if(check==SourceCheck.CONTENT)sources.revalidateExecution(run.scope(),run.requestedBy(),origin,source,targets);
        else sources.revalidateExecutionMetadata(run.scope(),run.requestedBy(),origin,source,targets);
        return new SourceMetadata(revision,source,targets,context);
    }
    public byte[] read(Material material,Long sourceArtifactId) {
        var current=authority.requireCurrent(material.current().lease());
        return sources.readExecution(current.debugRun().scope(),current.debugRun().requestedBy(),current.lease().executionRef(),
                material.source(),material.targets(),sourceArtifactId).bytes();
    }
    /** Rechecks the frozen closure without downloading every source body. */
    public void verify(FileParseFlowNodeLease lease,Preflight material) {
        var current=authority.requireCurrent(lease);
        requirePreflight(current,material);
        sources.revalidateExecutionMetadata(current.debugRun().scope(),current.debugRun().requestedBy(),lease.executionRef(),
                material.source(),material.targets());
        authority.requireCurrent(lease);
    }
    public byte[] read(FileParseFlowNodeLease lease,Preflight material,Long sourceArtifactId) {
        var current=authority.requireCurrent(lease);
        requirePreflight(current,material);
        var bytes=sources.readExecution(current.debugRun().scope(),current.debugRun().requestedBy(),lease.executionRef(),
                material.source(),material.targets(),sourceArtifactId).bytes();
        authority.requireCurrent(lease);
        return bytes;
    }
    static void requirePreflight(VerifiedDebugFlowOwner current,Preflight material) {
        var lease=current.lease(); var prepared=material.current();
        if(!prepared.flowRun().id().equals(lease.node().run().runId()) || !prepared.node().id().equals(lease.node().nodeId())
                || !prepared.owner().equals(current.owner()) || !prepared.jobId().equals(lease.authority().childJobId())
                || prepared.jobAttempt()!=lease.authority().childJobAttempt() || !prepared.executionRef().equals(lease.executionRef())
                || prepared.flowRun().generation()!=lease.authority().flowGeneration()
                || prepared.flowRun().executionWindowNo()!=lease.authority().executionWindowNo())
            throw new IllegalArgumentException("DEBUG_FLOW_TOOL_READ_ORIGIN_INVALID");
    }
    /** Acquires source -> Golden Case -> Run before Flow/native File locks. */
    public void lockOwners(Material material) {
        var run=material.current().debugRun();
        repository.lockSourceRequests(run.scope(),material.source().pinDependencies().stream().map(FileParseDebugRecords.Dependency::sourceRequestId).toList());
        repository.lockCase(run.scope(),material.revision().caseId()).orElseThrow();
        if(run.resumeFromRunId()==null)repository.lockRun(run.scope(),run.runId()).orElseThrow();
        else for(Long id:io.saasforge.fileparsing.application.debug.FileParseDebugResumeChain.read(repository,run.scope(),run.runId()).stream()
                .map(FileParseDebugRecords.Run::runId).distinct().sorted().toList())repository.lockRun(run.scope(),id).orElseThrow();
    }
    /** Metadata only; every physical File is locked together in ascending native File ID order. */
    public void verifyLocked(Material material, String outputFileCode, FileParseDebugTechnicalFile parent) {
        verifyLocked(material,outputFileCode,parent,null);
    }
    public void verifyLocked(Material material,String outputFileCode,FileParseDebugTechnicalFile parent,FileParseDebugTechnicalFile frame) {
        var current=authority.requireCurrent(material.current().lease()); var run=current.debugRun();
        var codes=new ArrayList<String>(); material.source().artifacts().forEach(value -> codes.add(value.fileCode()));
        codes.add(material.revision().expectedFileCode()); codes.add(outputFileCode);
        if (parent!=null) codes.add(parent.fileCode());
        if (frame!=null) codes.add(frame.fileCode());
        references.lockForRelease(material.requester(),codes);
        var expected=references.lockReferences(material.requester(),List.of(material.source()),List.of(material.revision()));
        sources.requireMetadataFreshExecutionInTransaction(run.scope(),run.requestedBy(),current.lease().executionRef(),material.source(),material.targets());
        var pins=repository.pinnedDependencies(run.scope(),FileParseDebugRecords.OwnerType.RUN,run.runId());
        if (!pins.containsAll(expected) || !pins.containsAll(material.source().pinDependencies())
                || parent!=null && !pins.containsAll(parent.dependencies()) || frame!=null && !pins.containsAll(frame.dependencies())) throw new IllegalStateException("DEBUG_FLOW_SOURCE_PINS_MISSING");
        authority.requireCurrent(current.lease());
    }
}
