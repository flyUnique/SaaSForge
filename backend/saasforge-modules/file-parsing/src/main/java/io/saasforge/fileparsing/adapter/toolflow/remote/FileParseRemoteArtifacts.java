package io.saasforge.fileparsing.adapter.toolflow.remote;

import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionNativeFailure;
import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.toolflow.owner.ProductionFlowArtifactAdapter;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.NativePreprocessCall;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessBudget;
import io.saasforge.fileparsing.core.toolflow.proof.PreparedNativeArtifact;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.core.transform.FileParseImplementationDigests;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParsePreprocessOperation;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowArtifactAuthorityPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.json.JsonMapper;

/** Publishes verified remote bytes through the existing native File reservation and artifact proof ledger. */
public final class FileParseRemoteArtifacts {
    /** Exact internal File writer target, also pinned and checked by publication/proof metadata. */
    public static FileParsePreprocessIdentity outputIdentity() { return PreparedRemoteOutput.IDENTITY; }
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final FileParseFlowNativeCallService calls;
    private final FileParseFlowPreprocessRepository nativeResults;
    private final FileParseFlowArtifactAuthorityPort authority;
    private final FileParseArtifactPort files;
    private final ProductionFlowArtifactAdapter publication;
    private final FileParseResourceCalls runner;
    public FileParseRemoteArtifacts(FileParseFlowNativeCallService calls,FileParseFlowPreprocessRepository nativeResults,
            FileParseFlowArtifactAuthorityPort authority,FileParseArtifactPort files,ProductionFlowArtifactAdapter publication,FileParseResourceCalls runner) {
        this.calls=Objects.requireNonNull(calls);this.nativeResults=Objects.requireNonNull(nativeResults);this.authority=Objects.requireNonNull(authority);
        this.files=Objects.requireNonNull(files);this.publication=Objects.requireNonNull(publication);this.runner=Objects.requireNonNull(runner);
    }
    public FileParseArtifact store(FileParseFlowNodeLease lease,FileParseExecutionScope scope,FileParseArtifact source,FileParseArtifactRole role,String purpose,
            String contentType,byte[] body,FileParseAffineGeometry geometry,Map<String,Object> metadata,FileParseFlowPreprocessBudget budget,int outputOrder) {
        FileParseFlowContracts.id(purpose);
        var policy=io.saasforge.fileparsing.core.stage.FileParseStageOutputArtifactPolicy.forRole(role);
        if(!policy.allowedContentTypes().contains(contentType) || body==null || body.length<1 || body.length>policy.maximumBytes()
                || body.length>budget.maximumOwnerBytes() || outputOrder<0 || outputOrder>=10000
                || contentType.startsWith("image/") && geometry==null)throw new IllegalArgumentException("FLOW_REMOTE_OUTPUT_CONTRACT_INVALID");
        byte[] bytes=body.clone();
        var frozenMetadata=JsonContractSupport.canonicalImmutableMap(metadata,"remote artifact metadata");
        FileParseFlowContracts.json(JSON.valueToTree(frozenMetadata),262144);
        var operation=new PreparedRemoteOutput(source.checksumSha256(),contentType,bytes,geometry,frozenMetadata);
        var parameters=Map.<String,Object>of("outputRole",role.name(),"outputDigest",Sha256Digests.bytes(bytes),"contentType",contentType,
                "metadataDigest",io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(JSON.valueToTree(frozenMetadata)),
                "geometryDigest",io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(JSON.valueToTree(geometry)));
        var recipe=new FileParsePreprocessRecipe("flow.remote-artifact","1",List.of(new FileParsePreprocessRecipe.Step(operation.identity(),parameters)));
        var plan=new FileParsePreprocessPlan("flow:"+lease.node().nodeId()+":"+lease.attemptId()+":"+purpose,source.artifactId(),source.checksumSha256(),source.pageIndex(),outputOrder,recipe,role,FileParseArtifactRelationType.EVIDENCE_OF);
        var call=new NativeCallPlan("PREPROCESS_UNIT",operation.identity().code(),operation.identity().version(),operation.identity().digest(),lease.authority().inputDigest(),purpose,1,lease.authority().leaseUntil());
        var delegate=new NativePreprocessCall(lease,scope,source,plan,budget,operation,nativeResults,authority,files);
        // The enclosing extraction Tool owns its preclaimed computation permit. This dispatch adds no second CPU pool/permit.
        var outcome=calls.execute(lease,call,delegate,(deadline,dispatch) -> runner.executeAdmitted(deadline,dispatch));
        if(outcome instanceof NativeCallOutcome.Unknown unknown)throw new FileParseExtractionNativeFailure(new FileParseToolResult.Failure(FileParseToolResult.FailureKind.UNKNOWN,unknown.safeCode(),Set.of(),List.of()));
        if(outcome instanceof NativeCallOutcome.KnownFailure failed)throw new FileParseExtractionNativeFailure(failed.failure());
        var prepared=JSON.treeToValue(((NativeCallOutcome.KnownReturned)outcome).value(),PreparedNativeArtifact.class);
        var accepted=publication.publish(lease,prepared);
        var fact=nativeResults.find(scope,prepared.nativeReference().id()).orElseThrow();
        if(fact.unit().result()==null || !accepted.artifactId().equals(fact.unit().result().artifact().artifactId()))throw new IllegalStateException("FLOW_REMOTE_PUBLICATION_NOT_VERIFIED");
        return fact.unit().result().artifact();
    }
    public FileParseFlowPreprocessRepository.NativeFact accepted(FileParseExecutionScope scope,Long id) {
        return nativeResults.findPublishedByArtifact(scope,id).orElseThrow(() -> new IllegalStateException("FLOW_REMOTE_PUBLICATION_MISSING"));
    }
    /** The output is computed once by a registered source projection, before this single native File write. */
    private static final class PreparedRemoteOutput implements FileParsePreprocessOperation {
        private static final FileParsePreprocessIdentity IDENTITY=new FileParsePreprocessIdentity("flow.remote-output","1",FileParseImplementationDigests.of(FileParseRemoteArtifacts.class,PreparedRemoteOutput.class,NativePreprocessCall.class));
        private final String sourceDigest;
        private final byte[] bytes;
        private final String contentType;
        private final FileParseAffineGeometry geometry;
        private final Map<String,Object> metadata;
        private PreparedRemoteOutput(String sourceDigest,String contentType,byte[] bytes,FileParseAffineGeometry geometry,Map<String,Object> metadata) {this.sourceDigest=sourceDigest;this.contentType=contentType;this.bytes=bytes.clone();this.geometry=geometry;this.metadata=metadata;}
        @Override public FileParsePreprocessIdentity identity() {return IDENTITY;}
        @Override public Output execute(Input input,Map<String,Object> parameters) {
            if(!Sha256Digests.bytes(input.bytes()).equals(sourceDigest) || !Sha256Digests.bytes(bytes).equals(parameters.get("outputDigest"))
                    || !io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(JSON.valueToTree(metadata)).equals(parameters.get("metadataDigest")))
                throw new IllegalArgumentException("FLOW_REMOTE_PREPARED_OUTPUT_DRIFT");
            return new Output(bytes,contentType,geometry,metadata);
        }
    }
}
