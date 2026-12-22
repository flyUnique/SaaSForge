package io.saasforge.fileparsing.adapter.toolflow.debug;

import io.saasforge.common.id.InternalIdStrings;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.debug.FileParseDebugFlowReuseInput;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowNativeProofVerifier;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowDefinitionIndex;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeInspectionRegistry;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowToolPreparation;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugFlowFileMetadata;
import io.saasforge.fileparsing.core.debug.FileParseDebugStaging;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowExpressionResult;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.FileParseDebugStagingRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

/** Read-only source qualification. Original native ownership survives cancellation; no current lease is fabricated. */
public final class DebugFlowRetainedFileProof {
    private final FileParseDebugRepository repository;
    private final FileParseDebugStagingRepository staging;
    private final FileParseFlowProofRepository proofs;
    private final FileParseFlowNativeInspectionRegistry inspection;
    private final DebugNativeRawSources raw;
    public DebugFlowRetainedFileProof(FileParseDebugRepository repository,FileParseDebugStagingRepository staging,
            FileParseFlowProofRepository proofs,FileParseFlowNativeInspectionRegistry inspection,DebugNativeRawSources raw) {
        this.repository=Objects.requireNonNull(repository);this.staging=Objects.requireNonNull(staging);this.proofs=Objects.requireNonNull(proofs);
        this.inspection=Objects.requireNonNull(inspection);this.raw=Objects.requireNonNull(raw);
    }
    public record Original(FileParseFlowProofRepository.Snapshot snapshot,
            FileParseFlowRuntimeRecords.NodeSnapshot node,
            FileParseFlowRuntimeRecords.AttemptSnapshot attempt,
            FileParseDebugFlowFileMetadata metadata,FileParseFlowNativeProofVerifier.Observation fileObservation,
            List<FileParseFlowNativeProofVerifier.Observation> nativeFacts) {
        public Original {nativeFacts=List.copyOf(nativeFacts);}
    }
    /** Chooses only an authorized known RAW whose exact original frozen input belongs to this node. No IO or claim. */
    public java.util.Optional<FileParseDebugTechnicalFile> selectRaw(DebugFlowInvocationBindings.Context context,
            FileParseFlowRuntimeRecords.FlowRunSnapshot current,FileParseFlowRuntimeRecords.NodeSnapshot node,
            FileParseToolInput input,DebugFlowToolSources.Source source,io.saasforge.fileparsing.port.toolflow.FileParseAtomicExtractionTool.Kind kind) {
        var run=context.source().current().debugRun();
        if(run.resumeFromRunId()==null)return java.util.Optional.empty();
        require(run.mode()==io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode.PARSE_COMPARE
                && current.owner() instanceof FileParseFlowOwner.DebugOwner);
        var owner=(FileParseFlowOwner.DebugOwner)current.owner();
        var role=kind==io.saasforge.fileparsing.port.toolflow.FileParseAtomicExtractionTool.Kind.MULTIMODAL?
                io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role.AI_RAW:io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role.OCR_RAW;
        var pins=repository.pinnedDependencies(run.scope(),io.saasforge.fileparsing.core.debug.FileParseDebugRecords.OwnerType.RUN,run.runId());
        for(var ancestor:io.saasforge.fileparsing.application.debug.FileParseDebugResumeChain.ancestors(repository,run,context.source().current().runCase())) {
            require(pins.contains(io.saasforge.fileparsing.application.debug.FileParseDebugResumeChain.caseDependency(source.original().requestId(),ancestor.item())));
            var files=repository.technicalFiles(run.scope(),ancestor.run().runId(),ancestor.item().runCaseId()).stream()
                    .filter(file->file.flowAttemptId()!=null && file.role()==role && file.side().name().equals(owner.side().name())
                            && file.rootCode().equals(owner.rootCode()) && file.planDigest().equals(owner.sidePlanDigest()) && file.callDigest().equals(context.plan().digest())
                            && file.sourceArtifactId().equals(source.original().artifactId()) && file.sourceDigest().equals(source.original().checksumSha256())
                            && file.inputDigest().equals(source.digest()) && Objects.equals(file.pageIndex(),JsonContractSupport.strictMapper().valueToTree(input.values().get("page")).path("pageIndex").intValue()))
                    .sorted(java.util.Comparator.comparing(FileParseDebugTechnicalFile::id).reversed()).toList();
            for(var file:files) {
                require(pins.containsAll(file.dependencies()));var original=original(file);
                if(!original.node().nodePath().equals(node.nodePath()) || !original.node().instanceKey().equals(node.instanceKey()))continue;
                try {verifyInput(file,context.plan(),current,node,input);}
                catch(IllegalStateException differentInput) {
                    if("DEBUG_FLOW_REUSE_INPUT_CHANGED".equals(differentInput.getMessage()))continue;
                    throw differentInput;
                }
                return java.util.Optional.of(file);
            }
        }
        return java.util.Optional.empty();
    }
    public FileParseFlowNativeProofVerifier.Observation verify(FileParseDebugTechnicalFile file) { return original(file).fileObservation(); }
    private record ReadAttempt(FileParseFlowRunRef flow, Long attemptId) { }
    public List<Original> originals(List<FileParseDebugTechnicalFile> files) {
        var snapshots = new HashMap<FileParseFlowRunRef, FileParseFlowProofRepository.Snapshot>();
        var observations = new HashMap<ReadAttempt, List<FileParseFlowNativeProofVerifier.Observation>>();
        return List.copyOf(files).stream().map(file -> original(file, snapshots, observations)).toList();
    }
    public Original original(FileParseDebugTechnicalFile file) {
        return originals(List.of(file)).getFirst();
    }
    private Original original(FileParseDebugTechnicalFile file,
            java.util.Map<FileParseFlowRunRef, FileParseFlowProofRepository.Snapshot> snapshots,
            java.util.Map<ReadAttempt, List<FileParseFlowNativeProofVerifier.Observation>> nativeObservations) {
        require(file.flowAttemptId()!=null && repository.findTechnicalFile(file.scope(),file.runId(),file.runCaseId(),file.id()).filter(file::equals).isPresent());
        var fact=staging.find(file.scope(),file.fileCode(),false).orElseThrow(DebugFlowRetainedFileProof::invalid);
        require(fact.state()==FileParseDebugStaging.State.PUBLISHED && fact.flowAttemptId().equals(file.flowAttemptId())
                && fact.runId().equals(file.runId()) && fact.runCaseId().equals(file.runCaseId()) && fact.fileId().equals(file.fileId())
                && fact.role().name().equals(file.role().name()) && fact.digest().equals(file.digest()) && fact.sizeBytes()==file.sizeBytes());
        var owner=DebugNativeFileCall.snapshotOwner(fact);
        require(owner.scope().tenantId().equals(file.scope().tenantId()) && owner.scope().sourceAppId().equals(file.scope().sourceAppId())
                && owner.runId().equals(file.runId()) && owner.runCaseId().equals(file.runCaseId()) && owner.side().name().equals(file.side().name())
                && owner.sidePlanDigest().equals(file.planDigest()) && owner.rootCode().equals(file.rootCode()));
        var reference=new FileParseFlowRunRef(owner.scope(),InternalIdStrings.requirePositive(fact.flowOutputSnapshot().path("flowRunId").asString()));
        var snapshot=snapshots.computeIfAbsent(reference,ignored -> proofs.read(owner,reference));
        require(snapshot.run().owner().equals(owner));
        var run=repository.findRun(file.scope(),file.runId()).orElseThrow(DebugFlowRetainedFileProof::invalid);
        require(snapshot.run().planDigest().equals(file.callDigest()) && snapshot.run().definition().debugSnapshotDigest().equals(run.frozenDigest()));
        var attempt=snapshot.attempts().stream().filter(value -> value.id().equals(file.flowAttemptId())).findFirst().orElseThrow(DebugFlowRetainedFileProof::invalid);
        var node=snapshot.facts().nodes().values().stream().map(value -> value.node()).filter(value -> value.id().equals(attempt.nodeId()))
                .findFirst().orElseThrow(DebugFlowRetainedFileProof::invalid);
        var metadata=JsonContractSupport.readContract(fact.flowOutputSnapshot().path("outputMetadata"),FileParseDebugFlowFileMetadata.class);
        require(metadata.sourceArtifactId().equals(file.sourceArtifactId()) && metadata.inputDigest().equals(file.inputDigest())
                && Objects.equals(metadata.parentTechnicalFileId(),file.parentTechnicalFileId()) && Objects.equals(metadata.geometry(),file.geometry())
                && Objects.equals(metadata.pageIndex(),file.pageIndex()) && Objects.equals(metadata.aiInvocationId(),file.aiInvocationId())
                && (metadata.media()==null || metadata.media().equals(file.media())));
        var observations=nativeObservations.computeIfAbsent(new ReadAttempt(reference,attempt.id()),
                ignored -> new FileParseFlowNativeProofVerifier(snapshot,inspection).verify(node,attempt));
        var original=observations.stream().filter(value -> value.preparation().reference().kind().equals(DebugNativeFileCall.KIND)
                && value.preparation().reference().id().equals(fact.id()) && value.outcome() instanceof NativeCallOutcome.KnownReturned)
                .findFirst().orElseThrow(DebugFlowRetainedFileProof::invalid);
        if(metadata.nativeSource()!=null) {
            require(observations.stream().anyMatch(value -> value.preparation().reference().equals(metadata.nativeSource())
                    && value.outcome() instanceof NativeCallOutcome.KnownReturned));
            raw.verify(owner.scope(),metadata.nativeSource(),file.digest());
        }
        return new Original(snapshot,node,attempt,metadata,original,observations);
    }
    public Original verifyInput(FileParseDebugTechnicalFile file,FileParseFlowPlan plan,
            FileParseFlowRuntimeRecords.FlowRunSnapshot run,
            FileParseFlowRuntimeRecords.NodeSnapshot node,
            FileParseToolInput input) {
        var original=original(file);
        require(run.owner() instanceof FileParseFlowOwner.DebugOwner
                && run.planDigest().equals(plan.digest()) && original.snapshot().run().planDigest().equals(plan.digest()));
        var definition=FileParseFlowDefinitionIndex.of(plan.definition().body()).get(node.nodePath());
        require(definition instanceof FileParseFlowNodeDefinition.Tool);
        var tool=(FileParseFlowNodeDefinition.Tool)definition;
        require(plan.tools().stream().anyMatch(pin -> pin.code().equals(tool.tool().code()) && pin.version().equals(tool.tool().version())
                && pin.descriptorDigest().equals(original.attempt().toolDigest())));
        var history=historical(original.snapshot(),original.attempt().flowGeneration());
        var previous=new FileParseFlowToolPreparation()
                .resolveAccepted(original.snapshot().run(),plan,history,original.node(),original.attempt()).input();
        require(CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(previous))
                .equals(original.attempt().inputDigest()));
        FileParseDebugFlowReuseInput.requireEquivalent(
                (FileParseFlowOwner.DebugOwner)original.snapshot().run().owner(),
                (FileParseFlowOwner.DebugOwner)run.owner(),original.node(),node,previous,input);
        return original;
    }
    private static FileParseFlowRuntimeRecords.FlowRuntimeSnapshot historical(
            FileParseFlowProofRepository.Snapshot snapshot,long generation) {
        var facts=snapshot.facts();var byId=new HashMap<Long,String>();
        facts.nodes().forEach((key,value) -> byId.put(value.node().id(),key));
        var decisions=new LinkedHashMap<String,FileParseFlowRuntimeRecords.DecisionSnapshot>();
        var evaluations=new LinkedHashMap<String,FileParseFlowExpressionResult>();
        for(var decision:snapshot.decisions())if(decision.flowGeneration()<=generation) {
            var instance=byId.get(decision.nodeId());require(instance!=null);
            decisions.put(instance+"/"+decision.type()+"/"+decision.slot(),decision);
            if(decision.type()==FileParseFlowRuntimeRecords.DecisionType.EXPRESSION_EVAL
                    && "RESULT".equals(decision.evidence().json().path("kind").asString()))
                evaluations.put(decision.slot(),FileParseFlowExpressionResult.parse(decision.evidence().json().path("result")));
        }
        return new FileParseFlowRuntimeRecords.FlowRuntimeSnapshot(facts.versionNo(),facts.now(),facts.nodes(),facts.manifests(),
                decisions,evaluations,facts.emptyCollectionAllowed(),facts.collectOutcomesAllowed(),facts.unknownNodes());
    }
    private static void require(boolean valid){if(!valid)throw invalid();}
    private static IllegalStateException invalid(){return new IllegalStateException("DEBUG_RETAINED_FILE_PROOF_INVALID");}
}
