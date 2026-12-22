package io.saasforge.fileparsing.adapter.tooldebug;

import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Draft202012;
import io.saasforge.ai.core.AiNativeModelCall;
import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.ai.port.AiVerifiedMediaIdentity;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseAtomicPageProjection;
import io.saasforge.fileparsing.adapter.toolflow.extract.NativeAiCall;
import io.saasforge.fileparsing.adapter.toolflow.extract.NativeOcrCall;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceContext;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePermit;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugJson;
import io.saasforge.fileparsing.core.layout.FileParseSavedOcrProjection;
import io.saasforge.fileparsing.core.layout.LayoutFieldExtractionEngine;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugContext;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugOperation.Target;
import io.saasforge.ocr.application.SynchronousOcrCommand;
import io.saasforge.ocr.domain.OcrNativeRecognitionCall;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.net.URI;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

final class ToolDebugNativeOperations {
    private static final io.saasforge.fileparsing.adapter.toolflow.extract.OcrExtractTool OCR_TOOL=new io.saasforge.fileparsing.adapter.toolflow.extract.OcrExtractTool();
    private static final io.saasforge.fileparsing.adapter.toolflow.extract.LayoutExtractTool LAYOUT_TOOL=new io.saasforge.fileparsing.adapter.toolflow.extract.LayoutExtractTool();
    private static final io.saasforge.fileparsing.adapter.toolflow.extract.MultimodalExtractTool AI_TOOL=new io.saasforge.fileparsing.adapter.toolflow.extract.MultimodalExtractTool();
    private ToolDebugNativeOperations() { }
    static JsonNode freeze(BuiltinToolDebugOperations.Dependencies ports,String code,SecurityContext current,JsonNode input,JsonNode parameters,JsonNode execution) {
        io.saasforge.fileparsing.core.tooldebug.ToolDebugJson.canonicalBytes(execution,262144);
        io.saasforge.fileparsing.core.tooldebug.ToolDebugJson.canonicalBytes(parameters,262144);
        io.saasforge.fileparsing.core.tooldebug.ToolDebugJson.canonicalBytes(input,262144);
        var frozen=(ObjectNode)execution.deepCopy();var json=ports.json();
        if(code.equals("document.ai-extract")) {
            keys(execution,Set.of("executionProfile","outputSchema","variables"));
            if(!execution.path("outputSchema").isObject() || !execution.path("variables").isObject())throw invalid("TOOL_DEBUG_AI_DEFINITION_REQUIRED");
            localSchema(execution.path("outputSchema"));
            var resolved=ports.aiTargets().resolve(current.appId(),profileParameters(execution,parameters,false),AI_TOOL);
            frozen.set("_frozen",snapshot(ports,resolved.target().bindingDigest(),resolved.definitionDigest(),resolved.implementation().digest(),resolved.resource().digest(),resolved.resource().generation()));
            // Validate the actual variable schema before any native reservation, without manufacturing a file.
            var variables=ToolDebugLocalOperations.map(execution.path("variables"));if(variables.containsKey("page") || variables.containsKey("outputSchema"))throw invalid("FILE_PARSE_AI_RESERVED_VARIABLE");
            var schema=explicitVariables(ports,resolved.template().variableSchemaJson());
            if(!localSchema(schema).validate(json.valueToTree(variables)).isEmpty())
                throw invalid("TOOL_DEBUG_AI_VARIABLE_SCHEMA_INVALID");
        } else if(code.equals("document.ocr-extract") || code.equals("document.layout-extract")) {
            boolean layout=code.equals("document.layout-extract");keys(execution,layout?Set.of("executionProfile","outputSchema"):Set.of("executionProfile"));
            var resolved=ports.ocrTargets().resolve(current.appId(),profileParameters(execution,parameters,layout),layout?LAYOUT_TOOL:OCR_TOOL);
            if(layout) {
                LayoutFieldExtractionEngine.validateRules(parameters.path("layoutRules"));
                if(!execution.path("outputSchema").isObject())throw invalid("TOOL_DEBUG_OUTPUT_SCHEMA_REQUIRED");
                localSchema(execution.path("outputSchema"));
            }
            frozen.set("_frozen",snapshot(ports,resolved.target().bindingDigest(),resolved.target().executionProfile().digest(),resolved.implementation().digest(),resolved.resource().digest(),resolved.resource().generation()));
        } else if(code.equals("expression.eval")) {
            keys(execution,Set.of("definition","resultType","inputSchema"));
            if(!localSchema(execution.path("inputSchema")).validate(input).isEmpty())throw invalid("TOOL_DEBUG_EXPRESSION_INPUT_INVALID");
            var plan=ToolDebugLocalOperations.compileExpression(ports,new ToolDebugLocalOperations.SecurityContextHolder(current.appId(),current.tenantId(),ToolDebugJson.sha256Hex(execution,262144)),execution,true);
            frozen.set("_frozen",json.valueToTree(Map.of("expression",plan)));
        } else if(!execution.isEmpty())throw invalid("TOOL_DEBUG_EXECUTION_FIELDS_UNEXPECTED");
        frozen.set("_frozenLimits",ToolDebugLimits.freeze(ports,code,input,parameters));
        io.saasforge.fileparsing.core.tooldebug.ToolDebugJson.canonicalBytes(frozen,262144);
        return JsonContractSupport.canonicalTree(frozen);
    }
    static List<Target> targets(BuiltinToolDebugOperations.Dependencies ports,SecurityContext current,String kind) {
        var result=new ArrayList<Target>();var json=ports.json();
        if(kind.equals("OCR") && ports.ocrProfiles()!=null && ports.ocrTargets()!=null)for(var profile:ports.ocrProfiles().listActive(current.appId())) {
            if(!current.appId().equals(profile.sourceAppId()))continue;
            var execution=json.valueToTree(Map.of("executionProfile",Map.of("code",profile.code(),"version",profile.version())));
            try {ports.ocrTargets().resolve(current.appId(),profileParameters(execution,json.createObjectNode(),false),OCR_TOOL);
                result.add(new Target("OCR",profile.code()+"@"+profile.version(),profile.code()+" · "+profile.version()+" · "+profile.providerCode(),execution));
            } catch(IllegalArgumentException | io.saasforge.ocr.application.OcrCapabilityException unavailable) { /* Current route is not executable. */ }
        }
        if(kind.equals("AI") && ports.useCases()!=null && ports.aiTargets()!=null)for(var useCase:ports.useCases().listVisible(current.appId(),current.tenantId())) {
            if(!current.appId().equals(useCase.appId()) || useCase.tenantId()!=null)continue;
            var execution=json.valueToTree(Map.of("executionProfile",Map.of("code",useCase.useCaseCode(),"version",useCase.versionNo().toString())));
            try {var resolved=ports.aiTargets().resolve(current.appId(),profileParameters(execution,json.createObjectNode(),false),AI_TOOL);
                ((ObjectNode)execution).set("variablesSchema",explicitVariables(ports,resolved.template().variableSchemaJson()));
                result.add(new Target("AI",useCase.useCaseCode()+"@"+useCase.versionNo(),useCase.useCaseCode()+" · "+useCase.versionNo(),execution));
            } catch(IllegalArgumentException unavailable) { /* Disabled or incomplete dependencies remain unavailable. */ }
        }
        return List.copyOf(result);
    }
    static JsonNode execute(BuiltinToolDebugOperations.Dependencies ports,String code,ToolDebugContext context,JsonNode input,JsonNode parameters,JsonNode execution) {
        var current=context.requester();var submitted=(ObjectNode)execution.deepCopy();var frozen=submitted.remove("_frozen");submitted.remove("_frozenLimits");
        ToolDebugLimits.verify(ports,code,input,parameters,execution);
        var verified=freeze(ports,code,current,input,parameters,submitted);
        if(frozen==null || !ToolDebugJson.sha256Hex(frozen,262144).equals(ToolDebugJson.sha256Hex(verified.path("_frozen"),262144)))throw invalid("TOOL_DEBUG_NATIVE_TARGET_CHANGED");
        var original=context.inputFile().orElseThrow(() -> invalid("TOOL_DEBUG_INPUT_FILE_REQUIRED"));
        if(original.sizeBytes()>execution.path("_frozenLimits").path("maximumInputBytes").longValue())throw invalid("TOOL_DEBUG_INPUT_LIMIT");
        var prepared=ToolDebugLocalOperations.prepare(ports,context,original,context.readFile(original),input,false,execution.path("_frozenLimits"));
        var dimensions=ToolDebugLocalOperations.dimensions(prepared.bytes(),prepared.file().contentType(),Math.min(execution.path("_frozenLimits").path("maximumPixels").longValue(),execution.path("_frozenLimits").path("maximumSourcePixels").longValue()));var page=ToolDebugLocalOperations.pageDescriptor(context,prepared.file(),input);
        page.put("width",dimensions[0]).put("height",dimensions[1]);
        String identity="tool-debug:"+context.run().id()+":"+(code.equals("document.ai-extract")?"ai":"ocr");
        String inputDigest=Sha256Digests.framed(context.run().commandDigest(),prepared.file().digest(),ToolDebugJson.sha256Hex(page,262144));
        var requester=new AsyncJobRequester(PrincipalType.SYS_USER,context.run().scope().requestedBy());
        var scope=context.run().scope();var result=ports.json().createObjectNode();if(!prepared.preparation().isEmpty())result.set("inputPreparation",prepared.preparation());
        if(code.equals("document.ai-extract")) {
            var policy=ports.aiTargets().resolve(scope.sourceAppId(),profileParameters(execution,parameters,false),AI_TOOL);
            var media=new AiVerifiedMediaIdentity(scope.sourceAppId(),scope.tenantId(),prepared.file().fileId(),prepared.file().digest(),prepared.file().contentType(),dimensions[0],dimensions[1]);
            var request=ports.requests().prepare(policy,media,prepared.file().sizeBytes(),page,execution.path("outputSchema"),ToolDebugLocalOperations.map(execution.path("variables")),"tool-debug:"+context.run().id(),
                    () -> {context.requireCurrent();if(!policy.equals(ports.aiTargets().resolve(scope.sourceAppId(),profileParameters(execution,parameters,false),AI_TOOL)))throw invalid("TOOL_DEBUG_NATIVE_TARGET_CHANGED");});
            var existing=ports.aiIdentityLookup().findByIdentity(scope.tenantId(),scope.sourceAppId(),identity);
            var call=existing.isPresent()?existing.get().call():new AiNativeModelCall(scope.tenantId(),scope.sourceAppId(),identity,inputDigest,AiNativeModelCall.requestDigest(request.request()),context.run().deadline(),
                    new AiNativeModelCall.Origin(context.job().jobId(),context.job().attempts(),context.executionReference(),requester),request.target(),request.media());
            if(!call.inputDigest().equals(inputDigest) || !call.target().equals(request.target()) || !call.requestDigest().equals(AiNativeModelCall.requestDigest(request.request()))
                    || !call.origin().jobId().equals(context.run().asyncJobId()) || !call.origin().requestedBy().equals(requester) || !call.deadline().equals(context.run().deadline()))throw invalid("TOOL_DEBUG_NATIVE_SOURCE_DRIFT");
            var plan=new NativeCallPlan("AI_INVOCATION",request.target().profile().code(),request.target().profileVersion(),request.target().bindingDigest(),inputDigest,"generate",1,call.deadline());
            var fact=existing.orElse(null);FileParseResourcePermit permit=null;
            try {
                if(fact==null) {
                    permit=ports.resources().tryAcquire(FileParseResourceContext.forToolDebug(context,"provider:"+identity),policy.resource(),plan.deadline());
                    fact=ports.aiFacts().prepare(call,request.request()).fact(); associate(context,identity,"AI_INVOCATION",fact.id(),fact.state().name(),fact.resultDigest());
                    var reference=new NativeReference(plan.nativeKind(),fact.id(),NativeUse.DISPATCH,plan.slot(),plan.targetBindingDigest());ports.resources().markNativeDispatched(permit,reference);
                    context.requireCurrent();fact=ToolDebugBoundedNativeServices.ai(ports).dispatch(fact,received -> {
                        if(!received.equals(media))throw invalid("TOOL_DEBUG_NATIVE_MEDIA_DRIFT");context.requireCurrent();
                        return request.imageTransferMode()==io.saasforge.fileparsing.config.FileParsingProperties.ImageTransferMode.URL?context.processingUrl(prepared.file())
                                :URI.create("data:"+prepared.file().contentType()+";base64,"+Base64.getEncoder().encodeToString(prepared.bytes()));
                    },() -> {context.requireCurrent();request.requireCurrentPolicy().run();});
                }
                var reference=new NativeReference(plan.nativeKind(),fact.id(),NativeUse.DISPATCH,plan.slot(),plan.targetBindingDigest());var outcome=NativeAiCall.outcome(fact,reference);
                associate(context,identity,"AI_INVOCATION",fact.id(),fact.state().name(),fact.resultDigest());
                confirm(ports,context,permit,plan,outcome);requireReturned(outcome);
                var raw=context.store("AI_RAW","application/json",ToolDebugJson.canonicalBytes(ports.json().valueToTree(fact.result()),execution.path("_frozenLimits").path("maximumArtifactBytes").intValue()));
                var source=debugSource(context,prepared.file(),raw,page,dimensions);
                var projected=new FileParseAtomicPageProjection(ports.json()).toolDebugAi(fact.result(),source,execution.path("outputSchema"));
                projection(result,projected,ports);result.set("raw",ToolDebugLocalOperations.reference(raw));result.put("nativeInvocationId",fact.id().toString());
            } finally {if(permit!=null)ports.resources().release(permit,false);}
        } else {
            boolean layout=code.equals("document.layout-extract");var policy=ports.ocrTargets().resolve(scope.sourceAppId(),profileParameters(execution,parameters,layout),layout?LAYOUT_TOOL:OCR_TOOL);
            var source=new OcrNativeRecognitionCall.Source(prepared.file().fileCode(),prepared.file().digest(),prepared.file().contentType(),dimensions[0],dimensions[1]);
            var existing=ports.ocrIdentityLookup().findByIdentity(scope.tenantId(),scope.sourceAppId(),identity);
            var call=existing.isPresent()?existing.get().call():new OcrNativeRecognitionCall(scope.tenantId(),scope.sourceAppId(),identity,inputDigest,context.run().deadline(),
                    new OcrNativeRecognitionCall.Origin(context.job().jobId(),context.job().attempts(),context.executionReference(),requester),source,policy.target());
            if(!call.inputDigest().equals(inputDigest) || !call.target().equals(policy.target()) || !call.source().equals(source)
                    || !call.origin().jobId().equals(context.run().asyncJobId()) || !call.origin().requestedBy().equals(requester) || !call.deadline().equals(context.run().deadline()))throw invalid("TOOL_DEBUG_NATIVE_SOURCE_DRIFT");
            var profile=policy.target().executionProfile();
            var plan=new NativeCallPlan("OCR_RECOGNITION",profile.code(),profile.version(),policy.target().bindingDigest(),inputDigest,"recognize",1,call.deadline());
            var fact=existing.orElse(null);FileParseResourcePermit permit=null;
            try {
                if(fact==null) {
                    permit=ports.resources().tryAcquire(FileParseResourceContext.forToolDebug(context,"provider:"+identity),policy.resource(),plan.deadline());
                    fact=ports.ocrFacts().prepare(call).fact();associate(context,identity,"OCR_RECOGNITION",fact.id(),fact.state().name(),fact.resultDigest());
                    var reference=new NativeReference(plan.nativeKind(),fact.id(),NativeUse.DISPATCH,plan.slot(),plan.targetBindingDigest());ports.resources().markNativeDispatched(permit,reference);
                    context.requireCurrent();fact=ToolDebugBoundedNativeServices.ocr(ports).dispatch(fact,() -> {
                        context.requireCurrent();if(!policy.equals(ports.ocrTargets().resolve(scope.sourceAppId(),profileParameters(execution,parameters,layout),layout?LAYOUT_TOOL:OCR_TOOL)))throw invalid("TOOL_DEBUG_NATIVE_TARGET_CHANGED");
                        return new SynchronousOcrCommand(policy.target().recognitionType(),context.processingUrl(prepared.file()),prepared.file().filename(),prepared.file().contentType(),dimensions[0],dimensions[1],profile.providerCode(),profile);
                    });
                }
                var reference=new NativeReference(plan.nativeKind(),fact.id(),NativeUse.DISPATCH,plan.slot(),plan.targetBindingDigest());var outcome=NativeOcrCall.outcome(fact,reference);
                associate(context,identity,"OCR_RECOGNITION",fact.id(),fact.state().name(),fact.resultDigest());
                confirm(ports,context,permit,plan,outcome);requireReturned(outcome);
                var raw=context.store("OCR_RAW","application/json",ToolDebugJson.canonicalBytes(ports.json().valueToTree(fact.result()),execution.path("_frozenLimits").path("maximumArtifactBytes").intValue()));
                var projectionSource=debugSource(context,prepared.file(),raw,page,dimensions);var kernel=new FileParseAtomicPageProjection(ports.json());
                var projected=layout?kernel.toolDebugLayout(fact.result(),projectionSource,parameters.path("layoutRules")):kernel.toolDebugOcr(fact.result(),projectionSource);
                projection(result,projected,ports);result.set("raw",ToolDebugLocalOperations.reference(raw));result.put("nativeRecognitionId",fact.id().toString());
                if(layout && !localSchema(execution.path("outputSchema")).validate(projected.candidate()).isEmpty()) {
                    result.set("page",page);context.store("EVIDENCE","application/json",ToolDebugJson.canonicalBytes(result,262144));throw invalid("TOOL_DEBUG_OUTPUT_SCHEMA_INVALID");
                }
                if(projected.failure()!=null) {
                    result.set("page",page);context.store("EVIDENCE","application/json",ToolDebugJson.canonicalBytes(result,262144));
                    throw new io.saasforge.fileparsing.port.tooldebug.ToolDebugToolFailure(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.FailureKind.CONTENT,projected.failure().code());
                }
            } finally {if(permit!=null)ports.resources().release(permit,false);}
        }
        result.set("page",page);result.set("source",ToolDebugLocalOperations.reference(prepared.file()));return result;
    }
    private static FileParseSavedOcrProjection.ToolDebugSource debugSource(ToolDebugContext context,io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.FileInput source,
            io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Artifact raw,JsonNode page,int[] dimensions) {
        return new FileParseSavedOcrProjection.ToolDebugSource(context.run().sessionId(),context.run().id(),ToolDebugLocalOperations.reference(source),
                ToolDebugLocalOperations.reference(raw),page.path("pageIndex").intValue(),dimensions[0],dimensions[1]);
    }
    private static void projection(ObjectNode result,FileParseAtomicPageProjection.Result projected,BuiltinToolDebugOperations.Dependencies ports) {
        result.set("candidate",projected.candidate());result.set("fieldEvidence",ports.json().valueToTree(projected.fieldEvidence()));
        result.set("diagnostics",ports.json().valueToTree(projected.diagnostics()));result.put("projectionDigest",projected.digest());
        if(projected.failure()!=null)result.set("contentFailure",ports.json().valueToTree(projected.failure()));
    }
    static io.saasforge.fileparsing.port.tooldebug.ToolDebugOperation.NativeReconciliation reconcile(BuiltinToolDebugOperations.Dependencies ports,String code,ToolDebugContext context) {
        boolean ai=code.equals("document.ai-extract"),ocr=code.equals("document.ocr-extract")||code.equals("document.layout-extract");
        if(!ai&&!ocr)return io.saasforge.fileparsing.port.tooldebug.ToolDebugOperation.NativeReconciliation.none();
        String identity="tool-debug:"+context.run().id()+":"+(ai?"ai":"ocr");var scope=context.run().scope();boolean known=false,returned=false,validated=false;
        try {
            Long id;String state,digest,kind;NativeCallPlan plan;NativeCallOutcome outcome;
            if(ai) {
                var found=ports.aiIdentityLookup().findByIdentity(scope.tenantId(),scope.sourceAppId(),identity);if(found.isEmpty())return io.saasforge.fileparsing.port.tooldebug.ToolDebugOperation.NativeReconciliation.none();
                var fact=found.get();var call=fact.call();
                if(!call.callIdentity().equals(identity)||!call.origin().jobId().equals(context.run().asyncJobId())||!call.origin().requestedBy().equals(new AsyncJobRequester(PrincipalType.SYS_USER,scope.requestedBy()))||!call.deadline().equals(context.run().deadline()))throw invalid("TOOL_DEBUG_NATIVE_SOURCE_DRIFT");
                returned=fact.state()==AiNativeModelRepository.State.RETURNED;known=returned||fact.state()==AiNativeModelRepository.State.KNOWN_FAILED;
                if(!known)return io.saasforge.fileparsing.port.tooldebug.ToolDebugOperation.NativeReconciliation.none();
                id=fact.id();state=fact.state().name();digest=fact.resultDigest();kind="AI_INVOCATION";var target=call.target();
                plan=new NativeCallPlan(kind,target.profile().code(),target.profileVersion(),target.bindingDigest(),call.inputDigest(),"generate",1,call.deadline());
                outcome=NativeAiCall.outcome(fact,new NativeReference(kind,id,NativeUse.DISPATCH,plan.slot(),plan.targetBindingDigest()));
            } else {
                var found=ports.ocrIdentityLookup().findByIdentity(scope.tenantId(),scope.sourceAppId(),identity);if(found.isEmpty())return io.saasforge.fileparsing.port.tooldebug.ToolDebugOperation.NativeReconciliation.none();
                var fact=found.get();var call=fact.call();
                if(!call.callIdentity().equals(identity)||!call.origin().jobId().equals(context.run().asyncJobId())||!call.origin().requestedBy().equals(new AsyncJobRequester(PrincipalType.SYS_USER,scope.requestedBy()))||!call.deadline().equals(context.run().deadline()))throw invalid("TOOL_DEBUG_NATIVE_SOURCE_DRIFT");
                returned=fact.state()==OcrNativeRecognitionRepository.State.RETURNED;known=returned||fact.state()==OcrNativeRecognitionRepository.State.KNOWN_FAILED;
                if(!known)return io.saasforge.fileparsing.port.tooldebug.ToolDebugOperation.NativeReconciliation.none();
                id=fact.id();state=fact.state().name();digest=fact.resultDigest();kind="OCR_RECOGNITION";var target=call.target();var profile=target.executionProfile();
                plan=new NativeCallPlan(kind,profile.code(),profile.version(),target.bindingDigest(),call.inputDigest(),"recognize",1,call.deadline());
                outcome=NativeOcrCall.outcome(fact,new NativeReference(kind,id,NativeUse.DISPATCH,plan.slot(),plan.targetBindingDigest()));
            }
            var attached=context.nativeCall(identity);if(attached.isPresent()&&(!attached.get().nativeId().equals(id)||!attached.get().nativeKind().equals(kind)))throw invalid("TOOL_DEBUG_NATIVE_SOURCE_DRIFT");
            validated=true;
            associate(context,identity,kind,id,state,digest);confirm(ports,context,null,plan,outcome);
            return new io.saasforge.fileparsing.port.tooldebug.ToolDebugOperation.NativeReconciliation(Set.of(identity),returned?Set.of(identity):Set.of(),null);
        } catch(RuntimeException failure) {
            return new io.saasforge.fileparsing.port.tooldebug.ToolDebugOperation.NativeReconciliation(validated&&known?Set.of(identity):Set.of(),validated&&known&&returned?Set.of(identity):Set.of(),failure);
        }
    }
    private static void confirm(BuiltinToolDebugOperations.Dependencies ports,ToolDebugContext context,FileParseResourcePermit permit,NativeCallPlan plan,NativeCallOutcome outcome) {
        if(permit!=null)ports.resources().confirmNativeOutcome(permit,outcome);
        ports.resources().confirmOwnedNativeOutcome(context.run().scope().tenantId(),context.run().scope().sourceAppId(),FileParseResourceContext.OwnerType.TOOL_DEBUG_RUN,context.run().id(),plan,outcome);
    }
    private static void requireReturned(NativeCallOutcome outcome) {
        if(outcome instanceof NativeCallOutcome.Unknown)throw new io.saasforge.fileparsing.port.tooldebug.ToolDebugToolFailure(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.FailureKind.UNKNOWN,"TOOL_DEBUG_NATIVE_UNKNOWN");
        if(outcome instanceof NativeCallOutcome.KnownFailure failed)throw new io.saasforge.fileparsing.port.tooldebug.ToolDebugToolFailure(failed.failure());
    }
    private static void associate(ToolDebugContext context,String identity,String kind,Long id,String state,String digest) {
        var fact=JsonContractSupport.strictMapper().createObjectNode().put("nativeId",id.toString()).put("state",state);if(digest!=null)fact.put("resultDigest",digest);
        context.associateNative(identity,kind,id,state,fact);
    }
    private static Map<String,Object> profileParameters(JsonNode execution,JsonNode parameters,boolean layout) {
        var result=new java.util.LinkedHashMap<String,Object>();result.put("executionProfile",ToolDebugLocalOperations.map(execution.path("executionProfile")));
        if(layout)result.put("layoutRules",parameters.path("layoutRules"));return result;
    }
    private static JsonNode snapshot(BuiltinToolDebugOperations.Dependencies ports,String binding,String definition,String implementation,String resource,long generation) {
        return ports.json().valueToTree(Map.of("targetBindingDigest",binding,"definitionDigest",definition,"implementationDigest",implementation,"resourceDigest",resource,"resourceGeneration",generation));
    }
    private static JsonNode explicitVariables(BuiltinToolDebugOperations.Dependencies ports,String contract) {
        var schema=ports.json().readTree(contract).deepCopy();
        io.saasforge.fileparsing.core.tooldebug.ToolDebugSchema.requireLocal(schema);
        if(schema.path("properties") instanceof ObjectNode declared){declared.remove("page");declared.remove("outputSchema");}
        if(schema.path("required").isArray()) {
            var required=ports.json().createArrayNode();for(var name:schema.path("required"))if(!Set.of("page","outputSchema").contains(name.asString()))required.add(name);
            ((ObjectNode)schema).set("required",required);
        }
        return schema;
    }
    private static com.networknt.schema.Schema localSchema(JsonNode schema) {
        io.saasforge.fileparsing.core.tooldebug.ToolDebugSchema.requireLocal(schema);
        return SchemaRegistry.withDialect(Draft202012.getInstance()).getSchema(schema);
    }
    private static void keys(JsonNode value,Set<String> allowed) {for(var entry:value.properties())if(!allowed.contains(entry.getKey()))throw invalid("TOOL_DEBUG_EXECUTION_FIELDS_UNEXPECTED");}
    private static IllegalArgumentException invalid(String code) {return new IllegalArgumentException(code);}
}
