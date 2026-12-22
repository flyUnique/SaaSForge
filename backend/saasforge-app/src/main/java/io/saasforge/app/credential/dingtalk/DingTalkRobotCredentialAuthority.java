package io.saasforge.app.credential.dingtalk;

import io.saasforge.app.credential.notification.NotificationCredentialExecutionAuthority;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.app.credential.web.CredentialBindingReferenceReader;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialMaterialFacts;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.notification.application.DingTalkRobotMentionPolicy;
import io.saasforge.notification.application.NotificationSecretCodec;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageChannelAccount;
import io.saasforge.notification.domain.MessageChannelAccountStatus;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.NotificationProviderExecution;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.util.Objects;
import tools.jackson.databind.json.JsonMapper;

import static io.saasforge.app.credential.dingtalk.DingTalkRobotCredentialSlots.Route;
import static io.saasforge.app.credential.dingtalk.DingTalkRobotCredentialSlots.Slot;
import static io.saasforge.app.credential.dingtalk.DingTalkRobotCredentialSlots.TYPE;

final class DingTalkRobotCredentialAuthority implements ScopedCredentialConsumerPort, CredentialBindingReferenceReader {
    static final String READ = "notification:message:read";
    private static final String BIND = "credential:binding:write";
    private static final String USE = "credential:material:use";
    private static final JsonMapper JSON = new JsonMapper();

    record Proof(Route route, SendMessageCommand command, NotificationProviderExecution execution, DingTalkRobotMentionPolicy mentionPolicy)
            implements CredentialExecution.AppProof {
        @Override public String toString() { return "DingTalkProof[REDACTED]"; }

        String reference() {
            return NotificationCredentialExecutionAuthority.reference("dingtalk", command, execution);
        }

        String effectReference() {
            return NotificationCredentialExecutionAuthority.effectReference("dingtalk", command, execution);
        }
    }

    private final DingTalkRobotCredentialSlots slots;
    private final NotificationRepository notifications;
    private final JdbcTemplate jdbc;
    private final CurrentCredentialUser users;
    private final NotificationCredentialExecutionAuthority executions;
    private final NotificationSecretCodec secretCodec;
    private final Clock clock;

    DingTalkRobotCredentialAuthority(DingTalkRobotCredentialSlots slots, NotificationRepository notifications,
            JdbcTemplate jdbc, CurrentCredentialUser users, NotificationCredentialExecutionAuthority executions,
            NotificationSecretCodec secretCodec, Clock clock) {
        this.slots = slots;
        this.notifications = notifications;
        this.jdbc = jdbc;
        this.users = users;
        this.executions = executions;
        this.secretCodec = secretCodec;
        this.clock = clock;
    }

    @Override public String consumerType() { return TYPE; }

    @Override
    public CredentialConsumerPolicy lockForBinding(SecurityContext context, BindCredentialCommand command) {
        var current = requireMaintainer(context);
        var owner = owner(current);
        var slot = Slot.forPurpose(command.purpose());
        if (!owner.equals(command.scope()) || !owner.equals(command.consumerScope()) || !TYPE.equals(command.consumer().type())
                || slot.scheme != command.scheme() || command.fixedMaterialVersion() != null) throw denied();
        var route = lockRoute(owner, command.consumer().id());
        if (route.bindingId(slot) != null) throw denied();
        return route.policy(slot);
    }

    @Override
    public void lockForUnbinding(SecurityContext context, CredentialBinding binding) {
        var owner = owner(requireMaintainer(context));
        var slot = Slot.forPurpose(binding.purpose());
        var route = lockRoute(owner, binding.consumer().id());
        if (!route.matches(slot, binding) || !binding.id().equals(route.bindingId(slot))) throw denied();
    }

    @Override
    public void validateSigningMaterial(String purpose, CredentialAuthenticationScheme scheme, CredentialMaterialFacts material) {
        if (Slot.forPurpose(purpose) != Slot.SIGNING || !scheme.acceptsSigningAlgorithm(material.signingAlgorithm())
                || !validSigningKeyLength(material.symmetricSigningKeyBytes())) {
            throw new CredentialException(ErrorType.BAD_REQUEST, "DINGTALK_SIGNING_MATERIAL_INVALID");
        }
    }

    static boolean validSigningKeyLength(Integer length) {
        return length != null && length >= 1 && length <= 1024;
    }

    @Override
    public boolean mayRead(SecurityContext context, CredentialScope owner, Long consumerId) {
        if (!owner.equals(owner(context))) return false;
        try {
            var current = requireOwnerRead(context);
            users.requireRecord(current, owner, "read");
            return notifications.findChannelAccountById(owner.appId(), owner.tenantId(), consumerId)
                    .filter(account -> account.channel() == MessageChannel.DINGTALK).isPresent();
        } catch (ApplicationException rejected) {
            if (rejected.errorType() == ErrorType.FORBIDDEN || rejected.errorType() == ErrorType.UNAUTHORIZED
                    || rejected.errorType() == ErrorType.NOT_FOUND) return false;
            throw rejected;
        }
    }

    SecurityContext requireOwnerRead(SecurityContext context) {
        var current = users.require(context, READ);
        if (!current.hasDataScope("notification:message", DataScopeType.ALL)) throw denied();
        executions.requireActiveScope(current, DingTalkRobotCredentialAuthority::denied);
        return current;
    }

