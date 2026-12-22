package io.saasforge.retention.application;

import java.time.Instant;
import java.util.Optional;

public interface RetentionHoldRepository {

    RetentionHold insert(RetentionHold hold);

    Optional<RetentionHold> findById(Long appId, Long tenantId, Long holdId);

    Optional<RetentionHold> findById(Long appId, Long holdId);

    RetentionHoldPage page(RetentionHoldPageQuery query);

    boolean release(Long appId, Long tenantId, Long holdId, Long releasedBy, Instant releasedAt);
}
