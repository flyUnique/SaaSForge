package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import tools.jackson.databind.json.JsonMapper;

/** Read-only bounded persisted lineage; neither a pin nor this utility grants an execution lease. */
public final class FileParseDebugResumeChain {
    private FileParseDebugResumeChain() { }
    public record AncestorCase(FileParseDebugRecords.Run run,FileParseDebugRecords.RunCase item) { }
    public static List<FileParseDebugRecords.Run> read(FileParseDebugRepository repository,FileParseDebugRecords.Scope scope,Long runId) {
        var result=new ArrayList<FileParseDebugRecords.Run>();var visited=new HashSet<Long>();
        var current=repository.findRun(scope,runId).orElseThrow(FileParseDebugResumeChain::invalid);
        for(;;) {
            if(!scope.equals(current.scope()) || !visited.add(current.runId()) || result.size()>8
                    || !CanonicalJson.sha256Hex(current.frozenDefinition()).equals(current.frozenDigest()))throw invalid();
            result.add(current);
            if(current.resumeFromRunId()==null) {if(current.reuseDepth()!=0)throw invalid();break;}
            var parent=repository.findRun(scope,current.resumeFromRunId()).orElseThrow(FileParseDebugResumeChain::invalid);
            if(!terminal(parent) || parent.reuseDepth()+1!=current.reuseDepth() || !sameSnapshot(current,parent))throw invalid();
            current=parent;
        }
        if(result.size()-1!=result.getFirst().reuseDepth())throw invalid();
        return List.copyOf(result);
    }
    public static List<AncestorCase> ancestors(FileParseDebugRepository repository,FileParseDebugRecords.Run expected,FileParseDebugRecords.RunCase item) {
        var chain=read(repository,expected.scope(),expected.runId());var current=chain.getFirst();
        if(!sameSnapshot(current,expected) || current.generation()!=expected.generation() || !current.asyncJobId().equals(expected.asyncJobId())
                || !current.deadline().equals(expected.deadline()) || !current.requestedBy().equals(expected.requestedBy())
                || !Objects.equals(current.resumeFromRunId(),expected.resumeFromRunId()) || current.reuseDepth()!=expected.reuseDepth()
                || terminal(current) || !item.scope().equals(current.scope()) || !item.runId().equals(current.runId())
                || repository.pageRunCases(current.scope(),current.runId(),0,100).stream().noneMatch(actual ->
                    actual.runCaseId().equals(item.runCaseId()) && actual.scope().equals(item.scope()) && actual.runId().equals(item.runId())
                        && actual.caseOrder()==item.caseOrder() && actual.revisionId().equals(item.revisionId()) && actual.attempt()==item.attempt()
                        && List.of(FileParseDebugRecords.CaseState.RUNNING,FileParseDebugRecords.CaseState.WAITING_NODES,
                            FileParseDebugRecords.CaseState.BLOCKED_UNKNOWN,FileParseDebugRecords.CaseState.WAITING_RESOURCE).contains(actual.state())))throw invalid();
        var result=new ArrayList<AncestorCase>();
        for(var parent:chain.subList(1,chain.size())) {
            var previous=repository.pageRunCases(parent.scope(),parent.runId(),0,100).stream()
                    .filter(value -> value.caseOrder()==item.caseOrder() && value.revisionId().equals(item.revisionId())).findFirst().orElseThrow(FileParseDebugResumeChain::invalid);
            if(!previous.scope().equals(current.scope()) || !previous.runId().equals(parent.runId())
                    || !List.of(FileParseDebugRecords.CaseState.PASS,FileParseDebugRecords.CaseState.FAIL,FileParseDebugRecords.CaseState.ERROR,
                        FileParseDebugRecords.CaseState.CANCELLED).contains(previous.state()))throw invalid();
            result.add(new AncestorCase(parent,previous));
        }
        return List.copyOf(result);
    }
    public static FileParseDebugRecords.Dependency caseDependency(Long sourceRequestId,FileParseDebugRecords.RunCase item) {
        return new FileParseDebugRecords.Dependency(sourceRequestId,null,null,FileParseDebugRecords.DependencyKind.REUSED_RUN_CASE,item.runCaseId(),
                CanonicalJson.sha256Hex(new JsonMapper().valueToTree(item)),null,null);
    }
    static boolean sameSnapshot(FileParseDebugRecords.Run a,FileParseDebugRecords.Run b) {
        return a.scope().equals(b.scope()) && a.mode()==b.mode() && a.caseCount()==b.caseCount()
                && a.frozenDigest().equals(b.frozenDigest()) && a.frozenDefinition().equals(b.frozenDefinition());
    }
    private static boolean terminal(FileParseDebugRecords.Run run) {
        return List.of(FileParseDebugRecords.RunState.COMPLETED,FileParseDebugRecords.RunState.CANCELLED,FileParseDebugRecords.RunState.ERROR).contains(run.state());
    }
    private static IllegalStateException invalid(){return new IllegalStateException("DEBUG_REUSE_OWNER_UNAVAILABLE");}
}