    SecurityContext requireMaintainer(SecurityContext context) {
        var current = users.require(context, NotificationCredentialExecutionAuthority.MANAGE, BIND, USE);
        if (!current.hasDataScope("notification:message", DataScopeType.ALL)) throw denied();
        executions.requireActiveScope(current, DingTalkRobotCredentialAuthority::denied);
        return current;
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
                || !execution.reference().equals(proof.reference())) throw denied();
        var command = proof.command();
        var attempt = proof.execution();
        var owner = owner(execution.securityContext());
        var slot = Slot.forPurpose(context.purpose());
        if (command.channel() != MessageChannel.DINGTALK || command.recipientType() != RecipientType.DINGTALK_GROUP
                || !proof.route().owner().equals(owner) || !proof.route().accountId().equals(command.accountId())) throw denied();

        var deadline = executions.lockExecution(command, attempt, DingTalkRobotCredentialAuthority::denied);
        var delivery = jdbc.query("""
                select d.channel_account_id, d.recipient_id, d.content_format, d.subject_snapshot, d.body_snapshot,
                       d.channel_payload_snapshot::text
                from message_delivery d join message_request r on r.id=d.request_id and r.tenant_id=d.tenant_id
                    join message_template t on t.id=d.template_id and t.app_id=r.source_app_id
                        and (t.tenant_id is null or t.tenant_id=d.tenant_id)
                where d.tenant_id=? and r.source_app_id=? and d.id=? and d.channel='DINGTALK'
                    and d.recipient_type='DINGTALK_GROUP' and d.status='SENDING'
                    and d.version_no=? and d.dingtalk_effect_version is null
                for update of d
                """, (row, index) -> new DeliveryFacts(row.getObject(1, Long.class), row.getString(2), row.getString(3),
                row.getString(4), row.getString(5), row.getString(6)), command.tenantId(), command.sourceAppId(),
                command.deliveryId(), attempt.deliveryVersion()).stream().findFirst().orElseThrow(DingTalkRobotCredentialAuthority::denied);
        if (!delivery.matches(command) || !bodyMatches(delivery, command)) throw denied();

        var account = lockAccount(owner, command.accountId());
        if (account.status() != MessageChannelAccountStatus.ENABLED
                || !DingTalkRobotMentionPolicy.from(account.configPayload()).equals(proof.mentionPolicy())) throw denied();
        var route = slots.find(owner, account.id()).orElseThrow(DingTalkRobotCredentialAuthority::denied);
        if (!route.equals(proof.route()) || !route.matches(slot, binding) || !binding.id().equals(route.bindingId(slot))) {
            throw denied();
        }
        return new AppAdmission(route.policy(slot), deadline);
    }

    @Override
    public void confirmAppDispatch(CredentialUseContext context, CredentialBinding binding, CredentialExecution.App execution) {
        // The bundle has validated both entries before this callback. Record the owned effect once for the token.
        if (!Slot.TOKEN.purpose.equals(context.purpose())) return;
        var proof = (Proof) execution.proof();
        var command = proof.command();
        if (jdbc.update("""
                update message_delivery set dingtalk_effect_version=?,dingtalk_effect_reference=?,
                    dingtalk_effect_at=clock_timestamp(),dingtalk_policy_revision=?
                where id=? and tenant_id=? and version_no=? and dingtalk_effect_version is null
                """, proof.execution().deliveryVersion(), proof.effectReference(), proof.route().revision(),
                command.deliveryId(), command.tenantId(), proof.execution().deliveryVersion()) != 1) throw denied();
    }

    MessageChannelAccount lockAccount(CredentialScope owner, Long accountId) {
        return notifications.findChannelAccountByIdForUpdate(owner.appId(), owner.tenantId(), accountId)
                .filter(account -> account.channel() == MessageChannel.DINGTALK)
                .orElseThrow(DingTalkRobotCredentialAuthority::denied);
    }

    private Route lockRoute(CredentialScope owner, Long accountId) {
        lockAccount(owner, accountId);
        return slots.find(owner, accountId).orElseThrow(DingTalkRobotCredentialAuthority::denied);
    }

    static CredentialScope owner(SecurityContext context) {
        return new CredentialScope(context.appId(), context.tenantId());
    }

    static CredentialException denied() {
        return new CredentialException(ErrorType.FORBIDDEN, "DINGTALK_ROBOT_CREDENTIAL_DENIED");
    }

    private boolean bodyMatches(DeliveryFacts delivery, SendMessageCommand command) {
        if (!NotificationSecretCodec.isSecret(delivery.snapshot())) {
            return !NotificationSecretCodec.isErased(delivery.snapshot())
                    && Objects.equals(delivery.subject(), command.subject()) && Objects.equals(delivery.body(), command.body());
        }
        try {
            var content = JSON.readTree(secretCodec.open(command.tenantId(), command.sourceAppId(), command.deliveryId(),
                    delivery.snapshot(), clock.instant()));
            var subject = content.get("subject");
            return Objects.equals(subject == null || subject.isNull() ? null : subject.asString(), command.subject())
                    && Objects.equals(content.path("body").asString(), command.body());
        } catch (RuntimeException rejected) {
            return false;
        }
    }

    private record DeliveryFacts(Long accountId, String recipientId, String format, String subject, String body,
            String snapshot) {
        boolean matches(SendMessageCommand command) {
            return Objects.equals(accountId, command.accountId()) && Objects.equals(recipientId, command.recipientId())
                    && Objects.equals(format, command.contentFormat().name());
        }
    }
}
