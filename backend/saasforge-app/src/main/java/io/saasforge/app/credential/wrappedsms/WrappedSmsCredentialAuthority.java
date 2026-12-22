package io.saasforge.app.credential.wrappedsms;

import io.saasforge.app.credential.notification.NotificationCredentialExecutionAuthority;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.notification.adapter.channel.sms.RoutingSmsMessageChannelPort;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.port.MessageChannelPort;
import io.saasforge.notification.port.NotificationProviderExecution;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.sms.aliyun.AliyunWrappedSmsRoute;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Objects;

import static io.saasforge.app.credential.wrappedsms.WrappedSmsCredentialBinding.PURPOSE;
import static io.saasforge.app.credential.wrappedsms.WrappedSmsCredentialBinding.SCHEME;
import static io.saasforge.app.credential.wrappedsms.WrappedSmsCredentialBinding.TYPE;
import static io.saasforge.app.credential.wrappedsms.WrappedSmsCredentialBinding.consumer;
import static io.saasforge.app.credential.wrappedsms.WrappedSmsCredentialBinding.policy;
import static io.saasforge.app.credential.wrappedsms.WrappedSmsCredentialBinding.scope;

final class WrappedSmsCredentialAuthority implements ScopedCredentialConsumerPort {

    record Proof(AliyunWrappedSmsRoute route, SendMessageCommand command, NotificationProviderExecution execution, String wireRecipient)
            implements CredentialExecution.AppProof {
        @Override public String toString() { return "WrappedSmsProof[REDACTED]"; }

        String reference() {
            return NotificationCredentialExecutionAuthority.reference("wrapped-sms", command, execution);
        }

        String effectReference() {
            return NotificationCredentialExecutionAuthority.effectReference("wrapped-sms", command, execution);
        }
    }

    private final List<AliyunWrappedSmsRoute> routes;
    private final WrappedSmsCredentialBinding slots;
    private final JdbcTemplate jdbc;
    private final CurrentCredentialUser users;
    private final NotificationCredentialExecutionAuthority executions;
    private final ObjectProvider<MessageChannelPort> smsChannel;

    WrappedSmsCredentialAuthority(List<AliyunWrappedSmsRoute> routes, WrappedSmsCredentialBinding slots, JdbcTemplate jdbc,
            CurrentCredentialUser users, NotificationCredentialExecutionAuthority executions,
            ObjectProvider<MessageChannelPort> smsChannel) {
        this.routes = List.copyOf(routes);
        this.slots = slots;
        this.jdbc = jdbc;
        this.users = users;
        this.executions = executions;
        this.smsChannel = smsChannel;
    }

    @Override public String consumerType() { return TYPE; }

    @Override
    public CredentialConsumerPolicy lockForBinding(SecurityContext context, BindCredentialCommand command) {
        var route = routes.stream().filter(value -> consumer(value).equals(command.consumer())).findFirst()
                .orElseThrow(WrappedSmsCredentialAuthority::denied);
        requireMaintainer(context, scope(route));
        if (!scope(route).equals(command.scope()) || !scope(route).equals(command.consumerScope())
                || !PURPOSE.equals(command.purpose()) || SCHEME != command.scheme()
                || command.fixedMaterialVersion() != null) throw denied();
        slots.lock(scope(route), route.id());
        if (slots.occupied(route)) throw new CredentialException(ErrorType.CONFLICT, "WRAPPED_SMS_REVISION_ALREADY_BOUND");
        return policy(route);
    }

    @Override
    public void lockForUnbinding(SecurityContext context, CredentialBinding binding) {
        var owner = binding.consumerScope();
        if (!TYPE.equals(binding.consumer().type()) || !owner.equals(binding.scope())
                || owner.ownerScope() == MetadataScope.TENANT || !PURPOSE.equals(binding.purpose())
                || SCHEME != binding.scheme() || binding.fixedMaterialVersion() != null) throw denied();
        requireMaintainer(context, owner);
        slots.lock(owner, binding.consumer().id());
        if (!slots.remove(binding)) throw denied();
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
                || !execution.reference().equals(proof.reference()) || !PURPOSE.equals(context.purpose())) throw denied();
        var route = proof.route();
        var command = proof.command();
        var attempt = proof.execution();
        if (!routes.contains(route) || command.channel() != MessageChannel.SMS
                || command.providerRoute() != null && !route.route().equals(command.providerRoute())
                || route.owner().scope() == MetadataScope.APP && !route.owner().appId().equals(command.sourceAppId())) throw denied();

