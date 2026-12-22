package io.saasforge.app.credential.wrappedsms;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialKind;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.error.ApplicationException;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.notification.port.AliyunWrappedSmsCredentialPort;
import io.saasforge.notification.port.NotificationProviderExecution;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.notification.port.SendFailureDisposition;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.sms.aliyun.AliyunWrappedSmsResponse;
import io.saasforge.notification.port.sms.aliyun.AliyunWrappedSmsRoute;
import io.saasforge.security.SecurityContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.saasforge.app.credential.wrappedsms.WrappedSmsCredentialAuthority.denied;
import static io.saasforge.app.credential.wrappedsms.WrappedSmsCredentialBinding.PURPOSE;
import static io.saasforge.app.credential.wrappedsms.WrappedSmsCredentialBinding.SCHEME;
import static io.saasforge.app.credential.wrappedsms.WrappedSmsCredentialBinding.consumer;
import static io.saasforge.app.credential.wrappedsms.WrappedSmsCredentialBinding.policy;
import static io.saasforge.app.credential.wrappedsms.WrappedSmsCredentialBinding.scope;

public final class ManagedWrappedSmsCredentials implements AliyunWrappedSmsCredentialPort {

    public record Selection(String route, MetadataScope ownerScope, Long providerId, long policyRevision,
            Long credentialId, Long bindingId, Long bindingVersion, boolean canChange) { }

    private final List<AliyunWrappedSmsRoute> routes;
    private final WrappedSmsCredentialBinding slots;
    private final WrappedSmsCredentialAuthority authority;
    private final JdbcTemplate jdbc;
    private final CredentialRepository records;
    private final CredentialBindingRepository bindings;
    private final CredentialBindingService bindingService;
    private final CredentialAccessService access;
    private final CredentialUnitOfWork transactions;
    private final CurrentCredentialUser users;
    private final Clock clock;
    private final NotificationRepository notifications;

