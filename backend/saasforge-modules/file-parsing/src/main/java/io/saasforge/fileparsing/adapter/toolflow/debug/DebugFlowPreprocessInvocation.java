package io.saasforge.fileparsing.adapter.toolflow.debug;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.common.json.JsonValues;
import io.saasforge.fileparsing.adapter.capability.ImageFileParseInputAdapter;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionNativeFailure;
import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceContext;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.core.debug.FileParseDebugMedia;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessBudget;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role;
import io.saasforge.fileparsing.port.FileParsePreprocessOperation;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseAtomicPreprocessTool;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort;
import io.saasforge.fileparsing.port.toolflow.FileParsePreprocessToolPort;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.json.JsonMapper;

/** Registered local operations use the real Golden child and native File protocol, without production units. */
public final class DebugFlowPreprocessInvocation implements FileParseFlowToolInvocationPort {
    @FunctionalInterface public interface BindingResolver {
        Binding resolve(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,
                FileParseAtomicPreprocessTool tool,FileParseToolInput input,AsyncJob job);
    }
    public record Binding(Integer pageIndex,int outputOrder,Map<String,Object> operationParameters,FileParseFlowPreprocessBudget budget) {
        public Binding {
            if(pageIndex!=null && (pageIndex<0 || pageIndex>=10000) || outputOrder<0 || outputOrder>=10000)throw invalid("DEBUG_FLOW_PREPROCESS_COORDINATES_INVALID");
            operationParameters=JsonValues.immutableJsonMap(operationParameters,"Debug native preprocessing");Objects.requireNonNull(budget);
            if(budget.maximumOwnerBytes()>FileParseDebugRecords.MAXIMUM_RUN_BYTES)throw invalid("DEBUG_FLOW_PREPROCESS_BUDGET_INVALID");
        }
    }
    private static final int MAXIMUM_BYTES=(int)FileParseDebugRecords.MAXIMUM_OUTPUT_BYTES;
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final BindingResolver bindings;
    private final DebugFlowOwnerAdapter owners;
    private final DebugFlowSourceAccess access;
    private final DebugFlowToolSources sources;
    private final DebugFlowToolReader reader;
    private final DebugFlowFileWriter writer;
    private final FileParsePreprocessRegistry operations;
    private final FileParseResourceAdmission resources;
    private final FileParseResourcePolicy cpu;
    private final FileParseResourceCalls runner;
    public DebugFlowPreprocessInvocation(BindingResolver bindings,DebugFlowOwnerAdapter owners,DebugFlowSourceAccess access,DebugFlowToolSources sources,
            DebugFlowToolReader reader,DebugFlowFileWriter writer,FileParsePreprocessRegistry operations,FileParseResourceAdmission resources,FileParseResourcePolicy cpu,FileParseResourceCalls runner) {
        this.bindings=Objects.requireNonNull(bindings);this.owners=Objects.requireNonNull(owners);this.access=Objects.requireNonNull(access);
        this.sources=Objects.requireNonNull(sources);this.reader=Objects.requireNonNull(reader);this.writer=Objects.requireNonNull(writer);
        this.operations=Objects.requireNonNull(operations);this.resources=Objects.requireNonNull(resources);this.cpu=Objects.requireNonNull(cpu);this.runner=Objects.requireNonNull(runner);
    }
    @Override public Instant deadline(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,FileParseTool selected,
            FileParseToolInput input,AsyncJob job,Instant start,Instant latest) {
        var tool=tool(run,selected,input);var binding=Objects.requireNonNull(bindings.resolve(run,node,tool,input,job));
        if(!tool.operation().code().equals("pdfbox.render") && !binding.operationParameters().containsKey("timeoutSeconds"))return latest;
        var end=start.plusSeconds(integer(binding.operationParameters().getOrDefault("timeoutSeconds",60),1,300));return end.isBefore(latest)?end:latest;
    }
    @Override public Prepared prepare(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,FileParseTool selected,
            FileParseToolInput input,AsyncJob job,Instant deadline) {
        var tool=tool(run,selected,input);var binding=Objects.requireNonNull(bindings.resolve(run,node,tool,input,job));
        var ref=new io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef(node.scope(),run.id()),node.id());
        var selection=owners.prepare(ref,job);
        require(selection.current().debugRun().mode()==FileParseDebugRecords.Mode.PARSE_COMPARE,"DEBUG_FLOW_REPLAY_PREPROCESS_FORBIDDEN");
        var material=access.preparePreclaim(ref,job);
        require(material.current().owner().equals(selection.current().owner()) && material.current().jobId().equals(job.jobId())
                && material.current().jobAttempt()==job.attempts() && !deadline.isAfter(run.deadline()),"DEBUG_FLOW_PREPROCESS_PRECLAIM_DRIFT");
        var reference=map(input.values().get("source"));var source=sources.resolve(material,selection.selected(),reference);
        if(input.values().containsKey("page"))require(Objects.equals(binding.pageIndex(),integer(map(input.values().get("page")).get("pageIndex"),0,9999)),"DEBUG_FLOW_PREPROCESS_PAGE_DRIFT");
        if(tool.descriptor().code().equals("zip.member"))require(integer(input.values().get("memberOrder"),0,9999)==integer(binding.operationParameters().get("memberOrder"),0,9999),"DEBUG_FLOW_PREPROCESS_MEMBER_DRIFT");
        var operation=operations.require(tool.operation());
        var debugCrop=cropGeometry(tool,binding,input,source,reference);
        if(debugCrop!=null)require(operation instanceof io.saasforge.fileparsing.adapter.preprocess.LocalCropPreprocessOperation,"DEBUG_FLOW_CROP_IMPLEMENTATION_INVALID");
        var parameters=reduced(tool,binding);
        var context=FileParseResourceContext.forFlow(run,node,job,"debug-preprocess:"+node.id()+":"+(node.currentAttempt()+1));
        var permit=Objects.requireNonNull(resources.tryAcquire(context,cpu,deadline));
        return new Prepared() {
            boolean executed,closed;volatile boolean fileStarted,fileKnown=true,abandoned;
            @Override public FileParseToolInput input() {return input;}
            @Override public FileParseToolResult execute(FileParseFlowNodeLease lease) {
                require(!executed && !closed && lease.node().run().runId().equals(run.id()) && lease.node().nodeId().equals(node.id())
                        && lease.authority().childJobId().equals(job.jobId()) && lease.authority().childJobAttempt()==job.attempts()
                        && lease.authority().leaseUntil().equals(deadline),"DEBUG_FLOW_PREPROCESS_INVOCATION_ORIGIN_INVALID");
                executed=true;DebugFlowSourceAccess.requirePreflight(owners.requireFlowChild(lease),material);
                FileParsePreprocessToolPort port=received -> {
                    require(received==input,"DEBUG_FLOW_PREPROCESS_INPUT_REBOUND");
                    try {return runner.executeAdmitted(deadline,() -> {
                        var bytes=reader.read(lease,material,selection.selected(),reference,MAXIMUM_BYTES);
                        var nativeInput=new FileParsePreprocessOperation.Input(bytes.bytes(),source.contentType(),binding.pageIndex());
                        var output=debugCrop==null?operation.executeAdmitted(nativeInput,parameters):
                                ((io.saasforge.fileparsing.adapter.preprocess.LocalCropPreprocessOperation)operation).executeDebug(nativeInput,debugCrop,integer(parameters.get("maxOutputBytes"),1,67108864));
                        owners.requireFlowChild(lease);
                        if(output.bytes().length>MAXIMUM_BYTES || output.bytes().length>binding.budget().maximumOwnerBytes())throw invalid("DEBUG_FLOW_PREPROCESS_OUTPUT_BUDGET");
                        var geometry=geometry(source,output,tool);var role=tool.descriptor().code().equals("pdf.inspect")?Role.EVIDENCE:Role.input(output.contentType());
                        var media=media(source,output,geometry,tool,binding);
                        if(media.width()!=null && (long)media.width()*media.height()>binding.budget().maximumOutputPixels())throw invalid("DEBUG_FLOW_PREPROCESS_PIXEL_BUDGET");
                        var attributes=new LinkedHashMap<String,Object>();attributes.put("operation",tool.operation());attributes.put("parameters",parameters);
                        attributes.put("nativeMetadata",output.metadata());attributes.put("outputOrder",binding.outputOrder());attributes.put("budget",binding.budget());
                        fileStarted=true;fileKnown=false;
                        var saved=writer.store(lease,material,source,role,"preprocess",output.bytes(),MAXIMUM_BYTES,geometry,binding.pageIndex(),null,JSON.convertValue(attributes,new tools.jackson.core.type.TypeReference<Map<String,Object>>() {}),media);fileKnown=true;
                        var value=JSON.createObjectNode();
                        if(tool.descriptor().code().equals("pdf.inspect")) {
                            value.set("source",JSON.valueToTree(reference));int count=integer(output.metadata().get("pageCount"),1,10000);value.put("pageCount",count);
                            var pages=value.putArray("pages");for(int page=0;page<count;page++)pages.addObject().put("pageIndex",page);
                        } else {
                            value.putObject("artifact").put("debugTechnicalFileId",saved.id().toString()).put("checksumSha256",saved.digest());
                            if(tool.descriptor().code().equals("pdf.native-text"))value.put("textLength",integer(output.metadata().get("textLength"),0,67108864));
                        }
                        return new FileParseToolResult(value,List.of(saved.id()),List.of(),null);
                    });}
                    catch(FileParseExtractionNativeFailure failure) {fileKnown=failure.failure().kind()!=FileParseToolResult.FailureKind.UNKNOWN;return failed(failure.failure());}
                    catch(io.saasforge.fileparsing.core.stage.FileParseStageExecutionException failure) {
                        if(Set.of("FILE_PARSE_RESOURCE_CALL_TIMEOUT","FILE_PARSE_RESOURCE_CALL_INTERRUPTED").contains(failure.getMessage()))abandoned=true;
                        return failed(new FileParseToolResult.Failure(failure.retryable()?FileParseToolResult.FailureKind.TEMPORARY:FileParseToolResult.FailureKind.HARD,safe(failure.getMessage()),Set.of(),List.of()));
                    } catch(RuntimeException failure) {return failed(new FileParseToolResult.Failure(FileParseToolResult.FailureKind.HARD,safe(failure.getMessage()),Set.of(),List.of()));}
                };
                return tool.execute(input,new FileParseToolExecutionContext.Native(Map.of(FileParsePreprocessToolPort.class,port),() -> owners.requireFlowChild(lease)));
            }
            @Override public void close() {if(!closed) {closed=true;resources.release(permit,!abandoned && (!fileStarted || fileKnown));}}
        };
    }
    private static FileParseAtomicPreprocessTool tool(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseTool selected,FileParseToolInput input) {
        require(run.owner() instanceof FileParseFlowOwner.DebugOwner && selected instanceof FileParseAtomicPreprocessTool && input.artifacts().isEmpty()
                && selected.descriptor().allowedStages().contains(run.owner().toolStage()),"DEBUG_FLOW_PREPROCESS_TOOL_REQUIRED");return (FileParseAtomicPreprocessTool)selected;
    }
    private static io.saasforge.fileparsing.core.debug.FileParseDebugCropGeometry cropGeometry(FileParseAtomicPreprocessTool tool,Binding binding,
            FileParseToolInput input,DebugFlowToolSources.Source source,Map<String,Object> reference) {
        if(!tool.descriptor().code().equals("region.crop"))return null;
        require(source.contentType().startsWith("image/") && Set.of("debugGeometry","maxOutputBytes").containsAll(binding.operationParameters().keySet()),"DEBUG_FLOW_CROP_BINDING_INVALID");
        var geometry=io.saasforge.common.json.JsonContractSupport.readContract(JSON.valueToTree(binding.operationParameters().get("debugGeometry")),
                io.saasforge.fileparsing.core.debug.FileParseDebugCropGeometry.class);
        geometry.requireInput(reference,source.width(),source.height(),map(input.values().get("region")));
        return geometry;
    }
    private static FileParseAffineGeometry geometry(DebugFlowToolSources.Source source,FileParsePreprocessOperation.Output output,FileParseAtomicPreprocessTool tool) {
        if(tool.descriptor().code().equals("zip.member")) {require(output.geometry()==null,"DEBUG_FLOW_PREPROCESS_ARCHIVE_FRAME_DRIFT");return null;}
        return source.geometry()==null || output.geometry()==null?output.geometry():source.geometry().compose(output.geometry());
    }
    private static FileParseDebugMedia media(DebugFlowToolSources.Source source,FileParsePreprocessOperation.Output output,FileParseAffineGeometry geometry,
            FileParseAtomicPreprocessTool tool,Binding binding) {
        if(!output.contentType().startsWith("image/"))return new FileParseDebugMedia(output.contentType(),null,null,null);
        var dimensions=ImageFileParseInputAdapter.inspectDimensions(output.contentType(),output.bytes());FileParseDebugMedia.Frame frame;
        if(tool.descriptor().code().equals("zip.member"))frame=new FileParseDebugMedia.Frame(FileParseDebugMedia.FrameKind.SELF_FILE,null,null);
        else if(tool.descriptor().code().equals("pdf.render"))frame=new FileParseDebugMedia.Frame(FileParseDebugMedia.FrameKind.PDF_PAGE,null,Objects.requireNonNull(binding.pageIndex()));
        else if(source.derived()!=null)frame=source.derived().media().childFrame(source.derived().fileId());
        else frame=new FileParseDebugMedia.Frame(FileParseDebugMedia.FrameKind.SOURCE_ARTIFACT,null,null);
        var media=new FileParseDebugMedia(output.contentType(),dimensions.width(),dimensions.height(),frame);media.requireCompatible(Role.input(output.contentType()),geometry);return media;
    }
    private static Map<String,Object> reduced(FileParseAtomicPreprocessTool tool,Binding binding) {
        var result=new LinkedHashMap<>(binding.operationParameters());var code=tool.descriptor().code();
        if(Set.of("pdf.render","image.normalize","region.crop").contains(code)) {
            result.put("maxOutputBytes",Math.min(MAXIMUM_BYTES,result.containsKey("maxOutputBytes")?integer(result.get("maxOutputBytes"),1,67108864):MAXIMUM_BYTES));
            if(!code.equals("region.crop"))result.put("maxPixels",Math.min(binding.budget().maximumOutputPixels(),result.containsKey("maxPixels")?integer(result.get("maxPixels"),1,100000000):binding.budget().maximumOutputPixels()));
        } else if(code.equals("zip.member")) {
            result.put("maxMemberBytes",Math.min(MAXIMUM_BYTES,result.containsKey("maxMemberBytes")?integer(result.get("maxMemberBytes"),1,67108864):MAXIMUM_BYTES));
            result.put("maxTotalBytes",Math.min(binding.budget().maximumOwnerBytes(),result.containsKey("maxTotalBytes")?integer(result.get("maxTotalBytes"),1,536870912):binding.budget().maximumOwnerBytes()));
        }
        return Map.copyOf(result);
    }
    private static Map<String,Object> map(Object value) {return JSON.convertValue(value,new tools.jackson.core.type.TypeReference<Map<String,Object>>() {});}
    private static int integer(Object value,int minimum,int maximum) {
        if(!(value instanceof Number number))throw invalid("DEBUG_FLOW_PREPROCESS_INTEGER_INVALID");int result=new java.math.BigDecimal(number.toString()).intValueExact();
        require(result>=minimum && result<=maximum,"DEBUG_FLOW_PREPROCESS_INTEGER_INVALID");return result;
    }
    private static FileParseToolResult failed(FileParseToolResult.Failure failure) {return new FileParseToolResult(null,List.of(),List.of(),failure);}
    private static String safe(String value) {return value!=null && value.matches("(?:FILE_PARSE|DEBUG_FLOW|FLOW)_[A-Z0-9_]{1,110}")?value:"DEBUG_FLOW_PREPROCESS_FAILED";}
    private static void require(boolean valid,String code) {if(!valid)throw invalid(code);}
    private static IllegalArgumentException invalid(String code) {return new IllegalArgumentException(code);}
}
