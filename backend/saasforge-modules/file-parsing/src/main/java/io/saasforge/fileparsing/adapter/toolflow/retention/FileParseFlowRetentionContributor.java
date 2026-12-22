package io.saasforge.fileparsing.adapter.toolflow.retention;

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
import java.util.Objects;

/** Trace cleanup precedes Artifact/Golden File release; each candidate is one bounded frozen Flow. */
public final class FileParseFlowRetentionContributor implements RetentionCleanupContributor {
    public static final String TARGET_CODE="file-parse-flow";
    public static final int MAX_BATCH_SIZE=10;
    public interface Store {
        RetentionCandidateBatch candidates(RetentionCleanupContext context, RetentionCursor cursor, int limit);
        long deleteEligible(RetentionCleanupContext context, List<Long> flowIds);
    }
    private final Store store;
    public FileParseFlowRetentionContributor(Store store) { this.store=Objects.requireNonNull(store); }
    @Override public String targetCode() { return TARGET_CODE; }
    @Override public int order() { return 269; }
    @Override public RetentionResourceScope resourceScope() { return RetentionResourceScope.APP; }
    @Override public RetentionPolicyView policy() {
        return new RetentionPolicyView(TARGET_CODE,order(),RetentionAction.DELETE,Duration.ZERO,Duration.ZERO,true);
    }
    @Override public RetentionCandidateBatch findCandidates(RetentionCleanupContext context, RetentionCursor cursor, int limit) {
        scope(context);
        if (limit<1) throw new IllegalArgumentException("FLOW_RETENTION_BATCH_INVALID");
        return store.candidates(context,cursor,Math.min(limit,MAX_BATCH_SIZE));
    }
    @Override public RetentionMutationResult apply(RetentionCleanupContext context, RetentionAction action, List<Long> ids) {
        scope(context);
        if (action!=RetentionAction.DELETE || ids==null || ids.isEmpty() || ids.size()>MAX_BATCH_SIZE
                || ids.stream().anyMatch(id->id==null || id<1)) throw new IllegalArgumentException("FLOW_RETENTION_BATCH_INVALID");
        if (context.dryRun()) return RetentionMutationResult.deleted(0);
        if (context.currentJobId()==null || context.currentJobId()<1) throw new IllegalArgumentException("FLOW_RETENTION_EXECUTION_REQUIRED");
        return RetentionMutationResult.deleted(store.deleteEligible(context,ids.stream().distinct().sorted().toList()));
    }
    private static void scope(RetentionCleanupContext context) {
        if (Objects.requireNonNull(context).resourceScope()!=RetentionResourceScope.APP) throw new IllegalArgumentException("FLOW_RETENTION_APP_REQUIRED");
    }
}
