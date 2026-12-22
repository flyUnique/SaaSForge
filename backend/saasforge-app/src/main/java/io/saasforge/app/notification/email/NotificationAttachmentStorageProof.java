package io.saasforge.app.notification.email;

import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.port.SystemFileStorageProof;
import io.saasforge.notification.port.EmailAttachmentAccess;

import java.util.Objects;

/** Exact file selected for preparation of an owned email delivery attempt. */
public record NotificationAttachmentStorageProof(
        EmailAttachmentAccess.Delivery delivery, Long ownerTenantId, String fileCode, ExpectedFileBinding binding
) implements SystemFileStorageProof {
    public NotificationAttachmentStorageProof {
        Objects.requireNonNull(delivery, "delivery");
        Objects.requireNonNull(delivery.attempt(), "delivery attempt");
        Objects.requireNonNull(ownerTenantId, "owner tenant");
        Objects.requireNonNull(fileCode, "file code");
        Objects.requireNonNull(binding, "file binding");
    }

    public String reference() {
        return delivery.executionReference();
    }
}
