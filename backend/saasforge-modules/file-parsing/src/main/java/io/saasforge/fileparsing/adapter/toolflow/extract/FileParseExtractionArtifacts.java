package io.saasforge.fileparsing.adapter.toolflow.extract;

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
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Materializes one already-derived JSON value using the existing native File preparation/publication protocol. */
public final class FileParseExtractionArtifacts {
    /** Exact internal File writer target, also pinned and checked by publication/proof metadata. */
    public static FileParsePreprocessIdentity outputIdentity() { return PreparedJsonOutput.IDENTITY; }
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final FileParseFlowNativeCallService calls;
    private final FileParseFlowPreprocessRepository nativeResults;
    private final FileParseFlowArtifactAuthorityPort authority;
    private final FileParseArtifactPort files;
    private final ProductionFlowArtifactAdapter publication;
    private final FileParseResourceCalls runner;
    public FileParseExtractionArtifacts(FileParseFlowNativeCallService calls,FileParseFlowPreprocessRepository nativeResults,
            FileParseFlowArtifactAuthorityPort authority,FileParseArtifactPort files,ProductionFlowArtifactAdapter publication,FileParseResourceCalls runner) {
        this.calls=Objects.requireNonNull(calls);this.nativeResults=Objects.requireNonNull(nativeResults);this.authority=Objects.requireNonNull(authority);
        this.files=Objects.requireNonNull(files);this.publication=Objects.requireNonNull(publication);this.runner=Objects.requireNonNull(runner);
    }
    public FileParseArtifact store(FileParseFlowNodeLease lease,FileParseExecutionScope scope,FileParseArtifact source,FileParseArtifactRole role,String purpose,
            JsonNode body,Map<String,Object> metadata,FileParseFlowPreprocessBudget budget,int outputOrder) {
        FileParseFlowContracts.id(purpose);
        if(!Set.of(FileParseArtifactRole.OCR_RAW,FileParseArtifactRole.AI_RAW,FileParseArtifactRole.EXTRACTED_JSON,FileParseArtifactRole.EVIDENCE).contains(role)
                || outputOrder<0 || outputOrder>=10000)throw new IllegalArgumentException("FLOW_EXTRACTION_OUTPUT_CONTRACT_INVALID");
        byte[] bytes=JsonContractSupport.canonicalJson(FileParseFlowContracts.json(body,20971520)).getBytes(StandardCharsets.UTF_8);
        var frozenMetadata=JsonContractSupport.canonicalImmutableMap(metadata,"extraction artifact metadata");
        FileParseFlowContracts.json(JSON.valueToTree(frozenMetadata),262144);
        var operation=new PreparedJsonOutput(source.checksumSha256(),bytes,frozenMetadata);
        var parameters=Map.<String,Object>of("outputRole",role.name(),"outputDigest",Sha256Digests.bytes(bytes),
                "metadataDigest",io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(JSON.valueToTree(frozenMetadata)),"projectionImplementation",FileParseAtomicPageProjection.implementationDigest());
        var recipe=new FileParsePreprocessRecipe("flow.extract-artifact","1",List.of(new FileParsePreprocessRecipe.Step(operation.identity(),parameters)));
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
        if(fact.unit().result()==null || !accepted.artifactId().equals(fact.unit().result().artifact().artifactId()))throw new IllegalStateException("FLOW_EXTRACTION_PUBLICATION_NOT_VERIFIED");
        return fact.unit().result().artifact();
    }
    /** The output is computed once by a registered source projection, before this single native File write. */
    private static final class PreparedJsonOutput implements FileParsePreprocessOperation {
        private static final FileParsePreprocessIdentity IDENTITY=new FileParsePreprocessIdentity("flow.extract-json-output","1",Sha256Digests.framed(
                FileParseImplementationDigests.of(FileParseExtractionArtifacts.class,PreparedJsonOutput.class,NativePreprocessCall.class),FileParseAtomicPageProjection.implementationDigest()));
        private final String sourceDigest;
        private final byte[] bytes;
        private final Map<String,Object> metadata;
        private PreparedJsonOutput(String sourceDigest,byte[] bytes,Map<String,Object> metadata) {this.sourceDigest=sourceDigest;this.bytes=bytes.clone();this.metadata=metadata;}
        @Override public FileParsePreprocessIdentity identity() {return IDENTITY;}
        @Override public Output execute(Input input,Map<String,Object> parameters) {
            if(!Sha256Digests.bytes(input.bytes()).equals(sourceDigest) || !Sha256Digests.bytes(bytes).equals(parameters.get("outputDigest"))
                    || !io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(JSON.valueToTree(metadata)).equals(parameters.get("metadataDigest")))
                throw new IllegalArgumentException("FLOW_EXTRACTION_PREPARED_OUTPUT_DRIFT");
            return new Output(bytes,"application/json",null,metadata);
        }
    }
}
