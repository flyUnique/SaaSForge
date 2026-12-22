package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.port.FileParsePublishedOcrSettlement;
import io.saasforge.fileparsing.application.scheduling.FileParseNativeOcrSource;
import io.saasforge.fileparsing.application.scheduling.FileParseNativeOcrRecoveryAttempt;
import org.springframework.dao.DataAccessException;
import io.saasforge.file.application.FileStorageException;
import io.saasforge.fileparsing.core.debug.FileParseDebugOutcome;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.core.layout.FileParseSavedOcrProjection;
import io.saasforge.fileparsing.core.layout.FileParseLayoutContentPolicy;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.core.quality.FileParseContentProblem;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.ocr.application.OcrExecutionProfileRegistry;
import io.saasforge.ocr.application.OcrProfileSelection;
import io.saasforge.ocr.application.SynchronousOcrCommand;
import io.saasforge.ocr.application.SynchronousOcrRecognitionService;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrRecognitionType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

/** Real technical execution only: never submits production work or invokes business/adoption/notification. */
public final class FileParseDebugCompareService {
    private FileParsePublishedOcrSettlement publishedOcr = FileParsePublishedOcrSettlement.none();

    public FileParseDebugCompareService withPublishedOcrSettlement(FileParsePublishedOcrSettlement settlement) {
        publishedOcr = java.util.Objects.requireNonNull(settlement);
        return this;
    }

