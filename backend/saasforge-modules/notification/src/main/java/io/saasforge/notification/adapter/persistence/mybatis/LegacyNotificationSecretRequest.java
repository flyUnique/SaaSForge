package io.saasforge.notification.adapter.persistence.mybatis;
import java.time.Instant;
public record LegacyNotificationSecretRequest(Long id, Long tenantId, Long sourceAppId, String variableSnapshot, Instant expiresAt) { }