        var deadline = executions.lockExecution(command, attempt, WrappedSmsCredentialAuthority::denied);
        var delivery = jdbc.query("""
                select d.channel_account_id, d.recipient_type, d.recipient_id, d.recipient_address_hash,
                    d.recipient_address_direct_allowed, t.config_payload->>'providerRoute'
                from message_delivery d join message_request r on r.id=d.request_id and r.tenant_id=d.tenant_id
                    join message_template t on t.id=d.template_id and t.app_id=r.source_app_id
                        and (t.tenant_id is null or t.tenant_id=d.tenant_id)
                where d.tenant_id=? and r.source_app_id=? and d.id=? and d.channel='SMS' and d.status='SENDING'
                    and d.version_no=? and d.wrapped_sms_effect_version is null
                for update of d for share of t
                """, (row, index) -> new DeliveryFacts(row.getObject(1, Long.class), row.getString(2), row.getString(3),
                row.getString(4), row.getBoolean(5), row.getString(6)),
                command.tenantId(), command.sourceAppId(), command.deliveryId(), attempt.deliveryVersion())
                .stream().findFirst().orElseThrow(WrappedSmsCredentialAuthority::denied);
        if (!delivery.matches(command)
                || !(smsChannel.getIfAvailable() instanceof RoutingSmsMessageChannelPort router)
                || !router.matchesManagedRecipient(command, route.route(), route.providerCode(),
                        normalized -> route.wireRecipient(normalized).equals(proof.wireRecipient()))) throw denied();
        if (command.accountId() != null && jdbc.query("""
                select id from message_channel_account where id=? and tenant_id=? and app_id=?
                    and channel='SMS' and status='ENABLED' for share
                """, (row, index) -> row.getLong(1), command.accountId(), command.tenantId(), command.sourceAppId()).isEmpty()) {
            throw denied();
        }

        slots.lock(scope(route), route.id());
        if (!WrappedSmsCredentialBinding.matches(route, binding) || slots.find(route).filter(binding.id()::equals).isEmpty()) throw denied();
        return new AppAdmission(policy(route), deadline);
    }

    @Override
    public void confirmAppDispatch(CredentialUseContext context, CredentialBinding binding, CredentialExecution.App execution) {
        var proof = (Proof) execution.proof();
        var route = proof.route();
        var command = proof.command();
        // The credential core calls this with the delivery, binding and root still locked.
        if (jdbc.update("""
                update message_delivery set wrapped_sms_effect_version=?,wrapped_sms_effect_reference=?,
                    wrapped_sms_effect_at=clock_timestamp(),wrapped_sms_provider_id=?,wrapped_sms_policy_revision=?,wrapped_sms_policy_digest=?
                where id=? and tenant_id=? and version_no=? and wrapped_sms_effect_version is null
                """, proof.execution().deliveryVersion(), proof.effectReference(), route.id(), route.revision(), route.policyDigest(),
                command.deliveryId(), command.tenantId(), proof.execution().deliveryVersion()) != 1) throw denied();
    }

    SecurityContext requireMaintainer(SecurityContext context, CredentialScope owner) {
        String prefix = owner.ownerScope() == MetadataScope.APP ? "app-" : "platform-";
        var current = users.require(context, NotificationCredentialExecutionAuthority.MANAGE,
                "credential:" + prefix + "binding:write", "credential:" + prefix + "material:use");
        if (!"ADMIN".equals(current.tenantContext().tenantType())
                || !current.hasDataScope("notification:message", DataScopeType.ALL)
                || owner.ownerScope() == MetadataScope.APP && !current.appId().equals(owner.appId())
                || owner.ownerScope() == MetadataScope.GLOBAL && !current.isSuperAdmin()) throw denied();
        executions.requireActiveScope(current, WrappedSmsCredentialAuthority::denied);
        return current;
    }

    static CredentialException denied() {
        return new CredentialException(ErrorType.FORBIDDEN, "WRAPPED_SMS_CREDENTIAL_DENIED");
    }

    private record DeliveryFacts(Long accountId, String recipientType, String recipientId, String addressHash,
            boolean directAddress, String providerRoute) {
        boolean matches(SendMessageCommand command) {
            return Objects.equals(accountId, command.accountId()) && recipientType.equals(command.recipientType().name())
                    && Objects.equals(recipientId, command.recipientId()) && Objects.equals(addressHash, command.recipientAddressHash())
                    && directAddress == command.directRecipientAddressAllowed()
                    && Objects.equals(providerRoute == null ? null : providerRoute.trim(), command.providerRoute());
        }
    }
}
