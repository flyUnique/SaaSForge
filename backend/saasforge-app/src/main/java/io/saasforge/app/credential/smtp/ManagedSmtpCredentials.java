package io.saasforge.app.credential.smtp;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialKind;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.error.ApplicationException;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.notification.adapter.channel.email.SmtpConnection;
import io.saasforge.notification.port.NotificationProviderExecution;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.notification.port.SendFailureDisposition;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.SendMessageResult;
import io.saasforge.notification.port.SmtpCredentialSendPort;
import io.saasforge.security.SecurityContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import static io.saasforge.app.credential.smtp.SmtpCredentialAuthority.EFFECT_UNKNOWN;
import static io.saasforge.app.credential.smtp.SmtpCredentialAuthority.denied;
import static io.saasforge.app.credential.smtp.SmtpCredentialPolicy.PURPOSE;
import static io.saasforge.app.credential.smtp.SmtpCredentialPolicy.SCHEME;
import static io.saasforge.app.credential.smtp.SmtpCredentialPolicy.consumer;
import static io.saasforge.app.credential.smtp.SmtpCredentialPolicy.policy;
import static io.saasforge.app.credential.smtp.SmtpCredentialPolicy.scope;

public final class ManagedSmtpCredentials implements SmtpCredentialSendPort {
    public record Selection(MetadataScope ownerScope, Long connectionId, Long connectionRevision,
            Long credentialId, boolean canSelect) {
        static Selection unavailable() { return new Selection(null, null, null, null, false); }
    }

    private final SmtpConnection connection;
    private final SmtpCredentialSlots slots;
    private final SmtpCredentialAuthority authority;
    private final JdbcTemplate jdbc;
    private final CredentialRepository records;
    private final CredentialBindingRepository bindings;
    private final CredentialBindingService bindingService;
    private final CredentialAccessService access;
    private final CredentialUnitOfWork transactions;
    private final CurrentCredentialUser users;
    private final Clock clock;
    private final NotificationRepository notifications;

    ManagedSmtpCredentials(SmtpConnection connection, SmtpCredentialSlots slots, SmtpCredentialAuthority authority,
            JdbcTemplate jdbc, CredentialRepository records, CredentialBindingRepository bindings,
            CredentialBindingService bindingService, CredentialAccessService access, CredentialUnitOfWork transactions,
            CurrentCredentialUser users, Clock clock, NotificationRepository notifications) {
        this.connection = connection;
        this.slots = slots;
        this.authority = authority;
        this.jdbc = jdbc;
        this.records = records;
        this.bindings = bindings;
        this.bindingService = bindingService;
        this.access = access;
        this.transactions = transactions;
        this.users = users;
        this.clock = clock;
        this.notifications = notifications;
    }

    public Selection selection(SecurityContext context) {
        if (connection == null) return Selection.unavailable();
        try {
            users.requireRecord(context, scope(connection), "read");
        } catch (ApplicationException rejected) {
            return Selection.unavailable();
        }
        boolean canSelect = false;
        try {
            authority.requireMaintainer(context);
            canSelect = !slots.occupied(connection);
        } catch (ApplicationException rejected) {
            // A record reader may see the safe reference without receiving the bind action.
        }
        return new Selection(connection.owner().scope(), connection.id(), connection.revision(),
                binding().map(CredentialBinding::credentialId).orElse(null), canSelect);
    }

    public Selection select(SecurityContext context, Long connectionId, Long connectionRevision, Long credentialId) {
        var current = authority.requireMaintainer(context);
        if (!connection.id().equals(connectionId) || !Objects.equals(connection.revision(), connectionRevision)) throw denied();
        users.requireRecord(current, scope(connection), "read");
        transactions.required(() -> {
            var owner = scope(connection);
            var root = records.find(owner, credentialId).orElseThrow(SmtpCredentialAuthority::denied);
            var binding = bindingService.bindScoped(current, new BindCredentialCommand(owner, root.id(), owner,
                    consumer(connection), PURPOSE, policy(connection), SCHEME, root.currentVersion()));
            slots.insert(connection, binding);
            return null;
        });
        return selection(current);
    }

