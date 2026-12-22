package io.saasforge.fileparsing.adapter.tooldebug;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.model.ExpectedResultType;
import io.saasforge.expression.model.ExpressionDefinition;
import io.saasforge.expression.model.ExpressionPlanIdentity;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.expression.model.PublishedExpressionPlan;
import io.saasforge.fileparsing.adapter.capability.FileParseNativeContent;
import io.saasforge.fileparsing.adapter.preprocess.LocalCropPreprocessOperation;
import io.saasforge.fileparsing.adapter.preprocess.PdfBoxNativeTextPreprocessOperation;
import io.saasforge.fileparsing.adapter.preprocess.PdfBoxPreprocessOperation;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceContext;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugJson;
import io.saasforge.fileparsing.core.layout.FileParseSavedOcrProjection;
import io.saasforge.fileparsing.core.region.FileParseNormalizedRectangle;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Artifact;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.FileInput;
import io.saasforge.fileparsing.port.FileParsePreprocessOperation;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugContext;
import io.saasforge.fileparsing.port.toolflow.FileParseAtomicPreprocessTool;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import javax.imageio.ImageIO;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

final class ToolDebugLocalOperations {
    private ToolDebugLocalOperations() { }
    static <T> T admitted(BuiltinToolDebugOperations.Dependencies ports,ToolDebugContext context,Supplier<T> work) {
        context.requireCurrent(); var resource=FileParseResourceContext.forToolDebug(context,"cpu:"+context.run().id()+":"+context.job().attempts());
        var permit=ports.resources().tryAcquire(resource,ports.cpu(),context.run().deadline()); boolean completed=false;
        try { var value=ports.calls().executeAdmitted(context.run().deadline(),work); completed=true; return value; }
        catch(io.saasforge.fileparsing.core.stage.FileParseStageExecutionException failure) {
            completed=!Set.of("FILE_PARSE_RESOURCE_CALL_TIMEOUT","FILE_PARSE_RESOURCE_CALL_INTERRUPTED").contains(failure.getMessage()); throw failure;
        } catch(RuntimeException failure) { completed=true; throw failure; }
        finally { ports.resources().release(permit,completed); }
    }
    static JsonNode execute(BuiltinToolDebugOperations.Dependencies ports,FileParseTool original,ToolDebugContext context,JsonNode input,JsonNode parameters,JsonNode execution) {
        String code=original.descriptor().code();var json=ports.json();context.requireCurrent();
        var limits=ToolDebugLimits.read(ports,code,input,parameters,execution);
        if(code.equals("expression.eval"))return expression(ports,original,context,input,execution);
        if(code.startsWith("candidate.") || code.startsWith("builtin."))return candidate(ports,original,context,input,parameters);
        var file=context.inputFile().orElseThrow(() -> invalid("TOOL_DEBUG_INPUT_FILE_REQUIRED"));
        if(file.sizeBytes()>limits.path("maximumInputBytes").longValue())throw invalid("TOOL_DEBUG_INPUT_LIMIT");
        var bytes=context.readFile(file);
        if(original instanceof FileParseAtomicPreprocessTool preprocess) {
            Integer requestedPage=page(input);
            Integer effectivePage=(code.equals("pdf.render") || code.equals("pdf.native-text")) && requestedPage==null ? Integer.valueOf(0) : requestedPage;
            var values=new java.util.LinkedHashMap<String,Object>();values.put("source",reference(file));
            if(code.equals("pdf.render") || code.equals("pdf.native-text"))values.put("page",Map.of("pageIndex",effectivePage));
            if(code.equals("zip.member"))values.put("memberOrder",input.path("memberOrder").intValue());
            return invokePreprocess(ports,original,context,values,map(parameters),() -> {
                var operation=ports.preprocess().require(preprocess.operation());var configured=map(limits.path("effectiveParameters"));
                for(String key:List.of("maxPixels","maxSourcePixels"))if(configured.get(key) instanceof Number number && number.longValue()>40000000)throw invalid("TOOL_DEBUG_PIXEL_LIMIT");
                if(code.equals("zip.member"))configured.put("memberOrder",input.path("memberOrder").intValue());
                var source=new FileParsePreprocessOperation.Input(bytes,file.contentType(),effectivePage);FileParsePreprocessOperation.Output output;
                if(code.equals("region.crop")) {
                    var rectangle=parameters.path("rectangle");if(!rectangle.isObject())throw invalid("TOOL_DEBUG_RECTANGLE_REQUIRED");
                    var actual=dimensions(bytes,file.contentType(),ports.properties().getPreprocess().getMaxImageSourcePixels());
                    if(!(operation instanceof LocalCropPreprocessOperation crop))throw invalid("TOOL_DEBUG_CROP_IMPLEMENTATION_INVALID");
                    output=crop.executeStandalone(source,new FileParseNormalizedRectangle(rectangle.path("x").doubleValue(),rectangle.path("y").doubleValue(),rectangle.path("width").doubleValue(),rectangle.path("height").doubleValue()),actual[0],actual[1],
                            ((Number)configured.get("maxOutputBytes")).longValue(),limits.path("maximumPixels").longValue());
                } else {
                    if(code.equals("image.normalize"))dimensions(bytes,file.contentType(),((Number)configured.get("maxSourcePixels")).longValue());
                    output=operation.executeAdmitted(source,configured);
                }
                if(output.bytes().length>limits.path("maximumArtifactBytes").longValue())throw invalid("TOOL_DEBUG_ARTIFACT_LIMIT");
                context.requireCurrent();var artifact=context.store(code.equals("pdf.native-text")?"NATIVE_TEXT":code.equals("pdf.inspect")?"INSPECTION":"PREPARED",output.contentType(),output.bytes());
                var result=json.createObjectNode();
                if(code.equals("pdf.inspect")) {
                    int count=((Number)output.metadata().get("pageCount")).intValue();result.set("source",reference(file));result.put("pageCount",count);var pages=result.putArray("pages");
                    for(int n=0;n<count;n++)pages.addObject().put("pageIndex",n);
                } else {
                    result.set("artifact",reference(artifact));
                    if(code.equals("pdf.native-text"))result.put("textLength",FileParseNativeContent.text(output.bytes()).length());
                }
                return result;
            });
        }
        if(code.equals("document.inspect-page")) {
            var page=pageDescriptor(context,file,input);
            if(file.contentType().equals("application/pdf")) {
                var prepared=prepare(ports,context,file,bytes,input,true,limits);page.set("nativeText",reference(prepared.file()));
                page.put("nativeTextLength",FileParseNativeContent.text(prepared.bytes()).trim().length());
            } else if(FileParseNativeContent.CONTENT_TYPES.contains(file.contentType())) {
                page.set("nativeText",reference(file));page.put("nativeTextLength",FileParseNativeContent.text(bytes).length());
            } else {dimensions(bytes,file.contentType(),Math.min(limits.path("maximumPixels").longValue(),limits.path("maximumSourcePixels").longValue()));page.put("nativeTextLength",0);}
            return invokePure(ports,context,original,Map.of("page",page),Map.of());
        }
        if(code.equals("document.native-extract")) {
            var prepared=prepare(ports,context,file,bytes,input,true,limits);var page=pageDescriptor(context,file,input);
            page.set("sourceAnchor",reference(file));page.set("source",reference(prepared.file()));page.set("nativeText",reference(prepared.file()));
            page.put("nativeTextLength",FileParseNativeContent.text(prepared.bytes()).length());
            return invokeExtraction(ports,original,context,Map.of("page",page),map(parameters),() -> {
                var raw=context.store("NATIVE_RAW",prepared.file().contentType(),prepared.bytes());
                var source=new FileParseSavedOcrProjection.ToolDebugSource(context.run().sessionId(),context.run().id(),reference(prepared.file()),reference(raw),page.path("pageIndex").intValue(),null,null);
                var projected=new io.saasforge.fileparsing.adapter.toolflow.extract.FileParseAtomicPageProjection(json).toolDebugNative(prepared.file().contentType(),prepared.bytes(),source);
                return extractionResult(context,page,reference(raw),projected.candidate(),projected.digest(),json.valueToTree(projected.fieldEvidence()));
            });
        }
        throw invalid("TOOL_DEBUG_OPERATION_UNAVAILABLE");
    }
    static JsonNode executeExternal(BuiltinToolDebugOperations.Dependencies ports,FileParseTool tool,ToolDebugContext context,JsonNode input,JsonNode parameters,JsonNode execution) {
        var source=context.inputFile().orElseThrow(()->invalid("TOOL_DEBUG_INPUT_FILE_REQUIRED"));var page=pageDescriptor(context,source,input);
        var params=map(parameters);var profile=map(execution.path("executionProfile"));
        if(params.containsKey("executionProfile") && !params.get("executionProfile").equals(profile))throw invalid("TOOL_DEBUG_NATIVE_TARGET_CHANGED");
        params.put("executionProfile",profile);
        return invokeExtraction(ports,tool,context,Map.of("page",page),params,()->{
            var nativeResult=ToolDebugNativeOperations.execute(ports,tool.descriptor().code(),context,input,parameters,execution);
            var outputPage=page.deepCopy();((ObjectNode)outputPage).set("sourceAnchor",reference(source));((ObjectNode)outputPage).set("source",nativeResult.path("source"));
            return extractionResult(context,outputPage,nativeResult.path("raw"),nativeResult.path("candidate"),nativeResult.path("projectionDigest").asString(),nativeResult.path("fieldEvidence"));
        });
    }
    private static JsonNode extractionResult(ToolDebugContext context,JsonNode page,JsonNode raw,JsonNode candidate,String projectionDigest,JsonNode evidence) {
        var json=JsonContractSupport.strictMapper();var extracted=context.store("EXTRACTED_JSON","application/json",ToolDebugJson.canonicalBytes(candidate,262144));
        var result=json.createObjectNode();result.set("page",page);result.set("candidate",candidate);result.set("raw",raw);result.set("extracted",reference(extracted));
        result.put("projectionDigest",projectionDigest);result.set("fieldEvidence",evidence);return result;
    }
    private static JsonNode invokeExtraction(BuiltinToolDebugOperations.Dependencies ports,FileParseTool tool,ToolDebugContext context,Map<String,Object> values,Map<String,Object> parameters,Supplier<JsonNode> work) {
        var json=JsonContractSupport.strictMapper();var descriptor=tool.descriptor();
        new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema(descriptor.inputSchema()).validateValue(json.valueToTree(values));
        new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema(descriptor.parameterSchema()).validateValue(json.valueToTree(parameters));
        var input=new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput(values,parameters,List.of());
        io.saasforge.fileparsing.port.toolflow.FileParseExtractionToolPort port=received->{
            if(received!=input)throw new SecurityException("TOOL_DEBUG_PREPARED_INPUT_REQUIRED");
            return io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.success(work.get());
        };
        var result=toolCall(ports,context,tool,()->tool.execute(input,new io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext.Native(
                Map.of(io.saasforge.fileparsing.port.toolflow.FileParseExtractionToolPort.class,port),context::requireCurrent)));
        if(result.failure()!=null)throw new io.saasforge.fileparsing.port.tooldebug.ToolDebugToolFailure(result.failure());
        new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema(descriptor.outputSchema()).validateValue(result.value());return result.value();
    }
    private static JsonNode invokePreprocess(BuiltinToolDebugOperations.Dependencies ports,FileParseTool tool,ToolDebugContext context,Map<String,Object> values,Map<String,Object> parameters,Supplier<JsonNode> work) {
        var json=JsonContractSupport.strictMapper();var descriptor=tool.descriptor();
        new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema(descriptor.inputSchema()).validateValue(json.valueToTree(values));
        new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema(descriptor.parameterSchema()).validateValue(json.valueToTree(parameters));
        var input=new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput(values,parameters,List.of());
        io.saasforge.fileparsing.port.toolflow.FileParsePreprocessToolPort port=received->{
            if(received!=input)throw new SecurityException("TOOL_DEBUG_PREPARED_INPUT_REQUIRED");
            return io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.success(work.get());
        };
        var result=toolCall(ports,context,tool,()->tool.execute(input,new io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext.Native(
                Map.of(io.saasforge.fileparsing.port.toolflow.FileParsePreprocessToolPort.class,port),context::requireCurrent)));
        if(result.failure()!=null)throw new io.saasforge.fileparsing.port.tooldebug.ToolDebugToolFailure(result.failure());
        new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema(descriptor.outputSchema()).validateValue(result.value());return result.value();
    }
    record Prepared(FileInput file,byte[] bytes,JsonNode preparation) { }
    static Prepared prepare(BuiltinToolDebugOperations.Dependencies ports,ToolDebugContext context,FileInput file,byte[] bytes,JsonNode input,boolean text,JsonNode limits) {
        if(file.sizeBytes()>limits.path("maximumInputBytes").longValue() || bytes.length>limits.path("maximumInputBytes").longValue())throw invalid("TOOL_DEBUG_INPUT_LIMIT");
        if(!file.contentType().equals("application/pdf")) {
            if(text && !FileParseNativeContent.CONTENT_TYPES.contains(file.contentType()))throw invalid("TOOL_DEBUG_NATIVE_CONTENT_REQUIRED");
            if(!text && !Set.of("image/jpeg","image/png","image/webp").contains(file.contentType()))throw invalid("TOOL_DEBUG_IMAGE_REQUIRED");
            return new Prepared(file,bytes,ports.json().createObjectNode());
        }
        var identity=text?PdfBoxNativeTextPreprocessOperation.descriptor():PdfBoxPreprocessOperation.descriptor(false);
        var parameters=map(limits.path(text?"pdfTextParameters":"pdfRenderParameters"));
        var operation=ports.preprocess().require(identity);var source=new FileParsePreprocessOperation.Input(bytes,file.contentType(),page(input)==null?0:page(input));
        FileParsePreprocessOperation.Output output;
        if(!text && ports.calls()!=null) {
            var deadline=ports.policy().clock().instant().plusMillis(limits.path("pdfPreparationTimeoutMillis").longValue());if(deadline.isAfter(context.run().deadline()))deadline=context.run().deadline();
            output=ports.calls().executeAdmitted(deadline,()->operation.executeAdmitted(source,parameters));
        } else output=operation.executeAdmitted(source,parameters);
        if(output.bytes().length>limits.path("maximumArtifactBytes").longValue())throw invalid("TOOL_DEBUG_ARTIFACT_LIMIT");
        context.requireCurrent();var saved=context.store(text?"NATIVE_TEXT":"PREPARED",output.contentType(),output.bytes());
        var preparation=ports.json().createObjectNode().put("operationCode",identity.code()).put("operationVersion",identity.version()).put("operationDigest",identity.digest());
        preparation.set("source",reference(file));preparation.set("prepared",reference(saved));preparation.set("metadata",ports.json().valueToTree(output.metadata()));
        if(output.geometry()!=null)preparation.set("geometry",ports.json().valueToTree(output.geometry()));
        return new Prepared(saved.input(),output.bytes(),preparation);
    }
    private static JsonNode candidate(BuiltinToolDebugOperations.Dependencies ports,FileParseTool tool,ToolDebugContext context,JsonNode input,JsonNode parameters) {
        var json=ports.json();String code=tool.descriptor().code();var source=context.inputFile().orElseThrow(()->invalid("TOOL_DEBUG_TEST_INPUT_REQUIRED"));
        if(!source.contentType().equals("application/json") || !source.digest().equals(io.saasforge.common.crypto.Sha256Digests.bytes(ToolDebugJson.canonicalBytes(input,262144))))
            throw invalid("TOOL_DEBUG_TEST_INPUT_DRIFT");
        boolean collection=code.equals("builtin.aggregate") || code.equals("candidate.collect-pages");
        var values=collection?input.path("candidates"):json.createArrayNode().add(input.path("candidate"));
        if(!values.isArray() || values.isEmpty())throw invalid("TOOL_DEBUG_CANDIDATES_REQUIRED");
        var frame=json.createObjectNode();var provenance=frame.putObject("source");
        provenance.put("toolDebugSessionId",context.run().sessionId().toString()).put("toolDebugRunId",context.run().id().toString());
        provenance.put("targetDigest",targetDigest(context,json));var roots=provenance.putArray("rootCodes");
        provenance.putArray("artifacts").add(reference(source));var candidates=frame.putArray("candidates");
        var evidence=json.createObjectNode();evidence.set("source",reference(source));var slots=evidence.putArray("inputSlots");
        int index=0;for(var value:values) {
            rejectReferences(value);String root="tool-debug-input:"+String.format(java.util.Locale.ROOT,"%05d",index);
            roots.add(root);var candidate=candidates.addObject().put("rootCode",root);
            candidate.putArray("sourceRefs").add("tool-debug-artifact:"+source.artifactId());candidate.set("value",value.deepCopy());
            slots.addObject().put("rootCode",root).put("sourcePointer",collection?"/candidates/"+index:"/candidate");index++;
        }
        frame.putArray("retainedProblems");frame.putArray("problemSources");frame.putArray("transformations");frame.putArray("executions");
        context.store("EVIDENCE","application/json",ToolDebugJson.canonicalBytes(evidence,262144));
        if(code.equals("candidate.collect-pages")) {
            var manifest=json.createObjectNode().put("inputKind","TOOL_DEBUG_TEST_INPUT");manifest.set("source",reference(source));
            manifest.putObject("target").put("toolDebugSessionId",context.run().sessionId().toString()).put("toolDebugRunId",context.run().id().toString())
                    .put("rootCode","tool-debug-input").put("targetDigest",targetDigest(context,json));
            var rows=manifest.putArray("testInputs");for(int n=0;n<values.size();n++) {
                var row=rows.addObject().put("itemKey","tool-debug-page:"+String.format(java.util.Locale.ROOT,"%05d",n)).put("order",n).put("sourcePointer","/candidates/"+n);
                row.set("candidate",values.get(n).deepCopy());
            }
            manifest.put("collectionDigest",io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(manifest));
            return invokePure(ports,context,tool,Map.of("pages",manifest),map(parameters));
        }
        return invokePure(ports,context,tool,Map.of("projection",frame),map(parameters));
    }
    static String targetDigest(ToolDebugContext context,tools.jackson.databind.ObjectMapper json) {
        var run=context.run();var material=json.createObjectNode().put("contract","tool-debug-target/v1")
                .put("sourceAppId",run.scope().sourceAppId().toString()).put("tenantId",run.scope().tenantId().toString())
                .put("requester",run.scope().requestedBy().toString()).put("sessionId",run.sessionId().toString())
                .put("runId",run.id().toString()).put("toolCode",run.toolCode()).put("toolVersion",run.toolVersion())
                .put("implementationDigest",run.implementationDigest()).put("commandDigest",run.commandDigest());
        return ToolDebugJson.sha256Hex(material,262144);
    }
    static JsonNode invokePure(BuiltinToolDebugOperations.Dependencies ports,ToolDebugContext context,FileParseTool tool,Map<String,Object> values,Map<String,Object> parameters) {
        var json=JsonContractSupport.strictMapper();var descriptor=tool.descriptor();
        new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema(descriptor.inputSchema()).validateValue(json.valueToTree(values));
        new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema(descriptor.parameterSchema()).validateValue(json.valueToTree(parameters));
        var input=new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput(values,parameters,List.of());
        var result=toolCall(ports,context,tool,()->tool.execute(input,new io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext.Pure()));
        if(result.failure()!=null)throw new io.saasforge.fileparsing.port.tooldebug.ToolDebugToolFailure(result.failure());
        new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema(descriptor.outputSchema()).validateValue(result.value());return result.value();
    }
    private static <T> T toolCall(BuiltinToolDebugOperations.Dependencies ports,ToolDebugContext context,FileParseTool tool,Supplier<T> work) {
        context.requireCurrent();
        if(ports.calls()==null)throw invalid("TOOL_DEBUG_RESOURCE_RUNTIME_UNAVAILABLE");
        var deadline=ports.policy().clock().instant().plusSeconds(tool.descriptor().resourceLimits().timeoutSeconds());
        if(deadline.isAfter(context.run().deadline()))deadline=context.run().deadline();
        var value=ports.calls().executeAdmitted(deadline,work);context.requireCurrent();return value;
    }
    static PublishedExpressionPlan compileExpression(BuiltinToolDebugOperations.Dependencies ports,SecurityContextHolder scope,JsonNode execution,boolean validation) {
        var json=ports.json();if(!execution.isObject())throw invalid("TOOL_DEBUG_EXPRESSION_REQUIRED");
        var definition=json.treeToValue(execution.path("definition"),ExpressionDefinition.class);var type=ExpectedResultType.valueOf(execution.path("resultType").asString());
        if(definition.source()==null || definition.source().isBlank() || definition.source().length()>4096 || definition.source().getBytes(java.nio.charset.StandardCharsets.UTF_8).length>4096)throw invalid("TOOL_DEBUG_EXPRESSION_SOURCE_INVALID");
        io.saasforge.fileparsing.core.tooldebug.ToolDebugSchema.requireLocal(execution.path("inputSchema"));
        var identity=new ExpressionPlanIdentity(ExpressionScopeKey.tenant(scope.appId(),scope.tenantId()),"file-parse-tool-debug",scope.resourceId(),1,"expression.eval","result");
        try {
            return new io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowExpressionAdapter(ports.compiler(),ports.evaluator(),ports.expressionProviders())
                    .compileBoundInput(definition,type,new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema(execution.path("inputSchema")),identity,validation);
        } catch (io.saasforge.expression.error.ExpressionException failure) {
            if (validation && switch (failure.code()) {
                case EXPRESSION_SYNTAX_INVALID, EXPRESSION_OPERATOR_UNSUPPORTED, EXPRESSION_REFERENCE_INVALID,
                        EXPRESSION_FUNCTION_FORBIDDEN, EXPRESSION_TYPE_MISMATCH -> true;
                default -> false;
            }) throw invalid("TOOL_DEBUG_EXPRESSION_DEFINITION_INVALID");
            throw failure;
        }
    }
    record SecurityContextHolder(Long appId,Long tenantId,String resourceId) { }
    private static JsonNode expression(BuiltinToolDebugOperations.Dependencies ports,FileParseTool tool,ToolDebugContext context,JsonNode input,JsonNode execution) {
        var submitted=(ObjectNode)execution.deepCopy();submitted.remove("_frozen");submitted.remove("_frozenLimits");String resourceId=ToolDebugJson.sha256Hex(submitted,262144);
        var scope=new SecurityContextHolder(context.run().scope().sourceAppId(),context.run().scope().tenantId(),resourceId);
        var plan=compileExpression(ports,scope,execution,false);
        if(!ToolDebugJson.sha256Hex(ports.json().valueToTree(plan),262144).equals(ToolDebugJson.sha256Hex(execution.path("_frozen").path("expression"),262144)))throw invalid("TOOL_DEBUG_EXPRESSION_TARGET_CHANGED");
        var identity=new ExpressionPlanIdentity(ExpressionScopeKey.tenant(scope.appId(),scope.tenantId()),"file-parse-tool-debug",scope.resourceId(),1,"expression.eval","result");
        context.requireCurrent();io.saasforge.expression.model.ExpressionEvaluationResult evaluated;
        try {evaluated=new io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowExpressionAdapter(ports.compiler(),ports.evaluator(),ports.expressionProviders())
                .evaluateBoundInput(plan,new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema(execution.path("inputSchema")),identity,map(input));}
        catch(IllegalArgumentException invalid){throw invalid("TOOL_DEBUG_EXPRESSION_INPUT_INVALID");}
        context.store("EVIDENCE","application/json",ToolDebugJson.canonicalBytes(ports.json().valueToTree(evaluated.receipt()),262144));
        return invokePure(ports,context,tool,Map.of("value",evaluated.value()),Map.of());
    }
    static ObjectNode pageDescriptor(ToolDebugContext context,FileInput source,JsonNode input) {
        var json=JsonContractSupport.strictMapper();int page=page(input)==null?0:page(input);
        var value=json.createObjectNode().put("itemKey","tool-debug-page:00000").put("order",0).put("pageIndex",page);value.set("source",reference(source));
        value.putObject("target").put("toolDebugSessionId",context.run().sessionId().toString()).put("toolDebugRunId",context.run().id().toString())
                .put("rootCode","tool-debug-input").put("targetDigest",targetDigest(context,json));return value;
    }
    static ObjectNode reference(FileInput file) {return JsonContractSupport.strictMapper().createObjectNode().put("toolDebugArtifactId",file.artifactId().toString()).put("checksumSha256",file.digest());}
    static ObjectNode reference(Artifact file) {return reference(file.input());}
    static Integer page(JsonNode input) {return input.has("pageIndex")?input.path("pageIndex").intValue():null;}
    static int[] dimensions(byte[] bytes) {
        return dimensions(bytes,null);
    }
    static int[] dimensions(byte[] bytes,String expectedType) {
        return dimensions(bytes,expectedType,40000000);
    }
    static int[] dimensions(byte[] bytes,String expectedType,long maximumPixels) {
        try(var stream=ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if(stream==null)throw invalid("TOOL_DEBUG_IMAGE_INVALID");var readers=ImageIO.getImageReaders(stream);if(!readers.hasNext())throw invalid("TOOL_DEBUG_IMAGE_INVALID");
            var reader=readers.next();try {reader.setInput(stream,true,true);
                String actual=switch(reader.getFormatName().toLowerCase(java.util.Locale.ROOT)){case "jpeg","jpg"->"image/jpeg";case "png"->"image/png";case "webp"->"image/webp";default->throw invalid("TOOL_DEBUG_IMAGE_INVALID");};
                if(expectedType!=null && !expectedType.equals(actual))throw invalid("TOOL_DEBUG_IMAGE_MIME_MISMATCH");int width=reader.getWidth(0),height=reader.getHeight(0);
                if(width<1 || height<1 || Math.multiplyExact((long)width,height)>Math.min(40000000,maximumPixels))throw invalid("TOOL_DEBUG_IMAGE_INVALID");return new int[]{width,height};
            } finally {reader.dispose();}
        }
        catch(java.io.IOException failure){throw invalid("TOOL_DEBUG_IMAGE_INVALID");}
    }
    static Map<String,Object> map(JsonNode value) {return new java.util.LinkedHashMap<>(JsonContractSupport.strictMapper().convertValue(value,new TypeReference<Map<String,Object>>(){}));}
    private static void rejectReferences(JsonNode value) {
        if(value.isObject())for(var entry:value.properties()) {if(Set.of("sourceRefs","sourceReferences","sourceArtifactId","rawArtifactId","ocrArtifactId","debugTechnicalFileId","toolDebugArtifactId","proof").contains(entry.getKey()))throw invalid("TOOL_DEBUG_TEST_SOURCE_REFERENCE_FORBIDDEN");rejectReferences(entry.getValue());}
        else if(value.isArray())value.forEach(ToolDebugLocalOperations::rejectReferences);
    }
    static IllegalArgumentException invalid(String code) {return new IllegalArgumentException(code);}
}
