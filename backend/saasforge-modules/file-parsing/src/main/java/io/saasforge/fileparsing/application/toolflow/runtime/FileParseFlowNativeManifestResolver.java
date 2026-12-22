package io.saasforge.fileparsing.application.toolflow.runtime;

import io.saasforge.common.id.InternalIdStrings;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowManifestPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import tools.jackson.databind.JsonNode;

/** Metadata-only expansion under the coordinator's native owner lock. Values retain their lexical producer anchor. */
public final class FileParseFlowNativeManifestResolver implements FileParseFlowManifestPort {
    private final FileParseFlowPlanResolver plans;
    private final FileParseFlowProofRepository facts;
    private final FileParseArtifactRepository artifacts;
    private final FileParseGroupRepository groups;
    private final FileParseDebugRepository debug;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final java.util.function.Consumer<io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile> retainedProof;
    public FileParseFlowNativeManifestResolver(FileParseFlowPlanResolver plans,FileParseFlowProofRepository facts,
            FileParseArtifactRepository artifacts,FileParseGroupRepository groups,FileParseDebugRepository debug,Supplier<Long> ids,Clock clock,
            java.util.function.Consumer<io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile> retainedProof) {
        this.plans=Objects.requireNonNull(plans);this.facts=Objects.requireNonNull(facts);this.artifacts=Objects.requireNonNull(artifacts);
        this.groups=Objects.requireNonNull(groups);this.debug=Objects.requireNonNull(debug);this.ids=Objects.requireNonNull(ids);this.clock=Objects.requireNonNull(clock);this.retainedProof=Objects.requireNonNull(retainedProof);
    }
    @Override public List<FileParseFlowRuntimeRecords.ManifestItem> resolve(FileParseFlowRuntimeRecords.FlowRunSnapshot run,
            FileParseFlowRuntimeRecords.NodeSnapshot node,JsonNode supplied) {
        var ref=new FileParseFlowRunRef(run.owner().scope(),run.id());var snapshot=facts.read(run.owner(),ref);
        require(snapshot.run().planDigest().equals(run.planDigest()) && snapshot.run().inputDigest().equals(run.inputDigest()));
        var source=new FileParseFlowToolPreparation().manifestSource(run,plans.resolve(run).plan(),snapshot.facts(),node);
        require(same(source.values(),supplied));
        var authority=run.owner() instanceof FileParseFlowOwner.DebugOwner owner?debug(owner):null;
        var result=new ArrayList<FileParseFlowRuntimeRecords.ManifestItem>();var keys=new HashSet<String>();var expansion=new Expansion();
        preloadProductionArtifacts(run,supplied,source.origin(),expansion);
        String collection=CanonicalJson.sha256Hex(supplied);
        for(int order=0;order<supplied.size();order++) {
            var value=supplied.get(order);require(value.isObject());
            var identity=identity(run,value,source.origin(),authority,expansion);
            String key=value.has("itemKey")?value.path("itemKey").asString():identity.key();
            require(!key.isBlank() && key.length()<=256 && keys.add(key) && (!value.has("order") || value.path("order").isIntegralNumber() && value.path("order").intValue()==order));
            result.add(new FileParseFlowRuntimeRecords.ManifestItem(ids.get(),run.owner().scope(),run.id(),node.id(),key,order,identity.kind(),identity.id(),identity.digest(),collection,
                    new FileParseFlowRuntimeRecords.Payload(value,262144),clock.instant(),run.executionRef()));
        }
        return List.copyOf(result);
    }
    private void preloadProductionArtifacts(FileParseFlowRuntimeRecords.FlowRunSnapshot run,JsonNode values,JsonNode origin,Expansion expansion) {
        if(run.owner() instanceof FileParseFlowOwner.DebugOwner)return;
        var selected=new java.util.TreeSet<Long>();
        for(var value:values) {
            var frame=value.has("projection")?value.path("projection"):value;
            if(frame.path("source").has("groupId"))continue;
            var reference=value.has("artifactId")?value:value.path("source");
            if(reference.isMissingNode() && value.has("pageIndex"))reference=origin.path("source");
            if(reference.has("artifactId"))selected.add(id(reference.path("artifactId")));
        }
        require(selected.size()<=10000);if(selected.isEmpty())return;
        var scope=run.owner().scope();var request=request(run.owner());var seen=new HashSet<Long>();
        for(var artifact:artifacts.findByIds(scope.tenantId(),scope.sourceAppId(),request,List.copyOf(selected))) {
            require(scope.tenantId().equals(artifact.tenantId()) && scope.sourceAppId().equals(artifact.sourceAppId()) && request.equals(artifact.requestId())
                    && selected.contains(artifact.artifactId()) && seen.add(artifact.artifactId()));
            expansion.artifacts.put(artifactKey(scope.tenantId(),scope.sourceAppId(),request,artifact.artifactId()),artifact);
        }
        require(seen.equals(selected));
    }
    private static String artifactKey(Long tenant,Long app,Long request,Long id) {return tenant+":"+app+":"+request+":"+id;}
    private record Identity(FileParseFlowRuntimeRecords.SourceKind kind,Long id,String digest,String key) { }
    private Identity identity(FileParseFlowRuntimeRecords.FlowRunSnapshot run,JsonNode value,JsonNode origin,DebugSource saved,Expansion expansion) {
        var frame=value.has("projection")?value.path("projection"):value;
        if(frame.path("source").has("debugRunId")) {
            require(saved!=null && saved.pins().containsAll(saved.source().pinDependencies()));
            var anchor=io.saasforge.fileparsing.application.debug.FileParseDebugProjectionFrames.verify(saved.owner(),saved.side(),saved.source(),frame,
                    sourceId->artifact(expansion,run.owner().scope().tenantId(),run.owner().scope().sourceAppId(),saved.side().sourceRequestId(),sourceId));
            return new Identity(FileParseFlowRuntimeRecords.SourceKind.DEBUG_SOURCE,anchor.artifactId(),anchor.checksumSha256(),"debug-root:"+saved.owner().rootCode());
        }
        if(frame.path("source").has("groupId")) {
            require(saved==null);Long request=request(run.owner());Long id=id(frame.path("source").path("groupId"));
            var group=expansion.groups.computeIfAbsent(id,key->groups.findById(run.owner().scope().tenantId(),run.owner().scope().sourceAppId(),request,key).orElseThrow(FileParseFlowNativeManifestResolver::invalid));
            require(group.groupId().equals(id) && group.requestId().equals(request) && group.tenantId().equals(run.owner().scope().tenantId()) && group.sourceAppId().equals(run.owner().scope().sourceAppId()));
            require(group.state()==io.saasforge.fileparsing.core.workspace.FileParseGroupState.CONFIRMED
                    || group.state()==io.saasforge.fileparsing.core.workspace.FileParseGroupState.DRAFT
                    && run.owner().toolStage().ordinal()<=io.saasforge.fileparsing.core.stage.FileParseStageCode.INITIALIZE.ordinal());
            return new Identity(FileParseFlowRuntimeRecords.SourceKind.GROUP,id,CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(group)),"group:"+id);
        }
        JsonNode reference=value.has("artifactId") || value.has("debugTechnicalFileId")?value:value.path("source");
        if(reference.isMissingNode() && value.has("pageIndex"))reference=origin.path("source");
        require(reference.isObject() && reference.size()==2 && reference.path("checksumSha256").isString());
        String digest=io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.digest(reference.path("checksumSha256").asString());
        Integer page=null;
        if(value.has("pageIndex")) {
            var index=value.path("pageIndex");require(index.isIntegralNumber() && index.canConvertToInt() && index.intValue()>=0 && index.intValue()<10000);page=index.intValue();
            if(!value.has("source"))require(origin.path("pageCount").isIntegralNumber() && page<origin.path("pageCount").intValue());
        }
        if(reference.has("debugTechnicalFileId")) {
            require(saved!=null);Long id=id(reference.path("debugTechnicalFileId"));
            var file=expansion.technical.computeIfAbsent(id,key->io.saasforge.fileparsing.application.debug.FileParseDebugRetainedTechnicalFiles.find(debug,saved.run(),saved.item(),key,
                    saved.source().selection().sourceRequestId(),saved.pins()).orElseThrow(FileParseFlowNativeManifestResolver::invalid));
            require(file.scope().equals(saved.run().scope())
                    && file.side().name().equals(saved.owner().side().name()) && file.rootCode().equals(saved.owner().rootCode()) && file.planDigest().equals(saved.owner().sidePlanDigest())
                    && file.digest().equals(digest) && saved.pins().containsAll(file.dependencies()) && saved.allowed().contains(file.sourceArtifactId())
                    && (page==null || file.pageIndex()==null || Objects.equals(page,file.pageIndex())));
            if(!file.runId().equals(saved.run().runId()) && file.flowAttemptId()!=null && expansion.verified.add(file.id()))retainedProof.accept(file);
            var anchor=saved.source().artifacts().stream().filter(a->a.artifactId().equals(file.sourceArtifactId())).findFirst().orElseThrow(FileParseFlowNativeManifestResolver::invalid);
            var current=artifact(expansion,run.owner().scope().tenantId(),run.owner().scope().sourceAppId(),anchor.requestId(),anchor.artifactId());
            require(file.sourceRequestId().equals(anchor.requestId()) && file.sourceDigest().equals(anchor.checksumSha256()) && same(JsonContractSupport.strictMapper().valueToTree(current),JsonContractSupport.strictMapper().valueToTree(anchor)));
            if(value.has("sourceAnchor"))require(same(value.path("sourceAnchor"),JsonContractSupport.strictMapper().valueToTree(java.util.Map.of("artifactId",file.sourceArtifactId().toString(),"checksumSha256",file.sourceDigest()))));
            return new Identity(FileParseFlowRuntimeRecords.SourceKind.DEBUG_TECHNICAL_FILE,id,digest,"debug-file:"+id+suffix(page));
        }
        Long id=id(reference.path("artifactId"));FileParseArtifact artifact;
        if(saved!=null) {
            require(saved.allowed().contains(id));artifact=saved.source().artifacts().stream().filter(a->a.artifactId().equals(id)).findFirst().orElseThrow(FileParseFlowNativeManifestResolver::invalid);
            require(saved.pins().containsAll(saved.source().pinDependencies()));
            artifact=artifact(expansion,artifact.tenantId(),artifact.sourceAppId(),artifact.requestId(),id);
            require(artifact.requestId().equals(saved.source().selection().sourceRequestId()));
        } else artifact=artifact(expansion,run.owner().scope().tenantId(),run.owner().scope().sourceAppId(),request(run.owner()),id);
        require(artifact.artifactId().equals(id) && artifact.tenantId().equals(run.owner().scope().tenantId()) && artifact.sourceAppId().equals(run.owner().scope().sourceAppId())
                && artifact.checksumSha256().equals(digest) && (page==null || artifact.pageIndex()==null || Objects.equals(page,artifact.pageIndex()))
                && (saved!=null || artifact.requestId().equals(request(run.owner()))));
        if(value.has("sourceAnchor"))require(same(value.path("sourceAnchor"),reference));
        if(value.has("target"))require(same(value.path("target"),run.inputPayload().json().path("target")));
        return new Identity(saved==null?FileParseFlowRuntimeRecords.SourceKind.ARTIFACT:FileParseFlowRuntimeRecords.SourceKind.DEBUG_SOURCE,id,digest,"artifact:"+id+suffix(page));
    }
    /** Request-local metadata memoization. No knowledge survives a new owning expansion or promotes an unknown source. */
    private static final class Expansion {
        final java.util.Map<String,FileParseArtifact> artifacts=new java.util.HashMap<>();
        final java.util.Map<Long,io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile> technical=new java.util.HashMap<>();
        final java.util.Map<Long,io.saasforge.fileparsing.core.workspace.FileParseGroup> groups=new java.util.HashMap<>();
        final java.util.Set<Long> verified=new HashSet<>();
    }
    private FileParseArtifact artifact(Expansion expansion,Long tenant,Long app,Long request,Long id) {
        return expansion.artifacts.computeIfAbsent(artifactKey(tenant,app,request,id),key->artifacts.findById(tenant,app,request,id).orElseThrow(FileParseFlowNativeManifestResolver::invalid));
    }
    private record DebugSource(FileParseFlowOwner.DebugOwner owner,FileParseDebugRecords.Run run,FileParseDebugRecords.RunCase item,
            FileParseVerifiedDebugSource source,FileParseDebugPlan side,java.util.Set<Long> allowed,List<FileParseDebugRecords.Dependency> pins) { }
    private DebugSource debug(FileParseFlowOwner.DebugOwner owner) {
        var scope=new FileParseDebugRecords.Scope(owner.scope().tenantId(),owner.scope().sourceAppId());var run=debug.findRun(scope,owner.runId()).orElseThrow(FileParseFlowNativeManifestResolver::invalid);
        require(run.scope().equals(scope) && run.runId().equals(owner.runId()));
        var cases=debug.pageRunCases(scope,run.runId(),0,100);require(cases.size()<=100);
        var item=cases.stream().filter(c->c.runCaseId().equals(owner.runCaseId()) && c.scope().equals(scope) && c.runId().equals(run.runId())).findFirst().orElseThrow(FileParseFlowNativeManifestResolver::invalid);
        var revision=debug.findRevision(scope,item.revisionId()).orElseThrow(FileParseFlowNativeManifestResolver::invalid);
        var frozen=FileParseDebugPlan.frozenCase(run,item,revision);
        var side=frozen.plans().stream().filter(p->p.side().name().equals(owner.side().name()) && p.digest().equals(owner.sidePlanDigest())).findFirst().orElseThrow(FileParseFlowNativeManifestResolver::invalid);
        var root=FileParseDebugTechnicalPlan.parse(side).roots().stream().filter(r->r.rootCode().equals(owner.rootCode())).findFirst().orElseThrow(FileParseFlowNativeManifestResolver::invalid);
        var source=JsonContractSupport.strictMapper().treeToValue(revision.sourceSelection(),FileParseVerifiedDebugSource.class);
        require(source.scope().equals(scope) && source.sourceDigest().equals(revision.sourceDigest()) && source.sourceDigest().equals(side.sourceDigest())
                && source.selection().sourceRequestId().equals(side.sourceRequestId()));
        var allowed=new HashSet<>(root.pageArtifactIds());root.replayInputs().forEach(input->{allowed.add(input.artifactId());allowed.addAll(input.sourceArtifactIds());});
        return new DebugSource(owner,run,item,source,side,java.util.Set.copyOf(allowed),debug.pinnedDependencies(scope,FileParseDebugRecords.OwnerType.RUN,run.runId()));
    }
    private static String suffix(Integer page) {return page==null?"":"/page:"+page;}
    private static Long request(FileParseFlowOwner owner) {return owner instanceof FileParseFlowOwner.StageOwner stage?stage.requestId():((FileParseFlowOwner.UnitOwner)owner).requestId();}
    private static Long id(JsonNode value) {require(value.isString());return InternalIdStrings.requirePositive(value.asString());}
    private static boolean same(JsonNode left,JsonNode right) {return CanonicalJson.sha256Hex(left).equals(CanonicalJson.sha256Hex(right));}
    private static void require(boolean valid) {if(!valid)throw invalid();}
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("FLOW_MANIFEST_NATIVE_SOURCE_INVALID");}
}
