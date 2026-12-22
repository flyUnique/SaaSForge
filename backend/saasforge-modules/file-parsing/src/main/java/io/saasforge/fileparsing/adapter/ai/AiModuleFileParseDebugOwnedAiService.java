package io.saasforge.fileparsing.adapter.ai;

import io.saasforge.ai.application.ExecuteGovernedModelTurnCommand;
import io.saasforge.ai.application.GovernedModelTurnResult;
import io.saasforge.ai.application.GovernedModelTurnService;
import io.saasforge.ai.port.AiContentPart;
import io.saasforge.ai.port.AiMediaInputBinding;
import io.saasforge.ai.port.AiMediaInputVerifier;
import io.saasforge.ai.port.AiMessage;
import io.saasforge.ai.port.AiOutputValidator;
import io.saasforge.ai.port.AiToolChoiceMode;
import io.saasforge.ai.port.AiVerifiedMediaIdentity;
import io.saasforge.ai.port.AiInvocationRepository;
import io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization;
import io.saasforge.fileparsing.application.debug.FileParseDebugExecution;
import io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner;
import io.saasforge.fileparsing.application.debug.FileParseDebugInputPreparer;
import io.saasforge.fileparsing.application.debug.FileParseDebugPlanFactory;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceService;
import io.saasforge.fileparsing.application.debug.FileParseDebugTechnicalFiles;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugAiDependencies;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.CallSelection;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.core.profile.FileParseSchemaValueNormalizer;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Exact-call gateway. Callers supply only the accepted selection, never text, media IDs, URLs or authority. */
public final class AiModuleFileParseDebugOwnedAiService {
    private final AiModuleFileParseDebugAiDependencies dependencies;
    private final FileParseDebugExecutionOwner owners;
    private final FileParseDebugSourceService sources;
    private final FileParseDebugPlanFactory plans;
    private final FileParseDebugTechnicalFiles files;
    private final FileParseDebugInputPreparer inputs;
    private final GovernedModelTurnService turns;
    private final FileParseResourceCalls resources;
    private final FileParseDebugAuthorization authorization;
    private final AiInvocationRepository invocations;
    private final AiOutputValidator validator;
    private final ObjectMapper json;
    public AiModuleFileParseDebugOwnedAiService(AiModuleFileParseDebugAiDependencies dependencies,FileParseDebugExecutionOwner owners,
            FileParseDebugSourceService sources,FileParseDebugPlanFactory plans,FileParseDebugTechnicalFiles files,FileParsePreprocessRegistry recipes,
            GovernedModelTurnService turns,FileParseResourceCalls resources,FileParseDebugAuthorization authorization,AiInvocationRepository invocations,
            AiOutputValidator validator,ObjectMapper json) {
        this.dependencies=dependencies; this.owners=owners; this.sources=sources; this.plans=plans; this.files=files;
        this.inputs=new FileParseDebugInputPreparer(owners,files,recipes); this.turns=turns; this.resources=resources;
        this.authorization=authorization; this.invocations=invocations; this.validator=validator; this.json=io.saasforge.common.json.JsonContractSupport.strictCopy(json);
    }
    public record Result(JsonNode value,JsonNode evidence) { }
    private record Input(FileParseArtifact source,FileParseDebugTechnicalFile file,Integer pageIndex,Integer start,Integer end) { }
    public Result execute(FileParseDebugExecution execution,CallSelection choice) {
        return execute(execution,choice,null);
    }
    public Result execute(FileParseDebugExecution execution,CallSelection choice,List<io.saasforge.fileparsing.application.debug.FileParseDebugPreparedFlowInput> selected) {
        var owner=owners.requireCompare(execution,choice.side());
        var source=sources.revalidateExecution(execution.scope(),owner.run().requestedBy(),execution.executionReference(),owner.source(),List.of(owner.plan().target()));
        var plan=plans.verifyTechnical(source,owner.plan()); var call=plan.require(choice);
        boolean text=call.extraction().processorCode().equals("structured-text.ai-extract");
        if(!text && !call.extraction().processorCode().equals("builtin.document-multimodal-ai-extract-v1")) throw invalid();
        var proof=FileParseDebugAiDependencies.parse(owner.plan().evaluationDefinition());
        var parameters=json.valueToTree(call.extraction().safeParameters());
        var binding=dependencies.require(execution,choice.side(),owners,text?proof.generationPolicy().structuredTextUseCaseCode():parameters.path("aiUseCaseCode").asText());
        if(call.routes().size()!=1 || !call.routes().getFirst().equals(binding.dependency().route())) throw invalid();
        owners.requireSourceCall(execution,choice,source.selection().sourceRequestId(),call.inputArtifactIds(),binding.dependency().route());
        var current=authorization.forExecutionTargets(execution.scope(),owner.run().requestedBy(),execution.executionReference(),source.selection().sourceRequestId(),List.of(owner.plan().target()));
        var prepared=new ArrayList<Input>(); var textValue=new StringBuilder();
        int count=selected==null?call.inputArtifactIds().size():selected.size();
        for(int index=0;index<count;index++) {
            var suppliedInput=selected==null?null:selected.get(index);
            Long id=suppliedInput==null?call.inputArtifactIds().get(index):suppliedInput.source().artifactId();
            var artifact=source.artifacts().stream().filter(value->value.artifactId().equals(id)).findFirst().orElseThrow(AiModuleFileParseDebugOwnedAiService::invalid);
            if(suppliedInput!=null) {
                if(!call.inputArtifactIds().contains(id))throw invalid();suppliedInput.require(execution,choice,artifact);
                if(suppliedInput.file()!=null) {
                    var file=suppliedInput.file();
                    if(text) {
                        if(!file.role().nativeContent())throw invalid();
                        String part=io.saasforge.fileparsing.adapter.capability.FileParseNativeContent.text(files.readPrepared(execution,choice,artifact,suppliedInput,Math.min(plan.limits().maximumBytes(),1024*1024)));
                        if(!textValue.isEmpty())textValue.append('\n');textValue.append(part);
                        if(textValue.length()>proof.generationPolicy().maximumTextChars())throw new IllegalArgumentException("DEBUG_COMPARE_TEXT_BUDGET");
                        prepared.add(new Input(artifact,file,file.pageIndex(),0,part.length()));
                    } else {
                        if(!file.role().image() || file.sizeBytes()>plan.limits().maximumBytes() || file.media().width()==null || file.media().height()==null
                                || Math.multiplyExact((long)file.media().width(),file.media().height())>owner.plan().target().definition().inputPolicy().maxPixelsPerPage())throw invalid();
                        prepared.add(new Input(artifact,file,file.pageIndex(),null,null));
                    }
                    continue;
                }
            }
            byte[] bytes=sources.readExecution(execution.scope(),owner.run().requestedBy(),execution.executionReference(),source,List.of(owner.plan().target()),id).bytes();
            if(text) {
                if(!java.util.Set.of("text/plain","text/csv","application/json","application/pdf").contains(artifact.contentType())) throw invalid();
                var file=inputs.text(execution,choice,call,artifact,bytes,Math.min(plan.limits().maximumBytes(),1024*1024));
                String part=io.saasforge.fileparsing.adapter.capability.FileParseNativeContent.text(files.read(execution,choice,artifact,file,plan.limits().maximumBytes()));
                if(!textValue.isEmpty()) textValue.append('\n'); textValue.append(part);
                if(textValue.length()>proof.generationPolicy().maximumTextChars()) throw new IllegalArgumentException("DEBUG_COMPARE_TEXT_BUDGET");
                prepared.add(new Input(artifact,file,null,0,part.length()));
            } else {
                var media=source.media().stream().filter(m -> m.artifactId().equals(id)).findFirst().orElseThrow();
                boolean pdf=artifact.contentType().equals("application/pdf");
                if(!pdf && !artifact.contentType().startsWith("image/")) throw invalid();
                for(int page=0;page<(pdf?media.frames():1);page++) {
                    Integer pageIndex=pdf?page:null;
                    var file=inputs.image(execution,choice,call,artifact,bytes,plan.limits().maximumBytes(),owner.plan().target().definition().inputPolicy().maxPixelsPerPage(),pageIndex,true);
                    prepared.add(new Input(artifact,file,pageIndex,null,null));
                }
            }
        }
        if(prepared.isEmpty())throw invalid();
        java.util.function.Function<FileParseDebugTechnicalFile,io.saasforge.fileparsing.application.debug.FileParseDebugPreparedFlowInput> supplied=file->selected==null?null:selected.stream().filter(value->file.equals(value.file())).findFirst().orElse(null);
        java.util.function.Function<Input,byte[]> read=input->{var original=supplied.apply(input.file());return original==null?files.read(execution,choice,input.source(),input.file(),plan.limits().maximumBytes()):files.readPrepared(execution,choice,input.source(),original,plan.limits().maximumBytes());};
        String digest=CanonicalJson.sha256Hex(json.valueToTree(prepared));
        String identity="file-parse-debug-owned:v1:"+CanonicalJson.sha256Hex(json.valueToTree(Map.of("run",execution.runId(),"case",execution.runCaseId(),"call",choice,"inputs",digest,"dependencies",proof.digest())));
        Runnable recheck=() -> {
            owners.requireSourceCall(execution,choice,source.selection().sourceRequestId(),call.inputArtifactIds(),binding.dependency().route());
            sources.revalidateExecution(execution.scope(),owner.run().requestedBy(),execution.executionReference(),source,List.of(owner.plan().target()));
            plans.verifyTechnical(source,owner.plan()); dependencies.require(execution,choice.side(),owners,binding.dependency().useCase().useCaseCode());
            for(var input:prepared)read.apply(input);
        };
        var anchor=prepared.getFirst().source();
        var raw=files.find(execution,choice,anchor,digest,Role.AI_RAW);
        GovernedModelTurnResult result;
        if(raw!=null) {
            recheck.run();
            result=json.readValue(files.read(execution,choice,anchor,raw,plan.limits().maximumBytes()),GovernedModelTurnResult.class);
            if(!raw.aiInvocationId().equals(result.invocationId())) throw invalid();
            var invocation=invocations.findById(execution.scope().sourceAppId(),execution.scope().tenantId(),raw.aiInvocationId()).orElseThrow(AiModuleFileParseDebugOwnedAiService::invalid);
            if(!identity.equals(invocation.idempotencyKey()) || !"FILE_PARSE_DEBUG_RUN".equals(invocation.bizType()) || !execution.runId().toString().equals(invocation.bizId())) throw invalid();
            if(invocation.status()!=io.saasforge.ai.core.AiInvocationStatus.SUCCEEDED) throw new FileParseStageExecutionException(invocation.providerErrorCode()==null?"DEBUG_AI_RESULT_UNAVAILABLE":invocation.providerErrorCode(),false);
        } else {
            Map<String,Object> variables=text?Map.of("documentText",textValue.toString()):json.convertValue(parameters.path("contextVariables").isObject()?parameters.path("contextVariables"):json.createObjectNode(),new tools.jackson.core.type.TypeReference<Map<String,Object>>(){});
            var messages=new ArrayList<>(new FileParseAiPromptRenderer(json,validator).render(binding.dependency().template(),variables));
            var parts=new ArrayList<>(messages.get(1).contentParts());
            var mediaBindings=new ArrayList<AiMediaInputBinding>(); var uris=new java.util.HashMap<Long,URI>();
            long inlineBytes=0;
            if(!text) for(var input:prepared) {
                URI uri;
                if(proof.generationPolicy().imageTransferMode().equals("INLINE")) {
                    byte[] bytes=read.apply(input); inlineBytes+=bytes.length;
                    if(bytes.length>proof.generationPolicy().maximumInlineImageBytes() || inlineBytes>proof.generationPolicy().maximumInlineTotalBytes()) throw invalid();
                    uri=URI.create("data:"+input.file().role().contentType()+";base64,"+java.util.Base64.getEncoder().encodeToString(bytes));
                } else {var original=supplied.apply(input.file());uri=original==null?files.url(execution,choice,input.source(),input.file()):files.urlPrepared(execution,choice,input.source(),original);}
                mediaBindings.add(new AiMediaInputBinding(1,parts.size(),input.file().fileId())); uris.put(input.file().fileId(),uri); parts.add(AiContentPart.imageUrl(uri));
            }
            messages.set(1,new AiMessage(messages.get(1).role(),parts,null,null));
            AiMediaInputVerifier verifier=(context,id,uri) -> {
                if(!context.appId().equals(execution.scope().sourceAppId()) || !context.tenantId().equals(execution.scope().tenantId()) || !uri.equals(uris.get(id))) throw invalid();
                recheck.run();
                var file=prepared.stream().map(Input::file).filter(f -> f.fileId().equals(id)).findFirst().orElseThrow(AiModuleFileParseDebugOwnedAiService::invalid);
                return new AiVerifiedMediaIdentity(execution.scope().sourceAppId(),execution.scope().tenantId(),file.fileId(),file.digest(),file.role().contentType(),file.media().width(),file.media().height());
            };
            var template=binding.dependency().template();
            var schema=text?json.readTree(template.outputJsonSchema()):FileParseSchemaValueNormalizer.inputSchema(call.outputSchema());
            var command=new ExecuteGovernedModelTurnCommand(current,binding.dependency().binding().profile().code(),messages,schema,List.of(),AiToolChoiceMode.NONE,
                    template.temperature().doubleValue(),template.maxOutputTokens(),"FILE_PARSE_DEBUG_RUN",execution.runId().toString(),identity,Duration.ofMillis(proof.generationPolicy().requestTimeoutMillis()));
            result=turns.executeWithVerifiedMedia(command,mediaBindings,verifier,dependencies.dispatch(execution,choice.side(),owners,resources,binding,identity,recheck));
            if(result.status()!=GovernedModelTurnResult.Status.FINAL) throw new FileParseStageExecutionException(result.safeErrorCode(),result.retryable(),result.retryAt());
            recheck.run();
            raw=files.save(execution,choice,anchor,digest,Role.AI_RAW,null,null,json.writeValueAsBytes(result),plan.limits().maximumBytes(),null,result.invocationId());
        }
        var value=FileParseSchemaValueNormalizer.normalize(result.finalOutput(),call.outputSchema());
        validator.validate(value,json.writeValueAsString(call.outputSchema()));
        var evidence=json.createObjectNode().put("aiInvocationId",result.invocationId().toString()).put("debugRawFileId",raw.fileId().toString()).put("logicalCall",raw.logicalKey());
        var refs=evidence.putArray("inputs");
        for(var input:prepared) {
            var ref=refs.addObject().put("sourceArtifactId",input.source().artifactId().toString()).put("debugInputFileId",input.file().fileId().toString()).put("digest",input.file().digest());
            if(input.pageIndex()!=null) ref.put("pageIndex",input.pageIndex());
            if(input.start()!=null) { ref.put("start",input.start()); ref.put("end",input.end()); }
        }
        return new Result(value,evidence);
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("DEBUG_AI_OWNED_INPUT_INVALID"); }
}
