package io.saasforge.fileparsing.adapter.toolflow.extract;

import io.saasforge.ai.application.NativeAiModelTurnService;
import io.saasforge.ai.core.AiNativeModelCall;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceContext;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePermit;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessBudget;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand;
import io.saasforge.fileparsing.port.ResolveFileParseInputArtifactCommand;
import io.saasforge.fileparsing.port.toolflow.FileParseAtomicExtractionTool;
import io.saasforge.fileparsing.port.toolflow.FileParseExtractionToolPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowArtifactAuthorityPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import io.saasforge.fileparsing.port.toolflow.NativeCallOperation;
import io.saasforge.ocr.application.NativeOcrRecognitionService;
import io.saasforge.ocr.application.SynchronousOcrCommand;
import io.saasforge.ocr.domain.OcrNativeRecognitionCall;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import io.saasforge.security.PrincipalType;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** One declared production page. Stage contracts own ROOT/manifest authorization and frozen target registration. */
public final class FileParseExtractionInvocation implements FileParseFlowToolInvocationPort {
    @FunctionalInterface public interface BindingResolver {
        Binding resolve(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,FileParseAtomicExtractionTool tool,FileParseToolInput input);
    }
    public sealed interface Strategy permits Native,Ocr,Multimodal {
        FileParseAtomicExtractionTool.Kind kind();
        FileParseResourcePolicy resource();
    }
    public record Native(FileParseArtifact nativeText) implements Strategy {
        public Native {Objects.requireNonNull(nativeText);}
        @Override public FileParseAtomicExtractionTool.Kind kind() {return FileParseAtomicExtractionTool.Kind.NATIVE;}
        @Override public FileParseResourcePolicy resource() {return null;}
    }
    public record Ocr(OcrNativeRecognitionCall.Target target,FileParseResourcePolicy resource,JsonNode layoutRules) implements Strategy {
        public Ocr {Objects.requireNonNull(target);Objects.requireNonNull(resource);if(layoutRules!=null)layoutRules=FileParseFlowContracts.json(layoutRules,262144);}
        @Override public JsonNode layoutRules() {return layoutRules==null?null:layoutRules.deepCopy();}
        @Override public FileParseAtomicExtractionTool.Kind kind() {return layoutRules==null?FileParseAtomicExtractionTool.Kind.OCR:FileParseAtomicExtractionTool.Kind.LAYOUT;}
    }
    public record Multimodal(AiNativeModelCall.Target target,AiModelRequest request,List<AiNativeModelCall.Media> media,FileParseResourcePolicy resource,
            String executionProfileCode,String executionProfileVersion,Runnable requireCurrentPolicy,
            io.saasforge.fileparsing.config.FileParsingProperties.ImageTransferMode imageTransferMode,int maximumInlineBytes) implements Strategy {
        public Multimodal(AiNativeModelCall.Target target,AiModelRequest request,List<AiNativeModelCall.Media> media,FileParseResourcePolicy resource) {
            this(target,request,media,resource,target.profile().code(),target.profileVersion(),() -> { },io.saasforge.fileparsing.config.FileParsingProperties.ImageTransferMode.URL,1);
        }
        public Multimodal {Objects.requireNonNull(target);Objects.requireNonNull(request);Objects.requireNonNull(resource);Objects.requireNonNull(requireCurrentPolicy);Objects.requireNonNull(imageTransferMode);media=List.copyOf(media);
            if(executionProfileCode==null || executionProfileVersion==null || maximumInlineBytes<1)throw invalid("FLOW_AI_POLICY_REQUIRED");}
        @Override public FileParseAtomicExtractionTool.Kind kind() {return FileParseAtomicExtractionTool.Kind.MULTIMODAL;}
    }
    public record Binding(JsonNode page,FileParseArtifact source,Strategy strategy,FileParseFlowPreprocessBudget budget,Duration timeout,
            io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowDerivedSourceProof derivedSource) {
        public Binding(JsonNode page,FileParseArtifact source,Strategy strategy,FileParseFlowPreprocessBudget budget,Duration timeout) {
            this(page,source,strategy,budget,timeout,null);
        }
        public Binding {
            page=FileParseFlowContracts.json(page,262144);Objects.requireNonNull(source);Objects.requireNonNull(strategy);Objects.requireNonNull(budget);
            if(timeout==null || timeout.compareTo(Duration.ofSeconds(1))<0 || timeout.compareTo(Duration.ofSeconds(300))>0)throw invalid("FLOW_EXTRACTION_TIMEOUT_INVALID");
            if(derivedSource==null) {
                if(!page.path("source").equals(JSON.valueToTree(reference(source))))throw invalid("FLOW_EXTRACTION_DECLARED_SOURCE_DRIFT");
            } else derivedSource.requireReference(page.path("source"),source);
            if(source.pageIndex()!=null && source.pageIndex()!=page.path("pageIndex").intValue())throw invalid("FLOW_EXTRACTION_PAGE_SOURCE_DRIFT");
            if(strategy instanceof Ocr ocr && !source.sourceAppId().equals(ocr.target().executionProfile().sourceAppId()))throw invalid("FLOW_EXTRACTION_PROFILE_DRIFT");
            if(strategy instanceof Multimodal ai) {
                if(ai.media().size()!=1)throw invalid("FLOW_EXTRACTION_MEDIA_DRIFT");
                var identity=ai.media().getFirst().identity();
                if(!source.tenantId().equals(identity.tenantId()) || !source.sourceAppId().equals(identity.sourceAppId()) || !source.artifactId().equals(identity.mediaId())
                        || !source.checksumSha256().equals(identity.checksumSha256()) || !source.contentType().equals(identity.contentType())
                        || !Objects.equals(source.width(),identity.width()) || !Objects.equals(source.height(),identity.height()))throw invalid("FLOW_EXTRACTION_MEDIA_DRIFT");
            }
        }
        @Override public JsonNode page() {return page.deepCopy();}
    }
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final BindingResolver bindings;
    private final FileParseFlowNativeCallService calls;
    private final OcrNativeRecognitionRepository ocrFacts;
    private final Optional<NativeOcrRecognitionService> ocrService;
    private final AiNativeModelRepository aiFacts;
    private final Optional<NativeAiModelTurnService> aiService;
    private final FileParseFlowArtifactAuthorityPort authority;
    private final FileParseArtifactPort files;
    private final FileParseExtractionArtifacts artifacts;
    private final FileParseResourceAdmission resources;
    private final FileParseResourcePolicy cpu;
    private final FileParseResourceCalls runner;
    public FileParseExtractionInvocation(BindingResolver bindings,FileParseFlowNativeCallService calls,OcrNativeRecognitionRepository ocrFacts,NativeOcrRecognitionService ocrService,
            AiNativeModelRepository aiFacts,NativeAiModelTurnService aiService,FileParseFlowArtifactAuthorityPort authority,FileParseArtifactPort files,
            FileParseExtractionArtifacts artifacts,FileParseResourceAdmission resources,FileParseResourcePolicy cpu,FileParseResourceCalls runner) {
        this(bindings,calls,ocrFacts,Optional.of(ocrService),aiFacts,Optional.of(aiService),authority,files,artifacts,resources,cpu,runner);
    }
    public FileParseExtractionInvocation(BindingResolver bindings,FileParseFlowNativeCallService calls,OcrNativeRecognitionRepository ocrFacts,Optional<NativeOcrRecognitionService> ocrService,
            AiNativeModelRepository aiFacts,Optional<NativeAiModelTurnService> aiService,FileParseFlowArtifactAuthorityPort authority,FileParseArtifactPort files,
            FileParseExtractionArtifacts artifacts,FileParseResourceAdmission resources,FileParseResourcePolicy cpu,FileParseResourceCalls runner) {
        this.bindings=Objects.requireNonNull(bindings);this.calls=Objects.requireNonNull(calls);this.ocrFacts=Objects.requireNonNull(ocrFacts);this.ocrService=Objects.requireNonNull(ocrService);
        this.aiFacts=Objects.requireNonNull(aiFacts);this.aiService=Objects.requireNonNull(aiService);this.authority=Objects.requireNonNull(authority);this.files=Objects.requireNonNull(files);
        this.artifacts=Objects.requireNonNull(artifacts);this.resources=Objects.requireNonNull(resources);this.cpu=Objects.requireNonNull(cpu);this.runner=Objects.requireNonNull(runner);
    }
    @Override public Instant deadline(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,FileParseTool tool,FileParseToolInput input,AsyncJob job,Instant start,Instant latest) {
        var binding=binding(run,node,tool,input);Duration maximum=binding.timeout();
        if(binding.strategy() instanceof Multimodal ai && ai.request().timeout().compareTo(maximum)<0)maximum=ai.request().timeout();
        Instant reduced=start.plus(maximum);return reduced.isBefore(latest)?reduced:latest;
    }
    @Override public Prepared prepare(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,FileParseTool selected,FileParseToolInput input,AsyncJob job,Instant deadline) {
        var binding=binding(run,node,selected,input);
        if(run.owner() instanceof FileParseFlowOwner.DebugOwner || deadline.isAfter(run.deadline()))throw invalid("FLOW_PRODUCTION_EXTRACTION_OWNER_REQUIRED");
        Long request=run.owner() instanceof FileParseFlowOwner.StageOwner stage?stage.requestId():((FileParseFlowOwner.UnitOwner)run.owner()).requestId();
        var scope=new FileParseExecutionScope(run.owner().scope().tenantId(),run.owner().scope().sourceAppId(),request);
        owned(scope,binding.source());
        var sources=new ArrayList<FileParseArtifact>();sources.add(binding.source());
        if(binding.strategy() instanceof Native nativeSource) {
            owned(scope,nativeSource.nativeText());
            if(!binding.page().path("nativeText").equals(JSON.valueToTree(reference(nativeSource.nativeText()))))throw invalid("FLOW_EXTRACTION_NATIVE_TEXT_DRIFT");
            if(!nativeSource.nativeText().artifactId().equals(binding.source().artifactId()))sources.add(nativeSource.nativeText());
        }
        var context=FileParseResourceContext.forFlow(run,node,job,"extract-cpu:"+node.id()+":"+(node.currentAttempt()+1));
        var cpuPermit=Objects.requireNonNull(resources.tryAcquire(context,cpu,deadline));FileParseResourcePermit vendorPermit=null;
        try {
            if(binding.strategy().resource()!=null)vendorPermit=Objects.requireNonNull(resources.tryAcquire(context.withCallIdentity("extract-provider:"+node.id()+":"+(node.currentAttempt()+1)),binding.strategy().resource(),deadline));
            return new Invocation(run,node,(FileParseAtomicExtractionTool)selected,new FileParseToolInput(input.values(),input.parameters(),sources),job,deadline,binding,scope,cpuPermit,vendorPermit);
        } catch(RuntimeException rejected) {resources.release(cpuPermit,true);throw rejected;}
    }
    private Binding binding(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,FileParseTool selected,FileParseToolInput input) {
        if(!(selected instanceof FileParseAtomicExtractionTool tool) || !tool.descriptor().allowedStages().contains(run.owner().toolStage()))throw invalid("FLOW_ATOMIC_EXTRACTION_TOOL_REQUIRED");
        var binding=Objects.requireNonNull(bindings.resolve(run,node,tool,input));
        if(binding.strategy().kind()!=tool.extractionKind() || !binding.page().equals(JsonContractSupport.canonicalTree(JSON.valueToTree(input.values().get("page")))))throw invalid("FLOW_EXTRACTION_DECLARED_SOURCE_DRIFT");
        if(input.values().containsKey("source") && tool.extractionKind()==FileParseAtomicExtractionTool.Kind.NATIVE)throw invalid("FLOW_EXTRACTION_DECLARED_SOURCE_DRIFT");
        var declared=input.values().containsKey("source")?JSON.valueToTree(input.values().get("source")):binding.page().path("source");
        if(!declared.equals(JSON.valueToTree(reference(binding.source()))))throw invalid("FLOW_EXTRACTION_DECLARED_SOURCE_DRIFT");
        if(binding.derivedSource()!=null)binding.derivedSource().require(run,binding.page().path("source"),binding.source());
        JsonNode parameters=JSON.valueToTree(input.parameters());
        if(binding.strategy() instanceof Ocr ocr) {
            if(ocrService.isEmpty())throw invalid("FLOW_OCR_EXECUTOR_UNAVAILABLE");
            requireProfile(parameters,ocr.target().executionProfile().code(),ocr.target().executionProfile().version());
            if(ocr.layoutRules()!=null && !ocr.layoutRules().equals(parameters.path("layoutRules")))throw invalid("FLOW_EXTRACTION_RULES_DRIFT");
        } else if(binding.strategy() instanceof Multimodal ai) {
            if(aiService.isEmpty())throw invalid("FLOW_AI_EXECUTOR_UNAVAILABLE");
            requireProfile(parameters,ai.executionProfileCode(),ai.executionProfileVersion());
        }
        else if(!input.parameters().isEmpty())throw invalid("FLOW_EXTRACTION_PARAMETERS_DRIFT");
        return binding;
    }
    private final class Invocation implements Prepared {
        final FileParseFlowRuntimeRecords.FlowRunSnapshot run;
        final FileParseFlowRuntimeRecords.NodeSnapshot node;
        final FileParseAtomicExtractionTool tool;
        final FileParseToolInput input;
        final AsyncJob job;
        final Instant deadline;
        final Binding binding;
        final FileParseExecutionScope scope;
        final FileParseResourcePermit cpuPermit,vendorPermit;
        boolean executed,closed;
        volatile boolean vendorDispatched,vendorKnown=true,localStarted,localKnown=true,abandoned;
        Invocation(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,FileParseAtomicExtractionTool tool,FileParseToolInput input,AsyncJob job,Instant deadline,
                Binding binding,FileParseExecutionScope scope,FileParseResourcePermit cpuPermit,FileParseResourcePermit vendorPermit) {
            this.run=run;this.node=node;this.tool=tool;this.input=input;this.job=job;this.deadline=deadline;this.binding=binding;this.scope=scope;this.cpuPermit=cpuPermit;this.vendorPermit=vendorPermit;
        }
        @Override public FileParseToolInput input() {return input;}
        @Override public FileParseToolResult execute(FileParseFlowNodeLease lease) {
            if(executed || closed || !lease.node().run().runId().equals(run.id()) || !lease.node().nodeId().equals(node.id()) || !lease.authority().childJobId().equals(job.jobId())
                    || lease.authority().childJobAttempt()!=job.attempts() || !lease.authority().leaseUntil().equals(deadline))throw invalid("FLOW_EXTRACTION_INVOCATION_ORIGIN_INVALID");
            executed=true;
            FileParseExtractionToolPort bound=received -> {
                if(received!=input)throw invalid("FLOW_EXTRACTION_INPUT_REBOUND");
                try {return runner.executeAdmitted(deadline,() -> extract(lease));}
                catch(FileParseExtractionNativeFailure nativeFailure) {return new FileParseToolResult(null,List.of(),List.of(),nativeFailure.failure());}
                catch(io.saasforge.fileparsing.core.stage.FileParseStageExecutionException failure) {
                    if(Set.of("FILE_PARSE_RESOURCE_CALL_TIMEOUT","FILE_PARSE_RESOURCE_CALL_INTERRUPTED").contains(failure.getMessage()))abandoned=true;
                    return new FileParseToolResult(null,List.of(),List.of(),new FileParseToolResult.Failure(failure.retryable()?FileParseToolResult.FailureKind.TEMPORARY:FileParseToolResult.FailureKind.HARD,safe(failure.getMessage()),Set.of(),List.of()));
                }
                catch(RuntimeException failure) {return new FileParseToolResult(null,List.of(),List.of(),new FileParseToolResult.Failure(FileParseToolResult.FailureKind.HARD,safe(failure.getMessage()),Set.of(),List.of()));}
            };
            return tool.execute(input,new FileParseToolExecutionContext.Native(Map.of(FileParseExtractionToolPort.class,bound),() -> authority.requireCurrent(lease)));
        }
        FileParseToolResult extract(FileParseFlowNodeLease lease) {
            authority.requireCurrent(lease);var source=binding.source();var created=new ArrayList<Long>();var projector=new FileParseAtomicPageProjection(JSON);
            FileParseArtifact raw;FileParseAtomicPageProjection.Result projected;
            if(binding.strategy() instanceof Native nativeSource) {
                raw=nativeSource.nativeText();var content=files.readContent(new ReadFileParseArtifactContentCommand(scope.tenantId(),scope.sourceAppId(),scope.requestId(),raw.fileCode(),raw.artifactRole(),"EXTRACT_NATIVE",Set.of(raw.contentType())));
                if(!raw.fileCode().equals(content.fileCode()) || !raw.contentType().equals(content.contentType()) || raw.sizeBytes()!=content.sizeBytes() || !raw.checksumSha256().equals(content.checksumSha256()))throw invalid("FLOW_EXTRACTION_NATIVE_SOURCE_DRIFT");
                projected=projector.nativeText(raw,content.bytes());
            } else if(binding.strategy() instanceof Ocr ocr) {
                var target=ocr.target();var nativeSource=new OcrNativeRecognitionCall.Source(source.fileCode(),source.checksumSha256(),source.contentType(),source.width(),source.height());
                var operation=new NativeOcrCall(lease,nativeSource,target,requester(),ocrFacts,ocrService.orElseThrow(),() -> authority.requireCurrent(lease),() -> {
                    var url=url(lease,source);return new SynchronousOcrCommand(target.recognitionType(),url.processingUrl(),url.filename(),source.contentType(),source.width(),source.height(),target.executionProfile().providerCode(),target.executionProfile());
                });
                var call=new NativeCallPlan("OCR_RECOGNITION",target.executionProfile().code(),target.executionProfile().version(),target.bindingDigest(),lease.authority().inputDigest(),"recognize",1,deadline);
                var outcome=provider(lease,call,operation);var fact=ocrFacts.find(scope.tenantId(),scope.sourceAppId(),outcome.reference().id()).orElseThrow();
                raw=store(lease,source,FileParseArtifactRole.OCR_RAW,"raw",JSON.valueToTree(fact.result()),Map.of("recognitionId",fact.id().toString(),"nativeResultDigest",fact.resultDigest(),"targetBindingDigest",target.bindingDigest()));created.add(raw.artifactId());
                projected=ocr.layoutRules()==null?projector.ocr(fact.result(),source,raw):projector.layout(fact.result(),source,raw,ocr.layoutRules());
            } else {
                var ai=(Multimodal)binding.strategy();var target=ai.target();
                var operation=new NativeAiCall(lease,target,ai.request(),ai.media(),requester(),aiFacts,aiService.orElseThrow(),() -> {authority.requireCurrent(lease);ai.requireCurrentPolicy().run();},identity -> {
                    if(!identity.sourceAppId().equals(source.sourceAppId()) || !identity.tenantId().equals(source.tenantId()) || !identity.mediaId().equals(source.artifactId())
                            || !identity.checksumSha256().equals(source.checksumSha256()) || !identity.contentType().equals(source.contentType()) || !Objects.equals(identity.width(),source.width()) || !Objects.equals(identity.height(),source.height()))throw invalid("FLOW_EXTRACTION_MEDIA_DRIFT");
                    if(ai.imageTransferMode()==io.saasforge.fileparsing.config.FileParsingProperties.ImageTransferMode.URL)return url(lease,source).processingUrl();
                    authority.requireCurrent(lease);
                    if(source.sizeBytes()>ai.maximumInlineBytes())throw invalid("FILE_PARSE_AI_IMAGE_TOO_LARGE");
                    var content=files.readContent(new ReadFileParseArtifactContentCommand(scope.tenantId(),scope.sourceAppId(),scope.requestId(),source.fileCode(),source.artifactRole(),"EXTRACT_AI",Set.of(source.contentType())));
                    if(!source.fileCode().equals(content.fileCode()) || !source.contentType().equals(content.contentType()) || source.sizeBytes()!=content.sizeBytes()
                            || !source.checksumSha256().equals(content.checksumSha256()) || content.bytes().length>ai.maximumInlineBytes())throw invalid("FLOW_EXTRACTION_SOURCE_CHANGED");
                    authority.requireCurrent(lease);
                    return java.net.URI.create("data:"+content.contentType()+";base64,"+java.util.Base64.getEncoder().encodeToString(content.bytes()));
                });
                var call=new NativeCallPlan("AI_INVOCATION",target.profile().code(),target.profileVersion(),target.bindingDigest(),lease.authority().inputDigest(),"generate",1,deadline);
                var outcome=provider(lease,call,operation);var fact=aiFacts.find(scope.tenantId(),scope.sourceAppId(),outcome.reference().id()).orElseThrow();
                raw=store(lease,source,FileParseArtifactRole.AI_RAW,"raw",JSON.valueToTree(fact.result()),Map.of("invocationId",fact.id().toString(),"nativeResultDigest",fact.resultDigest(),"targetBindingDigest",target.bindingDigest()));created.add(raw.artifactId());
                projected=projector.ai(fact.result(),source,raw,ai.request().responseSchema());
            }
            if(binding.strategy() instanceof Ocr ocr && ocr.layoutRules()!=null) {
                var evidence=store(lease,raw,FileParseArtifactRole.EVIDENCE,"projection-evidence",JSON.valueToTree(projected),Map.of("projectionDigest",projected.digest(),"sourceArtifactId",source.artifactId().toString()));created.add(evidence.artifactId());
                if(projected.failure()!=null)return new FileParseToolResult(null,created,List.of(),new FileParseToolResult.Failure(FileParseToolResult.FailureKind.CONTENT,projected.failure().code(),projected.failure().contentReasons(),List.of(raw.artifactId(),evidence.artifactId())));
            }
            var extracted=store(lease,raw,FileParseArtifactRole.EXTRACTED_JSON,"extracted",projected.candidate(),Map.of("projectionDigest",projected.digest(),"sourceArtifactId",source.artifactId().toString(),"rawArtifactId",raw.artifactId().toString(),"fieldEvidence",projected.fieldEvidence()));created.add(extracted.artifactId());
            var output=JSON.createObjectNode();output.set("page",binding.page());output.set("candidate",projected.candidate());output.set("raw",JSON.valueToTree(reference(raw)));output.set("extracted",JSON.valueToTree(reference(extracted)));
            output.put("projectionDigest",projected.digest());output.set("fieldEvidence",JSON.valueToTree(projected.fieldEvidence()));return new FileParseToolResult(output,created,List.of(),null);
        }
        NativeCallOutcome.KnownReturned provider(FileParseFlowNodeLease lease,NativeCallPlan plan,NativeCallOperation delegate) {
            var operation=new NativeCallOperation() {
                @Override public String nativeKind() {return delegate.nativeKind();}
                @Override public PortGrant requiredGrant() {return delegate.requiredGrant();}
                @Override public Preparation prepare(String identity,NativeCallPlan original) {
                    var prepared=delegate.prepare(identity,original);if(prepared.dispatchGranted()) {resources.markNativeDispatched(vendorPermit,prepared.reference());vendorDispatched=true;vendorKnown=false;}return prepared;
                }
                @Override public void verify(NativeReference reference,String identity,NativeCallPlan original) {delegate.verify(reference,identity,original);}
                @Override public NativeCallOutcome dispatch(NativeReference reference,NativeCallPlan original) {return delegate.dispatch(reference,original);}
                @Override public NativeCallOutcome lookup(NativeReference reference,NativeCallPlan original) {
                    var result=delegate.lookup(reference,original);if(!(result instanceof NativeCallOutcome.Unknown))resources.confirmOwnedNativeOutcome(scope.tenantId(),scope.sourceAppId(),FileParseResourceContext.OwnerType.REQUEST,scope.requestId(),original,result);return result;
                }
            };
            var result=calls.execute(lease,plan,operation,(original,dispatch) -> runner.executeAdmitted(original,dispatch));vendorKnown=!(result instanceof NativeCallOutcome.Unknown);
            if(result instanceof NativeCallOutcome.Unknown unknown)throw new FileParseExtractionNativeFailure(new FileParseToolResult.Failure(FileParseToolResult.FailureKind.UNKNOWN,unknown.safeCode(),Set.of(),List.of()));
            if(result instanceof NativeCallOutcome.KnownFailure failure)throw new FileParseExtractionNativeFailure(failure.failure());return (NativeCallOutcome.KnownReturned)result;
        }
        FileParseArtifact store(FileParseFlowNodeLease lease,FileParseArtifact source,FileParseArtifactRole role,String purpose,JsonNode body,Map<String,Object> metadata) {
            localStarted=true;localKnown=false;
            try {var result=artifacts.store(lease,scope,source,role,purpose,body,metadata,binding.budget(),binding.page().path("order").intValue());localKnown=true;return result;}
            catch(FileParseExtractionNativeFailure failure) {localKnown=failure.failure().kind()!=FileParseToolResult.FailureKind.UNKNOWN;throw failure;}
        }
        io.saasforge.fileparsing.port.ResolvedFileParseInputArtifact url(FileParseFlowNodeLease lease,FileParseArtifact source) {
            authority.requireCurrent(lease);var resolved=files.resolveInput(new ResolveFileParseInputArtifactCommand(scope.tenantId(),scope.sourceAppId(),scope.requestId(),source.fileCode(),source.checksumSha256(),Set.of(source.contentType()),source.artifactRole()));
            if(!source.artifactRole().name().equals(resolved.artifactRole()) || !source.fileCode().equals(resolved.fileCode()) || !source.checksumSha256().equals(resolved.checksumSha256()) || !source.contentType().equals(resolved.contentType()) || source.sizeBytes()!=resolved.sizeBytes())throw invalid("FLOW_EXTRACTION_SOURCE_CHANGED");return resolved;
        }
        AsyncJobRequester requester() {return new AsyncJobRequester(PrincipalType.valueOf(run.requester().actorType()),run.requester().actorId());}
        @Override public boolean completedForAdmission() {return !abandoned && (!vendorDispatched || vendorKnown) && (!localStarted || localKnown);}
        @Override public void close() {
            if(!closed) {closed=true;if(vendorPermit!=null)resources.release(vendorPermit,!abandoned && (!vendorDispatched || vendorKnown));resources.release(cpuPermit,!abandoned && (!localStarted || localKnown));}
        }
    }
    private static void owned(FileParseExecutionScope scope,FileParseArtifact source) {
        if(!scope.tenantId().equals(source.tenantId()) || !scope.sourceAppId().equals(source.sourceAppId()) || !scope.requestId().equals(source.requestId()))throw invalid("FLOW_EXTRACTION_SOURCE_SCOPE_INVALID");
    }
    private static Map<String,Object> reference(FileParseArtifact source) {return Map.of("artifactId",source.artifactId().toString(),"checksumSha256",source.checksumSha256());}
    private static void requireProfile(JsonNode parameters,String code,String version) {if(!JSON.valueToTree(Map.of("code",code,"version",version)).equals(parameters.path("executionProfile")))throw invalid("FLOW_EXTRACTION_PROFILE_DRIFT");}
    private static String safe(String value) {return value!=null && value.matches("(?:FILE_PARSE|FLOW)_[A-Z0-9_]{1,110}")?value:"FLOW_EXTRACTION_FAILED";}
    private static IllegalArgumentException invalid(String code) {return new IllegalArgumentException(code);}
}
