package io.saasforge.fileparsing.adapter.toolflow.debug;

import io.saasforge.ai.application.NativeAiModelTurnService;
import io.saasforge.ai.core.AiNativeModelCall;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseAtomicPageProjection;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionNativeFailure;
import io.saasforge.fileparsing.adapter.toolflow.extract.NativeAiCall;
import io.saasforge.fileparsing.adapter.toolflow.extract.NativeOcrCall;
import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceContext;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePermit;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowDefinitionIndex;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseAtomicExtractionTool;
import io.saasforge.fileparsing.port.toolflow.FileParseExtractionToolPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import io.saasforge.fileparsing.port.toolflow.NativeCallOperation;
import io.saasforge.ocr.application.NativeOcrRecognitionService;
import io.saasforge.ocr.application.SynchronousOcrCommand;
import io.saasforge.ocr.domain.OcrNativeRecognitionCall;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import io.saasforge.security.PrincipalType;
import java.nio.charset.StandardCharsets;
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

/** Actual Golden child invocation. Original sources remain read-only; every produced File belongs to Debug. */
public final class DebugFlowExtractionInvocation implements FileParseFlowToolInvocationPort {
    @FunctionalInterface public interface BindingResolver {
        Binding resolve(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,
                FileParseAtomicExtractionTool tool,FileParseToolInput input,AsyncJob job);
    }
    public sealed interface Strategy permits Native,Ocr,Multimodal,Saved,Retained {
        FileParseAtomicExtractionTool.Kind kind();
        FileParseResourcePolicy resource();
    }
    public record Native(Map<String,Object> source) implements Strategy {
        public Native {source=Map.copyOf(source);}
        @Override public FileParseAtomicExtractionTool.Kind kind() {return FileParseAtomicExtractionTool.Kind.NATIVE;}
        @Override public FileParseResourcePolicy resource() {return null;}
    }
    public record Ocr(OcrNativeRecognitionCall.Target target,FileParseResourcePolicy resource,JsonNode layoutRules) implements Strategy {
        public Ocr {Objects.requireNonNull(target);Objects.requireNonNull(resource);if(layoutRules!=null)layoutRules=FileParseFlowContracts.json(layoutRules,262144);}
        @Override public JsonNode layoutRules() {return layoutRules==null?null:layoutRules.deepCopy();}
        @Override public FileParseAtomicExtractionTool.Kind kind() {return layoutRules==null?FileParseAtomicExtractionTool.Kind.OCR:FileParseAtomicExtractionTool.Kind.LAYOUT;}
    }
    public record Multimodal(io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionInvocation.Multimodal preparation) implements Strategy {
        public Multimodal {Objects.requireNonNull(preparation);}
        public AiNativeModelCall.Target target() {return preparation.target();}
        public AiModelRequest request() {return preparation.request();}
        public List<AiNativeModelCall.Media> media() {return preparation.media();}
        @Override public FileParseResourcePolicy resource() {return preparation.resource();}
        @Override public FileParseAtomicExtractionTool.Kind kind() {return FileParseAtomicExtractionTool.Kind.MULTIMODAL;}
    }
    /** Explicit original retained RAW, not permission to invoke or impersonate its original producer. */
    public record Saved(FileParseAtomicExtractionTool.Kind kind,Map<String,Object> rawReference,Map<String,String> executionProfile,
            JsonNode layoutRules,JsonNode outputSchema) implements Strategy {
        public Saved {
            if(kind==null || kind==FileParseAtomicExtractionTool.Kind.NATIVE)throw invalid("DEBUG_FLOW_REPLAY_SAVED_SOURCE_REQUIRED");
            rawReference=Map.copyOf(rawReference);executionProfile=Map.copyOf(executionProfile);
            require(executionProfile.keySet().equals(Set.of("code","version")),"DEBUG_FLOW_EXTRACTION_PROFILE_DRIFT");
            if((kind==FileParseAtomicExtractionTool.Kind.LAYOUT)!=(layoutRules!=null))throw invalid("DEBUG_FLOW_EXTRACTION_RULES_DRIFT");
            if(layoutRules!=null)layoutRules=FileParseFlowContracts.json(layoutRules,262144);
            outputSchema=FileParseFlowContracts.json(outputSchema,262144);
        }
        @Override public JsonNode layoutRules(){return layoutRules==null?null:layoutRules.deepCopy();}
        @Override public JsonNode outputSchema(){return outputSchema.deepCopy();}
        @Override public FileParseResourcePolicy resource(){return null;}
    }
    /** A server-qualified native RAW from the authorized resume chain; it owns no provider dispatch. */
    public record Retained(Saved projection,FileParseFlowToolTargetBinding target) implements Strategy {
        public Retained {
            Objects.requireNonNull(projection);Objects.requireNonNull(target);
            require(projection.rawReference().keySet().equals(Set.of("debugTechnicalFileId","checksumSha256"))
                    && target.kind()==(projection.kind()==FileParseAtomicExtractionTool.Kind.MULTIMODAL
                        ?FileParseFlowToolTargetBinding.Kind.AI:FileParseFlowToolTargetBinding.Kind.OCR)
                    && target.targetCode().equals(projection.executionProfile().get("code")) && target.targetVersion().equals(projection.executionProfile().get("version")),
                    "DEBUG_FLOW_RETAINED_RAW_BINDING_DRIFT");
        }
        @Override public FileParseAtomicExtractionTool.Kind kind(){return projection.kind();}
        @Override public FileParseResourcePolicy resource(){return null;}
    }
    public record Binding(JsonNode page,Strategy strategy,Duration timeout,JsonNode executionSource) {
        public Binding(JsonNode page,Strategy strategy,Duration timeout) {this(page,strategy,timeout,page==null?null:page.path("source"));}
        public Binding {
            page=FileParseFlowContracts.json(page,262144);Objects.requireNonNull(strategy);
            executionSource=FileParseFlowContracts.json(executionSource,4096);
            new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema(io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas.artifact()).validateValue(executionSource);
            if(strategy instanceof Native && !executionSource.equals(page.path("source")))throw invalid("DEBUG_FLOW_EXTRACTION_NATIVE_SOURCE_DRIFT");
            if(timeout==null || timeout.compareTo(Duration.ofSeconds(1))<0 || timeout.compareTo(Duration.ofSeconds(300))>0)throw invalid("DEBUG_FLOW_EXTRACTION_TIMEOUT_INVALID");
        }
        @Override public JsonNode page() {return page.deepCopy();}
        @Override public JsonNode executionSource() {return executionSource.deepCopy();}
    }
    public record OcrPorts(OcrNativeRecognitionRepository facts,NativeOcrRecognitionService service) {
        public OcrPorts {Objects.requireNonNull(facts);Objects.requireNonNull(service);}
    }
    public record AiPorts(AiNativeModelRepository facts,NativeAiModelTurnService service) {
        public AiPorts {Objects.requireNonNull(facts);Objects.requireNonNull(service);}
    }
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final int MAXIMUM_BYTES=20*1024*1024;
    private final BindingResolver bindings;
    private final DebugFlowOwnerAdapter owners;
    private final DebugFlowSourceAccess access;
    private final DebugFlowToolSources sources;
    private final DebugFlowToolReader reader;
    private final DebugFlowFileWriter writer;
    private final FileParseFlowNativeCallService calls;
    private final Optional<OcrPorts> ocr;
    private final Optional<AiPorts> ai;
    private final FileParseResourceAdmission resources;
    private final FileParseResourcePolicy cpu;
    private final FileParseResourceCalls runner;
    private final DebugFlowRetainedFileProof retainedProof;
    private final FileParseFlowPlanResolver plans;
    public DebugFlowExtractionInvocation(BindingResolver bindings,DebugFlowOwnerAdapter owners,DebugFlowSourceAccess access,
            DebugFlowToolSources sources,DebugFlowToolReader reader,DebugFlowFileWriter writer,FileParseFlowNativeCallService calls,
            Optional<OcrPorts> ocr,Optional<AiPorts> ai,FileParseResourceAdmission resources,FileParseResourcePolicy cpu,FileParseResourceCalls runner) {
        this(bindings,owners,access,sources,reader,writer,calls,ocr,ai,resources,cpu,runner,null,null);
    }
    public DebugFlowExtractionInvocation(BindingResolver bindings,DebugFlowOwnerAdapter owners,DebugFlowSourceAccess access,
            DebugFlowToolSources sources,DebugFlowToolReader reader,DebugFlowFileWriter writer,FileParseFlowNativeCallService calls,
            Optional<OcrPorts> ocr,Optional<AiPorts> ai,FileParseResourceAdmission resources,FileParseResourcePolicy cpu,FileParseResourceCalls runner,
            DebugFlowRetainedFileProof retainedProof,FileParseFlowPlanResolver plans) {
        this.retainedProof=retainedProof;this.plans=plans;
        this.bindings=Objects.requireNonNull(bindings);this.owners=Objects.requireNonNull(owners);this.access=Objects.requireNonNull(access);
        this.sources=Objects.requireNonNull(sources);this.reader=Objects.requireNonNull(reader);this.writer=Objects.requireNonNull(writer);
        this.calls=Objects.requireNonNull(calls);this.ocr=Objects.requireNonNull(ocr);this.ai=Objects.requireNonNull(ai);
        this.resources=Objects.requireNonNull(resources);this.cpu=Objects.requireNonNull(cpu);this.runner=Objects.requireNonNull(runner);
    }
    @Override public Instant deadline(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,FileParseTool tool,
            FileParseToolInput input,AsyncJob job,Instant start,Instant latest) {
        var binding=binding(run,node,tool,input,job);var maximum=binding.timeout();
        if(binding.strategy() instanceof Multimodal model && model.request().timeout().compareTo(maximum)<0)maximum=model.request().timeout();
        var end=start.plus(maximum);return end.isBefore(latest)?end:latest;
    }
    @Override public Prepared prepare(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,FileParseTool tool,
            FileParseToolInput input,AsyncJob job,Instant deadline) {
        var binding=binding(run,node,tool,input,job);
        var ref=new io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef(
                new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef(node.scope(),run.id()),node.id());
        var selected=owners.prepare(ref,job);
        if(!(binding.strategy() instanceof Native) && !(binding.strategy() instanceof Saved) && selected.current().debugRun().mode()==FileParseDebugRecords.Mode.RULE_REPLAY)
            throw invalid("DEBUG_FLOW_REPLAY_SAVED_SOURCE_REQUIRED");
        if(binding.strategy() instanceof Saved && selected.current().debugRun().mode()!=FileParseDebugRecords.Mode.RULE_REPLAY)
            throw invalid("DEBUG_FLOW_REPLAY_MODE_REQUIRED");
        if(binding.strategy() instanceof Ocr && ocr.isEmpty() || binding.strategy() instanceof Multimodal && ai.isEmpty())throw invalid("DEBUG_FLOW_PROVIDER_UNAVAILABLE");
        var preflight=access.preparePreclaim(ref,job);
        require(preflight.current().owner().equals(selected.current().owner()) && preflight.current().jobId().equals(job.jobId())
                && preflight.current().jobAttempt()==job.attempts() && !deadline.isAfter(run.deadline()),"DEBUG_FLOW_EXTRACTION_PRECLAIM_DRIFT");
        var owner=selected.current().owner();
        var expected=JSON.valueToTree(Map.of("debugRunId",owner.runId().toString(),"runCaseId",owner.runCaseId().toString(),"side",owner.side().name(),
                "rootCode",owner.rootCode(),"targetDigest",selected.selected().plan().target().digest()));
        require(binding.page().path("target").equals(expected),"DEBUG_FLOW_EXTRACTION_TARGET_DRIFT");
        var source=binding.executionSource().equals(binding.page().path("source"))?sources.resolve(preflight,selected.selected(),map(binding.executionSource()))
                :DebugFlowDerivedSources.require(run,binding.page(),map(binding.executionSource()),reference->sources.resolve(preflight,selected.selected(),reference),retainedProof);
        JsonNode sourceAnchor;
        try {sourceAnchor=io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowCollectionProofs.originalSourceAnchor(binding.page());}
        catch(IllegalArgumentException sourceFailure) {throw invalid("DEBUG_FLOW_EXTRACTION_SOURCE_ANCHOR_DRIFT");}
        require(sourceAnchor.equals(JSON.valueToTree(Map.of("artifactId",source.original().artifactId().toString(),"checksumSha256",source.original().checksumSha256()))),
                "DEBUG_FLOW_EXTRACTION_SOURCE_ANCHOR_DRIFT");
        if(source.pageIndex()!=null)require(source.pageIndex()==binding.page().path("pageIndex").intValue(),"DEBUG_FLOW_EXTRACTION_PAGE_DRIFT");
        if(binding.strategy() instanceof Native nativeText) {
            require(JSON.valueToTree(nativeText.source()).equals(binding.page().path("nativeText")),"DEBUG_FLOW_EXTRACTION_NATIVE_SOURCE_DRIFT");
            sources.resolve(preflight,selected.selected(),nativeText.source());
        }
        if(binding.strategy() instanceof Saved saved) {
            var raw=sources.resolve(preflight,selected.selected(),saved.rawReference());
            var role=saved.kind()==FileParseAtomicExtractionTool.Kind.MULTIMODAL?io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.AI_RAW
                    :io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.OCR_RAW;
            require(source.derived()==null && raw.derived()==null && raw.original().artifactRole()==role
                    && raw.original().tenantId().equals(source.original().tenantId()) && raw.original().sourceAppId().equals(source.original().sourceAppId())
                    && raw.original().requestId().equals(source.original().requestId()) && Objects.equals(raw.original().pageIndex(),source.original().pageIndex())
                    && selected.selected().root().replayInputs().stream().anyMatch(fact -> fact.artifactId().equals(raw.original().artifactId())
                        && fact.role()==role && fact.producerUnitId()!=null && io.saasforge.fileparsing.core.debug.FileParseDebugReplayInputs.coversSinglePage(selected.selected().root(),fact,source.original().artifactId())),
                    "DEBUG_FLOW_REPLAY_SAVED_SOURCE_REQUIRED");
            if(role==io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.OCR_RAW)
                require(source.original().artifactId().toString().equals(Objects.toString(raw.original().safeSummary().get("sourceArtifactId"),"")),
                        "DEBUG_FLOW_REPLAY_SAVED_SOURCE_REQUIRED");
        }
        if(binding.strategy() instanceof Retained retained)verifyRetained(run,node,input,retained,preflight,selected.selected(),source);
        validateParameters(binding,input);
        var context=FileParseResourceContext.forFlow(run,node,job,"debug-extract-cpu:"+node.id()+":"+(node.currentAttempt()+1));
        var permit=Objects.requireNonNull(resources.tryAcquire(context,cpu,deadline));FileParseResourcePermit provider=null;
        try {
            if(binding.strategy().resource()!=null)provider=Objects.requireNonNull(resources.tryAcquire(context.withCallIdentity("debug-extract-provider:"+node.id()+":"+(node.currentAttempt()+1)),binding.strategy().resource(),deadline));
            return new Invocation(run,node,(FileParseAtomicExtractionTool)tool,input,job,deadline,binding,preflight,selected.selected(),source,permit,provider);
        } catch(RuntimeException failed) {resources.release(permit,true);throw failed;}
    }
    private Binding binding(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,FileParseTool tool,FileParseToolInput input,AsyncJob job) {
        require(run.owner() instanceof FileParseFlowOwner.DebugOwner && tool instanceof FileParseAtomicExtractionTool && input.artifacts().isEmpty(),"DEBUG_FLOW_EXTRACTION_OWNER_REQUIRED");
        var atomic=(FileParseAtomicExtractionTool)tool;var binding=Objects.requireNonNull(bindings.resolve(run,node,atomic,input,job));
        require(atomic.extractionKind()==binding.strategy().kind() && binding.page().equals(JSON.valueToTree(input.values().get("page"))),"DEBUG_FLOW_EXTRACTION_BINDING_DRIFT");
        require(atomic.extractionKind()!=FileParseAtomicExtractionTool.Kind.NATIVE || !input.values().containsKey("source"),"DEBUG_FLOW_EXTRACTION_NATIVE_SOURCE_DRIFT");
        var declared=input.values().containsKey("source")?JSON.valueToTree(input.values().get("source")):binding.page().path("source");
        require(binding.executionSource().equals(declared),"DEBUG_FLOW_EXTRACTION_BINDING_DRIFT");
        return binding;
    }
    private void verifyRetained(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,FileParseToolInput input,
            Retained retained,DebugFlowSourceAccess.Preflight preflight,DebugFlowOwnerAdapter.Selected selected,DebugFlowToolSources.Source source) {
        require(retainedProof!=null && plans!=null,"DEBUG_FLOW_RETAINED_RAW_PROOF_REQUIRED");
        require(preflight.current().debugRun().mode()==FileParseDebugRecords.Mode.PARSE_COMPARE,"DEBUG_FLOW_RETAINED_RAW_MODE_REQUIRED");
        var plan=plans.resolve(run).plan();
        var definition=FileParseFlowDefinitionIndex.of(plan.definition().body()).get(node.nodePath());
        require(definition instanceof FileParseFlowNodeDefinition.Tool,"DEBUG_FLOW_RETAINED_RAW_BINDING_DRIFT");
        var call=(FileParseFlowNodeDefinition.Tool)definition;
        var target=retained.target();
        require(run.planDigest().equals(plan.digest()) && target.equals(plan.targetBindings().get(call.id()))
                && target.consumerAppId().equals(run.owner().scope().sourceAppId()) && target.toolCode().equals(call.tool().code()) && target.toolVersion().equals(call.tool().version())
                && target.parametersDigest().equals(CanonicalJson.sha256Hex(JSON.valueToTree(input.parameters())))
                && retained.projection().outputSchema().equals(selected.plan().target().definition().outputSchema()),"DEBUG_FLOW_RETAINED_RAW_BINDING_DRIFT");
        var raw=sources.resolve(preflight,selected,retained.projection().rawReference());var file=raw.derived();
        String kind=retained.kind()==FileParseAtomicExtractionTool.Kind.MULTIMODAL?"AI_INVOCATION":"OCR_RECOGNITION";
        require(file!=null && file.flowAttemptId()!=null && !file.runId().equals(preflight.current().debugRun().runId())
                && file.role()==(retained.kind()==FileParseAtomicExtractionTool.Kind.MULTIMODAL?Role.AI_RAW:Role.OCR_RAW)
                && file.sourceArtifactId().equals(source.original().artifactId()) && file.sourceDigest().equals(source.original().checksumSha256())
                && file.inputDigest().equals(source.digest()) && Objects.equals(file.pageIndex(),bindingPageIndex(input)),"DEBUG_FLOW_RETAINED_RAW_SOURCE_REQUIRED");
        var original=retainedProof.verifyInput(file,plan,run,node,input);var reference=original.metadata().nativeSource();
        require(reference!=null && reference.kind().equals(kind) && original.nativeFacts().stream().anyMatch(value -> value.preparation().reference().equals(reference)
                && value.outcome() instanceof NativeCallOutcome.KnownReturned && value.preparation().plan().nativeKind().equals(kind)
                && value.preparation().plan().targetCode().equals(target.targetCode()) && value.preparation().plan().targetVersion().equals(target.targetVersion())
                && value.preparation().plan().targetBindingDigest().equals(target.bindingDigest())),"DEBUG_FLOW_RETAINED_RAW_BINDING_DRIFT");
    }
    private static Integer bindingPageIndex(FileParseToolInput input){return JSON.valueToTree(input.values().get("page")).path("pageIndex").intValue();}
    private static Saved projection(Strategy strategy){return strategy instanceof Saved saved?saved:strategy instanceof Retained retained?retained.projection():null;}
    private static void validateParameters(Binding binding,FileParseToolInput input) {
        var parameters=JSON.valueToTree(input.parameters());
        if(binding.strategy() instanceof Native)require(input.parameters().isEmpty(),"DEBUG_FLOW_EXTRACTION_PARAMETERS_DRIFT");
        else if(binding.strategy() instanceof Ocr target) {
            requireProfile(parameters,target.target().executionProfile().code(),target.target().executionProfile().version());
            if(target.layoutRules()!=null)require(target.layoutRules().equals(parameters.path("layoutRules")),"DEBUG_FLOW_EXTRACTION_RULES_DRIFT");
        } else if(projection(binding.strategy())!=null) {
            var saved=projection(binding.strategy());
            requireProfile(parameters,saved.executionProfile().get("code"),saved.executionProfile().get("version"));
            if(saved.layoutRules()!=null)require(saved.layoutRules().equals(parameters.path("layoutRules")),"DEBUG_FLOW_EXTRACTION_RULES_DRIFT");
        } else {var target=(Multimodal)binding.strategy();requireProfile(parameters,target.preparation().executionProfileCode(),target.preparation().executionProfileVersion());}
    }
    private final class Invocation implements Prepared {
        final FileParseFlowRuntimeRecords.FlowRunSnapshot run;final FileParseFlowRuntimeRecords.NodeSnapshot node;
        final FileParseAtomicExtractionTool tool;final FileParseToolInput input;final AsyncJob job;final Instant deadline;final Binding binding;
        final DebugFlowSourceAccess.Preflight preflight;final DebugFlowOwnerAdapter.Selected selected;final DebugFlowToolSources.Source source;
        final FileParseResourcePermit cpuPermit,providerPermit;
        boolean executed,closed;volatile boolean dispatched,providerKnown=true,localStarted,localKnown=true,abandoned;
        Invocation(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,FileParseAtomicExtractionTool tool,FileParseToolInput input,
                AsyncJob job,Instant deadline,Binding binding,DebugFlowSourceAccess.Preflight preflight,DebugFlowOwnerAdapter.Selected selected,
                DebugFlowToolSources.Source source,FileParseResourcePermit cpuPermit,FileParseResourcePermit providerPermit) {
            this.run=run;this.node=node;this.tool=tool;this.input=input;this.job=job;this.deadline=deadline;this.binding=binding;
            this.preflight=preflight;this.selected=selected;this.source=source;this.cpuPermit=cpuPermit;this.providerPermit=providerPermit;
        }
        @Override public FileParseToolInput input() {return input;}
        @Override public FileParseToolResult execute(FileParseFlowNodeLease lease) {
            require(!executed && !closed && lease.node().run().runId().equals(run.id()) && lease.node().nodeId().equals(node.id())
                    && lease.authority().childJobId().equals(job.jobId()) && lease.authority().childJobAttempt()==job.attempts()
                    && lease.authority().leaseUntil().equals(deadline),"DEBUG_FLOW_EXTRACTION_INVOCATION_ORIGIN_INVALID");
            executed=true;DebugFlowSourceAccess.requirePreflight(owners.requireFlowChild(lease),preflight);
            FileParseExtractionToolPort port=received -> {
                require(received==input,"DEBUG_FLOW_EXTRACTION_INPUT_REBOUND");
                try {return runner.executeAdmitted(deadline,() -> extract(lease));}
                catch(FileParseExtractionNativeFailure failure) {return failed(failure.failure());}
                catch(io.saasforge.fileparsing.core.stage.FileParseStageExecutionException failure) {
                    if(Set.of("FILE_PARSE_RESOURCE_CALL_TIMEOUT","FILE_PARSE_RESOURCE_CALL_INTERRUPTED").contains(failure.getMessage()))abandoned=true;
                    return failed(new FileParseToolResult.Failure(failure.retryable()?FileParseToolResult.FailureKind.TEMPORARY:FileParseToolResult.FailureKind.HARD,safe(failure.getMessage()),Set.of(),List.of()));
                } catch(RuntimeException failure) {return failed(new FileParseToolResult.Failure(FileParseToolResult.FailureKind.HARD,safe(failure.getMessage()),Set.of(),List.of()));}
            };
            return tool.execute(input,new FileParseToolExecutionContext.Native(Map.of(FileParseExtractionToolPort.class,port),() -> owners.requireFlowChild(lease)));
        }
        FileParseToolResult extract(FileParseFlowNodeLease lease) {
            var projection=new DebugPageProjection(JSON);FileParseAtomicPageProjection.Result result;Map<String,Object> rawReference;
            var created=new ArrayList<Long>();DebugFlowToolSources.Source outputSource=source;
            if(binding.strategy() instanceof Native nativeText) {
                var body=reader.read(lease,preflight,selected,nativeText.source(),MAXIMUM_BYTES);outputSource=body.source();
                result=projection.nativeText(outputSource.original(),outputSource.derived(),body.bytes());rawReference=outputSource.reference();
            } else if(projection(binding.strategy())!=null) {
                var saved=projection(binding.strategy());
                var body=reader.read(lease,preflight,selected,saved.rawReference(),MAXIMUM_BYTES);
                var content=JSON.readTree(body.bytes());
                if(binding.strategy() instanceof Retained) {
                    require(body.source().derived()!=null,"DEBUG_FLOW_RETAINED_RAW_SOURCE_REQUIRED");
                    var rawFile=body.source().derived();
                    result=switch(saved.kind()) {
                        case OCR -> projection.ocr(source.original(),source.derived(),rawFile,JSON.treeToValue(content,io.saasforge.ocr.domain.OcrProviderResult.class));
                        case LAYOUT -> projection.layout(source.original(),source.derived(),rawFile,JSON.treeToValue(content,io.saasforge.ocr.domain.OcrProviderResult.class),saved.layoutRules());
                        case MULTIMODAL -> projection.ai(source.original(),source.derived(),rawFile,JSON.treeToValue(content,io.saasforge.ai.port.AiModelResponse.class),saved.outputSchema());
                        case NATIVE -> throw invalid("DEBUG_FLOW_RETAINED_RAW_SOURCE_REQUIRED");
                    };
                } else {
                    require(body.source().derived()==null,"DEBUG_FLOW_REPLAY_SAVED_SOURCE_REQUIRED");
                    var rawArtifact=body.source().original();
                    var shared=new FileParseAtomicPageProjection(JSON);
                    result=switch(saved.kind()) {
                    case OCR -> shared.ocr(JSON.treeToValue(content,io.saasforge.ocr.domain.OcrProviderResult.class),source.original(),rawArtifact);
                    case LAYOUT -> shared.layout(JSON.treeToValue(content,io.saasforge.ocr.domain.OcrProviderResult.class),source.original(),rawArtifact,saved.layoutRules());
                    case MULTIMODAL -> shared.ai(JSON.treeToValue(content,io.saasforge.ai.port.AiModelResponse.class),source.original(),rawArtifact,saved.outputSchema());
                    case NATIVE -> throw invalid("DEBUG_FLOW_REPLAY_SAVED_SOURCE_REQUIRED");
                    };
                }
                rawReference=body.source().reference();
            } else if(binding.strategy() instanceof Ocr target) {
                owners.requireProvider(lease);var ports=ocr.orElseThrow();var profile=target.target().executionProfile();
                var origin=new OcrNativeRecognitionCall.Source(source.fileCode(),source.digest(),source.contentType(),source.width(),source.height());
                var operation=new NativeOcrCall(lease,origin,target.target(),requester(),ports.facts(),ports.service(),() -> owners.requireProvider(lease),
                        () -> new SynchronousOcrCommand(target.target().recognitionType(),reader.processingUrl(lease,preflight,selected,source.reference()),source.fileCode(),
                                source.contentType(),source.width(),source.height(),profile.providerCode(),profile));
                var outcome=provider(lease,new NativeCallPlan("OCR_RECOGNITION",profile.code(),profile.version(),target.target().bindingDigest(),lease.authority().inputDigest(),"recognize",1,deadline),operation);
                var fact=ports.facts().find(run.owner().scope().tenantId(),run.owner().scope().sourceAppId(),outcome.reference().id()).orElseThrow();
                var raw=store(lease,source,Role.OCR_RAW,"raw",JSON.valueToTree(fact.result()),outcome.reference(),Map.of());created.add(raw.id());rawReference=reference(raw);
                result=target.layoutRules()==null?projection.ocr(source.original(),source.derived(),raw,fact.result()):projection.layout(source.original(),source.derived(),raw,fact.result(),target.layoutRules());
                outputSource=new DebugFlowToolSources.Source(source.original(),raw,null,null,null);
            } else {
                owners.requireProvider(lease);var target=(Multimodal)binding.strategy();var ports=ai.orElseThrow();
                require(target.media().size()==1,"DEBUG_FLOW_EXTRACTION_MEDIA_DRIFT");var media=target.media().getFirst().identity();
                Long identity=source.derived()==null?source.original().artifactId():source.derived().fileId();
                require(media.tenantId().equals(run.owner().scope().tenantId()) && media.sourceAppId().equals(run.owner().scope().sourceAppId())
                        && media.mediaId().equals(identity) && media.checksumSha256().equals(source.digest()) && media.contentType().equals(source.contentType())
                        && Objects.equals(media.width(),source.width()) && Objects.equals(media.height(),source.height()),"DEBUG_FLOW_EXTRACTION_MEDIA_DRIFT");
                var operation=new NativeAiCall(lease,target.target(),target.request(),target.media(),requester(),ports.facts(),ports.service(),() -> {owners.requireProvider(lease);target.preparation().requireCurrentPolicy().run();},
                        received -> {
                            require(received.equals(media),"DEBUG_FLOW_EXTRACTION_MEDIA_DRIFT");
                            if(target.preparation().imageTransferMode()==io.saasforge.fileparsing.config.FileParsingProperties.ImageTransferMode.URL)
                                return reader.processingUrl(lease,preflight,selected,source.reference());
                            var content=reader.read(lease,preflight,selected,source.reference(),target.preparation().maximumInlineBytes());
                            require(content.source().reference().equals(source.reference()) && content.bytes().length<=target.preparation().maximumInlineBytes(),"DEBUG_FLOW_EXTRACTION_MEDIA_DRIFT");
                            return java.net.URI.create("data:"+source.contentType()+";base64,"+java.util.Base64.getEncoder().encodeToString(content.bytes()));
                        });
                var outcome=provider(lease,new NativeCallPlan("AI_INVOCATION",target.target().profile().code(),target.target().profileVersion(),target.target().bindingDigest(),lease.authority().inputDigest(),"generate",1,deadline),operation);
                var fact=ports.facts().find(run.owner().scope().tenantId(),run.owner().scope().sourceAppId(),outcome.reference().id()).orElseThrow();
                var raw=store(lease,source,Role.AI_RAW,"raw",JSON.valueToTree(fact.result()),outcome.reference(),Map.of());created.add(raw.id());rawReference=reference(raw);
                result=projection.ai(source.original(),source.derived(),raw,fact.result(),target.request().responseSchema());
                outputSource=new DebugFlowToolSources.Source(source.original(),raw,null,null,null);
            }
            var attributes=new java.util.LinkedHashMap<String,Object>();attributes.put("projectionDigest",result.digest());attributes.put("fieldEvidence",result.fieldEvidence());
            if(projection(binding.strategy())!=null) {
                attributes.put(binding.strategy() instanceof Retained?"retainedRawSource":"savedRawSource",rawReference);attributes.put("projectionImplementation",FileParseAtomicPageProjection.implementationDigest());
            }
            if(binding.strategy() instanceof Ocr target && target.layoutRules()!=null
                    || projection(binding.strategy())!=null && projection(binding.strategy()).kind()==FileParseAtomicExtractionTool.Kind.LAYOUT) {
                var evidence=store(lease,outputSource,Role.EVIDENCE,"projection-evidence",JSON.valueToTree(result),null,attributes);created.add(evidence.id());
                if(result.failure()!=null)return new FileParseToolResult(null,created,List.of(),new FileParseToolResult.Failure(FileParseToolResult.FailureKind.CONTENT,result.failure().code(),result.failure().contentReasons(),
                        outputSource.derived()==null || binding.strategy() instanceof Retained?List.of(evidence.id()):List.of(outputSource.derived().id(),evidence.id())));
            }
            var extracted=store(lease,outputSource,Role.EXTRACTED_JSON,"extracted",result.candidate(),null,attributes);created.add(extracted.id());
            var value=JSON.createObjectNode();value.set("page",binding.page());value.set("candidate",result.candidate());value.set("raw",JSON.valueToTree(rawReference));
            value.set("extracted",JSON.valueToTree(reference(extracted)));value.put("projectionDigest",result.digest());value.set("fieldEvidence",JSON.valueToTree(result.fieldEvidence()));
            return new FileParseToolResult(value,created,List.of(),null);
        }
        FileParseDebugTechnicalFile store(FileParseFlowNodeLease lease,DebugFlowToolSources.Source source,Role role,String purpose,JsonNode body,NativeReference nativeSource,Map<String,Object> attributes) {
            localStarted=true;localKnown=false;
            try {
                var file=writer.store(lease,preflight,source,role,purpose,JsonContractSupport.canonicalJson(body).getBytes(StandardCharsets.UTF_8),MAXIMUM_BYTES,
                        null,binding.page().path("pageIndex").intValue(),nativeSource,attributes);localKnown=true;return file;
            } catch(FileParseExtractionNativeFailure failure) {localKnown=failure.failure().kind()!=FileParseToolResult.FailureKind.UNKNOWN;throw failure;}
        }
        NativeCallOutcome.KnownReturned provider(FileParseFlowNodeLease lease,NativeCallPlan plan,NativeCallOperation delegate) {
            var operation=new NativeCallOperation() {
                @Override public String nativeKind() {return delegate.nativeKind();}
                @Override public PortGrant requiredGrant() {return delegate.requiredGrant();}
                @Override public Preparation prepare(String identity,NativeCallPlan original) {
                    var prepared=delegate.prepare(identity,original);
                    if(prepared.dispatchGranted()) {resources.markNativeDispatched(providerPermit,prepared.reference());dispatched=true;providerKnown=false;}return prepared;
                }
                @Override public void verify(NativeReference reference,String identity,NativeCallPlan original) {delegate.verify(reference,identity,original);}
                @Override public NativeCallOutcome dispatch(NativeReference reference,NativeCallPlan original) {return delegate.dispatch(reference,original);}
                @Override public NativeCallOutcome lookup(NativeReference reference,NativeCallPlan original) {
                    var outcome=delegate.lookup(reference,original);
                    if(!(outcome instanceof NativeCallOutcome.Unknown))resources.confirmOwnedNativeOutcome(run.owner().scope().tenantId(),run.owner().scope().sourceAppId(),
                            FileParseResourceContext.OwnerType.DEBUG_RUN,((FileParseFlowOwner.DebugOwner)run.owner()).runId(),original,outcome);
                    return outcome;
                }
            };
            var outcome=calls.execute(lease,plan,operation,(original,dispatch) -> dispatch.get());providerKnown=!(outcome instanceof NativeCallOutcome.Unknown);
            if(outcome instanceof NativeCallOutcome.Unknown unknown)throw new FileParseExtractionNativeFailure(new FileParseToolResult.Failure(FileParseToolResult.FailureKind.UNKNOWN,unknown.safeCode(),Set.of(),List.of()));
            if(outcome instanceof NativeCallOutcome.KnownFailure failure)throw new FileParseExtractionNativeFailure(failure.failure());return (NativeCallOutcome.KnownReturned)outcome;
        }
        AsyncJobRequester requester() {return new AsyncJobRequester(PrincipalType.valueOf(run.requester().actorType()),run.requester().actorId());}
        @Override public void close() {if(!closed) {closed=true;if(providerPermit!=null)resources.release(providerPermit,!abandoned && (!dispatched || providerKnown));resources.release(cpuPermit,!abandoned && (!localStarted || localKnown));}}
    }
    private static Map<String,Object> map(JsonNode value) {return JSON.convertValue(value,new tools.jackson.core.type.TypeReference<Map<String,Object>>() {});}
    private static Map<String,Object> reference(FileParseDebugTechnicalFile file) {return Map.of("debugTechnicalFileId",file.id().toString(),"checksumSha256",file.digest());}
    private static FileParseToolResult failed(FileParseToolResult.Failure failure) {return new FileParseToolResult(null,List.of(),List.of(),failure);}
    private static void requireProfile(JsonNode parameters,String code,String version) {require(JSON.valueToTree(Map.of("code",code,"version",version)).equals(parameters.path("executionProfile")),"DEBUG_FLOW_EXTRACTION_PROFILE_DRIFT");}
    private static String safe(String value) {return value!=null && value.matches("(?:FILE_PARSE|DEBUG_FLOW|FLOW)_[A-Z0-9_]{1,110}")?value:"DEBUG_FLOW_EXTRACTION_FAILED";}
    private static void require(boolean valid,String code) {if(!valid)throw invalid(code);}
    private static IllegalArgumentException invalid(String code) {return new IllegalArgumentException(code);}
}
