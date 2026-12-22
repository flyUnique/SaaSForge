package io.saasforge.fileparsing.adapter.toolflow.debug;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.debug.FileParseDebugFlowPages;
import io.saasforge.fileparsing.core.debug.FileParseDebugMedia;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;

/** Verifies selected bytes without changing the frozen page, granting a lease, or inventing a production Artifact. */
public final class DebugFlowDerivedSources {
    private DebugFlowDerivedSources() { }
    public static DebugFlowToolSources.Source require(FileParseFlowRuntimeRecords.FlowRunSnapshot run,JsonNode page,Map<String,Object> reference,
            Function<Map<String,Object>,DebugFlowToolSources.Source> lookup,DebugFlowRetainedFileProof retained) {
        require(run.owner() instanceof FileParseFlowOwner.DebugOwner);var owner=(FileParseFlowOwner.DebugOwner)run.owner();
        var base=lookup(lookup,map(page.path("source")));owned(owner,base);
        var current=lookup(lookup,reference);owned(owner,current);var selected=current;var visited=new HashSet<Long>();
        while(!current.reference().equals(base.reference())) {
            var file=current.derived();require(file!=null && file.flowAttemptId()!=null && file.role().image() && retained!=null
                    && visited.size()<64 && visited.add(file.id()) && Objects.equals(current.original().artifactId(),base.original().artifactId())
                    && current.original().checksumSha256().equals(base.original().checksumSha256()) && (file.pageIndex()==null || file.pageIndex()==page.path("pageIndex").intValue()));
            var original=retained.original(file);
            require(original.snapshot().run().id().equals(run.id()) && original.snapshot().run().owner().equals(owner)
                    && original.snapshot().run().planDigest().equals(run.planDigest()) && file.callDigest().equals(run.planDigest())
                    && file.runId().equals(owner.runId()) && file.runCaseId().equals(owner.runCaseId()));
            try {new FileParseDebugFlowPages.NativeFrame(file,original.metadata());}
            catch(IllegalArgumentException invalidFrame) {throw invalid();}
            var parentReference=file.parentTechnicalFileId()==null?Map.<String,Object>of("artifactId",file.sourceArtifactId().toString(),"checksumSha256",file.inputDigest())
                    :Map.<String,Object>of("debugTechnicalFileId",file.parentTechnicalFileId().toString(),"checksumSha256",file.inputDigest());
            var parent=lookup(lookup,parentReference);owned(owner,parent);
            require(parent.digest().equals(file.inputDigest()) && parent.original().artifactId().equals(current.original().artifactId())
                    && parent.original().checksumSha256().equals(current.original().checksumSha256()));
            var frame=file.media().frame();
            if(parent.derived()!=null)require(frame.equals(parent.derived().media().childFrame(parent.derived().fileId())));
            else require(parent.contentType().startsWith("image/") && frame.kind()==FileParseDebugMedia.FrameKind.SOURCE_ARTIFACT
                    || parent.contentType().equals("application/pdf") && frame.kind()==FileParseDebugMedia.FrameKind.PDF_PAGE && Objects.equals(frame.pageIndex(),file.pageIndex()));
            current=parent;
        }
        return selected;
    }
    private static DebugFlowToolSources.Source lookup(Function<Map<String,Object>,DebugFlowToolSources.Source> lookup,Map<String,Object> reference) {
        var result=lookup.apply(reference);require(result!=null && result.reference().equals(reference));return result;
    }
    private static void owned(FileParseFlowOwner.DebugOwner owner,DebugFlowToolSources.Source source) {
        var original=source.original();require(owner.scope().tenantId().equals(original.tenantId()) && owner.scope().sourceAppId().equals(original.sourceAppId()));
        if(source.derived()!=null) {
            var file=source.derived();require(file.scope().tenantId().equals(owner.scope().tenantId()) && file.scope().sourceAppId().equals(owner.scope().sourceAppId())
                    && file.side().name().equals(owner.side().name()) && file.rootCode().equals(owner.rootCode()) && file.planDigest().equals(owner.sidePlanDigest())
                    && file.sourceRequestId().equals(original.requestId()) && file.sourceArtifactId().equals(original.artifactId()) && file.sourceDigest().equals(original.checksumSha256()));
        }
    }
    private static Map<String,Object> map(JsonNode value) {require(value.isObject());return JsonContractSupport.strictMapper().convertValue(value,new tools.jackson.core.type.TypeReference<Map<String,Object>>(){});}
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("DEBUG_FLOW_DERIVED_SOURCE_UNPROVEN");}
    private static void require(boolean valid) {if(!valid)throw invalid();}
}
