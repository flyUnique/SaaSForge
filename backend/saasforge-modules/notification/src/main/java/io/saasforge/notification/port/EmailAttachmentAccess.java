package io.saasforge.notification.port;

import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.time.Instant;
import java.util.Objects;

/** Original human preview or a genuine native request/delivery; business identifiers are not execution identities. */
public sealed interface EmailAttachmentAccess {
    Long sourceAppId();
    Long tenantId();

    record Preview(SecurityContext original) implements EmailAttachmentAccess {
        public Preview {
            Objects.requireNonNull(original, "original");
            if (original.actor().actorType() != PrincipalType.SYS_USER || original.authMethod() != AuthenticationMethod.BEARER)
                throw new IllegalArgumentException("Original user session required for email preview");
        }
        @Override public Long sourceAppId() { return original.appId(); }
        @Override public Long tenantId() { return original.tenantId(); }
    }

    record AcceptedRequest(Long sourceAppId, Long tenantId, Long requestId, Long templateId) implements EmailAttachmentAccess {
        public AcceptedRequest {
            positive(sourceAppId); positive(tenantId); positive(requestId); positive(templateId);
        }
        public String executionReference() { return "notification.request." + requestId + ".template." + templateId; }
    }

    record Delivery(Long sourceAppId, Long tenantId, Long deliveryId, Attempt attempt) implements EmailAttachmentAccess {
        public Delivery(Long sourceAppId, Long tenantId, Long deliveryId) {
            this(sourceAppId, tenantId, deliveryId, null);
        }

        public Delivery { positive(sourceAppId); positive(tenantId); positive(deliveryId); }

        public String executionReference() {
            return attempt == null ? "notification.delivery." + deliveryId
                    : "notification-delivery:" + deliveryId + ":job:" + attempt.job().jobId()
                            + ":attempt:" + attempt.job().physicalAttempt();
        }

        public record Attempt(NotificationProviderExecution.JobAttempt job, long deliveryVersion, Instant deadline) {
            public Attempt {
                Objects.requireNonNull(job, "job");
                Objects.requireNonNull(deadline, "deadline");
                if (deliveryVersion <= 0) throw new IllegalArgumentException("Current sending delivery version required");
            }
        }
    }

    private static void positive(Long value) {
        if (value == null || value <= 0) throw new IllegalArgumentException("Positive native scope and execution identity required");
    }
}
