package io.saasforge.fileparsing.adapter.toolflow.debug;

import io.saasforge.ai.port.AiVerifiedMediaIdentity;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.ai.FileParseAiNativeRequests;
import io.saasforge.fileparsing.adapter.preprocess.PreprocessParameters;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseAiNativeTargets;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionArtifacts;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseOcrNativeTargets;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseProductionExtractionBindings;
import io.saasforge.fileparsing.adapter.toolflow.extract.LayoutExtractTool;
import io.saasforge.fileparsing.adapter.toolflow.extract.MultimodalExtractTool;
import io.saasforge.fileparsing.adapter.toolflow.extract.NativeExtractTool;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.toolflow.FileParseAtomicExtractionTool;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/** Metadata-only Golden extraction. Saved RAW and actual provider dispatch remain distinct strategies. */
public final class DebugFlowExtractionBindings implements DebugFlowExtractionInvocation.BindingResolver {
    private final DebugFlowInvocationBindings qualified;
    private final DebugFlowToolSources sources;
    private final DebugFlowRetainedFileProof retained;
    private final FileParsingProperties properties;
    private final Optional<FileParseOcrNativeTargets> ocr;
    private final Optional<FileParseAiNativeTargets> ai;
    private final Optional<FileParseAiNativeRequests> requests;
    public DebugFlowExtractionBindings(DebugFlowInvocationBindings qualified,DebugFlowToolSources sources,DebugFlowRetainedFileProof retained,FileParsingProperties properties,
            Optional<FileParseOcrNativeTargets> ocr,Optional<FileParseAiNativeTargets> ai,Optional<FileParseAiNativeRequests> requests) {
        this.retained=Objects.requireNonNull(retained);this.qualified=Objects.requireNonNull(qualified);this.sources=Objects.requireNonNull(sources);this.properties=Objects.requireNonNull(properties);
        this.ocr=Objects.requireNonNull(ocr);this.ai=Objects.requireNonNull(ai);this.requests=Objects.requireNonNull(requests);
    }
    public static boolean supports(FileParseTool tool,boolean ocr,boolean ai) {return FileParseProductionExtractionBindings.supports(tool,ocr,ai);}
    @Override public DebugFlowExtractionInvocation.Binding resolve(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,
            FileParseAtomicExtractionTool tool,FileParseToolInput input,AsyncJob job) {
        require(run.owner() instanceof FileParseFlowOwner.DebugOwner && supports(tool,ocr.isPresent(),ai.isPresent() && requests.isPresent()));
        var context=qualified.prepare(run,node,tool,input,job);var owner=(FileParseFlowOwner.DebugOwner)run.owner();
        var page=JsonContractSupport.strictMapper().valueToTree(input.values().get("page"));require(page.isObject());
        require(tool.extractionKind()!=FileParseAtomicExtractionTool.Kind.NATIVE || !input.values().containsKey("source"));
        var executionSource=input.values().containsKey("source")?JsonContractSupport.strictMapper().valueToTree(input.values().get("source")):page.path("source");
        var source=executionSource.equals(page.path("source"))?sources.resolve(context.source(),context.selected(),map(executionSource))
                :DebugFlowDerivedSources.require(run,page,map(executionSource),reference->sources.resolve(context.source(),context.selected(),reference),retained);
        var original=source.original();
        require(owner.scope().tenantId().equals(original.tenantId()) && owner.scope().sourceAppId().equals(original.sourceAppId())
                && context.selected().plan().sourceRequestId().equals(original.requestId()));
        var policy=context.selected().plan().target().definition().inputPolicy();
        long bytes=PreprocessParameters.ceiling(context.contractParameters(),"maximumBytes",Math.min(FileParseDebugRecords.MAXIMUM_OUTPUT_BYTES,Math.min(properties.getMaxInputBytes(),policy.maxBytes())));
        require(source.sizeBytes()<=bytes);
        if(source.width()!=null && source.height()!=null)require((long)source.width()*source.height()<=Math.min(properties.getMaxPixelsPerPage(),policy.maxPixelsPerPage()));
        var pin=context.plan().targetBindings().get(context.call().id());require(pin!=null && pin.consumerAppId().equals(owner.scope().sourceAppId()));
        DebugFlowExtractionInvocation.Strategy strategy;
        if(tool.getClass()==NativeExtractTool.class) {
            var writer=FileParseExtractionArtifacts.outputIdentity();
            require(pin.kind()==FileParseFlowToolTargetBinding.Kind.PREPROCESS && pin.targetCode().equals(writer.code()) && pin.targetVersion().equals(writer.version())
                    && pin.targetDefinitionDigest().equals(writer.digest()) && pin.bindingDigest().equals(writer.digest()));
            var text=map(page.path("nativeText"));var resolved=sources.resolve(context.source(),context.selected(),text);
            require(resolved.derived()==null?Set.of(FileParseArtifactRole.NATIVE_TEXT,FileParseArtifactRole.INPUT,FileParseArtifactRole.ARCHIVE_MEMBER).contains(resolved.original().artifactRole())
                    :resolved.derived().role().nativeContent());
            strategy=new DebugFlowExtractionInvocation.Native(text);
        } else {
            JsonNode rules=tool.getClass()==LayoutExtractTool.class?JsonContractSupport.strictMapper().valueToTree(context.call().parameters().get("layoutRules")):null;
            require(rules==null || rules.isObject());
            if(context.source().current().debugRun().mode()==FileParseDebugRecords.Mode.RULE_REPLAY) {
                var root=context.selected().root();require(root!=null && source.derived()==null);
                var role=tool.getClass()==MultimodalExtractTool.class?FileParseArtifactRole.AI_RAW:FileParseArtifactRole.OCR_RAW;
                var saved=root.replayInputs().stream().filter(value->value.role()==role && io.saasforge.fileparsing.core.debug.FileParseDebugReplayInputs.coversSinglePage(root,value,original.artifactId())).toList();
                require(saved.size()==1);var id=saved.getFirst().artifactId();
                var raw=context.source().source().artifacts().stream().filter(value->value.artifactId().equals(id)).findFirst().orElseThrow(DebugFlowExtractionBindings::invalid);
                strategy=new DebugFlowExtractionInvocation.Saved(tool.extractionKind(),Map.of("artifactId",id.toString(),"checksumSha256",raw.checksumSha256()),
                        profile(context.call().parameters().get("executionProfile")),rules,context.selected().plan().target().definition().outputSchema());
            } else {
                var reused=retained.selectRaw(context,run,node,input,source,tool.extractionKind());
                if(reused.isPresent()) {
                    var raw=reused.orElseThrow();
                    strategy=new DebugFlowExtractionInvocation.Retained(new DebugFlowExtractionInvocation.Saved(tool.extractionKind(),
                            Map.of("debugTechnicalFileId",raw.id().toString(),"checksumSha256",raw.digest()),profile(context.call().parameters().get("executionProfile")),
                            rules,context.selected().plan().target().definition().outputSchema()),pin);
                } else if(tool.getClass()==MultimodalExtractTool.class) {
                var sourceOfPolicy=ai.orElseThrow(DebugFlowExtractionBindings::invalid);var resolved=sourceOfPolicy.resolve(owner.scope().sourceAppId(),context.call().parameters(),tool);
                require(pin.kind()==FileParseFlowToolTargetBinding.Kind.AI && pin.targetCode().equals(resolved.target().profile().code()) && pin.targetVersion().equals(resolved.target().profileVersion())
                        && pin.targetDefinitionDigest().equals(resolved.definitionDigest()) && pin.bindingDigest().equals(resolved.target().bindingDigest()) && pin.implementation().equals(resolved.implementation()));
                var media=new AiVerifiedMediaIdentity(original.sourceAppId(),original.tenantId(),source.derived()==null?original.artifactId():source.derived().fileId(),
                        source.digest(),source.contentType(),source.width(),source.height());
                strategy=new DebugFlowExtractionInvocation.Multimodal(requests.orElseThrow(DebugFlowExtractionBindings::invalid).prepare(resolved,media,source.sizeBytes(),page,
                        context.selected().plan().target().definition().outputSchema(),null,()->require(sourceOfPolicy.resolve(owner.scope().sourceAppId(),context.call().parameters(),tool).equals(resolved))));
            } else {
                var resolved = ocr.orElseThrow(DebugFlowExtractionBindings::invalid)
                        .resolvePinned(owner.scope().sourceAppId(), context.call().parameters(), tool, pin);
                require(Set.of("image/jpeg","image/png","image/webp").contains(source.contentType()));
                strategy=new DebugFlowExtractionInvocation.Ocr(resolved.target(),resolved.resource(),rules);
            }
            }
        }
        return new DebugFlowExtractionInvocation.Binding(page,strategy,Duration.ofSeconds(Math.min(300,properties.getRequestTimeout().toSeconds())),executionSource);
    }
    private static Map<String,Object> map(JsonNode value) {require(value.isObject());return JsonContractSupport.strictMapper().convertValue(value,new tools.jackson.core.type.TypeReference<Map<String,Object>>(){});}
    private static Map<String,String> profile(Object value) {return JsonContractSupport.strictMapper().convertValue(value,new tools.jackson.core.type.TypeReference<Map<String,String>>(){});}
    private static void require(boolean valid) {if(!valid)throw invalid();}
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("DEBUG_FLOW_EXTRACTION_BINDING_INVALID");}
}
