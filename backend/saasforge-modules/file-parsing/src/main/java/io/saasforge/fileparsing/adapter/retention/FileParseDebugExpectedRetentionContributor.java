package io.saasforge.fileparsing.adapter.retention;

import io.saasforge.fileparsing.application.debug.FileParseDebugRetentionService;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.port.FileParseDebugRetentionRepository;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.retention.port.RetentionCleanupContributor;
import java.time.Duration;
import java.util.List;

public final class FileParseDebugExpectedRetentionContributor implements RetentionCleanupContributor {
    private final FileParseDebugRetentionRepository repository;
    private final FileParseDebugRetentionService service;
    public FileParseDebugExpectedRetentionContributor(FileParseDebugRetentionRepository repository,FileParseDebugRetentionService service) {
        this.repository=java.util.Objects.requireNonNull(repository); this.service=java.util.Objects.requireNonNull(service);
    }
    @Override public String targetCode() { return FileParseDebugRetentionService.EXPECTED_TARGET; }
    @Override public int order() { return 277; }
    @Override public RetentionResourceScope resourceScope() { return RetentionResourceScope.APP; }
    @Override public RetentionPolicyView policy() { return new RetentionPolicyView(targetCode(),order(),RetentionAction.DELETE,Duration.ZERO,Duration.ZERO,true); }
    @Override public RetentionCandidateBatch findCandidates(RetentionCleanupContext context,RetentionCursor cursor,int limit) {
        int size=Math.min(limit,1000);
        var values=repository.candidates(new Scope(context.tenantId(),context.sourceAppId()),true,context.cutoff(),cursor,size);
        if(values.isEmpty()) return RetentionCandidateBatch.empty();
        var last=values.getLast();
        return new RetentionCandidateBatch(values,new RetentionCursor(last.eligibleAt(),last.resourceId()),values.size()==size);
    }
    @Override public RetentionMutationResult apply(RetentionCleanupContext context,RetentionAction action,List<Long> ids) {
        if(action!=RetentionAction.DELETE) throw new IllegalArgumentException("debug retention only supports DELETE");
        return RetentionMutationResult.deleted(service.cleanupBatch(context,ids,true));
    }
}
