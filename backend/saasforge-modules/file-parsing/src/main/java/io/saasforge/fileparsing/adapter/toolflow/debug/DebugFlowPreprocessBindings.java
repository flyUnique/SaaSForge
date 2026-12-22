package io.saasforge.fileparsing.adapter.toolflow.debug;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.preprocess.FileParseArchivePolicies;
import io.saasforge.fileparsing.adapter.preprocess.PreprocessParameters;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.FileParseProductionPreprocessBindings;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.debug.FileParseDebugCropGeometry;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.region.FileParseNormalizedRectangle;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessBudget;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.port.toolflow.FileParseAtomicPreprocessTool;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Native Golden preprocessing uses only qualified current source metadata and reductions of actual server/target policy. */
public final class DebugFlowPreprocessBindings implements DebugFlowPreprocessInvocation.BindingResolver {
    private final DebugFlowInvocationBindings qualified;
    private final DebugFlowToolSources sources;
    private final FileParsingProperties properties;
    public DebugFlowPreprocessBindings(DebugFlowInvocationBindings qualified,DebugFlowToolSources sources,FileParsingProperties properties) {
        this.qualified=Objects.requireNonNull(qualified);this.sources=Objects.requireNonNull(sources);this.properties=Objects.requireNonNull(properties);
    }
    public static boolean supports(FileParseTool tool) {return FileParseProductionPreprocessBindings.supports(tool);}
    @Override public DebugFlowPreprocessInvocation.Binding resolve(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,
            FileParseAtomicPreprocessTool tool,FileParseToolInput input,AsyncJob job) {
        require(supports(tool) && run.owner() instanceof FileParseFlowOwner.DebugOwner);
        var owner=(FileParseFlowOwner.DebugOwner)run.owner();var selected=qualified.prepare(run,node,tool,input,job);
        require(selected.source().current().debugRun().mode()==FileParseDebugRecords.Mode.PARSE_COMPARE);
        var pin=selected.plan().targetBindings().get(selected.call().id());
        require(pin!=null && pin.consumerAppId().equals(owner.scope().sourceAppId()) && pin.kind()==FileParseFlowToolTargetBinding.Kind.PREPROCESS
                && pin.targetCode().equals(tool.operation().code()) && pin.targetVersion().equals(tool.operation().version())
                && pin.targetDefinitionDigest().equals(tool.operation().digest()) && pin.bindingDigest().equals(tool.operation().digest()));
        Map<String,Object> reference=JsonContractSupport.strictMapper().convertValue(input.values().get("source"),new tools.jackson.core.type.TypeReference<Map<String,Object>>(){});
        var source=sources.resolve(selected.source(),selected.selected(),reference);var original=source.original();
        require(owner.scope().tenantId().equals(original.tenantId()) && owner.scope().sourceAppId().equals(original.sourceAppId())
                && selected.selected().plan().sourceRequestId().equals(original.requestId()));
        var policy=selected.selected().plan().target().definition().inputPolicy();var contract=selected.contractParameters();
        long bytes=PreprocessParameters.ceiling(contract,"maximumBytes",Math.min(FileParseDebugRecords.MAXIMUM_OUTPUT_BYTES,Math.min(properties.getMaxInputBytes(),policy.maxBytes())));
        long pixels=Math.min(properties.getMaxPixelsPerPage(),policy.maxPixelsPerPage());
        int pages=Math.toIntExact(PreprocessParameters.ceiling(contract,"maximumPages",Math.min(properties.getMaxPages(),policy.maxPages())));
        require(source.sizeBytes()<=bytes);
        Integer page=source.pageIndex();var declared=JsonContractSupport.strictMapper().valueToTree(input.values().get("page"));
        if(!declared.isNull()) {require(declared.isObject() && declared.size()==1);int value=PreprocessParameters.index(declared.path("pageIndex"),0,pages-1);require(page==null || page==value);page=value;}
        if(Set.of("image.normalize","region.crop").contains(tool.descriptor().code()) && page==null)page=0;
        if(page!=null)require(page>=0 && page<pages);
        int order=node.itemOrder()==null?(page==null?0:page):node.itemOrder();var parameters=new LinkedHashMap<>(input.parameters());
        switch(tool.descriptor().code()) {
            case "pdf.inspect","pdf.native-text" -> {require(source.contentType().equals("application/pdf"));PreprocessParameters.tighten(parameters,"maxPages",pages);}
            case "pdf.render" -> {
                require(source.contentType().equals("application/pdf") && page!=null);PreprocessParameters.tighten(parameters,"maxPages",pages);
                PreprocessParameters.tighten(parameters,"maxPixels",pixels);PreprocessParameters.tighten(parameters,"maxOutputBytes",bytes);
                PreprocessParameters.tighten(parameters,"dpi",PreprocessParameters.ceiling(contract,"localPdfRenderDpi",properties.getPreprocess().getLocalPdfRenderDpi()));
            }
            case "image.normalize" -> {
                require(Set.of("image/png","image/jpeg","image/webp").contains(source.contentType()));
                PreprocessParameters.tighten(parameters,"maxWidth",PreprocessParameters.ceiling(contract,"maxImageWidth",properties.getPreprocess().getMaxImageWidth()));
                PreprocessParameters.tighten(parameters,"maxHeight",PreprocessParameters.ceiling(contract,"maxImageHeight",properties.getPreprocess().getMaxImageHeight()));
                PreprocessParameters.tighten(parameters,"maxPixels",PreprocessParameters.ceiling(contract,"maxImagePixels",Math.min(pixels,properties.getPreprocess().getMaxImagePixels())));
                PreprocessParameters.tighten(parameters,"maxSourcePixels",PreprocessParameters.ceiling(contract,"maxImageSourcePixels",properties.getPreprocess().getMaxImageSourcePixels()));
                PreprocessParameters.tighten(parameters,"maxOutputBytes",bytes);
            }
            case "region.crop" -> {
                require(!input.values().containsKey("region") && Set.of("image/png","image/jpeg","image/webp").contains(source.contentType()) && source.width()!=null && source.height()!=null
                        && (long)source.width()*source.height()<=Math.min(40000000,PreprocessParameters.ceiling(contract,"maxImageSourcePixels",properties.getPreprocess().getMaxImageSourcePixels())));
                var rectangle=JsonContractSupport.readContract(JsonContractSupport.strictMapper().valueToTree(parameters.remove("rectangle")),FileParseNormalizedRectangle.class);
                var code=parameters.remove("regionCode");require(code instanceof String && rectangle.toPixels(source.width(),source.height()).pixels()<=pixels);
                var geometry=new FileParseDebugCropGeometry(source.reference(),null,(String)code,source.width(),source.height(),rectangle);
                parameters.put("debugGeometry",JsonContractSupport.strictMapper().convertValue(geometry,new tools.jackson.core.type.TypeReference<Map<String,Object>>(){}));
                PreprocessParameters.tighten(parameters,"maxOutputBytes",bytes);
            }
            case "zip.member" -> {
                require(source.contentType().equals("application/zip"));order=PreprocessParameters.index(JsonContractSupport.strictMapper().valueToTree(input.values().get("memberOrder")),0,9999);
                var configured=selected.selected().plan().target().definition().stages().stream().filter(stage->!stage.skipped() && stage.stageCode()==FileParseStageCode.PREPROCESS).toList();require(configured.size()==1);
                var stage=configured.getFirst();var accepted=FileParseFlowHosts.isHost(stage)?FileParseFlowHosts.nativeParameters(stage):stage.safeParameters();
                var types=FileParseArchivePolicies.allowedTypes(accepted.get("allowedArchiveMemberContentTypes"),properties.getPreprocess().getAllowedArchiveMemberContentTypes());
                types=FileParseArchivePolicies.allowedTypes(contract.get("allowedArchiveMemberContentTypes"),types);types=FileParseArchivePolicies.allowedTypes(parameters.get("allowedContentTypes"),types);
                parameters.put("allowedContentTypes",types.stream().sorted().toList());parameters.put("memberOrder",order);parameters.put("maxDepth",0);
                PreprocessParameters.tighten(parameters,"maxMembers",PreprocessParameters.ceiling(contract,"maxArchiveMembers",properties.getPreprocess().getMaxArchiveMembers()));
                PreprocessParameters.tighten(parameters,"maxMemberBytes",Math.min(bytes,PreprocessParameters.ceiling(contract,"maxArchiveMemberBytes",properties.getPreprocess().getMaxArchiveMemberBytes())));
                PreprocessParameters.tighten(parameters,"maxTotalBytes",Math.min(bytes,PreprocessParameters.ceiling(contract,"maxArchiveTotalBytes",properties.getPreprocess().getMaxArchiveTotalBytes())));
            }
            default -> throw invalid();
        }
        return new DebugFlowPreprocessInvocation.Binding(page,order,parameters,new FileParseFlowPreprocessBudget(bytes,pixels));
    }
    private static void require(boolean valid) {if(!valid)throw invalid();}
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("DEBUG_FLOW_PREPROCESS_BINDING_INVALID");}
}
