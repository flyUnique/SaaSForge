package io.saasforge.audit.adapter.persistence.mybatis;

import java.time.Instant;

public record AuditRetentionCandidateRow(Long resourceId, Instant eligibleAt) {
}
