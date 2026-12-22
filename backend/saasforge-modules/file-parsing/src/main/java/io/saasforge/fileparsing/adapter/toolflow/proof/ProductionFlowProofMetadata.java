package io.saasforge.fileparsing.adapter.toolflow.proof;

import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseAtomicPageProjection;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionArtifacts;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowNativeProofVerifier;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowDefinitionIndex;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeInspectionRegistry;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseAtomicExtractionTool;
import io.saasforge.fileparsing.port.toolflow.FileParseAtomicPreprocessTool;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofMetadataPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository;
import io.saasforge.ocr.domain.OcrNativeRecognitionCall;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Metadata-only production proof adapter. Native RAW is read from its owning SQL ledger, never from File or a supplier. */
public final class ProductionFlowProofMetadata implements FileParseFlowProofMetadataPort {
    private final ObjectMapper json;
    private final FileParseArtifactRepository artifacts;
    private final FileParseFlowPreprocessRepository preprocess;
    private final OcrNativeRecognitionRepository ocr;
    private final AiNativeModelRepository ai;
    private final FileParseFlowNativeInspectionRegistry inspection;
    private final FileParseToolRegistry tools;
    private final Consumer<FileParseFlowRuntimeRecords.FlowRunSnapshot> owners;
    private final BiConsumer<FileParseFlowRuntimeRecords.FlowRunSnapshot, FileParseFlowPlan> targets;
    public ProductionFlowProofMetadata(ObjectMapper json, FileParseArtifactRepository artifacts, FileParseFlowPreprocessRepository preprocess,
            OcrNativeRecognitionRepository ocr, AiNativeModelRepository ai, FileParseFlowNativeInspectionRegistry inspection,
            FileParseToolRegistry tools, Consumer<FileParseFlowRuntimeRecords.FlowRunSnapshot> owners,
            BiConsumer<FileParseFlowRuntimeRecords.FlowRunSnapshot, FileParseFlowPlan> targets) {
        this.json = Objects.requireNonNull(json); this.artifacts = Objects.requireNonNull(artifacts); this.preprocess = Objects.requireNonNull(preprocess);
        this.ocr = Objects.requireNonNull(ocr); this.ai = Objects.requireNonNull(ai); this.inspection = Objects.requireNonNull(inspection);
        this.tools = Objects.requireNonNull(tools); this.owners = Objects.requireNonNull(owners); this.targets = Objects.requireNonNull(targets);
    }
    @Override public void verifyOwner(FileParseFlowRuntimeRecords.FlowRunSnapshot run) { owners.accept(run); }
    @Override public Session open(FileParseFlowProofRepository.Snapshot snapshot, FileParseFlowPlan plan) {
        require(!(snapshot.run().owner() instanceof FileParseFlowOwner.DebugOwner));
        targets.accept(snapshot.run(), plan);
        require(snapshot.run().planSnapshot().json().path("targetBindings").equals(JsonContractSupport.canonicalTree(json.valueToTree(plan.targetReferences()))));
        return new Verification(snapshot, plan);
    }
    private final class Verification implements Session {
        final FileParseFlowProofRepository.Snapshot snapshot;
        final FileParseFlowPlan plan;
        final FileParseExecutionScope scope;
        final Map<String, FileParseFlowNodeDefinition> definitions;
        final FileParseFlowNativeProofVerifier nativeFacts;
        Verification(FileParseFlowProofRepository.Snapshot snapshot, FileParseFlowPlan plan) {
            this.snapshot = snapshot; this.plan = plan;
            var owner = snapshot.run().owner(); Long requestId = owner instanceof FileParseFlowOwner.StageOwner stage ? stage.requestId() : ((FileParseFlowOwner.UnitOwner) owner).requestId();
            scope = new FileParseExecutionScope(owner.scope().tenantId(), owner.scope().sourceAppId(), requestId);
            definitions = FileParseFlowDefinitionIndex.of(plan.definition().body()); nativeFacts = new FileParseFlowNativeProofVerifier(snapshot, inspection);
        }
        @Override public Invocation verifyInvocation(FileParseFlowRuntimeRecords.NodeSnapshot node, FileParseFlowRuntimeRecords.AttemptSnapshot attempt,
                FileParseToolInput declared, FileParseToolResult accepted) {
            require(definitions.get(node.nodePath()) instanceof FileParseFlowNodeDefinition.Tool);
            var definition = (FileParseFlowNodeDefinition.Tool) definitions.get(node.nodePath());
            var tool = tools.require(definition.tool().code(), definition.tool().version()); var pin = plan.targetBindings().get(definition.id());
            require(pin != null && pin.consumerAppId().equals(scope.sourceAppId()) && pin.toolCode().equals(tool.descriptor().code())
                    && pin.toolVersion().equals(tool.descriptor().version()) && pin.parametersDigest().equals(digest(declared.parameters())));
            var inputTree = json.valueToTree(declared.values()); var sources = new ArrayList<FileParseArtifact>();
            if (tool instanceof FileParseAtomicPreprocessTool) sources.add(artifact(inputTree.path("source")));
            else if (tool instanceof FileParseAtomicExtractionTool extraction) {
                var page = inputTree.path("page");var anchor=artifact(page.path("source"));
                require(extraction.extractionKind()!=FileParseAtomicExtractionTool.Kind.NATIVE || !inputTree.has("source"));
                var source=inputTree.has("source")?artifact(inputTree.path("source")):anchor;sources.add(source);
                if(!source.artifactId().equals(anchor.artifactId()))io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowDerivedSourceProof.verify(snapshot.run(),anchor,source,preprocess,artifacts);
                require(source.pageIndex() == null || source.pageIndex() == page.path("pageIndex").intValue());
                if (extraction.extractionKind() == FileParseAtomicExtractionTool.Kind.NATIVE) {
                    var text = artifact(page.path("nativeText")); if (!source.artifactId().equals(text.artifactId())) sources.add(text);
                }
            } else if(tool instanceof io.saasforge.fileparsing.port.toolflow.FileParseRemoteTool)
                sources.addAll(io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteToolInputs.resolve(scope,declared,tool.descriptor().inputSchema(),artifacts));
            else throw new IllegalArgumentException("FLOW_NATIVE_TOOL_PROOF_UNAVAILABLE");
            var observed = nativeFacts.verify(node, attempt); require(!observed.isEmpty());
            var dependencies = new ArrayList<FileParseFlowProof.Dependency>();
            sources.forEach(source -> dependencies.add(dependency(source, "SOURCE")));
            if(tool instanceof FileParseAtomicExtractionTool && inputTree.has("source")) {
                var anchor=artifact(inputTree.path("page").path("source"));
                if(sources.stream().noneMatch(value->value.artifactId().equals(anchor.artifactId())))dependencies.add(dependency(anchor,"SOURCE"));
            }
            var outputs = new LinkedHashMap<Long, FileParseFlowPreprocessRepository.NativeFact>(); boolean primary = false;
            for (var observation : observed) {
                var call = observation.preparation().plan();
                if (call.targetCode().equals(pin.targetCode()) && call.targetVersion().equals(pin.targetVersion()) && call.targetBindingDigest().equals(pin.bindingDigest())) primary = true;
                if (observation.outcome() instanceof NativeCallOutcome.KnownFailure failure) {
                    require(accepted.failure() != null && accepted.failure().equals(failure.failure())); continue;
                }
                if (call.nativeKind().equals("PREPROCESS_UNIT")) {
                    if (tool instanceof FileParseAtomicExtractionTool) {
                        var writer = FileParseExtractionArtifacts.outputIdentity();
                        require(call.targetCode().equals(writer.code()) && call.targetVersion().equals(writer.version()) && call.targetBindingDigest().equals(writer.digest()));
                    }
                    if(tool instanceof io.saasforge.fileparsing.port.toolflow.FileParseRemoteTool) {
                        var writer=io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteArtifacts.outputIdentity();
                        require(call.targetCode().equals(writer.code()) && call.targetVersion().equals(writer.version()) && call.targetBindingDigest().equals(writer.digest()));
                    }
                    var nativeOutput = publication(node, observation);
                    var output = nativeOutput.unit().result().artifact(); require(outputs.putIfAbsent(output.artifactId(), nativeOutput) == null);
                    dependencies.add(dependency(output, "OUTPUT"));
                    var source = requiredArtifact(nativeOutput.unit().plan().sourceArtifactId()); dependencies.add(dependency(source, "SOURCE"));
                }
            }
            require(primary && new HashSet<>(accepted.createdArtifactIds()).size() == accepted.createdArtifactIds().size()
                    && outputs.keySet().equals(new HashSet<>(accepted.createdArtifactIds())));
            if (tool instanceof FileParseAtomicPreprocessTool nativeTool) verifyPreprocess(nativeTool, sources.getFirst(), accepted, outputs);
            else if(tool instanceof io.saasforge.fileparsing.port.toolflow.FileParseRemoteTool remote) {
                verifyRemote(remote,sources,declared,accepted,observed,outputs,pin);
                return new Invocation(declared,dependencies);
            } else verifyExtraction((FileParseAtomicExtractionTool) tool, sources, declared, accepted, observed, outputs, pin);
            return new Invocation(new FileParseToolInput(declared.values(), declared.parameters(), sources), dependencies);
        }
        void verifyRemote(io.saasforge.fileparsing.port.toolflow.FileParseRemoteTool tool,List<FileParseArtifact> sources,FileParseToolInput input,
                FileParseToolResult accepted,List<FileParseFlowNativeProofVerifier.Observation> observed,Map<Long,FileParseFlowPreprocessRepository.NativeFact> outputs,
                io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding pin) {
            require(pin.kind()==io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding.Kind.REMOTE_TOOL);
            var producers=observed.stream().filter(o->o.preparation().reference().kind().equals(tool.producer().nativeKind())).toList();
            require(producers.size()==1 && observed.size()==outputs.size()+1);var producer=producers.getFirst();
            if(producer.outcome() instanceof NativeCallOutcome.KnownFailure failed) {
                require(outputs.isEmpty() && accepted.failure()!=null && accepted.failure().equals(failed.failure()));return;
            }
            require(producer.outcome() instanceof NativeCallOutcome.KnownReturned);
            var original=JsonContractSupport.readContract(((NativeCallOutcome.KnownReturned)producer.outcome()).value(),io.saasforge.fileparsing.core.toolflow.remote.FileParseToolCompletion.class);
            require(original.identity().owner().equals(snapshot.run().owner()) && original.identity().flowRunId().equals(snapshot.run().id())
                && original.identity().toolCode().equals(tool.descriptor().code()) && original.identity().toolVersion().equals(tool.descriptor().version())
                && original.outputs().size()==outputs.size());
            var published=new LinkedHashMap<String,io.saasforge.fileparsing.core.toolflow.proof.AcceptedArtifactRef>();
            for(var remote:original.outputs()) {
                var matches=outputs.values().stream().filter(f->remote.slotCode().equals(f.returnedArtifact().metadata().get("remoteSlot"))).toList();
                require(matches.size()==1 && !sources.isEmpty());var fact=matches.getFirst();var local=fact.unit().result().artifact();var returned=remote.artifact();var metadata=fact.returnedArtifact().metadata();
                require(fact.unit().plan().sourceArtifactId().equals(sources.getFirst().artifactId()) && metadata.get("remoteFileCode").equals(returned.fileCode())
                    && metadata.get("nativeCompletionDigest").equals(digest(original)) && metadata.get("remoteNativeId").equals(original.identity().nativeReference().id().toString())
                    && metadata.get("remoteNativeKind").equals(original.identity().nativeReference().kind()) && local.artifactRole().name().equals(returned.artifactRole())
                    && local.contentType().equals(returned.contentType()) && local.sizeBytes()==returned.sizeBytes() && local.checksumSha256().equals(returned.checksumSha256())
                    && Objects.equals(tool.outputGeometry(input,sources.getFirst(),remote),fact.unit().result().geometry()));
                var prepared=fact.returnedArtifact();
                published.put(remote.slotCode(),new io.saasforge.fileparsing.core.toolflow.proof.AcceptedArtifactRef(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef(snapshot.run().owner().scope(),snapshot.run().id()),
                    io.saasforge.fileparsing.core.toolflow.proof.AcceptedArtifactRef.ReferenceKind.PRODUCTION_ARTIFACT,local.artifactId(),prepared.nativeReference(),fact.unit().plan().digest(),local.artifactRole(),local.fileCode(),local.contentType(),local.sizeBytes(),local.checksumSha256(),local.pageIndex(),fact.unit().result().geometry()));
            }
            io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteToolProjection.verify(tool,input,original,Map.copyOf(published),accepted);
        }
        FileParseFlowPreprocessRepository.NativeFact publication(FileParseFlowRuntimeRecords.NodeSnapshot node, FileParseFlowNativeProofVerifier.Observation observation) {
            var nativeRef = observation.preparation().reference(); var fact = preprocess.find(scope, nativeRef.id()).orElseThrow(ProductionFlowProofMetadata::rejected);
            var unit = fact.unit(); var prepared = fact.returnedArtifact(); var output = unit.result();
            require(unit.state() == FileParsePreprocessUnit.State.SUCCEEDED && output != null && prepared != null && fact.reservedOutput() != null
                    && fact.publishedByAttemptId() != null && unit.context().scope().equals(scope)
                    && fact.callPlan().equals(observation.preparation().plan()) && fact.callIdentity().equals(observation.preparation().callIdentity())
                    && fact.producerAttemptId().equals(observation.producer().id()) && fact.producer().run().runId().equals(snapshot.run().id())
                    && fact.producer().nodeId().equals(node.id()) && prepared.preparedAttemptId().equals(fact.producerAttemptId()) && prepared.preparedBy().equals(fact.producer())
                    && snapshot.attempts().stream().anyMatch(a -> a.id().equals(fact.publishedByAttemptId()) && a.nodeId().equals(node.id()))
                    && output.planDigest().equals(unit.plan().digest()) && prepared.nativePlanDigest().equals(unit.plan().digest())
                    && output.unitId().equals(unit.id()) && digest(output.artifact()).equals(digest(requiredArtifact(output.artifact().artifactId()))));
            var source = requiredArtifact(unit.plan().sourceArtifactId()); var artifact = output.artifact(); var reservation = fact.reservedOutput();
            require(unit.plan().inputDigest().equals(source.checksumSha256()) && prepared.sourceArtifactId().equals(source.artifactId())
                    && prepared.sourceDigest().equals(source.checksumSha256()) && artifact.checksumSha256().equals(prepared.checksumSha256())
                    && artifact.fileCode().equals(prepared.fileCode()) && artifact.sizeBytes() == prepared.sizeBytes()
                    && artifact.contentType().equals(prepared.contentType()) && artifact.artifactRole() == prepared.outputRole()
                    && artifact.checksumSha256().equals(reservation.checksumSha256()) && artifact.sizeBytes() == reservation.sizeBytes()
                    && artifact.contentType().equals(reservation.contentType()) && Objects.equals(output.geometry(), reservation.geometry())
                    && Objects.equals(output.geometry(), prepared.geometry()) && digest(prepared.metadata()).equals(digest(reservation.metadata())));
            if (output.geometry() != null && source.width() != null) require(output.geometry().sourceWidth() == source.width()
                    && output.geometry().sourceHeight() == source.height());
            return fact;
        }
        void verifyPreprocess(FileParseAtomicPreprocessTool tool, FileParseArtifact source, FileParseToolResult result,
                Map<Long, FileParseFlowPreprocessRepository.NativeFact> outputs) {
            if (result.failure() != null) return;
            require(outputs.size() == 1); var fact = outputs.values().iterator().next();
            require(fact.unit().plan().sourceArtifactId().equals(source.artifactId()) && fact.unit().plan().outputRole() == tool.outputRole()
                    && fact.unit().plan().recipe().steps().size() == 1 && fact.unit().plan().recipe().steps().getFirst().operation().equals(tool.operation()));
            var artifact = fact.unit().result().artifact();
            if (tool.descriptor().code().equals("pdf.inspect")) {
                require(result.value().path("source").equals(reference(source)) && result.value().path("pageCount").intValue()
                        == ((Number) fact.returnedArtifact().metadata().get("pageCount")).intValue());
                require(result.value().path("pages").size() == result.value().path("pageCount").intValue());
                for (int index = 0; index < result.value().path("pages").size(); index++) require(result.value().path("pages").get(index).path("pageIndex").intValue() == index);
            } else {
                require(result.value().path("artifact").equals(reference(artifact)));
                if (tool.descriptor().code().equals("pdf.native-text")) require(result.value().path("textLength").intValue()
                        == ((Number) fact.returnedArtifact().metadata().get("textLength")).intValue());
            }
        }
        void verifyExtraction(FileParseAtomicExtractionTool tool, List<FileParseArtifact> sources, FileParseToolInput input, FileParseToolResult accepted,
                List<FileParseFlowNativeProofVerifier.Observation> observed, Map<Long, FileParseFlowPreprocessRepository.NativeFact> outputs, FileParseFlowToolTargetBinding pin) {
            var source = sources.getFirst(); var projector = new FileParseAtomicPageProjection(json); FileParseAtomicPageProjection.Result projected = null;
            var rawKind = tool.extractionKind() == FileParseAtomicExtractionTool.Kind.MULTIMODAL ? FileParseArtifactRole.AI_RAW : FileParseArtifactRole.OCR_RAW;
            var rawOutputs = outputs.values().stream().filter(f -> f.unit().plan().outputRole() == rawKind).toList();
            var providers = observed.stream().filter(o -> !o.preparation().reference().kind().equals("PREPROCESS_UNIT")).toList();
            if (accepted.failure() != null && accepted.failure().kind() != FileParseToolResult.FailureKind.CONTENT) return;
            FileParseArtifact raw;
            if (tool.extractionKind() == FileParseAtomicExtractionTool.Kind.NATIVE) {
                require(providers.isEmpty()); raw = sources.getLast();
            } else {
                require(rawOutputs.size() == 1 && providers.size() == 1); raw = rawOutputs.getFirst().unit().result().artifact(); var provider = providers.getFirst();
                if (tool.extractionKind() == FileParseAtomicExtractionTool.Kind.MULTIMODAL) {
                    require(pin.kind() == FileParseFlowToolTargetBinding.Kind.AI);
                    var fact = ai.find(scope.tenantId(), scope.sourceAppId(), provider.preparation().reference().id()).orElseThrow(ProductionFlowProofMetadata::rejected);
                    require(fact.result() != null && fact.call().media().size() == 1 && raw.checksumSha256().equals(digest(fact.result())));
                    var media = fact.call().media().getFirst().identity();
                    require(media.mediaId().equals(source.artifactId()) && media.checksumSha256().equals(source.checksumSha256())
                            && media.contentType().equals(source.contentType()) && Objects.equals(media.width(), source.width()) && Objects.equals(media.height(), source.height()));
                    fact.call().validateRequest(fact.request()); projected = projector.ai(fact.result(), source, raw, fact.request().responseSchema());
                } else {
                    require(pin.kind() == FileParseFlowToolTargetBinding.Kind.OCR);
                    var fact = ocr.find(scope.tenantId(), scope.sourceAppId(), provider.preparation().reference().id()).orElseThrow(ProductionFlowProofMetadata::rejected);
                    require(fact.result() != null && raw.checksumSha256().equals(digest(fact.result())) && fact.call().source().equals(new OcrNativeRecognitionCall.Source(
                            source.fileCode(), source.checksumSha256(), source.contentType(), source.width(), source.height())));
                    projected = tool.extractionKind() == FileParseAtomicExtractionTool.Kind.LAYOUT
                            ? projector.layout(fact.result(), source, raw, json.valueToTree(input.parameters().get("layoutRules"))) : projector.ocr(fact.result(), source, raw);
                }
            }
            if (projected != null && projected.failure() != null) {
                require(accepted.failure() != null && accepted.failure().kind() == FileParseToolResult.FailureKind.CONTENT
                        && accepted.failure().code().equals(projected.failure().code()) && accepted.failure().contentReasons().equals(projected.failure().contentReasons())
                        && accepted.failure().evidenceArtifactIds().contains(raw.artifactId()));
                var evidence = outputs.values().stream().filter(f -> f.unit().plan().outputRole() == FileParseArtifactRole.EVIDENCE).toList();
                require(evidence.size() == 1 && evidence.getFirst().unit().result().artifact().checksumSha256().equals(digest(projected))
                        && accepted.failure().evidenceArtifactIds().contains(evidence.getFirst().unit().result().artifact().artifactId())); return;
            }
            require(accepted.failure() == null && accepted.value().path("page").equals(JsonContractSupport.canonicalTree(json.valueToTree(input.values().get("page"))))
                    && accepted.value().path("raw").equals(reference(raw)));
            var extracted = outputs.values().stream().filter(f -> f.unit().plan().outputRole() == FileParseArtifactRole.EXTRACTED_JSON).toList();
            require(extracted.size() == 1); var artifact = extracted.getFirst().unit().result().artifact();
            require(accepted.value().path("extracted").equals(reference(artifact)) && artifact.checksumSha256().equals(CanonicalJson.sha256Hex(accepted.value().path("candidate")))
                    && accepted.value().path("projectionDigest").asString().equals(artifact.safeSummary().get("projectionDigest"))
                    && digest(accepted.value().path("fieldEvidence")).equals(digest(artifact.safeSummary().get("fieldEvidence"))));
            if (projected != null) require(projected.digest().equals(accepted.value().path("projectionDigest").asString())
                    && digest(projected.candidate()).equals(digest(accepted.value().path("candidate"))) && digest(projected.fieldEvidence()).equals(digest(accepted.value().path("fieldEvidence"))));
        }
        FileParseArtifact artifact(JsonNode reference) {
            require(reference.isObject() && reference.path("artifactId").isString());
            var value = requiredArtifact(io.saasforge.common.json.LongValueContract.positiveString(reference.path("artifactId").asString(), "proof artifact"));
            require(reference.equals(reference(value))); return value;
        }
        FileParseArtifact requiredArtifact(Long id) {
            var value = artifacts.findById(scope.tenantId(), scope.sourceAppId(), scope.requestId(), id).orElseThrow(ProductionFlowProofMetadata::rejected);
            require(value.tenantId().equals(scope.tenantId()) && value.sourceAppId().equals(scope.sourceAppId()) && value.requestId().equals(scope.requestId())); return value;
        }
    }
    private JsonNode reference(FileParseArtifact value) { return json.valueToTree(Map.of("artifactId", value.artifactId().toString(), "checksumSha256", value.checksumSha256())); }
    private static FileParseFlowProof.Dependency dependency(FileParseArtifact value, String role) { return new FileParseFlowProof.Dependency("ARTIFACT", value.artifactId(), role, value.checksumSha256()); }
    private String digest(Object value) { return CanonicalJson.sha256Hex(value instanceof JsonNode tree ? tree : json.valueToTree(value)); }
    private static IllegalArgumentException rejected() { return new IllegalArgumentException("FLOW_NATIVE_SOURCE_PROOF_INVALID"); }
    private static void require(boolean valid) { if (!valid) throw rejected(); }
}
