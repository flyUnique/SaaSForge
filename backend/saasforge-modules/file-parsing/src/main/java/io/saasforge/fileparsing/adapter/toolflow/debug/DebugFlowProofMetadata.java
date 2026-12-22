package io.saasforge.fileparsing.adapter.toolflow.debug;

import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseAtomicPageProjection;
import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowNativeProofVerifier;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowDefinitionIndex;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeInspectionRegistry;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugFlowFileMetadata;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseAtomicExtractionTool;
import io.saasforge.fileparsing.port.toolflow.FileParseAtomicPreprocessTool;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofMetadataPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowTargetBindingPort;
import io.saasforge.ocr.domain.OcrNativeRecognitionCall;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/** Owning SQL facts only. A historical graph never acquires a child lease, reads a File body or dispatches a provider. */
public final class DebugFlowProofMetadata implements FileParseFlowProofMetadataPort {
    private final DebugFlowOwnerAdapter owners;
    private final java.util.function.Supplier<DebugFlowSourceAccess> access;
    private final FileParseDebugRepository repository;
    private final DebugFlowRetainedFileProof retained;
    private final java.util.function.Supplier<DebugFlowRetainedFileReuse> reuse;
    private final FileParseFlowNativeInspectionRegistry inspection;
    private final FileParseFlowTargetBindingPort targets;
    private final FileParseToolRegistry tools;
    private final Optional<OcrNativeRecognitionRepository> ocr;
    private final Optional<AiNativeModelRepository> ai;
    private final String fileBinding;
    public DebugFlowProofMetadata(DebugFlowOwnerAdapter owners,java.util.function.Supplier<DebugFlowSourceAccess> access,FileParseDebugRepository repository,DebugFlowRetainedFileProof retained,
            java.util.function.Supplier<DebugFlowRetainedFileReuse> reuse,FileParseFlowNativeInspectionRegistry inspection,FileParseFlowTargetBindingPort targets,FileParseToolRegistry tools,
            Optional<OcrNativeRecognitionRepository> ocr,Optional<AiNativeModelRepository> ai,String fileBinding) {
        this.owners=Objects.requireNonNull(owners);this.access=Objects.requireNonNull(access);this.repository=Objects.requireNonNull(repository);this.retained=Objects.requireNonNull(retained);
        this.reuse=Objects.requireNonNull(reuse);this.inspection=Objects.requireNonNull(inspection);this.targets=Objects.requireNonNull(targets);this.tools=Objects.requireNonNull(tools);
        this.ocr=Objects.requireNonNull(ocr);this.ai=Objects.requireNonNull(ai);this.fileBinding=io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.digest(fileBinding);
    }
    @Override public boolean supports(FileParseFlowOwner.Kind kind) {return kind==FileParseFlowOwner.Kind.DEBUG_CASE;}
    @Override public void verifyOwner(FileParseFlowRuntimeRecords.FlowRunSnapshot run) {owners.metadataForProof(run);}
    @Override public Session open(FileParseFlowProofRepository.Snapshot snapshot,FileParseFlowPlan plan) {
        var run=snapshot.run();var selected=owners.metadataForProof(run);var owner=(FileParseFlowOwner.DebugOwner)run.owner();
        var definition=DebugFlowInvocationBindings.frozen(selected,owner);
        require(definition.binding()!=null && definition.binding().plan().digest().equals(plan.digest()) && run.planDigest().equals(plan.digest()) && plan.stageCode()==owner.toolStage());
        var target=selected.plan().target().definition();
        var request=new FileParseFlowCompileRequest(plan.definition(),plan.stageCode(),plan.inputSchema(),ExpressionScopeKey.app(owner.scope().sourceAppId()),target.profileCode(),target.versionNo(),plan.limits(),FileParseFlowCompileRequest.Mode.VALIDATE);
        require(targets.matchesPinned(request,plan) && same(run.planSnapshot().json().path("targetBindings"),JsonContractSupport.strictMapper().valueToTree(plan.targetReferences())));
        var scope=new FileParseDebugRecords.Scope(owner.scope().tenantId(),owner.scope().sourceAppId());
        var nativeRun=repository.findRun(scope,owner.runId()).orElseThrow(DebugFlowProofMetadata::invalid);
        var cases=repository.pageRunCases(scope,nativeRun.runId(),0,100).stream().filter(value->value.runCaseId().equals(owner.runCaseId())).toList();require(cases.size()==1);
        var metadata=access.get().sourceMetadata(nativeRun,cases.getFirst(),run.executionRef());
        require(metadata.revision().revisionId().equals(selected.revision().revisionId()) && metadata.source().sourceDigest().equals(selected.plan().sourceDigest()) && metadata.source().scope().equals(scope));
        var pins=repository.pinnedDependencies(scope,FileParseDebugRecords.OwnerType.RUN,nativeRun.runId());require(pins.containsAll(metadata.source().pinDependencies()));
        return new Verification(snapshot,plan,selected,nativeRun,cases.getFirst(),metadata,pins);
    }
    private final class Verification implements Session {
        final FileParseFlowProofRepository.Snapshot snapshot;final FileParseFlowPlan plan;final DebugFlowOwnerAdapter.Selected selected;
        final FileParseDebugRecords.Run run;final FileParseDebugRecords.RunCase item;final DebugFlowSourceAccess.SourceMetadata metadata;
        final List<FileParseDebugRecords.Dependency> pins;final FileParseFlowNativeProofVerifier nativeFacts;
        final Map<String,FileParseFlowNodeDefinition> definitions;
        Verification(FileParseFlowProofRepository.Snapshot snapshot,FileParseFlowPlan plan,DebugFlowOwnerAdapter.Selected selected,FileParseDebugRecords.Run run,
                FileParseDebugRecords.RunCase item,DebugFlowSourceAccess.SourceMetadata metadata,List<FileParseDebugRecords.Dependency> pins) {
            this.snapshot=snapshot;this.plan=plan;this.selected=selected;this.run=run;this.item=item;this.metadata=metadata;this.pins=List.copyOf(pins);
            nativeFacts=new FileParseFlowNativeProofVerifier(snapshot,inspection);definitions=FileParseFlowDefinitionIndex.of(plan.definition().body());
        }
        @Override public List<FileParseFlowProof.Dependency> verifySourceReuse(FileParseFlowRuntimeRecords.DecisionSnapshot receipt) {return reuse.get().verify(snapshot,receipt);}
        @Override public Invocation verifyInvocation(FileParseFlowRuntimeRecords.NodeSnapshot node,FileParseFlowRuntimeRecords.AttemptSnapshot attempt,FileParseToolInput declared,FileParseToolResult accepted) {
            require(declared.artifacts().isEmpty() && definitions.get(node.nodePath()) instanceof FileParseFlowNodeDefinition.Tool);
            var definition=(FileParseFlowNodeDefinition.Tool)definitions.get(node.nodePath());var tool=tools.require(definition.tool().code(),definition.tool().version());var pin=plan.targetBindings().get(definition.id());
            require(pin!=null && pin.consumerAppId().equals(snapshot.run().owner().scope().sourceAppId()) && pin.parametersDigest().equals(digest(declared.parameters())));
            var tree=JsonContractSupport.strictMapper().valueToTree(declared.values());
            var source=source(tool instanceof FileParseAtomicPreprocessTool || tree.has("source")?tree.path("source"):tree.at("/page/source"));
            var dependencies=new ArrayList<FileParseFlowProof.Dependency>();
            if(tool instanceof FileParseAtomicExtractionTool extraction && tree.has("source")) {
                require(extraction.extractionKind()!=FileParseAtomicExtractionTool.Kind.NATIVE);
                var page=tree.path("page");var anchor=source(page.path("source"));
                if(!anchor.reference().equals(source.reference())) {
                    source=DebugFlowDerivedSources.require(snapshot.run(),page,JsonContractSupport.strictMapper().convertValue(tree.path("source"),new tools.jackson.core.type.TypeReference<Map<String,Object>>(){}),
                            reference->this.source(JsonContractSupport.strictMapper().valueToTree(reference)),retained);
                    dependencies.addAll(dependencies(anchor));
                }
            }
            dependencies.addAll(dependencies(source));
            var observed=nativeFacts.verify(node,attempt);var outputs=new LinkedHashMap<Long,FileParseDebugTechnicalFile>();var data=new LinkedHashMap<Long,FileParseDebugFlowFileMetadata>();
            require(new HashSet<>(accepted.createdArtifactIds()).size()==accepted.createdArtifactIds().size());
            for(Long id:accepted.createdArtifactIds()) {
                var file=repository.findTechnicalFile(run.scope(),run.runId(),item.runCaseId(),id).orElseThrow(DebugFlowProofMetadata::invalid);
                require(file.side()==selected.plan().side() && file.planDigest().equals(selected.plan().digest()) && file.rootCode().equals(selected.root().rootCode())
                        && file.callDigest().equals(plan.digest()) && file.flowAttemptId()!=null && pins.containsAll(file.dependencies()));
                var original=retained.original(file);var call=original.fileObservation().preparation();
                require(original.snapshot().run().id().equals(snapshot.run().id()) && original.node().id().equals(node.id())
                        && observed.stream().anyMatch(value->value.preparation().reference().kind().equals(DebugNativeFileCall.KIND) && value.preparation().reference().id().equals(call.reference().id())
                            && value.outcome() instanceof NativeCallOutcome.KnownReturned)
                        && call.plan().targetCode().equals(DebugNativeFileCall.TARGET) && call.plan().targetVersion().equals("1") && call.plan().targetBindingDigest().equals(fileBinding));
                outputs.put(id,file);data.put(id,original.metadata());dependencies.add(new FileParseFlowProof.Dependency("DEBUG_TECHNICAL_FILE",id,"OUTPUT",file.digest()));
            }
            for(var value:observed)if(!value.preparation().reference().kind().equals(DebugNativeFileCall.KIND)) {
                var call=value.preparation().plan();
                require(tool instanceof FileParseAtomicExtractionTool && call.targetCode().equals(pin.targetCode()) && call.targetVersion().equals(pin.targetVersion()) && call.targetBindingDigest().equals(pin.bindingDigest()));
            }
            long returnedFiles=observed.stream().filter(value->value.preparation().reference().kind().equals(DebugNativeFileCall.KIND) && value.outcome() instanceof NativeCallOutcome.KnownReturned).count();
            require(returnedFiles==outputs.size());
            if(accepted.failure()!=null && accepted.failure().kind()!=FileParseToolResult.FailureKind.CONTENT) {
                require(accepted.failure().kind()!=FileParseToolResult.FailureKind.UNKNOWN);
                for(var value:observed)if(value.outcome() instanceof NativeCallOutcome.KnownFailure failure)require(failure.failure().equals(accepted.failure()));
                return new Invocation(declared,dependencies);
            }
            if(tool instanceof FileParseAtomicPreprocessTool preprocess)verifyPreprocess(preprocess,source,accepted,outputs,data);
            else if(tool instanceof FileParseAtomicExtractionTool extraction)verifyExtraction(node,extraction,source,declared,accepted,outputs,data,observed,pin,dependencies);
            else throw invalid();
            return new Invocation(declared,dependencies);
        }
        void verifyPreprocess(FileParseAtomicPreprocessTool tool,DebugFlowToolSources.Source source,FileParseToolResult accepted,Map<Long,FileParseDebugTechnicalFile> outputs,Map<Long,FileParseDebugFlowFileMetadata> data) {
            require(accepted.failure()==null && outputs.size()==1);var file=outputs.values().iterator().next();var output=data.get(file.id());
            require(output.sourceArtifactId().equals(source.original().artifactId()) && output.inputDigest().equals(source.digest())
                    && Objects.equals(output.parentTechnicalFileId(),source.derived()==null?null:source.derived().id()) && same(JsonContractSupport.strictMapper().valueToTree(output.attributes().get("operation")),JsonContractSupport.strictMapper().valueToTree(tool.operation())));
            if(tool.descriptor().code().equals("pdf.inspect")) {
                require(file.role()==Role.EVIDENCE && same(accepted.value().path("source"),JsonContractSupport.strictMapper().valueToTree(source.reference())));
                var nativeMetadata=JsonContractSupport.strictMapper().valueToTree(output.attributes().get("nativeMetadata"));
                require(accepted.value().path("pageCount").equals(nativeMetadata.path("pageCount")) && accepted.value().path("pages").size()==accepted.value().path("pageCount").intValue());
                for(int page=0;page<accepted.value().path("pages").size();page++)require(accepted.value().path("pages").get(page).path("pageIndex").intValue()==page);
            } else {
                require(same(accepted.value().path("artifact"),reference(file)));
                if(tool.descriptor().code().equals("pdf.native-text"))require(file.role().nativeContent() && accepted.value().path("textLength").equals(JsonContractSupport.strictMapper().valueToTree(output.attributes().get("nativeMetadata")).path("textLength")));
                else require(file.role().image() || tool.descriptor().code().equals("zip.member"));
            }
        }
        void verifyExtraction(FileParseFlowRuntimeRecords.NodeSnapshot node,FileParseAtomicExtractionTool tool,DebugFlowToolSources.Source source,FileParseToolInput input,FileParseToolResult accepted,
                Map<Long,FileParseDebugTechnicalFile> outputs,Map<Long,FileParseDebugFlowFileMetadata> data,List<FileParseFlowNativeProofVerifier.Observation> observed,
                FileParseFlowToolTargetBinding pin,List<FileParseFlowProof.Dependency> dependencies) {
            var providers=observed.stream().filter(value->!value.preparation().reference().kind().equals(DebugNativeFileCall.KIND)).toList();
            var extracted=outputs.values().stream().filter(value->value.role()==Role.EXTRACTED_JSON).toList();
            var output=extracted.isEmpty()?null:data.get(extracted.getFirst().id());
            var saved=output==null?null:output.attributes().get("savedRawSource");var inherited=output==null?null:output.attributes().get("retainedRawSource");
            FileParseAtomicPageProjection.Result projected=null;DebugFlowToolSources.Source expectedOutputSource=source;
            if(tool.extractionKind()==FileParseAtomicExtractionTool.Kind.NATIVE) {
                require(providers.isEmpty());var text=source(JsonContractSupport.strictMapper().valueToTree(input.values()).at("/page/nativeText"));dependencies.addAll(dependencies(text));expectedOutputSource=text;
                require(same(accepted.value().path("raw"),JsonContractSupport.strictMapper().valueToTree(text.reference())));
            } else if(saved!=null || inherited!=null) {
                require(providers.isEmpty() && (saved==null || run.mode()==FileParseDebugRecords.Mode.RULE_REPLAY));
                var raw=source(JsonContractSupport.strictMapper().valueToTree(saved==null?inherited:saved));dependencies.addAll(dependencies(raw));
                require(same(accepted.value().path("raw"),JsonContractSupport.strictMapper().valueToTree(raw.reference()))
                        && same(JsonContractSupport.strictMapper().valueToTree(output.attributes().get("projectionImplementation")),JsonContractSupport.strictMapper().valueToTree(FileParseAtomicPageProjection.implementationDigest())));
                if(raw.derived()!=null)retained.verifyInput(raw.derived(),plan,snapshot.run(),node,input);
                else require(selected.root().replayInputs().stream().anyMatch(value->value.artifactId().equals(raw.original().artifactId()) && io.saasforge.fileparsing.core.debug.FileParseDebugReplayInputs.coversSinglePage(selected.root(),value,source.original().artifactId())
                        && value.role()==(tool.extractionKind()==FileParseAtomicExtractionTool.Kind.MULTIMODAL?FileParseArtifactRole.AI_RAW:FileParseArtifactRole.OCR_RAW)));
            } else {
                require(providers.size()==1);var provider=providers.getFirst();var call=provider.preparation().plan();
                require(provider.outcome() instanceof NativeCallOutcome.KnownReturned && call.targetCode().equals(pin.targetCode()) && call.targetVersion().equals(pin.targetVersion()) && call.targetBindingDigest().equals(pin.bindingDigest()));
                var role=tool.extractionKind()==FileParseAtomicExtractionTool.Kind.MULTIMODAL?Role.AI_RAW:Role.OCR_RAW;
                var raws=outputs.values().stream().filter(value->value.role()==role).toList();require(raws.size()==1);var raw=raws.getFirst();
                require(same(accepted.value().path("raw"),reference(raw)) && data.get(raw.id()).nativeSource()!=null && data.get(raw.id()).nativeSource().equals(provider.preparation().reference()));
                expectedOutputSource=new DebugFlowToolSources.Source(source.original(),raw,null,null,null);
                var projector=new DebugPageProjection(JsonContractSupport.strictMapper());
                if(tool.extractionKind()==FileParseAtomicExtractionTool.Kind.MULTIMODAL) {
                    var fact=ai.orElseThrow(DebugFlowProofMetadata::invalid).find(run.scope().tenantId(),run.scope().sourceAppId(),provider.preparation().reference().id()).orElseThrow(DebugFlowProofMetadata::invalid);
                    require(fact.result()!=null && fact.call().media().size()==1);var media=fact.call().media().getFirst().identity();
                    require(media.mediaId().equals(source.derived()==null?source.original().artifactId():source.derived().fileId()) && media.checksumSha256().equals(source.digest())
                            && media.contentType().equals(source.contentType()) && Objects.equals(media.width(),source.width()) && Objects.equals(media.height(),source.height()));
                    fact.call().validateRequest(fact.request());projected=projector.ai(source.original(),source.derived(),raw,fact.result(),fact.request().responseSchema());
                } else {
                    var fact=ocr.orElseThrow(DebugFlowProofMetadata::invalid).find(run.scope().tenantId(),run.scope().sourceAppId(),provider.preparation().reference().id()).orElseThrow(DebugFlowProofMetadata::invalid);
                    require(fact.result()!=null && fact.call().source().equals(new OcrNativeRecognitionCall.Source(source.fileCode(),source.digest(),source.contentType(),source.width(),source.height())));
                    projected=tool.extractionKind()==FileParseAtomicExtractionTool.Kind.LAYOUT?projector.layout(source.original(),source.derived(),raw,fact.result(),JsonContractSupport.strictMapper().valueToTree(input.parameters().get("layoutRules"))):projector.ocr(source.original(),source.derived(),raw,fact.result());
                }
            }
            if(projected!=null && projected.failure()!=null) {
                require(accepted.failure()!=null && accepted.failure().kind()==FileParseToolResult.FailureKind.CONTENT && accepted.failure().code().equals(projected.failure().code()) && accepted.failure().contentReasons().equals(projected.failure().contentReasons()));
                var evidence=outputs.values().stream().filter(value->value.role()==Role.EVIDENCE).toList();require(evidence.size()==1 && evidence.getFirst().digest().equals(digest(projected)) && accepted.failure().evidenceArtifactIds().contains(evidence.getFirst().id()));return;
            }
            if(output!=null)require(output.sourceArtifactId().equals(expectedOutputSource.original().artifactId()) && output.inputDigest().equals(expectedOutputSource.digest())
                    && Objects.equals(output.parentTechnicalFileId(),expectedOutputSource.derived()==null?null:expectedOutputSource.derived().id()));
            require(accepted.failure()==null && extracted.size()==1 && same(accepted.value().path("page"),JsonContractSupport.strictMapper().valueToTree(input.values().get("page")))
                    && same(accepted.value().path("extracted"),reference(extracted.getFirst())) && extracted.getFirst().digest().equals(digest(accepted.value().path("candidate")))
                    && accepted.value().path("projectionDigest").asString().equals(output.attributes().get("projectionDigest"))
                    && digest(accepted.value().path("fieldEvidence")).equals(digest(output.attributes().get("fieldEvidence"))));
            if(projected!=null)require(projected.digest().equals(accepted.value().path("projectionDigest").asString()) && same(projected.candidate(),accepted.value().path("candidate")) && digest(projected.fieldEvidence()).equals(digest(accepted.value().path("fieldEvidence"))));
        }
        DebugFlowToolSources.Source source(JsonNode reference) {
            require(reference.isObject() && reference.size()==2 && reference.path("checksumSha256").isString());var checksum=reference.path("checksumSha256").asString();
            FileParseDebugTechnicalFile file=null;Long id;
            if(reference.has("debugTechnicalFileId")) {
                id=id(reference.path("debugTechnicalFileId"));file=io.saasforge.fileparsing.application.debug.FileParseDebugRetainedTechnicalFiles.find(repository,run,item,id,selected.plan().sourceRequestId(),pins).orElseThrow(DebugFlowProofMetadata::invalid);
                require(file.scope().equals(run.scope()) && file.side()==selected.plan().side() && file.rootCode().equals(selected.root().rootCode()) && file.planDigest().equals(selected.plan().digest()) && file.digest().equals(checksum) && pins.containsAll(file.dependencies()));retained.verify(file);id=file.sourceArtifactId();
            } else {require(reference.has("artifactId"));id=id(reference.path("artifactId"));}
            final Long anchor=id;var values=metadata.source().artifacts().stream().filter(value->value.artifactId().equals(anchor)).toList();require(values.size()==1);var original=values.getFirst();
            require(original.tenantId().equals(run.scope().tenantId()) && original.sourceAppId().equals(run.scope().sourceAppId()) && original.requestId().equals(selected.plan().sourceRequestId())
                    && (selected.root().pageArtifactIds().contains(anchor) || selected.root().replayInputs().stream().anyMatch(value->value.artifactId().equals(anchor) || value.sourceArtifactIds().contains(anchor))));
            require(file==null?original.checksumSha256().equals(checksum):file.sourceArtifactId().equals(original.artifactId()) && file.sourceDigest().equals(original.checksumSha256()) && file.sourceRequestId().equals(original.requestId()));
            var media=metadata.source().media().stream().filter(value->value.artifactId().equals(original.artifactId())).findFirst().orElse(null);
            return new DebugFlowToolSources.Source(original,file,file==null?(media==null?original.width():media.width()):file.media().width(),file==null?(media==null?original.height():media.height()):file.media().height(),file==null?null:file.geometry());
        }
        List<FileParseFlowProof.Dependency> dependencies(DebugFlowToolSources.Source source) {
            var values=new ArrayList<FileParseFlowProof.Dependency>();values.add(new FileParseFlowProof.Dependency("ARTIFACT",source.original().artifactId(),"SOURCE",source.original().checksumSha256()));
            if(source.derived()!=null)values.add(new FileParseFlowProof.Dependency("DEBUG_TECHNICAL_FILE",source.derived().id(),"SOURCE",source.derived().digest()));return values;
        }
    }
    private static JsonNode reference(FileParseDebugTechnicalFile file) {return JsonContractSupport.strictMapper().valueToTree(Map.of("debugTechnicalFileId",file.id().toString(),"checksumSha256",file.digest()));}
    private static Long id(JsonNode value) {require(value.isString());return io.saasforge.common.id.InternalIdStrings.requirePositive(value.asString());}
    private static boolean same(JsonNode left,JsonNode right) {return digest(left).equals(digest(right));}
    private static String digest(Object value) {return CanonicalJson.sha256Hex(value instanceof JsonNode node?node:JsonContractSupport.strictMapper().valueToTree(value));}
    private static void require(boolean valid) {if(!valid)throw invalid();}
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("DEBUG_FLOW_NATIVE_PROOF_INVALID");}
}