    ManagedWrappedSmsCredentials(List<AliyunWrappedSmsRoute> routes, WrappedSmsCredentialBinding slots,
            WrappedSmsCredentialAuthority authority, JdbcTemplate jdbc, CredentialRepository records,
            CredentialBindingRepository bindings, CredentialBindingService bindingService, CredentialAccessService access,
            CredentialUnitOfWork transactions, CurrentCredentialUser users, Clock clock, NotificationRepository notifications) {
        this.routes = List.copyOf(routes);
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

    public List<Selection> selections(SecurityContext context) {
        return routes.stream().flatMap(route -> selection(context, route).stream()).toList();
    }

    private Optional<Selection> selection(SecurityContext context, AliyunWrappedSmsRoute route) {
        try {
            users.requireRecord(context, scope(route), "read");
        } catch (ApplicationException rejected) {
            return Optional.empty();
        }
        boolean canChange = false;
        try {
            authority.requireMaintainer(context, scope(route));
            canChange = true;
        } catch (ApplicationException rejected) {
            // Only the safe binding reference is visible to a reader.
        }
        var binding = binding(route).orElse(null);
        return Optional.of(new Selection(route.route(), route.owner().scope(), route.id(), route.revision(),
                binding == null ? null : binding.credentialId(), binding == null ? null : binding.id(),
                binding == null ? null : binding.versionNo(), canChange && (binding != null || !slots.occupied(route))));
    }

    public Selection select(SecurityContext context, Long providerId, long policyRevision, Long credentialId) {
        var route = routes.stream().filter(value -> value.id().equals(providerId) && value.revision() == policyRevision)
                .findFirst().orElseThrow(WrappedSmsCredentialAuthority::denied);
        var owner = scope(route);
        var current = authority.requireMaintainer(context, owner);
        users.requireRecord(current, owner, "read");
        transactions.required(() -> {
            var binding = bindingService.bindScoped(current, new BindCredentialCommand(owner, credentialId, owner,
                    consumer(route), PURPOSE, policy(route), SCHEME, null));
            slots.insert(route, binding);
            return null;
        });
        return selection(current, route).orElseThrow(WrappedSmsCredentialAuthority::denied);
    }

    public void unbind(SecurityContext context, MetadataScope owner, Long bindingId, long expectedVersion) {
        var scope = switch (owner) {
            case APP -> CredentialScope.app(context.appId());
            case GLOBAL -> CredentialScope.global();
            default -> throw denied();
        };
        var current = authority.requireMaintainer(context, scope);
        var binding = bindings.find(scope, bindingId)
                .filter(value -> WrappedSmsCredentialBinding.TYPE.equals(value.consumer().type()))
                .orElseThrow(WrappedSmsCredentialAuthority::denied);
        bindingService.unbindScoped(current, scope, binding.id(), expectedVersion);
    }

    @Override
    public boolean ready(AliyunWrappedSmsRoute route) {
        return binding(route).filter(binding -> binding.status() == CredentialBinding.Status.ACTIVE)
                .flatMap(binding -> records.find(binding.scope(), binding.credentialId()).filter(root ->
                        root.status() == CredentialStatus.ACTIVE && root.kind() == CredentialKind.API_KEY
                                && binding.policyGeneration() == root.policyGeneration()
                                && (root.expiresAt() == null || clock.instant().isBefore(root.expiresAt()))))
                .isPresent();
    }

    @Override
    public AliyunWrappedSmsResponse send(AliyunWrappedSmsRoute route, SendMessageCommand command,
            NotificationProviderExecution execution, String wireRecipient, AuthorizedSend operation) {
        if (hasEffect(command)) return AliyunWrappedSmsResponse.unknown();
        var proof = new WrappedSmsCredentialAuthority.Proof(route, command, execution, wireRecipient);
        try {
            var binding = binding(route).orElseThrow(WrappedSmsCredentialAuthority::denied);
            var owner = scope(route);
            var use = new CredentialUseContext(owner, owner, consumer(route), PURPOSE, policy(route), execution.deadline(),
                    new CredentialExecution.App(execution.context(), proof.reference(), proof), binding.bindingGeneration());
            return access.withMaterial(use, binding.id(), (material, permit) -> {
                if (!(material instanceof CredentialMaterial.ApiKey token)) throw denied();
                var dispatched = new AtomicBoolean();
                var result = operation.send(token.key(), permit.expiresAt(), () -> {
                    permit.consume();
                    dispatched.set(true);
                });
                if (dispatched.get() && result.disposition() == SendFailureDisposition.RETRYABLE) clearKnownRejection(proof);
                return result;
            });
        } catch (ApplicationException rejected) {
            return hasEffect(command) ? AliyunWrappedSmsResponse.unknown()
                    : AliyunWrappedSmsResponse.rejected("SMS_WRAPPER_CREDENTIAL_UNAVAILABLE");
        } catch (RuntimeException unavailable) {
            return hasEffect(command) ? AliyunWrappedSmsResponse.unknown()
                    : new AliyunWrappedSmsResponse("REQUEST_FAILED", "SMS_WRAPPER_ADMISSION_UNAVAILABLE",
                            SendFailureDisposition.RETRYABLE);
        }
    }

    private Optional<CredentialBinding> binding(AliyunWrappedSmsRoute route) {
        if (!routes.contains(route)) return Optional.empty();
        return slots.find(route).flatMap(id -> bindings.find(scope(route), id))
                .filter(binding -> WrappedSmsCredentialBinding.matches(route, binding));
    }

    private boolean hasEffect(SendMessageCommand command) {
        return notifications.hasWrappedSmsEffectFence(command.tenantId(), command.sourceAppId(), command.deliveryId());
    }

    private void clearKnownRejection(WrappedSmsCredentialAuthority.Proof proof) {
        var command = proof.command();
        jdbc.update("""
                update message_delivery d set wrapped_sms_effect_version=null,wrapped_sms_effect_reference=null,
                    wrapped_sms_effect_at=null,wrapped_sms_provider_id=null,wrapped_sms_policy_revision=null,wrapped_sms_policy_digest=null
                from message_request r where d.id=? and d.tenant_id=? and r.source_app_id=? and r.tenant_id=d.tenant_id
                    and r.id=d.request_id and d.status='SENDING' and d.version_no=d.wrapped_sms_effect_version
                    and d.wrapped_sms_effect_version=? and d.wrapped_sms_effect_reference=?
                """, command.deliveryId(), command.tenantId(), command.sourceAppId(), proof.execution().deliveryVersion(),
                proof.effectReference());
    }
}
