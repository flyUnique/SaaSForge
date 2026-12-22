package io.saasforge.fileparsing.adapter.toolflow.preprocess;

import io.saasforge.common.id.InternalIdStrings;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowDefinitionIndex;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessBudget;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseAtomicPreprocessTool;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowTargetBindingPort;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Actual native metadata preflight. No File bytes, upload, provider, quota or new execution identity is created here. */
public final class FileParseProductionPreprocessBindings implements FileParsePreprocessInvocation.BindingResolver {
    private static final Set<Class<?>> TOOLS=Set.of(PdfInspectTool.class,PdfNativeTextTool.class,PdfRenderTool.class,ImageNormalizeTool.class,RegionCropTool.class,ZipMemberTool.class);
    private final FileParseRequestRepository requests;
    private final FileParseProfileRepository profiles;
    private final FileParseArtifactRepository artifacts;
    private final FileParseFlowPlanResolver plans;
    private final FileParseFlowTargetBindingPort targets;
    private final FileParsingProperties properties;
    private final java.util.function.Supplier<io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowOwners> unitOwners;
    public FileParseProductionPreprocessBindings(FileParseRequestRepository requests,FileParseProfileRepository profiles,FileParseArtifactRepository artifacts,
            FileParseFlowPlanResolver plans,FileParseFlowTargetBindingPort targets,FileParsingProperties properties) {
        this(requests,profiles,artifacts,plans,targets,properties,()->{throw invalid();});
    }
    public FileParseProductionPreprocessBindings(FileParseRequestRepository requests,FileParseProfileRepository profiles,FileParseArtifactRepository artifacts,
            FileParseFlowPlanResolver plans,FileParseFlowTargetBindingPort targets,FileParsingProperties properties,
            java.util.function.Supplier<io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowOwners> unitOwners) {
        this.unitOwners=Objects.requireNonNull(unitOwners);
        this.requests=Objects.requireNonNull(requests);this.profiles=Objects.requireNonNull(profiles);this.artifacts=Objects.requireNonNull(artifacts);
        this.plans=Objects.requireNonNull(plans);this.targets=Objects.requireNonNull(targets);this.properties=Objects.requireNonNull(properties);
    }
    public static boolean supports(FileParseTool tool) {return TOOLS.contains(tool.getClass());}
    @Override public FileParsePreprocessInvocation.Binding resolve(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,
            FileParseAtomicPreprocessTool tool,FileParseToolInput input) {
        require(supports(tool) && !(run.owner() instanceof FileParseFlowOwner.DebugOwner));
        var scope=run.owner().scope();Long requestId=run.owner() instanceof FileParseFlowOwner.StageOwner stage?stage.requestId():((FileParseFlowOwner.UnitOwner)run.owner()).requestId();
        var request=requests.findSnapshotById(scope.tenantId(),scope.sourceAppId(),requestId).orElseThrow(FileParseProductionPreprocessBindings::invalid);
        require(request.requestId().equals(requestId) && request.tenantId().equals(scope.tenantId()) && request.sourceAppId().equals(scope.sourceAppId())
                && request.status()==FileParseRequestStatus.PROCESSING && request.versionNo()==run.ownerGeneration() && request.asyncJobId().equals(run.parentJobId()));
        require(run.definition().kind()==FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE);
        var original=profile(scope.sourceAppId(),request.profileVersionId());var definition=profile(scope.sourceAppId(),run.definition().profileVersionId());
        var plan=plans.resolve(run).plan();require(plan.digest().equals(run.planDigest()) && plan.stageCode()==run.owner().toolStage());
        var selected=FileParseFlowDefinitionIndex.of(plan.definition().body()).get(node.nodePath());
        require(selected instanceof FileParseFlowNodeDefinition.Tool);
        var call=(FileParseFlowNodeDefinition.Tool)selected;
        require(call.tool().code().equals(tool.descriptor().code()) && call.tool().version().equals(tool.descriptor().version()) && digest(call.parameters()).equals(digest(input.parameters())));
        var qualification=new FileParseFlowCompileRequest(plan.definition(),plan.stageCode(),plan.inputSchema(),ExpressionScopeKey.app(scope.sourceAppId()),
                definition.profileCode(),definition.versionNo(),plan.limits(),FileParseFlowCompileRequest.Mode.VALIDATE);
        require(targets.matchesPinned(qualification,plan));
        var pin=plan.targetBindings().get(call.id());
        require(pin!=null && pin.consumerAppId().equals(scope.sourceAppId()) && pin.kind()==io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding.Kind.PREPROCESS
                && pin.targetCode().equals(tool.operation().code()) && pin.targetVersion().equals(tool.operation().version()) && pin.bindingDigest().equals(tool.operation().digest()));
        var sourceReference=JsonContractSupport.strictMapper().valueToTree(input.values().get("source"));
        require(sourceReference.isObject() && sourceReference.size()==2 && sourceReference.path("artifactId").isString() && sourceReference.path("checksumSha256").isString());
        Long sourceId=InternalIdStrings.requirePositive(sourceReference.path("artifactId").asString());
        var source=artifacts.findById(scope.tenantId(),scope.sourceAppId(),requestId,sourceId).orElseThrow(FileParseProductionPreprocessBindings::invalid);
        require(source.artifactId().equals(sourceId) && source.tenantId().equals(scope.tenantId()) && source.sourceAppId().equals(scope.sourceAppId())
                && source.requestId().equals(requestId) && source.checksumSha256().equals(sourceReference.path("checksumSha256").asString()));
        long bytes=Math.min(properties.getMaxInputBytes(),Math.min(original.inputPolicy().maxBytes(),definition.inputPolicy().maxBytes()));
        long pixels=Math.min(properties.getMaxPixelsPerPage(),Math.min(original.inputPolicy().maxPixelsPerPage(),definition.inputPolicy().maxPixelsPerPage()));
        int pages=Math.min(properties.getMaxPages(),Math.min(original.inputPolicy().maxPages(),definition.inputPolicy().maxPages()));
        Map<String,Object> contract;
        var unit=run.owner() instanceof FileParseFlowOwner.UnitOwner?unitOwners.get().verify(run):null;
        if(unit!=null) {
            require(Set.of(io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot.State.RUNNING,
                    io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot.State.WAITING_NODES).contains(unit.state())
                    && unit.plan().artifactIds().contains(source.artifactId()));
            var target=profile(scope.sourceAppId(),unit.plan().profileVersionId());
            bytes=Math.min(bytes,target.inputPolicy().maxBytes());pixels=Math.min(pixels,target.inputPolicy().maxPixelsPerPage());
            pages=Math.min(pages,target.inputPolicy().maxPages());
            contract=io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.nativeParameters(unit.plan().processorParameters());
        } else {
        var stages=definition.stageConfig().stream().filter(stage->!stage.skipped() && stage.stageCode()==run.owner().toolStage()).toList();
        require(stages.size()==1 && io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.isHost(stages.getFirst()));
        contract=io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.nativeParameters(stages.getFirst());
        }
        bytes=maximum(contract,"maximumBytes",bytes);pages=Math.toIntExact(maximum(contract,"maximumPages",pages));
        if(unit!=null)require(unit.plan().artifactIds().size()<=pages);
        Integer page=source.pageIndex();var pageValue=JsonContractSupport.strictMapper().valueToTree(input.values().get("page"));
        if(!pageValue.isNull()) {
            require(pageValue.isObject() && pageValue.size()==1);page=integer(pageValue.path("pageIndex"),0,pages-1);
            require(source.pageIndex()==null || source.pageIndex().equals(page));
        }
        if(tool.descriptor().code().equals("image.normalize") && page==null)page=0;
        var parameters=new LinkedHashMap<>(input.parameters());int order=node.itemOrder()==null?(page==null?0:page):node.itemOrder();
        switch(tool.descriptor().code()) {
            case "pdf.inspect" -> {require(source.contentType().equals("application/pdf"));tighten(parameters,"maxPages",pages);}
            case "pdf.native-text" -> { require(source.contentType().equals("application/pdf"));tighten(parameters,"maxPages",pages); }
            case "pdf.render" -> {
                require(source.contentType().equals("application/pdf") && page!=null);
                tighten(parameters,"maxPages",pages);tighten(parameters,"maxPixels",pixels);tighten(parameters,"maxOutputBytes",Math.min(bytes,67108864));
                tighten(parameters,"dpi",maximum(contract,"localPdfRenderDpi",properties.getPreprocess().getLocalPdfRenderDpi()));
                tighten(parameters,"timeoutSeconds",maximum(contract,"localPdfRenderTimeoutSeconds",properties.getPreprocess().getLocalPdfRenderTimeout().toSeconds()));
            }
            case "image.normalize" -> {
                require(Set.of("image/png","image/jpeg","image/webp").contains(source.contentType()));
                tighten(parameters,"maxWidth",maximum(contract,"maxImageWidth",properties.getPreprocess().getMaxImageWidth()));tighten(parameters,"maxHeight",maximum(contract,"maxImageHeight",properties.getPreprocess().getMaxImageHeight()));
                tighten(parameters,"maxPixels",Math.min(pixels,maximum(contract,"maxImagePixels",properties.getPreprocess().getMaxImagePixels())));
                tighten(parameters,"maxSourcePixels",maximum(contract,"maxImageSourcePixels",properties.getPreprocess().getMaxImageSourcePixels()));tighten(parameters,"maxOutputBytes",Math.min(bytes,67108864));
            }
            case "region.crop" -> {
                require(!input.values().containsKey("region") && source.artifactRole()==io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.PREPROCESS_PAGE
                        && Set.of("image/png","image/jpeg","image/webp").contains(source.contentType()) && !source.safeSummary().containsKey("geometry")
                        && source.pageIndex()!=null && source.pageIndex()>=0 && source.pageIndex()<(unit==null?pages:10000) && source.width()!=null && source.height()!=null
                        && (long)source.width()*source.height()<=Math.min(40000000,maximum(contract,"maxImageSourcePixels",properties.getPreprocess().getMaxImageSourcePixels())));
                var supplied=JsonContractSupport.strictMapper().valueToTree(parameters.remove("rectangle"));
                require(supplied.isObject() && supplied.size()==4 && supplied.path("x").isNumber() && supplied.path("y").isNumber()
                        && supplied.path("width").isNumber() && supplied.path("height").isNumber());
                var rectangle=new io.saasforge.fileparsing.core.region.FileParseNormalizedRectangle(supplied.path("x").doubleValue(),supplied.path("y").doubleValue(),
                        supplied.path("width").doubleValue(),supplied.path("height").doubleValue());
                var bounds=rectangle.toPixels(source.width(),source.height());require(bounds.pixels()<=pixels);
                var code=parameters.remove("regionCode");require(code instanceof String);
                var geometry=new io.saasforge.fileparsing.core.region.FileParseRegionGeometry(source.artifactId(),source.artifactId(),source.pageIndex(),source.width(),source.height(),
                        (String)code,tool.operation().code(),rectangle,bounds);
                parameters.put("geometry",geometry.toSummary());tighten(parameters,"maxOutputBytes",Math.min(bytes,67108864));
            }
            case "zip.member" -> {
                require(source.contentType().equals("application/zip"));order=integer(JsonContractSupport.strictMapper().valueToTree(input.values().get("memberOrder")),0,9999);
                var acceptedPreprocess=original.stageConfig().stream().filter(stage->!stage.skipped() && stage.stageCode()==io.saasforge.fileparsing.core.stage.FileParseStageCode.PREPROCESS).toList();
                require(acceptedPreprocess.size()==1);var acceptedStage=acceptedPreprocess.getFirst();
                var acceptedPolicy=io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.isHost(acceptedStage)?
                        io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.nativeParameters(acceptedStage):acceptedStage.safeParameters();
                var allowed=io.saasforge.fileparsing.adapter.preprocess.FileParseArchivePolicies.allowedTypes(acceptedPolicy.get("allowedArchiveMemberContentTypes"),properties.getPreprocess().getAllowedArchiveMemberContentTypes());
                allowed=io.saasforge.fileparsing.adapter.preprocess.FileParseArchivePolicies.allowedTypes(contract.get("allowedArchiveMemberContentTypes"),allowed);
                allowed=io.saasforge.fileparsing.adapter.preprocess.FileParseArchivePolicies.allowedTypes(parameters.get("allowedContentTypes"),allowed);
                parameters.put("allowedContentTypes",allowed.stream().sorted().toList());
                parameters.put("memberOrder",order);tighten(parameters,"maxMembers",maximum(contract,"maxArchiveMembers",properties.getPreprocess().getMaxArchiveMembers()));
                tighten(parameters,"maxMemberBytes",Math.min(bytes,maximum(contract,"maxArchiveMemberBytes",properties.getPreprocess().getMaxArchiveMemberBytes())));
                tighten(parameters,"maxTotalBytes",Math.min(bytes,maximum(contract,"maxArchiveTotalBytes",properties.getPreprocess().getMaxArchiveTotalBytes())));parameters.put("maxDepth",0);
            }
            default -> throw invalid();
        }
        return new FileParsePreprocessInvocation.Binding(source,page,order,parameters,new FileParseFlowPreprocessBudget(bytes,pixels));
    }
    /** Only non-secret preprocessing policy enters this digest; collection order is canonical across bootstraps. */
    public static String configurationDigest(FileParsingProperties properties) {
        var json=JsonContractSupport.strictMapper();
        var nativePolicy=(tools.jackson.databind.node.ObjectNode)json.valueToTree(properties.getPreprocess());
        nativePolicy.set("allowedArchiveMemberContentTypes",json.valueToTree(properties.getPreprocess().getAllowedArchiveMemberContentTypes().stream().sorted().toList()));
        return digest(Map.of("maxInputBytes",properties.getMaxInputBytes(),"maxPages",properties.getMaxPages(),"maxPixelsPerPage",properties.getMaxPixelsPerPage(),"preprocess",nativePolicy));
    }
    private FileParseProfileVersion profile(Long app,Long id) {
        var profile=profiles.findVersionById(app,id).orElseThrow(FileParseProductionPreprocessBindings::invalid);
        require(app.equals(profile.appId()) && id.equals(profile.profileVersionId()) && (profile.status()==FileParseProfileVersion.Status.PUBLISHED || profile.status()==FileParseProfileVersion.Status.RETIRED));return profile;
    }
    private static void tighten(Map<String,Object> parameters,String name,long maximum) {
        try {io.saasforge.fileparsing.adapter.preprocess.PreprocessParameters.tighten(parameters,name,maximum);}
        catch(IllegalArgumentException invalidPolicy) {throw invalid();}
    }
    private static long maximum(Map<String,Object> contract,String name,long maximum) {
        try {return io.saasforge.fileparsing.adapter.preprocess.PreprocessParameters.ceiling(contract,name,maximum);}
        catch(IllegalArgumentException invalidPolicy) {throw invalid();}
    }
    private static int integer(tools.jackson.databind.JsonNode value,int minimum,int maximum) {
        try {return io.saasforge.fileparsing.adapter.preprocess.PreprocessParameters.index(value,minimum,maximum);}
        catch(IllegalArgumentException invalidPolicy) {throw invalid();}
    }
    private static String digest(Object value) {return CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(value));}
    private static void require(boolean valid) {if(!valid)throw invalid();}
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("FLOW_PRODUCTION_PREPROCESS_BINDING_INVALID");}
}
