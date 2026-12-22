package io.saasforge.app.credential.smtp;

import io.saasforge.app.credential.notification.NotificationCredentialExecutionAuthority;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.notification.adapter.channel.email.SmtpConnection;
import io.saasforge.notification.port.NotificationProviderExecution;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.Objects;

import static io.saasforge.app.credential.smtp.SmtpCredentialPolicy.PURPOSE;
import static io.saasforge.app.credential.smtp.SmtpCredentialPolicy.SCHEME;
import static io.saasforge.app.credential.smtp.SmtpCredentialPolicy.TYPE;
import static io.saasforge.app.credential.smtp.SmtpCredentialPolicy.consumer;
import static io.saasforge.app.credential.smtp.SmtpCredentialPolicy.policy;
import static io.saasforge.app.credential.smtp.SmtpCredentialPolicy.scope;

final class SmtpCredentialAuthority implements ScopedCredentialConsumerPort {
    static final String MANAGE = NotificationCredentialExecutionAuthority.MANAGE;
    static final String EFFECT_UNKNOWN = "EMAIL_ACCEPTANCE_UNKNOWN";

    record Proof(SendMessageCommand command, NotificationProviderExecution execution) implements CredentialExecution.AppProof { }

    private final SmtpConnection connection;
    private final SmtpCredentialSlots slots;
    private final JdbcTemplate jdbc;
    private final CurrentCredentialUser users;
    private final NotificationCredentialExecutionAuthority executions;

    SmtpCredentialAuthority(SmtpConnection connection, SmtpCredentialSlots slots, JdbcTemplate jdbc,
            CurrentCredentialUser users, NotificationCredentialExecutionAuthority executions) {
        this.connection = connection;
        this.slots = slots;
        this.jdbc = jdbc;
        this.users = users;
        this.executions = executions;
    }

    @Override public String consumerType() { return TYPE; }

    @Override
    public CredentialConsumerPolicy lockForBinding(SecurityContext context, BindCredentialCommand command) {
        requireMaintainer(context);
        if (!scope(connection).equals(command.scope()) || !scope(connection).equals(command.consumerScope())
                || !consumer(connection).equals(command.consumer()) || !PURPOSE.equals(command.purpose())
                || SCHEME != command.scheme() || command.fixedMaterialVersion() == null) {
            throw denied();
        }
        slots.lock(scope(connection), connection.id());
        if (slots.occupied(connection)) throw new CredentialException(ErrorType.CONFLICT, "SMTP_REVISION_ALREADY_BOUND");
        return policy(connection);
    }

