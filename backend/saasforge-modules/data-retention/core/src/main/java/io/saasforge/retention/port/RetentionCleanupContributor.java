package io.saasforge.retention.port;

import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.retention.core.RetentionResourceScope;

import java.util.List;

public interface RetentionCleanupContributor {

    String targetCode();

    /** Public resource owning this internal cleanup stage. */
    default String resourceTargetCode() {
        return targetCode();
    }

    /** Fixed authentication-secret deadlines retain their facts but cannot be extended by a resource hold. */
    default boolean supportsHolds() { return true; }

    int order();

    RetentionPolicyView policy();

    default RetentionResourceScope resourceScope() {
        return RetentionResourceScope.TENANT;
    }

    RetentionCandidateBatch findCandidates(
            RetentionCleanupContext context,
            RetentionCursor cursor,
            int limit
    );

    /** Physical cleanup stages may inherit the coordinator's verified Job and resource lock. */
    default RetentionMutationResult apply(RetentionCleanupContext context, RetentionAction action, List<Long> resourceIds,
            RetentionPhysicalCleanupGuard.BatchLock batchLock) {
        return apply(context, action, resourceIds);
    }

    RetentionMutationResult apply(
            RetentionCleanupContext context,
            RetentionAction action,
            List<Long> resourceIds
    );
}
