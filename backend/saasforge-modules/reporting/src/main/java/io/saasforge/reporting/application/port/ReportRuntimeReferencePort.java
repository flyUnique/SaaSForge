package io.saasforge.reporting.application.port;

import io.saasforge.reporting.domain.business.ReportBusinessReference;
import java.time.Instant;

/** Durable, immutable business reference. Must be written in the same transaction as the association. */
public interface ReportRuntimeReferencePort {
    void retain(Long sourceAppId, Long tenantId, Long executionId, ReportBusinessReference reference,
                String executionReference, Instant boundAt);
}
