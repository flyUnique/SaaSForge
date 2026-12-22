package io.saasforge.fileparsing.adapter.toolflow.debug;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionNativeFailure;
import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowBudgetService;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService;
import io.saasforge.fileparsing.core.debug.FileParseDebugFlowFileMetadata;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort;
import io.saasforge.fileparsing.port.FileParseDebugStagingRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseDebugFlowAuthorityPort;
import io.saasforge.security.SecurityContext;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import tools.jackson.core.type.TypeReference;

/** Claimed Tool output uses the native File protocol and current Debug publication; it grants no extra CPU lane. */
public final class DebugFlowFileWriter {
    private final DebugFlowOwnerAdapter owners;
    private final FileParseDebugFlowAuthorityPort authority;
    private final FileParseDebugStagingRepository staging;
    private final FileParseDebugOutputFilePort files;
    private final FileParseFlowNativeCallService calls;
    private final DebugFlowFilePublication publication;
    private final FileParseFlowBudgetService budgets;
    private final FileParseFlowNativeCallService.NativeDispatch runner;
    private final String bindingDigest;
    public DebugFlowFileWriter(DebugFlowOwnerAdapter owners,FileParseDebugFlowAuthorityPort authority,FileParseDebugStagingRepository staging,
            FileParseDebugOutputFilePort files,FileParseFlowNativeCallService calls,DebugFlowFilePublication publication,FileParseFlowBudgetService budgets,
            FileParseFlowNativeCallService.NativeDispatch runner,String bindingDigest) {
        this.owners=Objects.requireNonNull(owners); this.authority=Objects.requireNonNull(authority); this.staging=Objects.requireNonNull(staging);
        this.files=Objects.requireNonNull(files); this.calls=Objects.requireNonNull(calls); this.publication=Objects.requireNonNull(publication);
        this.budgets=Objects.requireNonNull(budgets); this.runner=Objects.requireNonNull(runner); this.bindingDigest=FileParseFlowContracts.digest(bindingDigest);
    }
    public FileParseDebugTechnicalFile store(FileParseFlowNodeLease lease,DebugFlowSourceAccess.Preflight preflight,DebugFlowToolSources.Source source,
            FileParseDebugOutputFilePort.Role role,String purpose,byte[] bytes,int maximumBytes,FileParseAffineGeometry geometry,Integer pageIndex,
            NativeReference nativeSource,Map<String,Object> attributes) {
        return store(lease,preflight,source,role,purpose,bytes,maximumBytes,geometry,pageIndex,nativeSource,attributes,
                io.saasforge.fileparsing.core.debug.FileParseDebugMedia.from(role,geometry));
    }
    public FileParseDebugTechnicalFile store(FileParseFlowNodeLease lease,DebugFlowSourceAccess.Preflight preflight,DebugFlowToolSources.Source source,
            FileParseDebugOutputFilePort.Role role,String purpose,byte[] bytes,int maximumBytes,FileParseAffineGeometry geometry,Integer pageIndex,
            NativeReference nativeSource,Map<String,Object> attributes,io.saasforge.fileparsing.core.debug.FileParseDebugMedia media) {
        Objects.requireNonNull(media).requireCompatible(role,geometry);
        if(role.image()) {
            try {
                var dimensions=io.saasforge.fileparsing.adapter.capability.ImageFileParseInputAdapter.inspectDimensions(role.contentType(),bytes);
                if(dimensions.width()!=media.width() || dimensions.height()!=media.height())throw new IllegalArgumentException("DEBUG_FLOW_FILE_MEDIA_DRIFT");
            } catch(IllegalArgumentException mismatch) {throw new IllegalArgumentException("DEBUG_FLOW_FILE_MEDIA_DRIFT",mismatch);}
        }
        var current=owners.requireFlowChild(lease); var prepared=preflight.current();
        require(prepared.flowRun().id().equals(lease.node().run().runId()) && prepared.node().id().equals(lease.node().nodeId())
                && prepared.owner().equals(current.owner()) && prepared.jobId().equals(lease.authority().childJobId())
                && prepared.jobAttempt()==lease.authority().childJobAttempt() && prepared.executionRef().equals(lease.executionRef())
                && prepared.flowRun().generation()==lease.authority().flowGeneration()
                && prepared.flowRun().executionWindowNo()==lease.authority().executionWindowNo());
        var original=source.original();
        require(original.tenantId().equals(current.owner().scope().tenantId()) && original.sourceAppId().equals(current.owner().scope().sourceAppId())
                && preflight.source().artifacts().stream().anyMatch(item -> item.artifactId().equals(original.artifactId())
                    && item.requestId().equals(original.requestId()) && item.checksumSha256().equals(original.checksumSha256())));
        var metadata=new FileParseDebugFlowFileMetadata(original.artifactId(),source.digest(),source.derived()==null?null:source.derived().id(),
                geometry,pageIndex,nativeSource,attributes,media);
        var execution=SecurityContext.systemExecution(preflight.requester().tenantContext(),preflight.requester().appContext(),preflight.requester().traceId(),lease.executionRef());
        var operation=new DebugNativeFileCall(lease,authority,staging,files,execution,role,bytes,maximumBytes,
                JsonContractSupport.strictMapper().convertValue(metadata,new TypeReference<Map<String,Object>>() {}),bindingDigest,budgets);
        var result=calls.execute(lease,operation.plan(purpose),operation,runner);
        if(result instanceof NativeCallOutcome.Unknown unknown)throw new FileParseExtractionNativeFailure(
                new FileParseToolResult.Failure(FileParseToolResult.FailureKind.UNKNOWN,unknown.safeCode(),Set.of(),List.of()));
        if(result instanceof NativeCallOutcome.KnownFailure failed)throw new FileParseExtractionNativeFailure(failed.failure());
        var file=publication.publish(lease,result.reference());
        require(file.scope().equals(current.debugRun().scope()) && file.runId().equals(current.debugRun().runId())
                && file.runCaseId().equals(current.runCase().runCaseId()) && file.side().name().equals(current.owner().side().name())
                && file.rootCode().equals(current.owner().rootCode()) && file.role()==role
                && file.digest().equals(Sha256Digests.bytes(bytes)) && file.sizeBytes()==bytes.length && file.media().equals(media));
        return file;
    }
    private static void require(boolean valid) {if(!valid)throw new IllegalArgumentException("DEBUG_FLOW_FILE_WRITER_ORIGIN_INVALID");}
}
