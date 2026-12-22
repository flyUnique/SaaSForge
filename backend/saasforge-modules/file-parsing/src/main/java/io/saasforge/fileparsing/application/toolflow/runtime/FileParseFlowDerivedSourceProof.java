package io.saasforge.fileparsing.application.toolflow.runtime;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** Read-only qualification of physical bytes derived inside this actual UNIT Flow. It grants no lease or execution right. */
public final class FileParseFlowDerivedSourceProof {
    private final FileParseFlowRunRef flow;
    private final FileParseFlowOwner owner;
    private final Long anchorId,sourceId;
    private final String anchorDigest,sourceDigest,anchorSnapshot,sourceSnapshot;
    private final List<Long> nativeUnitIds;
    private FileParseFlowDerivedSourceProof(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseArtifact anchor,FileParseArtifact source,List<Long> nativeUnitIds) {
        flow=new FileParseFlowRunRef(run.owner().scope(),run.id());owner=run.owner();anchorId=anchor.artifactId();sourceId=source.artifactId();
        anchorDigest=anchor.checksumSha256();sourceDigest=source.checksumSha256();anchorSnapshot=digest(anchor);sourceSnapshot=digest(source);this.nativeUnitIds=List.copyOf(nativeUnitIds);
    }
    public static FileParseFlowDerivedSourceProof verify(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseArtifact anchor,FileParseArtifact source,
            FileParseFlowPreprocessRepository nativeFacts,FileParseArtifactRepository artifacts) {
        require(run.owner() instanceof FileParseFlowOwner.UnitOwner);
        var owner=(FileParseFlowOwner.UnitOwner)run.owner();var scope=new FileParseExecutionScope(owner.scope().tenantId(),owner.scope().sourceAppId(),owner.requestId());
        owned(scope,anchor);owned(scope,source);var original=new FileParseFlowRunRef(owner.scope(),run.id());
        var current=source;var visited=new HashSet<Long>();var units=new ArrayList<Long>();
        while(!current.artifactId().equals(anchor.artifactId())) {
            require(visited.size()<64 && visited.add(current.artifactId()) && current.artifactRole()==FileParseArtifactRole.PREPROCESS_PAGE
                    && current.contentType().startsWith("image/") && Objects.equals(current.pageIndex(),anchor.pageIndex()));
            var stored=artifacts.findById(scope.tenantId(),scope.sourceAppId(),scope.requestId(),current.artifactId()).orElseThrow(FileParseFlowDerivedSourceProof::invalid);
            require(same(stored,current));
            var fact=nativeFacts.findPublishedByArtifact(scope,current.artifactId()).orElseThrow(FileParseFlowDerivedSourceProof::invalid);
            var unit=fact.unit();var returned=fact.returnedArtifact();
            require(unit!=null && unit.context().scope().equals(scope) && unit.state()==FileParsePreprocessUnit.State.SUCCEEDED && unit.result()!=null
                    && fact.producer().run().equals(original) && fact.publishedByAttemptId()!=null && fact.publishedByAttemptId()>0 && returned!=null);
            var result=unit.result();var plan=unit.plan();
            require(result.unitId().equals(unit.id()) && result.planDigest().equals(plan.digest()) && same(result.artifact(),current)
                    && returned.preparedBy().equals(fact.producer()) && returned.preparedAttemptId().equals(fact.producerAttemptId())
                    && returned.nativeReference().kind().equals("PREPROCESS_UNIT") && returned.nativeReference().id().equals(unit.id())
                    && returned.nativePlanDigest().equals(plan.digest()) && returned.sourceArtifactId().equals(plan.sourceArtifactId()) && returned.sourceDigest().equals(plan.inputDigest())
                    && returned.outputRole()==current.artifactRole() && returned.fileCode().equals(current.fileCode()) && returned.contentType().equals(current.contentType())
                    && returned.sizeBytes()==current.sizeBytes() && returned.checksumSha256().equals(current.checksumSha256()) && Objects.equals(returned.pageIndex(),current.pageIndex()));
            var parent=artifacts.findById(scope.tenantId(),scope.sourceAppId(),scope.requestId(),plan.sourceArtifactId()).orElseThrow(FileParseFlowDerivedSourceProof::invalid);
            owned(scope,parent);require(parent.checksumSha256().equals(plan.inputDigest()) && Objects.equals(parent.pageIndex(),anchor.pageIndex()));
            var geometry=result.geometry();require(geometry!=null && geometry.equals(returned.geometry())
                    && Objects.equals(parent.width(),geometry.sourceWidth()) && Objects.equals(parent.height(),geometry.sourceHeight())
                    && Objects.equals(current.width(),geometry.outputWidth()) && Objects.equals(current.height(),geometry.outputHeight()));
            units.add(unit.id());current=parent;
        }
        require(same(current,anchor));return new FileParseFlowDerivedSourceProof(run,anchor,source,units);
    }
    public List<Long> nativeUnitIds() {return nativeUnitIds;}
    public void require(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseArtifact anchor,FileParseArtifact source) {
        require(anchorSnapshot.equals(digest(anchor)));
        require(run,JsonContractSupport.strictMapper().valueToTree(java.util.Map.of("artifactId",anchor.artifactId().toString(),"checksumSha256",anchor.checksumSha256())),source);
    }
    public void require(FileParseFlowRuntimeRecords.FlowRunSnapshot run,tools.jackson.databind.JsonNode anchorReference,FileParseArtifact source) {
        require(run.owner().equals(owner) && run.id().equals(flow.runId()) && run.owner().scope().equals(flow.scope()));
        requireReference(anchorReference,source);
    }
    public void requireReference(tools.jackson.databind.JsonNode anchorReference,FileParseArtifact source) {
        require(JsonContractSupport.strictMapper().valueToTree(java.util.Map.of("artifactId",anchorId.toString(),"checksumSha256",anchorDigest)).equals(anchorReference)
                && sourceId.equals(source.artifactId()) && sourceDigest.equals(source.checksumSha256()) && sourceSnapshot.equals(digest(source)));
        var unit=(FileParseFlowOwner.UnitOwner)owner;owned(new FileParseExecutionScope(owner.scope().tenantId(),owner.scope().sourceAppId(),unit.requestId()),source);
    }
    private static void owned(FileParseExecutionScope scope,FileParseArtifact value) {require(value!=null && scope.tenantId().equals(value.tenantId()) && scope.sourceAppId().equals(value.sourceAppId()) && scope.requestId().equals(value.requestId()));}
    private static String digest(Object value) {return CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(value));}
    private static boolean same(Object left,Object right) {return digest(left).equals(digest(right));}
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("FLOW_DERIVED_SOURCE_UNPROVEN");}
    private static void require(boolean valid) {if(!valid)throw invalid();}
}
