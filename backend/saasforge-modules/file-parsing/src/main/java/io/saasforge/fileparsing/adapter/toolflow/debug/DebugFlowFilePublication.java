package io.saasforge.fileparsing.adapter.toolflow.debug;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugFlowFileMetadata;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseDebugFlowAuthorityPort;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import org.springframework.transaction.support.TransactionTemplate;

/** Publishes existing native File facts with current child authority and real source/pin locks. */
public final class DebugFlowFilePublication {
    private final FileParseDebugFlowAuthorityPort authority;
    private final FileParseDebugRepository repository;
    private final FileParseDebugOutputFilePort files;
    private final DebugFlowSourceAccess sources;
    private final DebugNativeRawSources rawSources;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final DebugFlowRetainedFileProof retainedProof;
    public DebugFlowFilePublication(FileParseDebugFlowAuthorityPort authority,FileParseDebugRepository repository,
            FileParseDebugOutputFilePort files,DebugFlowSourceAccess sources,DebugNativeRawSources rawSources,TransactionTemplate transactions,Clock clock) {
        this(authority,repository,files,sources,rawSources,transactions,clock,null);
    }
    public DebugFlowFilePublication(FileParseDebugFlowAuthorityPort authority,FileParseDebugRepository repository,
            FileParseDebugOutputFilePort files,DebugFlowSourceAccess sources,DebugNativeRawSources rawSources,
            TransactionTemplate transactions,Clock clock,DebugFlowRetainedFileProof retainedProof) {
        this.retainedProof=retainedProof;
        this.authority=Objects.requireNonNull(authority); this.repository=Objects.requireNonNull(repository);
        this.files=Objects.requireNonNull(files); this.sources=Objects.requireNonNull(sources); this.rawSources=Objects.requireNonNull(rawSources);
        this.transactions=Objects.requireNonNull(transactions); this.clock=Objects.requireNonNull(clock);
    }
    public FileParseDebugTechnicalFile publish(FileParseFlowNodeLease lease, NativeReference reference) {
        var material=sources.prepare(lease);
        return transactions.execute(status -> {
            sources.lockOwners(material);
            return authority.transactFile(lease,reference,(current,fact) -> {
                var metadata=JsonContractSupport.readContract(fact.flowOutputSnapshot().path("outputMetadata"),FileParseDebugFlowFileMetadata.class);
                var root=material.source().selection().roots().stream().filter(value -> Objects.toString(value.rootCode(),"input").equals(current.owner().rootCode()))
                        .findFirst().orElseThrow(() -> new IllegalStateException("DEBUG_FLOW_FILE_ROOT_MISMATCH"));
                if (!root.pageArtifactIds().contains(metadata.sourceArtifactId()) && !root.replayArtifactIds().contains(metadata.sourceArtifactId()))
                    throw new IllegalStateException("DEBUG_FLOW_FILE_ROOT_MISMATCH");
                String requiredNative=switch(fact.role()) { case OCR_RAW -> "OCR_RECOGNITION"; case AI_RAW -> "AI_INVOCATION"; default -> null; };
                if (requiredNative!=null && (metadata.nativeSource()==null || !requiredNative.equals(metadata.nativeSource().kind())))
                    throw new IllegalStateException("DEBUG_FLOW_RAW_NATIVE_RETURN_REQUIRED");
                if (metadata.nativeSource()!=null) {
                    authority.requireKnownNativeSource(lease,metadata.nativeSource());
                    rawSources.verify(lease.node().run().scope(),metadata.nativeSource(),fact.digest());
                }
                var source=material.source().artifacts().stream().filter(value -> value.artifactId().equals(metadata.sourceArtifactId())
                        && fact.sourceRequestIds().contains(value.requestId())).findFirst().orElseThrow(DebugFlowFilePublication::invalid);
                var pins=repository.pinnedDependencies(fact.scope(),FileParseDebugRecords.OwnerType.RUN,fact.runId());
                if (pins.stream().noneMatch(pin -> pin.kind()==FileParseDebugRecords.DependencyKind.ARTIFACT
                        && pin.sourceRequestId().equals(source.requestId()) && pin.dependencyId().equals(source.artifactId())
                        && pin.digest().equals(CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(source))))) throw invalid();
                var technical=io.saasforge.fileparsing.application.debug.FileParseDebugResumeFiles.read(repository,current.debugRun(),current.runCase()).stream()
                        .map(io.saasforge.fileparsing.application.debug.FileParseDebugResumeFiles.Retained::file).toList();
                var parent=metadata.parentTechnicalFileId()==null?null:technical.stream().filter(value -> value.id().equals(metadata.parentTechnicalFileId()))
                        .findFirst().orElseThrow(DebugFlowFilePublication::invalid);
                if (parent!=null && (!parent.side().name().equals(current.owner().side().name())
                        || !parent.planDigest().equals(current.owner().sidePlanDigest()) || !parent.rootCode().equals(current.owner().rootCode())
                        || !parent.sourceArtifactId().equals(source.artifactId()) || !parent.sourceDigest().equals(source.checksumSha256())
                        || !pins.containsAll(parent.dependencies()))) throw invalid();
                verifyRetained(current.debugRun().runId(),parent);
                if (!metadata.inputDigest().equals(parent==null?source.checksumSha256():parent.digest())) throw invalid();
                var role=FileParseDebugOutputFilePort.Role.valueOf(fact.role().name());
                var media=metadata.media()==null?io.saasforge.fileparsing.core.debug.FileParseDebugMedia.from(role,metadata.geometry()):metadata.media();
                media.requireCompatible(role,metadata.geometry());
                if(media.frame()!=null) {
                    var originalMedia=material.source().media().stream().filter(value -> value.artifactId().equals(source.artifactId())).findFirst().orElseThrow(DebugFlowFilePublication::invalid);
                    if(media.frame().kind()==io.saasforge.fileparsing.core.debug.FileParseDebugMedia.FrameKind.SOURCE_ARTIFACT) {
                        if(!originalMedia.contentType().startsWith("image/") || originalMedia.width()==null || originalMedia.height()==null
                                || metadata.geometry().sourceWidth()!=originalMedia.width() || metadata.geometry().sourceHeight()!=originalMedia.height()
                                || parent!=null && !Objects.equals(parent.media().frame(),media.frame()))throw invalid();
                    } else if(media.frame().kind()==io.saasforge.fileparsing.core.debug.FileParseDebugMedia.FrameKind.PDF_PAGE) {
                        boolean originalPdf=originalMedia.contentType().equals("application/pdf");
                        boolean parentPdf=parent!=null && parent.role()==FileParseDebugOutputFilePort.Role.INPUT_PDF;
                        boolean inheritedPdf=parent!=null && parent.role().image() && Objects.equals(parent.media().frame(),media.frame());
                        if(!Objects.equals(metadata.pageIndex(),media.frame().pageIndex()) || (!originalPdf && !parentPdf && !inheritedPdf)
                                || originalPdf && (originalMedia.frames()==null || media.frame().pageIndex()>=originalMedia.frames())
                                || parent!=null && parent.role().image() && !Objects.equals(parent.media().frame(),media.frame()))throw invalid();
                    }
                }
                FileParseDebugTechnicalFile frame=null;
                if(media.frame()!=null && media.frame().kind()==io.saasforge.fileparsing.core.debug.FileParseDebugMedia.FrameKind.NATIVE_FILE) {
                    frame=technical.stream().filter(value -> value.fileId().equals(media.frame().fileId())).findFirst().orElseThrow(DebugFlowFilePublication::invalid);
                    if(parent==null || !frame.side().name().equals(current.owner().side().name()) || !frame.planDigest().equals(current.owner().sidePlanDigest())
                            || !frame.rootCode().equals(current.owner().rootCode()) || !frame.sourceArtifactId().equals(source.artifactId())
                            || !pins.containsAll(frame.dependencies()) || !frame.role().image() || frame.media().frame().kind()!=io.saasforge.fileparsing.core.debug.FileParseDebugMedia.FrameKind.SELF_FILE
                            || !parent.media().childFrame(parent.fileId()).equals(media.frame())
                            || metadata.geometry().sourceWidth()!=frame.media().width() || metadata.geometry().sourceHeight()!=frame.media().height())throw invalid();
                }
                verifyRetained(current.debugRun().runId(),frame);
                sources.verifyLocked(material,fact.fileCode(),parent,frame);
                if (parent!=null) files.lockTechnical(material.requester(),parent);
                if (frame!=null && !frame.fileId().equals(parent.fileId()))files.lockTechnical(material.requester(),frame);
                var existing=technical.stream().filter(value -> value.fileId().equals(fact.fileId())).findFirst().orElse(null);
                if (existing!=null) {
                    if (!existing.flowAttemptId().equals(fact.flowAttemptId()) || !existing.digest().equals(fact.digest()) || !existing.media().equals(media)
                            || !pins.containsAll(existing.dependencies())) throw invalid();
                    return existing;
                }
                files.completeFlow(current,reference);
                var owner=current.owner();
                String logicalKey=CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(Map.of("owner",owner,
                        "flowRunId",current.flowRun().id(),"nodeId",lease.node().nodeId(),"nativeFileId",fact.id())));
                var value=new FileParseDebugTechnicalFile(MybatisPlusIdGenerator.nextId(),fact.scope(),fact.runId(),fact.runCaseId(),
                        FileParseDebugPlan.Side.valueOf(owner.side().name()),owner.sidePlanDigest(),owner.rootCode(),
                        "flow:"+current.flowRun().id()+":node:"+lease.node().nodeId(),current.flowRun().planDigest(),logicalKey,
                        source.requestId(),source.artifactId(),source.checksumSha256(),metadata.inputDigest(),FileParseDebugOutputFilePort.Role.valueOf(fact.role().name()),
                        metadata.parentTechnicalFileId(),fact.fileId(),fact.fileCode(),fact.digest(),fact.sizeBytes(),metadata.geometry(),
                        lease.executionRef(),clock.instant(),metadata.pageIndex(),metadata.aiInvocationId(),fact.flowAttemptId(),media);
                authority.requireCurrent(lease);
                repository.insertFlowTechnicalFile(current,value);
                repository.bindPins(fact.scope(),FileParseDebugRecords.OwnerType.RUN,fact.runId(),current.debugRun().frozenDigest(),
                        value.dependencies(),null,lease.executionRef(),clock.instant());
                return value;
            });
        });
    }
    private void verifyRetained(Long runId,FileParseDebugTechnicalFile file) {
        if(file!=null && !file.runId().equals(runId)) {
            if(retainedProof==null)throw new IllegalStateException("DEBUG_REUSE_PROOF_UNAVAILABLE");
            retainedProof.verify(file);
        }
    }
    private static IllegalStateException invalid() { return new IllegalStateException("DEBUG_FLOW_FILE_SOURCE_MISMATCH"); }
}
