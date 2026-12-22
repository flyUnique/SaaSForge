package io.saasforge.app.credential.storage;

import io.saasforge.app.notification.email.FileModuleEmailAttachmentAdapter;
import io.saasforge.app.notification.email.NotificationAttachmentStorageProof;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.notification.adapter.messaging.NotificationDeliveryJobPayload;
import io.saasforge.notification.application.NotificationSecretCodec;
import io.saasforge.notification.application.email.EmailChannelPayloadCodec;
import io.saasforge.notification.application.email.EmailTemplateConfigurationParser;
import io.saasforge.notification.application.email.EmailTemplateStaticResources;
import io.saasforge.notification.port.NotificationRepository;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

import static io.saasforge.app.credential.storage.StorageExecutionAuthority.denied;
import static io.saasforge.app.credential.storage.StorageExecutionAuthority.earlier;

/** Authorizes attachment preparation from the notification owner before storage material can be opened. */
final class NotificationAttachmentStorageAuthority {
    private static final JsonMapper JSON = new JsonMapper();
    private final EmailChannelPayloadCodec payloads = new EmailChannelPayloadCodec();
    private final AsyncJobRepository jobs;
    private final NotificationRepository notifications;
    private final EmailTemplateConfigurationParser templates;
    private final NotificationSecretCodec secrets;
    private final Clock clock;

    NotificationAttachmentStorageAuthority(AsyncJobRepository jobs, NotificationRepository notifications,
            EmailTemplateConfigurationParser templates, NotificationSecretCodec secrets, Clock clock) {
        this.jobs = jobs;
        this.notifications = notifications;
        this.templates = templates;
        this.secrets = secrets;
        this.clock = clock;
    }

    Instant requireCurrentJob(NotificationAttachmentStorageProof proof, FileStorageOperation operation, boolean lock) {
        var delivery = proof.delivery();
        var execution = operation.execution();
        var binding = operation.validatedBinding();
        var expected = proof.binding();
        if (operation.action() != FileStorageOperation.Action.READ
                || !FileModuleEmailAttachmentAdapter.PURPOSE.equals(operation.internalPurpose())
                || !delivery.tenantId().equals(execution.tenantId()) || !delivery.sourceAppId().equals(execution.sourceAppId())
                || !proof.reference().equals(execution.executionReference()) || binding == null
                || !proof.ownerTenantId().equals(operation.identity().ownerTenantId())
                || !proof.ownerTenantId().equals(binding.tenantId()) || !delivery.sourceAppId().equals(binding.sourceAppId())
                || !proof.fileCode().equals(operation.identity().fileCode())
                || !binding.matchesRole(expected.bizType(), expected.bizId(), expected.bizRole())) throw denied();

        var attempt = delivery.attempt().job();
        var job = (lock ? jobs.findByIdForUpdate(delivery.tenantId(), delivery.sourceAppId(), attempt.jobId())
                : jobs.findById(delivery.tenantId(), delivery.sourceAppId(), attempt.jobId())).orElseThrow(StorageExecutionAuthority::denied);
        if (job.status() != AsyncJobStatus.RUNNING || job.attempts() != attempt.physicalAttempt() || job.startedAt() == null
                || job.cancellationRequestedAt() != null || job.timeoutAt() == null || !job.timeoutAt().isAfter(clock.instant())) {
            throw denied();
        }
        NotificationDeliveryJobPayload payload;
        try {
            payload = NotificationDeliveryJobPayload.from(job);
        } catch (IllegalArgumentException malformed) {
            throw denied();
        }
        if (!delivery.deliveryId().equals(payload.deliveryId()) || !payload.idempotencyKey().equals(job.idempotencyKey())) throw denied();
        return job.timeoutAt();
    }

    Instant requireCurrentDelivery(NotificationAttachmentStorageProof proof, Instant jobDeadline, boolean lock) {
        var access = proof.delivery();
        var attempt = access.attempt();
        var delivery = notifications.findSendingEmailForAttachment(access.tenantId(), access.sourceAppId(),
                access.deliveryId(), attempt.deliveryVersion(), lock).orElseThrow(StorageExecutionAuthority::denied);
        Instant deadline = earlier(earlier(jobDeadline, attempt.deadline()), delivery.updatedAt().plusSeconds(60));
        var now = clock.instant();
        var encoded = delivery.channelPayloadSnapshot();
        if (!now.isBefore(deadline) || NotificationSecretCodec.isErased(encoded)) throw denied();
        try {
            if (NotificationSecretCodec.isSecret(encoded)) {
                deadline = earlier(deadline, NotificationSecretCodec.deadline(encoded));
                if (!now.isBefore(deadline)) throw denied();
                encoded = JSON.readTree(secrets.open(access.tenantId(), access.sourceAppId(), delivery.id(), encoded, now))
                        .path("payload").asString();
            }
            var snapshot = payloads.decode(encoded);
            boolean selected = snapshot.attachments().stream().anyMatch(attachment ->
                    "RESOLVED".equalsIgnoreCase(attachment.resolutionStatus())
                            && matches(proof, attachment.fileCode(), attachment.bizType(), attachment.bizId(), attachment.bizRole()))
                    || snapshot.inlineImages().stream().anyMatch(image ->
                            matches(proof, image.fileCode(), image.bizType(), image.bizId(), image.bizRole()));
            if (!selected) throw denied();
            if (EmailTemplateStaticResources.BIZ_TYPE.equals(proof.binding().bizType())) {
                if (!delivery.templateId().toString().equals(proof.binding().bizId())) throw denied();
                EmailTemplateStaticResources.findExact(notifications, templates, access.sourceAppId(), access.tenantId(),
                        delivery.templateId(), proof.fileCode(), proof.binding().bizRole())
                        .filter(template -> template.templateCode().equals(delivery.templateCode())
                                && template.version().equals(delivery.templateVersion())
                                && (template.tenantId() == null || template.tenantId().equals(proof.ownerTenantId())))
                        .orElseThrow(StorageExecutionAuthority::denied);
            } else if (!access.tenantId().equals(proof.ownerTenantId())) {
                throw denied();
            }
        } catch (RuntimeException rejected) {
            throw denied();
        }
        return deadline;
    }

    private static boolean matches(NotificationAttachmentStorageProof proof, String fileCode, String type, String id, String role) {
        var binding = proof.binding();
        return proof.fileCode().equals(fileCode) && Objects.equals(binding.bizType(), type)
                && Objects.equals(binding.bizId(), id) && Objects.equals(binding.bizRole(), role);
    }
}