    public void retire(SecurityContext context, MetadataScope owner, Long bindingId, long expectedVersion) {
        var scope = switch (owner) {
            case APP -> CredentialScope.app(context.appId());
            case GLOBAL -> CredentialScope.global();
            default -> throw denied();
        };
        var current = authority.requireMaintainer(context, owner, scope.appId());
        var binding = bindings.find(scope, bindingId)
                .filter(value -> SmtpCredentialPolicy.TYPE.equals(value.consumer().type()))
                .orElseThrow(SmtpCredentialAuthority::denied);
        bindingService.unbindScoped(current, scope, binding.id(), expectedVersion);
    }

    @Override
    public void freezeProvider(Long appId, Long tenantId, Long deliveryId) {
        if (connection == null || jdbc.update("""
                update message_delivery d set smtp_connection_id=?,smtp_connection_revision=?,smtp_policy_digest=?
                from message_request r where d.id=? and d.tenant_id=? and r.source_app_id=?
                    and r.tenant_id=d.tenant_id and r.id=d.request_id and d.channel='EMAIL' and d.status='PENDING'
                    and d.smtp_connection_id is null
                """, connection.id(), connection.revision(), policy(connection).securityConfigurationDigest(),
                deliveryId, tenantId, appId) != 1) throw denied();
    }

