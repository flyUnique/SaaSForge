package io.saasforge.fileparsing.adapter.toolflow.preprocess;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.fileparsing.adapter.toolflow.owner.ProductionFlowArtifactAdapter;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceContext;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessBudget;
import io.saasforge.fileparsing.core.toolflow.proof.PreparedNativeArtifact;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseAtomicPreprocessTool;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowArtifactAuthorityPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort;
import io.saasforge.fileparsing.port.toolflow.FileParsePreprocessToolPort;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import io.saasforge.fileparsing.port.toolflow.NativeCallOperation;
import tools.jackson.databind.json.JsonMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Atomic production invocation; the owning StageContract supplies its exact declared source and reduced policy. */
public final class FileParsePreprocessInvocation implements FileParseFlowToolInvocationPort {
    @FunctionalInterface public interface BindingResolver {
        Binding resolve(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,FileParseAtomicPreprocessTool tool,FileParseToolInput input);
    }
    public record Binding(FileParseArtifact source,Integer pageIndex,int outputOrder,Map<String,Object> operationParameters,FileParseFlowPreprocessBudget budget) {
        public Binding {
            Objects.requireNonNull(source);Objects.requireNonNull(budget);
            if(pageIndex!=null && (pageIndex<0 || pageIndex>=10000) || outputOrder<0 || outputOrder>=10000)throw new IllegalArgumentException("invalid atomic output coordinates");
            operationParameters=io.saasforge.common.json.JsonValues.immutableJsonMap(operationParameters,"native preprocess parameters");
        }
    }
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final BindingResolver bindings;
    private final FileParseFlowNativeCallService calls;
    private final FileParseFlowPreprocessRepository nativeResults;
    private final FileParseFlowArtifactAuthorityPort authority;
    private final FileParseArtifactPort files;
    private final ProductionFlowArtifactAdapter publication;
    private final FileParsePreprocessRegistry operations;
    private final FileParseResourceAdmission resources;
    private final FileParseResourcePolicy cpu;
    private final io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls resourceCalls;
    public FileParsePreprocessInvocation(BindingResolver bindings,FileParseFlowNativeCallService calls,FileParseFlowPreprocessRepository nativeResults,
            FileParseFlowArtifactAuthorityPort authority,FileParseArtifactPort files,ProductionFlowArtifactAdapter publication,
            FileParsePreprocessRegistry operations,FileParseResourceAdmission resources,FileParseResourcePolicy cpu,
            io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls resourceCalls) {
        this.bindings=Objects.requireNonNull(bindings);this.calls=Objects.requireNonNull(calls);this.nativeResults=Objects.requireNonNull(nativeResults);
        this.authority=Objects.requireNonNull(authority);this.files=Objects.requireNonNull(files);this.publication=Objects.requireNonNull(publication);
        this.operations=Objects.requireNonNull(operations);this.resources=Objects.requireNonNull(resources);this.cpu=Objects.requireNonNull(cpu);
        this.resourceCalls=Objects.requireNonNull(resourceCalls);
    }
    @Override public Instant deadline(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,
            FileParseTool selected,FileParseToolInput input,AsyncJob job,Instant startedAt,Instant latest) {
        if(!(selected instanceof FileParseAtomicPreprocessTool tool))throw new IllegalArgumentException("FLOW_ATOMIC_PREPROCESS_TOOL_UNSUPPORTED");
        var binding=Objects.requireNonNull(bindings.resolve(run,node,tool,input));
        if(!tool.operation().code().equals("pdfbox.render") && !binding.operationParameters().containsKey("timeoutSeconds"))return latest;
        int seconds=integer(binding.operationParameters().getOrDefault("timeoutSeconds",60),1,300);Instant nativeDeadline=startedAt.plusSeconds(seconds);
        return nativeDeadline.isBefore(latest)?nativeDeadline:latest;
    }
    @Override public Prepared prepare(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,
            FileParseTool selected,FileParseToolInput input,AsyncJob job,Instant deadline) {
        if(!(selected instanceof FileParseAtomicPreprocessTool tool) || run.owner() instanceof FileParseFlowOwner.DebugOwner
                || !tool.descriptor().allowedStages().contains(run.owner().toolStage()) || deadline.isAfter(run.deadline()))
            throw new IllegalArgumentException("FLOW_PRODUCTION_PREPROCESS_TOOL_REQUIRED");
        var binding=Objects.requireNonNull(bindings.resolve(run,node,tool,input));var source=binding.source();
        Long requestId=run.owner() instanceof FileParseFlowOwner.StageOwner stage?stage.requestId():((FileParseFlowOwner.UnitOwner)run.owner()).requestId();
        var scope=new FileParseExecutionScope(run.owner().scope().tenantId(),run.owner().scope().sourceAppId(),requestId);
        if(!scope.tenantId().equals(source.tenantId()) || !scope.sourceAppId().equals(source.sourceAppId()) || !scope.requestId().equals(source.requestId())
                || !Map.of("artifactId",source.artifactId().toString(),"checksumSha256",source.checksumSha256()).equals(input.values().get("source")))
            throw new IllegalArgumentException("FLOW_PREPROCESS_DECLARED_SOURCE_DRIFT");
        var operation=operations.require(tool.operation());
        var authorized=new FileParseToolInput(input.values(),input.parameters(),List.of(source));
        var resourceContext=FileParseResourceContext.forFlow(run,node,job,"preprocess:node:"+node.id()+":attempt:"+(node.currentAttempt()+1));
        var permit=Objects.requireNonNull(resources.tryAcquire(resourceContext,cpu,deadline));
        return new Prepared() {
            private boolean executed,closed,dispatched,known=true;
            @Override public FileParseToolInput input() {return authorized;}
            @Override public FileParseToolResult execute(FileParseFlowNodeLease lease) {
                if(executed || closed || !lease.node().run().runId().equals(run.id()) || !lease.node().nodeId().equals(node.id())
                        || !lease.authority().childJobId().equals(job.jobId()) || lease.authority().childJobAttempt()!=job.attempts() || !lease.authority().leaseUntil().equals(deadline))
                    throw new IllegalArgumentException("FLOW_PREPROCESS_INVOCATION_ORIGIN_INVALID");
                executed=true;
                FileParsePreprocessToolPort bound=received -> {
                    if(received!=authorized)throw new IllegalArgumentException("FLOW_PREPROCESS_INPUT_REBOUND");
                    var recipe=new FileParsePreprocessRecipe("flow."+tool.descriptor().code(),"1",List.of(new FileParsePreprocessRecipe.Step(tool.operation(),binding.operationParameters())));
                    var plan=new FileParsePreprocessPlan("flow:"+node.id()+":"+lease.attemptId(),source.artifactId(),source.checksumSha256(),binding.pageIndex(),binding.outputOrder(),recipe,
                            tool.outputRole(),relation(tool.descriptor().code()));
                    var delegate=new NativePreprocessCall(lease,scope,source,plan,binding.budget(),operation,nativeResults,authority,files);
                    var call=new NativeCallPlan("PREPROCESS_UNIT",tool.operation().code(),tool.operation().version(),tool.operation().digest(),lease.authority().inputDigest(),"preprocess",1,deadline);
                    var nativeCall=new NativeCallOperation() {
                        public String nativeKind() {return delegate.nativeKind();}
                        public PortGrant requiredGrant() {return delegate.requiredGrant();}
                        public Preparation prepare(String identity,NativeCallPlan original) {
                            var prepared=delegate.prepare(identity,original);
                            if(prepared.dispatchGranted()) {resources.markNativeDispatched(permit,prepared.reference());dispatched=true;known=false;}
                            return prepared;
                        }
                        public void verify(NativeReference reference,String identity,NativeCallPlan original) {delegate.verify(reference,identity,original);}
                        public NativeCallOutcome dispatch(NativeReference reference,NativeCallPlan original) {return delegate.dispatch(reference,original);}
                        public NativeCallOutcome lookup(NativeReference reference,NativeCallPlan original) {
                            var result=delegate.lookup(reference,original);
                            if(!(result instanceof NativeCallOutcome.Unknown))resources.confirmOwnedNativeOutcome(scope.tenantId(),scope.sourceAppId(),FileParseResourceContext.OwnerType.REQUEST,scope.requestId(),original,result);
                            return result;
                        }
                    };
                    var result=calls.execute(lease,call,nativeCall,(originalDeadline,dispatch) -> resourceCalls.executeAdmitted(originalDeadline,dispatch));
                    known=!(result instanceof NativeCallOutcome.Unknown);
                    if(result instanceof NativeCallOutcome.Unknown unknown)return new FileParseToolResult(null,List.of(),List.of(),new FileParseToolResult.Failure(FileParseToolResult.FailureKind.UNKNOWN,unknown.safeCode(),java.util.Set.of(),List.of()));
                    if(result instanceof NativeCallOutcome.KnownFailure failed)return new FileParseToolResult(null,List.of(),List.of(),failed.failure());
                    var prepared=JSON.treeToValue(((NativeCallOutcome.KnownReturned)result).value(),PreparedNativeArtifact.class);
                    var accepted=publication.publish(lease,prepared);var output=JSON.createObjectNode();
                    if(tool.descriptor().code().equals("pdf.inspect")) {
                        output.set("source",JSON.valueToTree(input.values().get("source")));
                        int count=integer(prepared.metadata().get("pageCount"),1,10000);output.put("pageCount",count);var pages=output.putArray("pages");
                        for(int page=0;page<count;page++)pages.addObject().put("pageIndex",page);
                    } else {
                        output.putObject("artifact").put("artifactId",accepted.artifactId().toString()).put("checksumSha256",accepted.checksumSha256());
                        if(tool.descriptor().code().equals("pdf.native-text"))output.put("textLength",integer(prepared.metadata().get("textLength"),0,67108864));
                    }
                    return new FileParseToolResult(output,List.of(accepted.artifactId()),List.of(),null);
                };
                return tool.execute(authorized,new FileParseToolExecutionContext.Native(Map.of(FileParsePreprocessToolPort.class,bound),() -> authority.requireCurrent(lease)));
            }
            @Override public void close() {if(!closed) {closed=true;resources.release(permit,!dispatched || known);}}
        };
    }
    private static int integer(Object value,int minimum,int maximum) {
        if(!(value instanceof Number number))throw new IllegalArgumentException("FLOW_NATIVE_PREPROCESS_METADATA_INVALID");
        int result=new java.math.BigDecimal(number.toString()).intValueExact();
        if(result<minimum || result>maximum)throw new IllegalArgumentException("FLOW_NATIVE_PREPROCESS_METADATA_INVALID");return result;
    }
    private static FileParseArtifactRelationType relation(String tool) {
        return switch(tool) {
            case "pdf.render" -> FileParseArtifactRelationType.PDF_RENDERED_PAGE;
            case "image.normalize" -> FileParseArtifactRelationType.IMAGE_NORMALIZED_TO;
            case "region.crop" -> FileParseArtifactRelationType.IMAGE_DERIVED_TO;
            case "zip.member" -> FileParseArtifactRelationType.ARCHIVE_CONTAINS;
            case "pdf.inspect","pdf.native-text" -> FileParseArtifactRelationType.EVIDENCE_OF;
            default -> throw new IllegalArgumentException("FLOW_ATOMIC_PREPROCESS_TOOL_UNSUPPORTED");
        };
    }
}
