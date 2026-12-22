package io.saasforge.fileparsing.adapter.retention;

import io.saasforge.fileparsing.application.debug.FileParseDebugStagingService;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.port.FileParseDebugStagingRepository;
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
import java.util.Objects;

/** Default retention stage: claims only unpublished uploads; physical retry follows commit. */
public final class FileParseDebugStagingRetentionContributor implements RetentionCleanupContributor {
    private final FileParseDebugStagingRepository repository;
    private final FileParseDebugStagingService service;
    public FileParseDebugStagingRetentionContributor(FileParseDebugStagingRepository repository,FileParseDebugStagingService service) {
        this.repository=Objects.requireNonNull(repository); this.service=Objects.requireNonNull(service);
    }
    @Override public String targetCode() { return FileParseDebugStagingService.TARGET_CODE; }
    @Override public int order() { return 275; }
    @Override public RetentionResourceScope resourceScope() { return RetentionResourceScope.APP; }
    @Override public RetentionPolicyView policy() { return new RetentionPolicyView(targetCode(),order(),RetentionAction.DELETE,Duration.ZERO,Duration.ZERO,true); }
    @Override public RetentionCandidateBatch findCandidates(RetentionCleanupContext context,RetentionCursor cursor,int limit) {
        int pageSize=Math.min(limit,1000);
        var values=repository.candidates(new Scope(context.tenantId(),context.sourceAppId()),context.cutoff(),cursor==null?null:cursor.eligibleAt(),cursor==null?null:cursor.resourceId(),pageSize);
        if(values.isEmpty()) return RetentionCandidateBatch.empty();
        var last=values.getLast();
        return new RetentionCandidateBatch(values.stream().map(v -> new RetentionCandidate(v.id(),RetentionAction.DELETE,v.nextCleanupAt())).toList(),
                new RetentionCursor(last.nextCleanupAt(),last.id()),values.size()==pageSize);
    }
    @Override public RetentionMutationResult apply(RetentionCleanupContext context,RetentionAction action,List<Long> ids) {
        if(action!=RetentionAction.DELETE || ids==null || ids.isEmpty()) throw new IllegalArgumentException("staging cleanup requires bounded delete IDs");
        if(context.dryRun()) return RetentionMutationResult.deleted(0);
        return RetentionMutationResult.deleted(service.cleanupBatch(context,ids));
    }
}
