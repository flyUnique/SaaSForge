package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import java.util.List;
import java.util.Optional;

/** Exact current or approved-ancestor metadata lookup; the caller separately verifies original native proof and File availability. */
public final class FileParseDebugRetainedTechnicalFiles {
    private FileParseDebugRetainedTechnicalFiles() { }
    public static Optional<FileParseDebugTechnicalFile> find(FileParseDebugRepository repository,FileParseDebugRecords.Run run,
            FileParseDebugRecords.RunCase item,Long id,Long sourceRequestId,List<FileParseDebugRecords.Dependency> pins) {
        var current=repository.findTechnicalFile(run.scope(),run.runId(),item.runCaseId(),id);
        if(current.isPresent())return current.filter(file->file.scope().equals(run.scope()) && file.runId().equals(run.runId()) && file.runCaseId().equals(item.runCaseId()));
        if(run.resumeFromRunId()==null)return Optional.empty();
        for(var ancestor:FileParseDebugResumeChain.ancestors(repository,run,item)) {
            var found=repository.findTechnicalFile(run.scope(),ancestor.run().runId(),ancestor.item().runCaseId(),id);
            if(found.isEmpty())continue;
            return found.filter(file->file.scope().equals(run.scope()) && file.runId().equals(ancestor.run().runId()) && file.runCaseId().equals(ancestor.item().runCaseId())
                    && pins.contains(FileParseDebugResumeChain.caseDependency(sourceRequestId,ancestor.item())) && pins.containsAll(file.dependencies()));
        }
        return Optional.empty();
    }
}
