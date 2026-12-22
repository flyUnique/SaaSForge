package io.saasforge.fileparsing.adapter.toolflow.preprocess;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessBudget;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessOutput;
import io.saasforge.fileparsing.core.toolflow.proof.PreparedNativeArtifact;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParsePreprocessOperation;
import io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand;
import io.saasforge.fileparsing.port.StoreFileParseArtifactCommand;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowArtifactAuthorityPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository;
import io.saasforge.fileparsing.port.toolflow.NativeCallOperation;
import tools.jackson.databind.json.JsonMapper;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** One admitted native operation. Stored File facts survive owner cancellation and graph rollback. */
public final class NativePreprocessCall implements NativeCallOperation {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final FileParseFlowNodeLease lease;
    private final FileParseExecutionScope scope;
    private final FileParseArtifact source;
    private final FileParsePreprocessPlan plan;
    private final FileParseFlowPreprocessBudget budget;
    private final FileParsePreprocessOperation operation;
    private final FileParseFlowPreprocessRepository repository;
    private final FileParseFlowArtifactAuthorityPort authority;
    private final FileParseArtifactPort files;
    public NativePreprocessCall(FileParseFlowNodeLease lease,FileParseExecutionScope scope,FileParseArtifact source,
            FileParsePreprocessPlan plan,FileParseFlowPreprocessBudget budget,FileParsePreprocessOperation operation,
            FileParseFlowPreprocessRepository repository,FileParseFlowArtifactAuthorityPort authority,FileParseArtifactPort files) {
        this.lease=Objects.requireNonNull(lease);this.scope=Objects.requireNonNull(scope);this.source=Objects.requireNonNull(source);
        this.plan=Objects.requireNonNull(plan);this.budget=Objects.requireNonNull(budget);this.operation=Objects.requireNonNull(operation);
        this.repository=Objects.requireNonNull(repository);this.authority=Objects.requireNonNull(authority);this.files=Objects.requireNonNull(files);
        require(scope.tenantId().equals(lease.node().run().scope().tenantId()) && scope.sourceAppId().equals(lease.node().run().scope().sourceAppId())
                && scope.tenantId().equals(source.tenantId()) && scope.sourceAppId().equals(source.sourceAppId()) && scope.requestId().equals(source.requestId())
                && source.artifactId().equals(plan.sourceArtifactId()) && source.checksumSha256().equals(plan.inputDigest())
                && plan.recipe().steps().size()==1 && operation.identity().equals(plan.recipe().steps().getFirst().operation()),"FLOW_PREPROCESS_SOURCE_OR_OPERATION_DRIFT");
        if(operation.identity().code().equals("local.image-crop")) {
            var value=plan.recipe().steps().getFirst().parameters().get("geometry");
            require(value instanceof java.util.Map<?,?>,"FLOW_CROP_GEOMETRY_SOURCE_DRIFT");
            var geometry=io.saasforge.fileparsing.core.region.FileParseRegionGeometry.fromSummary((java.util.Map<?,?>)value);
            require(geometry.sourceArtifactId().equals(source.artifactId()) && Objects.equals(geometry.pageIndex(),source.pageIndex())
                    && Objects.equals(geometry.pageIndex(),plan.pageIndex()) && Objects.equals(geometry.sourceWidth(),source.width())
                    && Objects.equals(geometry.sourceHeight(),source.height())
                    && source.artifactRole()==io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.PREPROCESS_PAGE,"FLOW_CROP_GEOMETRY_SOURCE_DRIFT");
        }
    }
    @Override public String nativeKind() {return "PREPROCESS_UNIT";}
    @Override public PortGrant requiredGrant() {return PortGrant.PREPROCESS;}
    @Override public Preparation prepare(String identity,NativeCallPlan call) {
        var prepared=repository.prepare(lease,identity,call,plan,budget);
        return new Preparation(reference(prepared.fact(),NativeUse.DISPATCH),prepared.firstPreparation());
    }
    @Override public void verify(NativeReference reference,String identity,NativeCallPlan call) {
        var fact=required(reference,call);
        require(fact.callIdentity().equals(identity),"FLOW_NATIVE_PREPROCESS_CALL_IDENTITY_DRIFT");
    }
    @Override public NativeCallOutcome dispatch(NativeReference reference,NativeCallPlan call) {
        var fact=required(reference,call);
        if(fact.returnedArtifact()!=null || fact.reservedOutput()!=null || fact.unit().state()!=FileParsePreprocessUnit.State.RUNNING)return outcome(fact,reference);
        require(fact.producerAttemptId().equals(lease.attemptId()) && reference.use()==NativeUse.DISPATCH,"FLOW_PREPROCESS_DISPATCH_ORIGIN_REQUIRED");
        try {
            authority.requireCurrent(lease);
            var content=files.readContent(new ReadFileParseArtifactContentCommand(scope.tenantId(),scope.sourceAppId(),scope.requestId(),source.fileCode(),source.artifactRole(),"PREPROCESS_VERIFY",Set.of(source.contentType())));
            if(content==null || !source.fileCode().equals(content.fileCode()) || !source.contentType().equals(content.contentType())
                    || source.sizeBytes()!=content.sizeBytes() || source.sizeBytes()!=content.bytes().length
                    || !source.checksumSha256().equals(content.checksumSha256()) || !source.checksumSha256().equals(Sha256Digests.bytes(content.bytes())))
                throw new FileParsePreprocessFailure(FileParsePreprocessFailure.Kind.SOURCE,"FILE_PARSE_PREPROCESS_SOURCE_MISMATCH",null);
            var output=operation.executeAdmitted(new FileParsePreprocessOperation.Input(content.bytes(),content.contentType(),plan.pageIndex()),plan.recipe().steps().getFirst().parameters());
            byte[] bytes=output.bytes();String checksum=Sha256Digests.bytes(bytes);
            repository.reserveOutput(lease,fact.unit().id(),new FileParseFlowPreprocessOutput(output.contentType(),bytes.length,checksum,output.geometry(),output.metadata()));
            // reserveOutput is a current-authority transaction. No storage is attempted after its rejection.
            var stored=files.storeArtifact(new StoreFileParseArtifactCommand(scope.tenantId(),scope.sourceAppId(),scope.requestId(),plan.outputRole(),output.contentType(),bytes,
                    "file-parse-preprocess/"+scope.requestId()+"/"+fact.unit().id()+"/"+plan.digest()));
            require(stored.sizeBytes()==bytes.length && stored.checksumSha256().equals(checksum) && stored.contentType().equals(output.contentType()),"FLOW_PREPROCESS_STORED_RESULT_DRIFT");
            var prepared=new PreparedNativeArtifact(fact.producer(),fact.producerAttemptId(),reference(fact,NativeUse.DISPATCH),fact.unit().plan().digest(),plan.sourceArtifactId(),plan.inputDigest(),
                    plan.outputRole(),stored.fileCode(),stored.safeFilename(),stored.contentType(),stored.sizeBytes(),stored.checksumSha256(),plan.pageIndex(),plan.order(),output.geometry(),output.metadata());
            repository.recordReturned(fact,prepared);
        } catch(RuntimeException failure) {
            // Once bytes have been reserved or storage has started, absence of a result is uncertainty.
            var latest=required(reference,call);
            if(latest.reservedOutput()==null) {
                var typed=Thread.currentThread().isInterrupted()?new FileParsePreprocessFailure(FileParsePreprocessFailure.Kind.TEMPORARY,"FILE_PARSE_PREPROCESS_INTERRUPTED",failure):
                        failure instanceof FileParsePreprocessFailure known?known:new FileParsePreprocessFailure(FileParsePreprocessFailure.Kind.CONFIGURATION,"FILE_PARSE_PREPROCESS_FAILED",failure);
                repository.failBeforeStore(fact,typed);
            }
        }
        return lookup(reference,call);
    }
    @Override public NativeCallOutcome lookup(NativeReference reference,NativeCallPlan call) {return outcome(required(reference,call),reference);}
    private FileParseFlowPreprocessRepository.NativeFact required(NativeReference reference,NativeCallPlan call) {
        var fact=repository.find(scope,reference.id()).orElseThrow(() -> new IllegalArgumentException("FLOW_NATIVE_PREPROCESS_NOT_FOUND"));
        require(reference.kind().equals(nativeKind()) && reference.slot().equals(call.slot()) && reference.targetBindingDigest().equals(call.targetBindingDigest())
                && fact.callPlan().equals(call) && fact.producer().equals(lease.node()) && samePlan(fact.unit().plan()) && fact.budget().equals(budget),"FLOW_NATIVE_PREPROCESS_BINDING_DRIFT");
        return fact;
    }
    private boolean samePlan(FileParsePreprocessPlan original) {
        return original.digest().equals(new FileParsePreprocessPlan(original.unitCode(),plan.sourceArtifactId(),plan.inputDigest(),plan.pageIndex(),plan.order(),
                plan.recipe(),plan.outputRole(),plan.relationType(),plan.maximumBatchOutputBytes(),plan.recoveryAttempt()).digest());
    }
    public static NativeCallOutcome outcome(FileParseFlowPreprocessRepository.NativeFact fact,NativeReference reference) {
        if(fact.returnedArtifact()!=null)return new NativeCallOutcome.KnownReturned(reference,JSON.valueToTree(fact.returnedArtifact()));
        if(fact.unit().state()==FileParsePreprocessUnit.State.FAILED)return new NativeCallOutcome.KnownFailure(reference,new FileParseToolResult.Failure(
                fact.unit().retryable()?FileParseToolResult.FailureKind.TEMPORARY:FileParseToolResult.FailureKind.HARD,fact.unit().safeErrorCode(),Set.of(),List.of()));
        return new NativeCallOutcome.Unknown(reference,"FILE_PARSE_PREPROCESS_OUTCOME_UNCONFIRMED");
    }
    private static NativeReference reference(FileParseFlowPreprocessRepository.NativeFact fact,NativeUse use) {
        return new NativeReference("PREPROCESS_UNIT",fact.unit().id(),use,fact.callPlan().slot(),fact.callPlan().targetBindingDigest());
    }
    private static void require(boolean valid,String code) {if(!valid)throw new IllegalArgumentException(code);}
}