    @Override
    public void lockForUnbinding(SecurityContext context, CredentialBinding binding) {
        var owner = binding.consumerScope();
        if (!TYPE.equals(binding.consumer().type()) || !owner.equals(binding.scope())
                || !PURPOSE.equals(binding.purpose()) || SCHEME != binding.scheme()
                || owner.ownerScope() == MetadataScope.TENANT) {
            throw denied();
        }
        requireMaintainer(context, owner.ownerScope(), owner.appId());
        slots.lock(owner, binding.consumer().id());
        if (!slots.linked(binding)) throw denied();
        if (connection != null && scope(connection).equals(owner) && connection.id().equals(binding.consumer().id())
                && binding.consumerPolicy().revision() >= connection.revision()) {
            throw new CredentialException(ErrorType.CONFLICT, "SMTP_REVISION_STILL_CONFIGURED");
        }
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from message_delivery d join message_request r on r.id=d.request_id
                    and r.tenant_id=d.tenant_id where d.channel='EMAIL' and d.status in ('PENDING','SENDING','RETRYING')
                    and d.smtp_connection_id=? and d.smtp_connection_revision=? and d.smtp_policy_digest=?
                    and (cast(? as bigint) is null or r.source_app_id=?))
                """, Boolean.class, binding.consumer().id(), binding.consumerPolicy().revision(),
                binding.consumerPolicy().securityConfigurationDigest(), owner.appId(), owner.appId()))) {
            throw new CredentialException(ErrorType.CONFLICT, "SMTP_REVISION_STILL_REFERENCED");
        }
        // The old immutable link stays as a tombstone, so the revision cannot be rebound.
    }

    @Override
    public CredentialConsumerPolicy lockForAppUse(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.App execution) {
        return lockForAppAdmission(context, binding, execution).policy();
    }

    @Override
    public AppAdmission lockForAppAdmission(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.App execution) {
        if (!(execution.proof() instanceof Proof proof) || execution.securityContext() != proof.execution().context()
                || !execution.reference().equals(reference(proof)) || !PURPOSE.equals(context.purpose())) {
            throw denied();
        }
        Instant deadline = lockDelivery(proof);
        lockBinding(binding);
        return new AppAdmission(policy(connection), deadline);
    }

    Instant lockDelivery(Proof proof) {
        var command = proof.command();
        var execution = proof.execution();
        var context = execution.context();
        if (connection == null || !command.sourceAppId().equals(context.appId()) || !command.tenantId().equals(context.tenantId())
                || !connection.providerCode().equals(command.providerCode())
                || (connection.owner().scope() == MetadataScope.APP && !context.appId().equals(connection.owner().appId()))) {
            throw denied();
        }
        Instant deadline = executions.lockExecution(command, execution, SmtpCredentialAuthority::denied);
        var delivery = jdbc.query("""
                select d.smtp_data_version, d.channel_account_id, d.recipient_type, d.recipient_id,
                    d.recipient_address_hash, d.recipient_address_direct_allowed, d.provider_code
                from message_delivery d join message_request r on r.id=d.request_id and r.tenant_id=d.tenant_id
                where d.tenant_id=? and r.source_app_id=? and d.id=? and d.channel='EMAIL'
                    and d.status='SENDING' and d.version_no=?
                    and d.smtp_connection_id=? and d.smtp_connection_revision=? and d.smtp_policy_digest=?
                for update of d
                """, (row, index) -> new DeliveryFacts(row.getObject(1, Long.class), row.getObject(2, Long.class),
                row.getString(3), row.getString(4), row.getString(5), row.getBoolean(6), row.getString(7)),
                command.tenantId(), command.sourceAppId(), command.deliveryId(), execution.deliveryVersion(),
                connection.id(), connection.revision(), policy(connection).securityConfigurationDigest())
                .stream().findFirst().orElseThrow(SmtpCredentialAuthority::denied);
        if (!delivery.matches(command)) throw denied();
        if (delivery.dataVersion() != null) {
            throw new CredentialException(ErrorType.CONFLICT, EFFECT_UNKNOWN);
        }
        if (command.accountId() != null && jdbc.query("""
                select id from message_channel_account where id=? and tenant_id=? and app_id=?
                    and channel='EMAIL' and status='ENABLED' and provider_code=? for share
                """, (row, index) -> row.getLong(1), command.accountId(), command.tenantId(),
                command.sourceAppId(), command.providerCode()).isEmpty()) {
            throw denied();
        }
        return deadline;
    }

    void lockBinding(CredentialBinding binding) {
        slots.lock(scope(connection), connection.id());
        if (!SmtpCredentialPolicy.matches(connection, binding)
                || slots.find(connection).filter(binding.id()::equals).isEmpty()) throw denied();
    }

    SecurityContext requireMaintainer(SecurityContext context) {
        if (connection == null) throw denied();
        return requireMaintainer(context, connection.owner().scope(), connection.owner().appId());
    }

    SecurityContext requireMaintainer(SecurityContext context, MetadataScope owner, Long appId) {
        String prefix = owner == MetadataScope.APP ? "app-" : "platform-";
        var current = users.require(context, MANAGE, "credential:" + prefix + "binding:write", "credential:" + prefix + "material:use");
        if (!"ADMIN".equals(current.tenantContext().tenantType())
                || !current.hasDataScope("notification:message", DataScopeType.ALL)
                || owner == MetadataScope.APP && !current.appId().equals(appId)
                || owner == MetadataScope.GLOBAL && !current.isSuperAdmin()) {
            throw denied();
        }
        executions.requireActiveScope(current, SmtpCredentialAuthority::denied);
        return current;
    }

    static String reference(Proof proof) {
        return NotificationCredentialExecutionAuthority.reference("smtp", proof.command(), proof.execution());
    }

    static String effectReference(Proof proof) {
        return NotificationCredentialExecutionAuthority.effectReference("smtp", proof.command(), proof.execution());
    }

    static CredentialException denied() {
        return new CredentialException(ErrorType.FORBIDDEN, "SMTP_CREDENTIAL_DENIED");
    }

    private record DeliveryFacts(Long dataVersion, Long accountId, String recipientType, String recipientId,
            String addressHash, boolean directAddress, String providerCode) {
        boolean matches(SendMessageCommand command) {
            return Objects.equals(accountId, command.accountId()) && recipientType.equals(command.recipientType().name())
                    && Objects.equals(recipientId, command.recipientId()) && Objects.equals(addressHash, command.recipientAddressHash())
                    && directAddress == command.directRecipientAddressAllowed()
                    && (providerCode == null || providerCode.equals(command.providerCode()));
        }
    }
}
