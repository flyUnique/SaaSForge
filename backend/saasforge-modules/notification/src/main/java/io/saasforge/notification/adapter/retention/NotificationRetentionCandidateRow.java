package io.saasforge.notification.adapter.retention;

import java.time.Instant;

public record NotificationRetentionCandidateRow(Long resourceId, Instant eligibleAt) {
}
