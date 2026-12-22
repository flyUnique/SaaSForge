package io.saasforge.notification.application;

import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record MarkAllInboxReadCommand(SecurityContext context) {
    public MarkAllInboxReadCommand {
        Objects.requireNonNull(context, "context must not be null");
    }
}
