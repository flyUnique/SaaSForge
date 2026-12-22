package io.saasforge.notification.adapter.persistence.mybatis;
public record LegacyNotificationSecretDelivery(Long id, String subject, String body, String payload, String status) { }
