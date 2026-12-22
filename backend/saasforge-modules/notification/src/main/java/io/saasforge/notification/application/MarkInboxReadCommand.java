package io.saasforge.notification.application;

import io.saasforge.security.SecurityContext;

public record MarkInboxReadCommand(SecurityContext context, Long inboxId) {
}
