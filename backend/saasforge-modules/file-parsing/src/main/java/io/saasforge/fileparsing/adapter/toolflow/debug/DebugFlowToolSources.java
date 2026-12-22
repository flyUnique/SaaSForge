package io.saasforge.fileparsing.adapter.toolflow.debug;

import io.saasforge.common.id.InternalIdStrings;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Resolves declared scoped references. Derived Debug files keep their own identities and original source anchor. */
public final class DebugFlowToolSources {
    public record Source(FileParseArtifact original,FileParseDebugTechnicalFile derived,Integer width,Integer height,FileParseAffineGeometry geometry) {
        public String fileCode() {return derived==null?original.fileCode():derived.fileCode();}
        public String digest() {return derived==null?original.checksumSha256():derived.digest();}
        public String contentType() {return derived==null?original.contentType():derived.role().contentType();}
        public long sizeBytes() {return derived==null?original.sizeBytes():derived.sizeBytes();}
        public Integer pageIndex() {return derived==null?original.pageIndex():derived.pageIndex();}
        public Map<String,Object> reference() {return Map.of(derived==null?"artifactId":"debugTechnicalFileId",
                (derived==null?original.artifactId():derived.id()).toString(),"checksumSha256",digest());}
    }
    private final FileParseDebugRepository repository;
    private final FileParseDebugOutputFilePort files;
    private final DebugFlowRetainedFileProof retainedProof;
    public DebugFlowToolSources(FileParseDebugRepository repository,FileParseDebugOutputFilePort files) {
        this(repository,files,null);
    }
    public DebugFlowToolSources(FileParseDebugRepository repository,FileParseDebugOutputFilePort files,DebugFlowRetainedFileProof retainedProof) {
        this.repository=Objects.requireNonNull(repository); this.files=Objects.requireNonNull(files);this.retainedProof=retainedProof;
    }
    public Source resolve(DebugFlowSourceAccess.Preflight material,DebugFlowOwnerAdapter.Selected selected,Map<String,Object> reference) {
        boolean originalRef=reference.keySet().equals(Set.of("artifactId","checksumSha256"));
        boolean debugRef=reference.keySet().equals(Set.of("debugTechnicalFileId","checksumSha256"));
        if(!originalRef && !debugRef || !(reference.get("checksumSha256") instanceof String checksum))throw invalid();
        FileParseFlowContracts.digest(checksum);
        var value=reference.get(originalRef?"artifactId":"debugTechnicalFileId"); if(!(value instanceof String text))throw invalid();
        Long id=InternalIdStrings.requirePositive(text);
        var current=material.current(); var owner=current.owner(); var run=current.debugRun();
        require(material.source().scope().equals(run.scope()) && material.source().sourceDigest().equals(selected.plan().sourceDigest())
                && material.source().sourceDigest().equals(selected.revision().sourceDigest()) && selected.plan().digest().equals(owner.sidePlanDigest())
                && selected.root().rootCode().equals(owner.rootCode()) && material.requester().appId().equals(owner.scope().sourceAppId())
                && material.requester().tenantId().equals(owner.scope().tenantId()));
        FileParseDebugTechnicalFile file=null;
        if(debugRef) {
            file=io.saasforge.fileparsing.application.debug.FileParseDebugRetainedTechnicalFiles.find(repository,run,current.runCase(),id,
                    selected.plan().sourceRequestId(),repository.pinnedDependencies(run.scope(),FileParseDebugRecords.OwnerType.RUN,run.runId())).orElse(null);
            if(file==null)throw unavailable();
            require(file.scope().equals(run.scope()) && file.side().name().equals(owner.side().name()) && file.planDigest().equals(owner.sidePlanDigest())
                    && file.rootCode().equals(owner.rootCode()) && file.digest().equals(checksum));
        }
        Long anchorId=file==null?id:file.sourceArtifactId();
        var source=material.source().artifacts().stream().filter(artifact -> artifact.artifactId().equals(anchorId)).findFirst().orElseThrow(DebugFlowToolSources::unavailable);
        require(source.tenantId().equals(run.scope().tenantId()) && source.sourceAppId().equals(run.scope().sourceAppId())
                && source.requestId().equals(selected.plan().sourceRequestId()) && (selected.root().pageArtifactIds().contains(anchorId)
                || selected.root().replayInputs().stream().anyMatch(input -> input.artifactId().equals(anchorId) || input.sourceArtifactIds().contains(anchorId))));
        var pins=repository.pinnedDependencies(run.scope(),FileParseDebugRecords.OwnerType.RUN,run.runId());
        String factDigest=CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(source));
        require(pins.containsAll(material.source().pinDependencies()) && pins.stream().anyMatch(pin -> pin.kind()==FileParseDebugRecords.DependencyKind.ARTIFACT
                && pin.sourceRequestId().equals(source.requestId()) && pin.dependencyId().equals(source.artifactId()) && pin.digest().equals(factDigest)));
        if(file==null)require(source.checksumSha256().equals(checksum));
        else {
            require(file.sourceRequestId().equals(source.requestId()) && file.sourceDigest().equals(source.checksumSha256()) && pins.containsAll(file.dependencies()));
            if(!file.runId().equals(run.runId()) && file.flowAttemptId()!=null) {
                if(retainedProof==null)throw new IllegalStateException("DEBUG_REUSE_PROOF_UNAVAILABLE");
                retainedProof.verify(file);
            }
            files.requireTechnicalAvailable(material.requester(),file);
        }
        var geometry=file==null?null:file.geometry();
        Integer width=file==null?source.width():file.media().width(),height=file==null?source.height():file.media().height();
        if(file==null) {
            var media=material.source().media().stream().filter(item -> item.artifactId().equals(id)).findFirst().orElseThrow(DebugFlowToolSources::unavailable);
            require(media.checksumSha256().equals(checksum) && media.contentType().equals(source.contentType()));
            width=media.width(); height=media.height();
        }
        if(file!=null && !file.role().image()) {width=null;height=null;}
        return new Source(source,file,width,height,geometry);
    }
    private static void require(boolean valid) {if(!valid)throw unavailable();}
    private static IllegalStateException unavailable() {return new IllegalStateException("DEBUG_FLOW_SOURCE_REFERENCE_UNAVAILABLE");}
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("DEBUG_FLOW_SOURCE_REFERENCE_INVALID");}
}
