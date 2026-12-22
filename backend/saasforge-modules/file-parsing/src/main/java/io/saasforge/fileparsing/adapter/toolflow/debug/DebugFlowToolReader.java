package io.saasforge.fileparsing.adapter.toolflow.debug;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort;
import io.saasforge.security.SecurityContext;
import java.net.URI;
import java.util.Map;
import java.util.Objects;

/** Claimed reads preserve original/Debug identities and use the actual child execution origin. */
public final class DebugFlowToolReader {
    public record Content(DebugFlowToolSources.Source source,byte[] bytes) {
        public Content {Objects.requireNonNull(source);bytes=bytes.clone();}
        @Override public byte[] bytes() {return bytes.clone();}
    }
    private final DebugFlowOwnerAdapter owners;
    private final DebugFlowSourceAccess access;
    private final DebugFlowToolSources sources;
    private final FileParseDebugOutputFilePort files;
    private final DebugFlowRetainedFileReuse reuse;
    public DebugFlowToolReader(DebugFlowOwnerAdapter owners,DebugFlowSourceAccess access,DebugFlowToolSources sources,FileParseDebugOutputFilePort files) {
        this(owners,access,sources,files,null);
    }
    public DebugFlowToolReader(DebugFlowOwnerAdapter owners,DebugFlowSourceAccess access,DebugFlowToolSources sources,
            FileParseDebugOutputFilePort files,DebugFlowRetainedFileReuse reuse) {
        this.reuse=reuse;
        this.owners=Objects.requireNonNull(owners);this.access=Objects.requireNonNull(access);
        this.sources=Objects.requireNonNull(sources);this.files=Objects.requireNonNull(files);
    }
    public Content read(FileParseFlowNodeLease lease,DebugFlowSourceAccess.Preflight preflight,DebugFlowOwnerAdapter.Selected selected,
            Map<String,Object> reference,int maximumBytes) {
        if(maximumBytes<1 || maximumBytes>64*1024*1024)throw new IllegalArgumentException("DEBUG_FLOW_SOURCE_READ_LIMIT_INVALID");
        current(lease,preflight);
        var source=sources.resolve(preflight,selected,reference);
        requireReuseBinding(preflight,source);
        if(source.sizeBytes()>maximumBytes)throw new IllegalArgumentException("DEBUG_FLOW_SOURCE_READ_LIMIT_EXCEEDED");
        byte[] body;
        if(source.derived()==null)body=access.read(lease,preflight,source.original().artifactId());
        else {
            access.verify(lease,preflight);
            var file=source.derived();
            body=files.read(execution(lease,preflight),file.runId(),file.runCaseId(),file.role(),file.fileCode(),file.digest(),maximumBytes);
        }
        current(lease,preflight);
        if(body==null || body.length!=source.sizeBytes() || !Sha256Digests.bytes(body).equals(source.digest()))
            throw new IllegalStateException("DEBUG_FLOW_SOURCE_CONTENT_CHANGED");
        bindReuse(lease,preflight,source);
        current(lease,preflight);
        return new Content(source,body);
    }
    public URI processingUrl(FileParseFlowNodeLease lease,DebugFlowSourceAccess.Preflight preflight,DebugFlowOwnerAdapter.Selected selected,Map<String,Object> reference) {
        current(lease,preflight);
        var source=sources.resolve(preflight,selected,reference);
        requireReuseBinding(preflight,source);
        access.verify(lease,preflight);
        var execution=execution(lease,preflight);
        bindReuse(lease,preflight,source);
        URI result;
        if(source.derived()==null)result=files.sourceProcessingUrl(execution,source.original());
        else {var file=source.derived();result=files.processingUrl(execution,file.runId(),file.runCaseId(),file.role(),file.fileCode());}
        current(lease,preflight);
        return Objects.requireNonNull(result);
    }
    private static boolean inherited(DebugFlowSourceAccess.Preflight preflight,DebugFlowToolSources.Source source) {
        return source.derived()!=null && source.derived().flowAttemptId()!=null && !source.derived().runId().equals(preflight.current().debugRun().runId());
    }
    private void requireReuseBinding(DebugFlowSourceAccess.Preflight preflight,DebugFlowToolSources.Source source) {
        if(inherited(preflight,source) && reuse==null)throw new IllegalStateException("DEBUG_REUSE_BINDING_UNAVAILABLE");
    }
    private void bindReuse(FileParseFlowNodeLease lease,DebugFlowSourceAccess.Preflight preflight,DebugFlowToolSources.Source source) {
        if(inherited(preflight,source))reuse.bind(lease,preflight,source);
    }
    private void current(FileParseFlowNodeLease lease,DebugFlowSourceAccess.Preflight preflight) {
        DebugFlowSourceAccess.requirePreflight(owners.requireFlowChild(lease),preflight);
    }
    private static SecurityContext execution(FileParseFlowNodeLease lease,DebugFlowSourceAccess.Preflight preflight) {
        var requester=preflight.requester();
        return SecurityContext.systemExecution(requester.tenantContext(),requester.appContext(),requester.traceId(),lease.executionRef());
    }
}
