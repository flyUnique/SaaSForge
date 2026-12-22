package io.saasforge.fileparsing.adapter.retention;

import io.saasforge.fileparsing.adapter.file.ToolDebugStagingCleanup;
import io.saasforge.fileparsing.application.tooldebug.ToolDebugRetentionService;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugRepository;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.retention.port.RetentionCleanupContributor;
import java.time.Duration;
import java.util.List;

public final class ToolDebugRetentionContributor implements RetentionCleanupContributor {
    private final boolean runs;private final ToolDebugRepository repository;private final ToolDebugRetentionService owners;private final ToolDebugStagingCleanup cleanup;
    public ToolDebugRetentionContributor(boolean runs,ToolDebugRepository repository,ToolDebugRetentionService owners,ToolDebugStagingCleanup cleanup){this.runs=runs;this.repository=repository;this.owners=owners;this.cleanup=cleanup;}
    @Override public String targetCode(){return runs?ToolDebugRetentionService.RUN_TARGET:ToolDebugRetentionService.FILE_TARGET;}
    @Override public int order(){return runs?273:274;}
    @Override public RetentionResourceScope resourceScope(){return RetentionResourceScope.APP;}
    @Override public RetentionPolicyView policy(){return new RetentionPolicyView(targetCode(),order(),RetentionAction.DELETE,Duration.ZERO,Duration.ZERO,true);}
    @Override public RetentionCandidateBatch findCandidates(RetentionCleanupContext context,RetentionCursor cursor,int limit){
        int count=Math.min(1000,limit);var after=cursor==null?null:cursor.eligibleAt();var afterId=cursor==null?null:cursor.resourceId();
        var values=runs?repository.dueRuns(context.tenantId(),context.sourceAppId(),context.cutoff(),after,afterId,count).stream().map(r->new RetentionCandidate(r.id(),RetentionAction.DELETE,r.retentionExpiresAt())).toList():repository.dueStaging(context.tenantId(),context.sourceAppId(),context.cutoff(),after,afterId,count).stream().map(s->new RetentionCandidate(s.id(),RetentionAction.DELETE,s.nextCleanupAt())).toList();
        if(values.isEmpty())return RetentionCandidateBatch.empty();var last=values.getLast();return new RetentionCandidateBatch(values,new RetentionCursor(last.eligibleAt(),last.resourceId()),values.size()==count);
    }
    @Override public RetentionMutationResult apply(RetentionCleanupContext context,RetentionAction action,List<Long> ids){
        if(action!=RetentionAction.DELETE||ids==null||ids.isEmpty()||ids.size()>1000)throw new IllegalArgumentException("TOOL_DEBUG_CLEANUP_BATCH_INVALID");if(context.dryRun())return RetentionMutationResult.deleted(0);long changed=0;
        for(Long id:ids){if(runs){if(owners.release(context,id))changed++;}else{var file=repository.retentionStaging(context.tenantId(),context.sourceAppId(),id);if(file.isPresent()&&cleanup.cleanup(context,file.get()))changed++;}}
        return RetentionMutationResult.deleted(changed);
    }
}