    @Override
    public boolean hasPinnedProvider(Long appId, Long tenantId, Long deliveryId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from message_delivery d join message_request r on r.id=d.request_id
                    and r.tenant_id=d.tenant_id where d.id=? and d.tenant_id=? and r.source_app_id=?
                    and d.channel='EMAIL' and d.smtp_connection_id is not null)
                """, Boolean.class, deliveryId, tenantId, appId));
    }

    @Override
    public boolean hasReadyBinding() {
        return binding().filter(binding -> binding.status() == CredentialBinding.Status.ACTIVE)
                .flatMap(binding -> records.find(binding.scope(), binding.credentialId()).filter(root ->
                        root.status() == CredentialStatus.ACTIVE && root.kind() == CredentialKind.USERNAME_PASSWORD
                                && binding.policyGeneration() == root.policyGeneration()
                                && Objects.equals(binding.fixedMaterialVersion(), root.currentVersion())
                                && (root.expiresAt() == null || clock.instant().isBefore(root.expiresAt()))))
                .isPresent();
    }

    @Override
    public SendMessageResult send(SendMessageCommand command, NotificationProviderExecution execution, NativeSend operation) {
        var proof = new SmtpCredentialAuthority.Proof(command, execution);
        if (notifications.hasSmtpDataFence(command.tenantId(), command.sourceAppId(), command.deliveryId())) {
            return failure(EFFECT_UNKNOWN, SendFailureDisposition.UNKNOWN);
        }
        try {
            var binding = binding().orElseThrow(SmtpCredentialAuthority::denied);
            var owner = scope(connection);
            var context = new CredentialUseContext(owner, owner, consumer(connection), PURPOSE, policy(connection),
                    execution.deadline(), new CredentialExecution.App(execution.context(),
                    SmtpCredentialAuthority.reference(proof), proof), binding.bindingGeneration());
            try (var lease = access.openMaterial(context, binding.id())) {
                if (!(lease.material() instanceof CredentialMaterial.UsernamePassword material)) throw denied();
                Instant deadline = lease.permit().expiresAt();
                var outcome = operation.send(material.username(), material.password(), deadline, lease.permit()::consume,
                        () -> revalidateAuthResponse(proof, binding, lease.permit().expiresAt()),
                        () -> markData(proof, binding, lease.permit().expiresAt()));
                if (!outcome.accepted() && outcome.failureDisposition() != SendFailureDisposition.UNKNOWN) {
                    clearKnownRejected(proof);
                }
                return outcome;
            }
        } catch (ApplicationException rejected) {
            if (EFFECT_UNKNOWN.equals(rejected.errorCode())) return failure(EFFECT_UNKNOWN, SendFailureDisposition.UNKNOWN);
            return failure("EMAIL_SMTP_CREDENTIAL_UNAVAILABLE", SendFailureDisposition.PERMANENT);
        } catch (RuntimeException unavailable) {
            // The next attempt or stopped-Job reconciliation can inspect the same durable fence.
            return notifications.hasSmtpDataFence(command.tenantId(), command.sourceAppId(), command.deliveryId())
                    ? failure(EFFECT_UNKNOWN, SendFailureDisposition.UNKNOWN)
                    : failure("EMAIL_SMTP_ADMISSION_UNAVAILABLE", SendFailureDisposition.RETRYABLE);
        }
    }

    private Optional<CredentialBinding> binding() {
        if (connection == null) return Optional.empty();
        return slots.find(connection).flatMap(id -> bindings.find(scope(connection), id))
                .filter(binding -> SmtpCredentialPolicy.matches(connection, binding));
    }

    private void revalidateAuthResponse(SmtpCredentialAuthority.Proof proof, CredentialBinding admitted, Instant deadline) {
        Instant cutoff = transactions.required(() -> lockLiveCredential(proof, admitted, deadline));
        requireBefore(cutoff);
    }

    private Instant lockLiveCredential(SmtpCredentialAuthority.Proof proof, CredentialBinding admitted, Instant deadline) {
        Instant ownerDeadline = authority.lockDelivery(proof);
        authority.lockBinding(admitted);
        var root = records.findForUpdate(admitted.scope(), admitted.credentialId()).orElseThrow(SmtpCredentialAuthority::denied);
        var current = bindings.findForUpdate(admitted.scope(), admitted.id()).orElseThrow(SmtpCredentialAuthority::denied);
        if (!current.equals(admitted) || current.status() != CredentialBinding.Status.ACTIVE
                || root.kind() != CredentialKind.USERNAME_PASSWORD || root.status() != CredentialStatus.ACTIVE
                || current.policyGeneration() != root.policyGeneration()
                || !Objects.equals(current.fixedMaterialVersion(), root.currentVersion())) throw denied();
        Instant cutoff = ownerDeadline.isBefore(deadline) ? ownerDeadline : deadline;
        if (root.expiresAt() != null && root.expiresAt().isBefore(cutoff)) cutoff = root.expiresAt();
        requireBefore(cutoff);
        return cutoff;
    }

    private Instant requireBefore(Instant cutoff) {
        Instant now = clock.instant();
        if (!now.isBefore(cutoff)) throw denied();
        return now;
    }

    private void markData(SmtpCredentialAuthority.Proof proof, CredentialBinding admitted, Instant deadline) {
        transactions.required(() -> {
            Instant now = requireBefore(lockLiveCredential(proof, admitted, deadline));
            if (jdbc.update("""
                    update message_delivery set smtp_data_version=?,smtp_data_reference=?,smtp_data_at=?
                    where id=? and tenant_id=? and version_no=? and smtp_data_version is null
                    """, proof.execution().deliveryVersion(), SmtpCredentialAuthority.effectReference(proof), Timestamp.from(now),
                    proof.command().deliveryId(), proof.command().tenantId(), proof.execution().deliveryVersion()) != 1) throw denied();
            return null;
        });
    }

    private void clearKnownRejected(SmtpCredentialAuthority.Proof proof) {
        jdbc.update("""
                update message_delivery d set smtp_data_version=null,smtp_data_reference=null,smtp_data_at=null
                from message_request r where d.id=? and d.tenant_id=? and r.source_app_id=? and r.tenant_id=d.tenant_id
                    and r.id=d.request_id and d.smtp_data_version=? and d.smtp_data_reference=?
                """, proof.command().deliveryId(), proof.command().tenantId(), proof.command().sourceAppId(),
                proof.execution().deliveryVersion(), SmtpCredentialAuthority.effectReference(proof));
    }

    private static SendMessageResult failure(String code, SendFailureDisposition disposition) {
        boolean unknown = disposition == SendFailureDisposition.UNKNOWN;
        return new SendMessageResult(false, null, unknown ? "UNKNOWN" : "REJECTED", code,
                unknown ? "SMTP acceptance is unknown" : "SMTP message was not accepted", null, disposition);
    }
}
