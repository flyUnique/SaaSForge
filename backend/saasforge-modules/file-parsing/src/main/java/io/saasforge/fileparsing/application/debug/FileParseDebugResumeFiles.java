package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** Retained File closure, never authority to accept a node or replay an external effect. */
public final class FileParseDebugResumeFiles {
    private FileParseDebugResumeFiles() { }
    public record Retained(FileParseDebugTechnicalFile file,FileParseDebugRecords.RunCase owner) { }
    public static List<Retained> read(FileParseDebugRepository repository,FileParseDebugRecords.Run run,FileParseDebugRecords.RunCase item) {
        if(!item.scope().equals(run.scope()) || !item.runId().equals(run.runId()))throw invalid();
        var pins=repository.pinnedDependencies(run.scope(),FileParseDebugRecords.OwnerType.RUN,run.runId());
        var result=new LinkedHashMap<Long,Retained>();
        for(var ancestor:FileParseDebugResumeChain.read(repository,run.scope(),run.runId())) {
            var owner=ancestor.runId().equals(run.runId())?item:repository.pageRunCases(run.scope(),ancestor.runId(),0,100).stream()
                    .filter(value -> value.caseOrder()==item.caseOrder() && value.revisionId().equals(item.revisionId())).findFirst().orElseThrow(FileParseDebugResumeFiles::invalid);
            for(var file:repository.technicalFiles(run.scope(),ancestor.runId(),owner.runCaseId())) {
                if(!file.scope().equals(run.scope()) || !file.runId().equals(ancestor.runId()) || !file.runCaseId().equals(owner.runCaseId()))throw invalid();
                if(!ancestor.runId().equals(run.runId()) && !pins.contains(FileParseDebugResumeChain.caseDependency(file.sourceRequestId(),owner)))continue;
                if(!pins.containsAll(file.dependencies()) || result.size()>=FileParseDebugRepository.MAXIMUM_FLOW_SLOTS)throw invalid();
                var prior=result.putIfAbsent(file.id(),new Retained(file,owner));
                if(prior!=null && !prior.equals(new Retained(file,owner)))throw invalid();
            }
        }
        // A retained child cannot outlive the precise File frame or input which gives its coordinates meaning.
        for(var value:result.values()) {
            var file=value.file();
            if(file.parentTechnicalFileId()!=null && !result.containsKey(file.parentTechnicalFileId()))throw invalid();
            if(file.media().frame()!=null && file.media().frame().kind()==io.saasforge.fileparsing.core.debug.FileParseDebugMedia.FrameKind.NATIVE_FILE
                    && result.values().stream().noneMatch(parent -> parent.file().fileId().equals(file.media().frame().fileId())))throw invalid();
        }
        bytes(List.copyOf(result.values()));
        return List.copyOf(result.values());
    }
    public static long bytes(List<Retained> values) {
        long bytes=0;
        for(var value:values) {
            bytes=Math.addExact(bytes,value.file().sizeBytes());
            if(bytes>FileParseDebugRecords.MAXIMUM_RUN_BYTES)throw new IllegalStateException("DEBUG_RUN_OUTPUT_BUDGET_EXCEEDED");
        }
        return bytes;
    }
    public static List<FileParseDebugRecords.Dependency> dependencies(List<Retained> values,FileParseDebugRecords.RunCase immediateSource) {
        var dependencies=new ArrayList<FileParseDebugRecords.Dependency>();
        for(var value:values) {
            dependencies.addAll(value.file().dependencies());
            dependencies.add(FileParseDebugResumeChain.caseDependency(value.file().sourceRequestId(),value.owner()));
            dependencies.add(FileParseDebugResumeChain.caseDependency(value.file().sourceRequestId(),immediateSource));
        }
        return List.copyOf(dependencies);
    }
    private static IllegalStateException invalid(){return new IllegalStateException("DEBUG_REUSE_TECHNICAL_CLOSURE_CHANGED");}
}
