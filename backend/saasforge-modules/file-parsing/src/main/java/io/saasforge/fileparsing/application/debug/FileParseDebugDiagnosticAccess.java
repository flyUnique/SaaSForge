package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.security.SecurityContext;
import java.util.List;

/** Current HTTP authority for immutable results, including terminal/reused owners. No worker lease is used. */
public final class FileParseDebugDiagnosticAccess {
    private final FileParseDebugRepository repository;
    private final FileParseDebugOutputService outputs;
    private final FileParseDebugSourceService sources;
    private final FileParseDebugOutputFilePort files;
    @FunctionalInterface public interface FlowFiles {
        /** Qualify every original native Flow File against its persisted owner, attempt and native facts. */
        void verify(List<FileParseDebugTechnicalFile> files);
    }
    private final FlowFiles flowFiles;
    public FileParseDebugDiagnosticAccess(FileParseDebugRepository repository, FileParseDebugOutputService outputs,
            FileParseDebugSourceService sources, FileParseDebugOutputFilePort files, FlowFiles flowFiles) {
        this.repository = repository; this.outputs = outputs; this.sources = sources; this.files = files;
        this.flowFiles = java.util.Objects.requireNonNull(flowFiles);
    }
    public record Read(FileParseDebugRecords.Run run, FileParseDebugRecords.RunCase item, FileParseDebugRecords.RunCase owner,
            FileParseVerifiedDebugSource source, List<FileParseDebugTarget> targets, List<FileParseDebugPlan> plans,
            List<FileParseDebugTechnicalFile> technicalFiles, List<FileParseDebugRepository.OcrCallFact> calls) { }
    public Read authorize(SecurityContext current, Long runId, Long runCaseId) {
        var scope = FileParseDebugRunService.requireUser(current);
        var run = repository.findRun(scope,runId).orElseThrow();
        var material = outputs.material(run,runCaseId);
        var source = sources.revalidateHistoricalHttp(current,material.source(),material.targets());
        var owner = material.item().reusedFromRunCaseId() == null ? material.item() : FileParseDebugReuseService.resultOwner(repository,run,material.item());
        if (material.item().reusedFromRunCaseId() != null) FileParseDebugReuseService.requirePins(repository,material);
        var plans = FileParseDebugPlan.frozenCase(run,material.item(),material.revision()).plans();
        var technical = repository.technicalFiles(scope,owner.runId(),owner.runCaseId());
        var pins = repository.pinnedDependencies(scope,FileParseDebugRecords.OwnerType.RUN,runId);
        var nativeFiles = new java.util.ArrayList<FileParseDebugTechnicalFile>();
        for (var file : technical) {
            var plan = plans.stream().filter(value -> value.side()==file.side() && value.digest().equals(file.planDigest())).findFirst().orElseThrow(FileParseDebugDiagnosticAccess::invalid);
            var definition = io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.parse(plan);
            var root = definition.roots().stream().filter(value -> value.rootCode().equals(file.rootCode())).findFirst().orElseThrow(FileParseDebugDiagnosticAccess::invalid);
            if (file.flowAttemptId() == null) {
                if (root.calls().stream().noneMatch(value -> value.location().equals(file.location()) && value.digest().equals(file.callDigest())
                        && value.inputArtifactIds().contains(file.sourceArtifactId()))) throw invalid();
            } else nativeFiles.add(file);
            if (!pins.containsAll(file.dependencies()) || source.artifacts().stream().noneMatch(artifact -> artifact.artifactId().equals(file.sourceArtifactId())
                    && artifact.requestId().equals(file.sourceRequestId()) && artifact.checksumSha256().equals(file.sourceDigest()))) throw invalid();
            files.requireTechnicalAvailable(current,file);
        }
        if (!nativeFiles.isEmpty()) flowFiles.verify(List.copyOf(nativeFiles));
        return new Read(run,material.item(),owner,source,material.targets(),plans,
                technical,repository.ocrCalls(scope,owner.runId(),owner.runCaseId(),1000));
    }
    public byte[] output(SecurityContext current, Read read) {
        return outputs.read(current,read.run().runId(),read.item().runCaseId(),false,FileParseDebugRunService.MAXIMUM_BYTES);
    }
    public byte[] raw(SecurityContext current, Read read, FileParseDebugTechnicalFile file) {
        if (!read.technicalFiles().contains(file)) throw invalid();
        sources.revalidateHistoricalHttp(current,read.source(),read.targets());
        if (file.parentTechnicalFileId()!=null) {
            var parent=read.technicalFiles().stream().filter(value -> value.id().equals(file.parentTechnicalFileId())).findFirst().orElseThrow(FileParseDebugDiagnosticAccess::invalid);
            if (parent.role().image()) {
                var bytes=files.read(current,parent.runId(),parent.runCaseId(),parent.role(),parent.fileCode(),parent.digest(),FileParseDebugRunService.MAXIMUM_BYTES);
                FileParseDebugSourceBytes.verifyDerivedImage(bytes,parent.role().contentType(),parent.geometry(),(long)parent.geometry().outputWidth()*parent.geometry().outputHeight());
            }
        }
        var bytes=files.read(current,file.runId(),file.runCaseId(),file.role(),file.fileCode(),file.digest(),FileParseDebugRunService.MAXIMUM_BYTES);
        if(file.role().image()) FileParseDebugSourceBytes.verifyDerivedImage(bytes,file.role().contentType(),file.geometry(),(long)file.geometry().outputWidth()*file.geometry().outputHeight());
        return bytes;
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("DEBUG_DIAGNOSTIC_SOURCE_INVALID"); }
}