    private final FileParseDebugExecutionOwner owners;
    private final FileParseDebugSourceService sources;
    private final FileParseDebugPlanFactory plans;
    private final FileParseRuleReplayEngine projection;
    private final FileParseDebugTechnicalFiles files;
    private final SynchronousOcrRecognitionService ocr;
    private final OcrExecutionProfileRegistry profiles;
    private final FileParseResourceCalls resources;
    private final FileParsePreprocessRegistry recipes;
    private final ObjectMapper json;
    private io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugOwnedAiService ai;
    public FileParseDebugCompareService withAi(io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugOwnedAiService value) { this.ai=value; return this; }
    public FileParseDebugCompareService(FileParseDebugExecutionOwner owners,FileParseDebugSourceService sources,
            FileParseDebugPlanFactory plans,FileParseRuleReplayEngine projection,FileParseDebugTechnicalFiles files,
            SynchronousOcrRecognitionService ocr,OcrExecutionProfileRegistry profiles,FileParseResourceCalls resources,
            FileParsePreprocessRegistry recipes,ObjectMapper json) {
        this.owners=owners; this.sources=sources; this.plans=plans; this.projection=projection; this.files=files;
        this.ocr=ocr; this.profiles=profiles; this.resources=resources; this.recipes=recipes; this.json=io.saasforge.common.json.JsonContractSupport.strictCopy(json);
    }
    public static String implementationDigest() {
        return io.saasforge.common.crypto.Sha256Digests.framed(FileParseRuleReplayEngine.implementationDigest()+":"+
                io.saasforge.fileparsing.core.transform.FileParseImplementationDigests.of(FileParseDebugCompareService.class,FileParseDebugTechnicalFiles.class,
                        io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugOwnedAiService.class,FileParseDebugSourceBytes.class,FileParseDebugInputPreparer.class,FileParseSavedOcrProjection.DebugSource.class,
                        io.saasforge.fileparsing.adapter.capability.FileParseNativeContent.class)
                +":"+io.saasforge.fileparsing.adapter.preprocess.PdfBoxNativeTextPreprocessOperation.descriptor().digest());
    }
    public FileParseDebugOutcome execute(FileParseDebugExecution execution,FileParseDebugPlan.Selection selection) {
        return evaluate(execution,selection,true,java.util.Map.of());
    }
    public FileParseDebugOutcome extract(FileParseDebugExecution execution,FileParseDebugPlan.Selection selection) {
        return evaluate(execution,selection,false,java.util.Map.of());
    }
    public FileParseDebugOutcome extract(FileParseDebugExecution execution,FileParseDebugPlan.Selection selection,
            java.util.Map<FileParseDebugTechnicalPlan.CallSelection,List<FileParseDebugPreparedFlowInput>> prepared) {
        return evaluate(execution,selection,false,java.util.Map.copyOf(prepared));
    }
    private FileParseDebugOutcome evaluate(FileParseDebugExecution execution,FileParseDebugPlan.Selection selection,boolean project,
            java.util.Map<FileParseDebugTechnicalPlan.CallSelection,List<FileParseDebugPreparedFlowInput>> preparedInputs) {
        if(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("DEBUG_COMPARE_IO_IN_TRANSACTION");
        var accepted=owners.requireCompare(execution,selection);
        var source=sources.revalidateExecution(execution.scope(),accepted.run().requestedBy(),execution.executionReference(),accepted.source(),List.of(accepted.plan().target()));
        var plan=plans.verifyTechnicalForOcrReuse(source,accepted.plan());
        // Custom extraction without a technical debug contract must fail before any provider effect.
        for(var root:plan.roots()) for(var call:root.calls()) {
            if(!List.of("document.ocr-extract","document.layout-extract","builtin.native-extract","builtin.document-multimodal-ai-extract-v1","structured-text.ai-extract").contains(call.extraction().processorCode()))
                throw new IllegalArgumentException("DEBUG_COMPARE_EXTRACT_NOT_IMPLEMENTED");
            if((call.extraction().processorCode().equals("document.ocr-extract") || call.extraction().processorCode().equals("document.layout-extract")) && (ocr==null || resources==null))
                throw new IllegalArgumentException("DEBUG_COMPARE_OCR_UNAVAILABLE");
            if(call.extraction().processorCode().equals("builtin.native-extract") && call.inputRecipe()!=null && !call.inputRecipe().code().equals("debug-pdf-text"))
                throw new IllegalArgumentException("DEBUG_COMPARE_NATIVE_RECIPE_INVALID");
            if(isAi(call) && ai==null) throw new IllegalArgumentException("DEBUG_COMPARE_AI_UNAVAILABLE");
            for(Long id:call.inputArtifactIds()) {
                String type=artifact(source,id).contentType();
                if(!preparedInputs.containsKey(new FileParseDebugTechnicalPlan.CallSelection(selection,root.rootCode(),call.location(),call.digest()))
                        && !isAi(call) && !call.extraction().processorCode().equals("builtin.native-extract") && !type.startsWith("image/") && !type.equals("application/pdf"))
                    throw new IllegalArgumentException("DEBUG_COMPARE_IMAGE_OR_PDF_REQUIRED");
            }
        }
        long inputBytes=plan.roots().stream().flatMap(root -> root.pageArtifactIds().stream()).distinct().mapToLong(id -> artifact(source,id).sizeBytes()).sum();
        if(inputBytes>plan.limits().maximumBytes()) throw new IllegalArgumentException("DEBUG_COMPARE_INPUT_BUDGET");
        var saved=new FileParseSavedOcrProjection(json,new io.saasforge.fileparsing.core.layout.LayoutDiagnostics.Session());
        var diagnosticEvidence = new ArrayList<JsonNode>();
        var decisions = new ArrayList<FileParseDebugOutcome.Decision>();
        var candidates=new ArrayList<FileParseDebugOutcome.Candidate>();
        var issues=new ArrayList<FileParseDebugOutcome.Issue>();
        for(var root:plan.roots()) {
            var alternatives=new LinkedHashMap<String,List<FileParseDebugTechnicalPlan.Call>>();
            root.calls().forEach(call -> alternatives.computeIfAbsent(call.strategy()==null?"extract":call.strategy().code(),key -> new ArrayList<>()).add(call));
            boolean selected=false;
            for(var calls:alternatives.values()) {
                var pages=new ArrayList<JsonNode>(); var evidence=json.createArrayNode();
                var callIssues=new ArrayList<FileParseDebugOutcome.Issue>();
                var content=new ArrayList<FileParseContentProblem>(); boolean hard=false;
                for(var call:calls) {
                    var choice=new FileParseDebugTechnicalPlan.CallSelection(selection,root.rootCode(),call.location(),call.digest());
                    var selectedInputs=preparedInputs.get(choice);
                    if(isAi(call) && selectedInputs!=null) {
                        if(selectedInputs.isEmpty())continue;
                        var result=ai.execute(execution,choice,selectedInputs);pages.add(result.value());evidence.add(result.evidence());continue;
                    }
                    for(var selectedInput:selectedInputs==null?java.util.Collections.<FileParseDebugPreparedFlowInput>singletonList(null):selectedInputs) {
                    var provided=selectedInput!=null && selectedInput.file()!=null?selectedInput:null;
                    if(selectedInput!=null)selectedInput.require(execution,choice,artifact(source,selectedInput.source().artifactId()));
                    boolean layout=call.extraction().processorCode().equals("document.layout-extract");
                    if(isAi(call)) {
                        var result=provided==null?ai.execute(execution,choice):ai.execute(execution,choice,List.of(provided)); pages.add(result.value()); evidence.add(result.evidence()); continue;
                    }
                    if(call.extraction().processorCode().equals("builtin.native-extract")) {
                        if(call.inputRecipe()!=null && !call.inputRecipe().code().equals("debug-pdf-text")) throw new IllegalArgumentException("DEBUG_COMPARE_NATIVE_RECIPE_INVALID");
                        long groupBytes=0;
                        for(Long id:selectedInput==null?call.inputArtifactIds():List.of(selectedInput.source().artifactId())) {
                            var artifact=artifact(source,id);
                            byte[] nativeBytes=provided==null?sources.readExecution(execution.scope(),accepted.run().requestedBy(),execution.executionReference(),source,List.of(accepted.plan().target()),id).bytes():files.readPrepared(execution,choice,artifact,provided,plan.limits().maximumBytes());
                            String nativeType=provided==null?artifact.contentType():provided.file().media().contentType();
                            FileParseDebugTechnicalFile nativeText=provided==null?null:provided.file();
                            if(nativeType.equals("application/pdf")) {
                                var preparer=new FileParseDebugInputPreparer(owners,files,recipes);
                                nativeText=provided==null?preparer.text(execution,choice,call,artifact,nativeBytes,plan.limits().maximumBytes())
                                        :preparer.textPrepared(execution,choice,call,artifact,provided,plan.limits().maximumBytes());
                                nativeBytes=files.read(execution,choice,artifact,nativeText,plan.limits().maximumBytes()); nativeType="text/plain";
                            }
                            groupBytes=Math.addExact(groupBytes,nativeBytes.length);
                            if(groupBytes>Math.min(io.saasforge.fileparsing.adapter.capability.FileParseNativeContent.MAX_BYTES,plan.limits().maximumBytes()))
                                throw new IllegalArgumentException("DEBUG_COMPARE_NATIVE_GROUP_BUDGET");
                            var document=io.saasforge.fileparsing.adapter.capability.FileParseNativeContent.candidate(nativeType,nativeBytes);
                            var reference=document.putArray("sourceReferences").addObject().put("artifactId",id.toString()).put("checksumSha256",artifact.checksumSha256());
                            if(nativeText!=null) reference.put("debugInputFileId",nativeText.fileId().toString()).put("nativeTextDigest",nativeText.digest());
                            pages.add(document);
                        }
                        continue;
                    }
                    var artifact=artifact(source,selectedInput==null?call.inputArtifactIds().getFirst():selectedInput.source().artifactId());
                    FileParseDebugTechnicalFile input;
                    if(provided!=null) {
                        input=new FileParseDebugInputPreparer(owners,files,recipes).imagePrepared(execution,choice,call,artifact,provided,
                                plan.limits().maximumBytes(),accepted.plan().target().definition().inputPolicy().maxPixelsPerPage(),call.pageIndex());
                        if(!input.role().image() || input.sizeBytes()>plan.limits().maximumBytes() || input.media().width()==null || input.media().height()==null
                                || Math.multiplyExact((long)input.media().width(),input.media().height())>accepted.plan().target().definition().inputPolicy().maxPixelsPerPage())
                            throw new IllegalArgumentException("DEBUG_COMPARE_PREPARED_IMAGE_INVALID");
                    } else {
                        var bytes=sources.readExecution(execution.scope(),accepted.run().requestedBy(),execution.executionReference(),source,List.of(accepted.plan().target()),artifact.artifactId());
                        if(bytes.bytes().length>plan.limits().maximumBytes()) throw new IllegalArgumentException("DEBUG_COMPARE_INPUT_BUDGET");
                        input=prepareInput(execution,choice,call,artifact,bytes.bytes(),plan.limits().maximumBytes(),accepted.plan().target().definition().inputPolicy().maxPixelsPerPage());
                    }
                    boolean originalPrepared=provided!=null && input.equals(provided.file());
                    String inputDigest=input==null?artifact.checksumSha256():input.digest();
                    var raw=files.find(execution,choice,artifact,inputDigest,Role.OCR_RAW);
                    OcrProviderResult result;
                    if(raw!=null && (!java.util.Objects.equals(raw.parentTechnicalFileId(),input==null?null:input.id())
                            || !java.util.Objects.equals(raw.geometry(),input==null?null:input.geometry())))
                        throw new IllegalStateException("DEBUG_TECHNICAL_MEMBERSHIP_INVALID");
                    if(raw!=null) {
                        result=json.readValue(files.read(execution,choice,artifact,raw,plan.limits().maximumBytes()),OcrProviderResult.class);
                        var parameters=json.valueToTree(call.extraction().safeParameters());
                        String operation=parameters.path("ocrRecognitionType").asText(OcrRecognitionType.GENERAL_TEXT.name());
                        publishedOcr.settle(new FileParsePublishedOcrSettlement.Debug(execution,choice,call.inputArtifactIds(),
                                raw,call.routes().getFirst(),operation));
                    } else {
                        var parameters=json.valueToTree(call.extraction().safeParameters());
                        var profile=parameters.path("executionProfile").isObject()?profiles.freeze(execution.scope().sourceAppId(),new OcrProfileSelection(
                                parameters.path("executionProfile").path("code").asText(),parameters.path("executionProfile").path("version").asText())):null;
                        var route=call.routes().getFirst();
                        var media=source.media().stream().filter(v -> v.artifactId().equals(artifact.artifactId())).findFirst().orElseThrow();
                        Integer width=input==null?media.width():input.media().width(),height=input==null?media.height():input.media().height();
                        if(width==null || height==null) throw new IllegalArgumentException("DEBUG_COMPARE_OCR_REQUIRES_IMAGE");
                        var access=originalPrepared?files.accessPrepared(execution,choice,artifact,provided):files.access(execution,choice,artifact,input);
                        var command=new SynchronousOcrCommand(parameters.has("ocrRecognitionType")?OcrRecognitionType.valueOf(parameters.path("ocrRecognitionType").asText()):OcrRecognitionType.GENERAL_TEXT,
                                access.url(),"debug-input.png",input==null?artifact.contentType():input.role().contentType(),width,height,route.provider(),profile);
                        var ownedSource = FileParseNativeOcrSource.debug(choice, call.inputArtifactIds(), artifact, input, inputDigest, access);
                        var recovery = ownedSource == null ? null : new FileParseNativeOcrRecoveryAttempt.Debug(ownedSource, execution);
                        var recovered = ocr.recoverNative(command, recovery);
                        if (recovered.isEmpty()) files.requireOcrCallable(execution,choice,artifact,inputDigest);
                        result = recovered.orElseGet(() -> ocr.recognizeOwned(command,(provider,effective,operation) -> {
                            var actual=new FileParseDebugPlan.Route("ocr",provider,effective==null?"default":effective.digest());
                            if(!route.equals(actual)) throw new IllegalStateException("DEBUG_COMPARE_OCR_ROUTE_CHANGED");
                            owners.requireSourceCall(execution,choice,artifact.requestId(),call.inputArtifactIds(),actual);
                            return resources.executeDebugOcrOwned(execution,selection,FileParseDebugTechnicalFiles.key(choice,artifact,inputDigest,Role.OCR_RAW),
                                    actual.provider(),effective,command.recognitionType().name(),Duration.ofSeconds(60),attempt -> {
                                        owners.requireSourceCall(execution,choice,artifact.requestId(),call.inputArtifactIds(),actual);
                                        sources.revalidateExecution(execution.scope(),accepted.run().requestedBy(),execution.executionReference(),source,List.of(accepted.plan().target()));
                                        plans.verifyTechnicalForOcrReuse(source,accepted.plan());
                                        if(provided!=null)provided.require(execution,choice,artifact);
                                        var intent=files.beginOcrCall(execution,choice,artifact,inputDigest);
                                        OcrProviderResult returned;
                                        try { returned=operation.apply(attempt.withOcrIntent(intent).withNativeOcrSource(ownedSource)); }
                                        catch(io.saasforge.ocr.application.OcrCapabilityException failure) {
                                            if(failure.outcomeKnown()) files.acknowledgeOcrCall(intent,io.saasforge.fileparsing.core.debug.FileParseDebugOcrCall.Outcome.FAILED);
                                            throw failure;
                                        }
                                        files.acknowledgeOcrCall(intent,io.saasforge.fileparsing.core.debug.FileParseDebugOcrCall.Outcome.RETURNED);
                                        return returned;
                                    },value -> true);
                        }));
                        // Commit known success before another call, quality decision or outer resource wait.
                        try {
                            if (ocr.usesNativeWriteback(command.providerCode(),profile)) {
                                raw=files.saveNativeOcr(execution,choice,artifact,inputDigest,input,
                                        originalPrepared?provided:null,json.writeValueAsBytes(result),plan.limits().maximumBytes());
                            } else {
                                raw=!originalPrepared?files.save(execution,choice,artifact,inputDigest,Role.OCR_RAW,input,input==null?null:input.geometry(),json.writeValueAsBytes(result),plan.limits().maximumBytes())
                                        :files.savePreparedOcr(execution,choice,artifact,provided,json.writeValueAsBytes(result),plan.limits().maximumBytes());
                            }
                            if (recovery != null) ocr.settleNativeArtifact(command,recovery,raw.id());
                        } catch (DataAccessException | FileStorageException failure) {
                            if (recovered.isPresent() || ocr.recoverNative(command, recovery).isPresent())
                                throw FileParseNativeOcrRecoveryAttempt.writebackFailed(failure);
                            throw failure;
                        }
                    }
                    var actualMedia=source.media().stream().filter(v -> v.artifactId().equals(artifact.artifactId())).findFirst().orElseThrow();
                    var descriptor=new FileParseSavedOcrProjection.DebugSource(artifact.artifactId(),input==null?null:input.fileId(),raw.fileId(),provided==null?(call.pageIndex()==null?artifact.pageIndex():call.pageIndex()):input.pageIndex(),
                            input==null?actualMedia.width():input.media().width(),input==null?actualMedia.height():input.media().height(),input==null?null:input.geometry(),
                            provided==null?null:input.media().coordinateFileId(input.fileId()));
                    if(layout) {
                        var projected=saved.layout(result,descriptor,json.valueToTree(call.extraction().safeParameters()).path("layoutRules"));
                        pages.add(projected.value()); projected.evidence().forEach(v -> evidence.add(json.valueToTree(v)));
                        var diagnostic = json.valueToTree(projected.diagnostics());
                        ((tools.jackson.databind.node.ObjectNode)diagnostic).put("rootCode",root.rootCode()).put("location",call.location());
                        diagnosticEvidence.add(diagnostic);
                        projected.issues().forEach(v -> callIssues.add(new FileParseDebugOutcome.Issue(root.rootCode(),v.code(),v.target(),v.message(),v.blocking())));
                        if(projected.issues().stream().anyMatch(v -> v.blocking())) {
                            var classified=FileParseLayoutContentPolicy.classify(result,projected.issues(),json);
                            if(classified.isEmpty()) hard=true; else content.addAll(classified.get());
                        }
                    } else pages.add(saved.nativePage(result,descriptor));
                    evidence.addObject().put("debugRawFileId",raw.fileId().toString()).put("logicalCall",raw.logicalKey());
                }
                }
                if(pages.isEmpty())throw new IllegalArgumentException("DEBUG_FLOW_PREPROCESS_NO_EXTRACTABLE_INPUT");
                var first=calls.getFirst(); var grouped=(first.extraction().processorCode().equals("builtin.native-extract") || isAi(first))
                        ? (pages.size()==1?pages.getFirst():json.createObjectNode().set("documents",json.valueToTree(pages)))
                        : saved.group(pages,first.extraction().processorCode().equals("document.layout-extract"));
                if(first.strategy()!=null) {
                    if(callIssues.stream().anyMatch(v -> v.blocking())) {
                        if(!hard && !content.isEmpty() && content.stream().allMatch(v -> first.strategy().onContentFailure().contains(v.reason()))) {
                            decisions.add(new FileParseDebugOutcome.Decision(root.rootCode(),first.location(),calls.stream().map(FileParseDebugTechnicalPlan.Call::location).toList(),first.strategy().code(),"CONTENT_FAILURE",blockingCode(callIssues)));
                            issues.add(new FileParseDebugOutcome.Issue(root.rootCode(),"STRATEGY_CONTENT_FALLBACK",first.location(),json.writeValueAsString(content),false)); continue;
                        }
                        decisions.add(new FileParseDebugOutcome.Decision(root.rootCode(),first.location(),calls.stream().map(FileParseDebugTechnicalPlan.Call::location).toList(),first.strategy().code(),"HARD_ERROR",blockingCode(callIssues)));
                        issues.addAll(callIssues); break;
                    }
                    var quality=first.strategy().quality().evaluate(grouped);
                    if(!quality.accepted()) { decisions.add(new FileParseDebugOutcome.Decision(root.rootCode(),first.location(),calls.stream().map(FileParseDebugTechnicalPlan.Call::location).toList(),first.strategy().code(),"LOW_QUALITY","STRATEGY_QUALITY_REJECTED")); issues.add(new FileParseDebugOutcome.Issue(root.rootCode(),"STRATEGY_QUALITY_REJECTED",first.location(),String.join(",",quality.reasons()),false)); continue; }
                }
                issues.addAll(callIssues);
                candidates.add(new FileParseDebugOutcome.Candidate(root.rootCode(),root.sourceGroupId(),root.pageArtifactIds().stream().map(id -> "artifact:"+id).toList(),grouped,evidence));
                decisions.add(new FileParseDebugOutcome.Decision(root.rootCode(),first.location(),calls.stream().map(FileParseDebugTechnicalPlan.Call::location).toList(),first.strategy()==null?null:first.strategy().code(),
                        callIssues.stream().anyMatch(FileParseDebugOutcome.Issue::blocking)?"HARD_ERROR":"SELECTED",blockingCode(callIssues)));
                selected=true; break;
            }
            if(!selected && issues.stream().noneMatch(v -> v.rootCode().equals(root.rootCode()) && v.blocking()))
                issues.add(new FileParseDebugOutcome.Issue(root.rootCode(),"EXTRACTION_QUALITY_REJECTED","","No strategy satisfied frozen policy",true));
        }
        owners.requireCompare(execution,selection); plans.verifyTechnicalForOcrReuse(source,accepted.plan());
        var result=project?projection.project(plan,source.completeness(),candidates,issues):new FileParseDebugOutcome(source.completeness(),candidates,issues,List.of(),
                new io.saasforge.fileparsing.core.debug.FileParseGoldenComparator.Counts(0,candidates.size()));
        int pageCount=Math.toIntExact(plan.roots().stream().flatMap(root -> root.pageArtifactIds().stream()).distinct().mapToLong(id ->
                source.media().stream().filter(m -> m.artifactId().equals(id) && "application/pdf".equals(m.contentType()))
                        .mapToLong(m -> m.frames()).findFirst().orElse(1)).sum());
        var outcome = new FileParseDebugOutcome(result.completeness(),result.candidates(),result.issues(),result.transformations(),
                new io.saasforge.fileparsing.core.debug.FileParseGoldenComparator.Counts(pageCount,result.candidates().size()),diagnosticEvidence,decisions);
        io.saasforge.fileparsing.core.transform.FileParseProjectionBounds.requireEnvelope(outcome.toJson(),plan.limits());
        return outcome;
    }
    private FileParseDebugTechnicalFile prepareInput(FileParseDebugExecution execution,FileParseDebugTechnicalPlan.CallSelection choice,
            FileParseDebugTechnicalPlan.Call call,FileParseArtifact source,byte[] bytes,int limit,long maximumPixels) {
        return new FileParseDebugInputPreparer(owners,files,recipes).image(execution,choice,call,source,bytes,limit,maximumPixels,call.pageIndex(),false);
    }

    private static boolean isAi(FileParseDebugTechnicalPlan.Call call) { return java.util.Set.of("builtin.document-multimodal-ai-extract-v1","structured-text.ai-extract").contains(call.extraction().processorCode()); }
    private static FileParseArtifact artifact(FileParseVerifiedDebugSource source,Long id) {
        return source.artifacts().stream().filter(v -> v.artifactId().equals(id)).findFirst().orElseThrow();
    }
    private static String blockingCode(List<FileParseDebugOutcome.Issue> issues) {
        return issues.stream().filter(FileParseDebugOutcome.Issue::blocking).map(FileParseDebugOutcome.Issue::code).findFirst().orElse(null);
    }

}
