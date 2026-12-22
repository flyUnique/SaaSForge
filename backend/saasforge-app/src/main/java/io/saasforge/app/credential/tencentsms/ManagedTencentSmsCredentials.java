package io.saasforge.app.credential.tencentsms;

import io.saasforge.app.credential.notification.NotificationCredentialExecutionAuthority;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialMaterial.CloudAccessKey;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.notification.adapter.channel.sms.RoutingSmsMessageChannelPort;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.port.MessageChannelPort;
import io.saasforge.notification.port.NotificationProviderExecution;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.SendMessageResult;
import io.saasforge.notification.port.SmsProviderSendMode;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort;
import io.saasforge.notification.port.sms.tencent.TencentCloudSmsRequest;
import io.saasforge.notification.port.sms.tencent.TencentCloudSmsResponse;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.saasforge.app.credential.tencentsms.TencentSmsRegistration.PURPOSE;
import static io.saasforge.app.credential.tencentsms.TencentSmsRegistration.SCHEME;
import static io.saasforge.app.credential.tencentsms.TencentSmsRegistration.TYPE;
import static io.saasforge.notification.adapter.channel.sms.tencent.TencentCloudSmsMessageChannelPort.PROVIDER_ROUTE;

/** Trusted APP execution of a specifically registered GLOBAL Tencent SMS SDK route. */
public final class ManagedTencentSmsCredentials implements TencentCloudSmsCredentialPort, ScopedCredentialConsumerPort {
    private static final CredentialScope OWNER = CredentialScope.global();

    private final JdbcTencentSmsOwner store;
    private final boolean adoptedAtStartup;
    private final CredentialAdoptionReadiness readiness;
    private final ObjectProvider<CredentialAccessService> access;
    private final ObjectProvider<CredentialBindingService> bindingService;
    private final CredentialBindingRepository bindings;
    private final CredentialRepository records;
    private final Clock clock;
    private final NotificationCredentialExecutionAuthority executions;
    private final CurrentCredentialUser users;
    private final JdbcTemplate jdbc;
    private final ObjectProvider<NotificationApplicationService> notifications;
    private final ObjectProvider<MessageChannelPort> smsChannel;

    public ManagedTencentSmsCredentials(JdbcTencentSmsOwner store, boolean adoptedAtStartup, CredentialAdoptionReadiness readiness,
            ObjectProvider<CredentialAccessService> access,
            ObjectProvider<CredentialBindingService> bindingService, CredentialBindingRepository bindings, CredentialRepository records,
            Clock clock,
            NotificationCredentialExecutionAuthority executions, CurrentCredentialUser users, JdbcTemplate jdbc,
            ObjectProvider<NotificationApplicationService> notifications, ObjectProvider<MessageChannelPort> smsChannel) {
        this.store = Objects.requireNonNull(store);
        this.adoptedAtStartup = adoptedAtStartup;
        this.readiness = Objects.requireNonNull(readiness);
        this.access = Objects.requireNonNull(access);
        this.bindingService = Objects.requireNonNull(bindingService);
        this.bindings = Objects.requireNonNull(bindings);
        this.records = Objects.requireNonNull(records);
        this.clock = Objects.requireNonNull(clock);
        this.executions = Objects.requireNonNull(executions);
        this.users = Objects.requireNonNull(users);
        this.jdbc = Objects.requireNonNull(jdbc);
        this.notifications = Objects.requireNonNull(notifications);
        this.smsChannel = Objects.requireNonNull(smsChannel);
    }

    public TencentSmsRegistration registration() {
        return store.findActive().orElseThrow(ManagedTencentSmsCredentials::denied);
    }

    @Override
    public boolean managed() {
        return true;
    }

    @Override
    public boolean managed(SendMessageCommand command) {
        return store.findPin(command.tenantId(), command.sourceAppId(), command.deliveryId()).isPresent()
                || store.findSelected(command.sourceAppId()).isPresent();
    }

    @Override
    public boolean nativeAccepted() { return adoptedAtStartup || store.accepted(); }

    @Override
    public boolean available(SendMessageCommand command) {
        return managed(command) || !nativeAccepted();
    }

    @Override
    public Optional<NativePolicy> readyPolicy(Long appId) {
        if (!store.accepted()) return Optional.empty();
        return store.findSelected(appId).filter(registration -> store.authorized(registration, appId, false))
                .flatMap(this::readyPolicy);
    }

    @Override
    public void requireLegacyRoute() {
        // The legacy Job owns a SENDING delivery by this point. Cutover drains it under the delivery table lock.
        if (nativeAccepted()) throw new Denied();
        var state = readiness.status(TYPE, TencentSmsCredentialCutover.STAGE, false);
        if (state == CredentialAdoptionReadiness.Status.CUTOVER) {
            throw new Denied();
        }
    }

    @Override
    public Target target() {
        return store.findActive().map(TencentSmsRegistration::target).orElse(null);
    }

    @Override
    public Target target(SendMessageCommand command) {
        return selection(command).registration().target();
    }

    @Override
    public void freeze(SendMessageCommand command) {
        if (!managed(command)) return;
        if (!store.accepted()) throw new Denied();
        var registration = store.findSelected(command.sourceAppId()).orElseThrow(Denied::new);
        var binding = binding(registration).orElse(null);
        var pin = new JdbcTencentSmsOwner.Pin(registration.id(), registration.revision(),
                binding == null ? null : binding.id(), binding == null ? null : binding.bindingGeneration());
        if (!store.pin(command.tenantId(), command.sourceAppId(), command.deliveryId(), pin)) throw denied();
    }

    @Override
    public Optional<NativePolicy> readyPolicy() {
        return store.findActive().flatMap(this::readyPolicy);
    }

    public Optional<NativePolicy> readyPolicy(TencentSmsRegistration registration) {
        return binding(registration).filter(binding -> binding.status() == CredentialBinding.Status.ACTIVE)
                .flatMap(binding -> records.find(OWNER, binding.credentialId()).filter(root ->
                        root.status() == CredentialStatus.ACTIVE && root.kind() == SCHEME.kind()
                                && SCHEME.acceptsCloudVendor(root.cloudVendor())
                                && binding.policyGeneration() == root.policyGeneration()
                                && (root.expiresAt() == null || clock.instant().isBefore(root.expiresAt()))))
                .map(root -> new NativePolicy("managed:" + registration.id() + ":" + registration.revision(),
                        registration.policy().securityConfigurationDigest()));
    }

    public CredentialBinding bind(SecurityContext context, Long credentialId) {
        var user = requireMaintainer(context);
        users.requireRecord(user, OWNER, "read");
        return bindRegistration(user, registration(), credentialId);
    }

    public CredentialBinding bindRegistration(SecurityContext context, TencentSmsRegistration registration, Long credentialId) {
        var user = requireMaintainer(context);
        users.requireRecord(user, OWNER, "read");
        return bindingService.getObject().bindScoped(user, new BindCredentialCommand(OWNER, credentialId, OWNER,
                registration.consumer(), PURPOSE, registration.policy(), SCHEME, null));
    }

    @Override
    public TencentCloudSmsResponse send(Target target, SendMessageCommand command, NotificationProviderExecution execution,
            TencentCloudSmsRequest request, AuthorizedSend operation) {
        if (execution == null || command.deliveryId() == null
                || !Objects.equals(command.sourceAppId(), execution.context().appId())
                || !Objects.equals(command.tenantId(), execution.context().tenantId())) throw new Denied();
        var selection = selection(command);
        var registration = selection.registration();
        if (!registration.target().equals(target)) throw new Denied();
        var proof = new Proof(command, execution, request, selection);
        var attemptedAdmission = new AtomicBoolean();
        try {
            var binding = binding(registration).filter(candidate -> matchesPin(selection.pin(), candidate))
                    .orElseThrow(ManagedTencentSmsCredentials::denied);
            var context = new CredentialUseContext(OWNER, OWNER, registration.consumer(), PURPOSE, registration.policy(),
                    execution.deadline(), new CredentialExecution.App(execution.context(), proof.reference(), proof),
                    binding.bindingGeneration());
            return access.getObject().withMaterial(context, binding.id(), (material, permit) -> {
                if (!(material instanceof CloudAccessKey key) || !SCHEME.acceptsCloudVendor(key.vendor())) throw denied();
                var response = operation.send(key, permit.expiresAt(), () -> {
                    attemptedAdmission.set(true);
                    permit.consume();
                    return permit.expiresAt();
                });
                var result = new SendMessageResult("Ok".equals(response.code()), response.serialNo(), response.code(),
                        null, null, target.providerCode());
                var effect = identity(proof, binding);
                if (!notifications.getObject().confirmNativeSmsEffect(execution.context(), effect.deliveryId(),
                        effect.deliveryVersion(), () -> store.confirm(effect, result))) throw new Unknown();
                return response;
            });
        } catch (Unknown failure) {
            throw failure;
        } catch (ApplicationException | Denied failure) {
            if (attemptedAdmission.get() && existingEffect(proof)) throw new Unknown();
            throw new Denied();
        } catch (RuntimeException failure) {
            if (attemptedAdmission.get() && existingEffect(proof)) throw new Unknown();
            throw failure;
        }
    }

    @Override
    public String consumerType() {
        return TYPE;
    }

    @Override
    public CredentialConsumerPolicy lockForBinding(SecurityContext context, BindCredentialCommand command) {
        requireMaintainer(context);
        var registration = store.findRegistration(command.consumer().id(), command.consumerPolicy().revision())
                .orElseThrow(ManagedTencentSmsCredentials::denied);
        var policy = registration.policy();
        if (!OWNER.equals(command.scope()) || !OWNER.equals(command.consumerScope())
                || !registration.consumer().equals(command.consumer()) || !PURPOSE.equals(command.purpose())
                || !policy.equals(command.consumerPolicy()) || SCHEME != command.scheme() || command.fixedMaterialVersion() != null
                || !store.lockRegistration(registration) || binding(registration).isPresent()) throw denied();
        return policy;
    }

    @Override
    public void lockForUnbinding(SecurityContext context, CredentialBinding binding) {
        requireMaintainer(context);
        var registration = store.findRegistration(binding.consumer().id(), binding.consumerPolicy().revision())
                .orElseThrow(ManagedTencentSmsCredentials::denied);
        if (!registration.matchesBinding(binding) || !store.lockRegistration(registration)) throw denied();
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
        var command = proof.command();
        var attempt = proof.execution();
        var request = proof.request();
        var selection = proof.selection();
        var registration = selection.registration();
        if (command.channel() != MessageChannel.SMS || request.phoneNumber() == null
                || !registration.target().matches(request) || request.templateId() == null
                || !registration.templateIds().contains(request.templateId())) throw denied();

        var deadline = executions.lockExecution(command, attempt, ManagedTencentSmsCredentials::denied);
        lockDelivery(command, attempt);
        var actual = notifications.getObject().ownedSmsCommand(attempt.context(), command.deliveryId(), attempt.deliveryVersion())
                .orElseThrow(ManagedTencentSmsCredentials::denied);
        if (!matchesClaim(command, actual, request) || existingEffect(proof)
                || !(smsChannel.getIfAvailable() instanceof RoutingSmsMessageChannelPort router)
                || !router.matchesPinnedManagedRecipient(actual, PROVIDER_ROUTE, request.phoneNumber()::equals)) throw denied();
        if (actual.accountId() != null && jdbc.query("""
                select id from message_channel_account where id=? and tenant_id=? and app_id=?
                    and channel='SMS' and status='ENABLED' for share
                """, (row, index) -> row.getLong(1), actual.accountId(), actual.tenantId(), actual.sourceAppId()).isEmpty()) throw denied();
        if (!store.accepted() || !store.authorized(registration, command.sourceAppId(), true)
                || !registration.matchesBinding(binding) || !matchesPin(selection.pin(), binding)
                || store.findPin(command.tenantId(), command.sourceAppId(), command.deliveryId()).filter(selection.pin()::equals).isEmpty()
                || !store.lockRegistration(registration) || binding(registration).filter(current -> current.id().equals(binding.id())).isEmpty()) throw denied();
        return new AppAdmission(registration.policy(), deadline);
    }

    @Override
    public void confirmAppDispatch(CredentialUseContext context, CredentialBinding binding, CredentialExecution.App execution) {
        if (!store.admit(identity((Proof) execution.proof(), binding))) throw denied();
    }

    private void lockDelivery(SendMessageCommand command, NotificationProviderExecution attempt) {
        if (jdbc.query("""
                select r.id from message_request r join message_delivery d on d.request_id=r.id and d.tenant_id=r.tenant_id
                where d.id=? and r.tenant_id=? and r.source_app_id=?
                for share of r
                """, (row, index) -> row.getLong(1), command.deliveryId(), command.tenantId(), command.sourceAppId()).isEmpty()) {
            throw denied();
        }
        if (jdbc.query("""
                select d.id from message_delivery d join message_request r on r.id=d.request_id and r.tenant_id=d.tenant_id
                    join message_template t on t.id=d.template_id and t.app_id=r.source_app_id and t.version=d.template_version
                        and (t.tenant_id is null or t.tenant_id=d.tenant_id)
                where d.id=? and d.tenant_id=? and r.source_app_id=? and d.channel='SMS' and d.status='SENDING'
                    and d.version_no=? and d.wrapped_sms_effect_version is null
                for update of d for share of t
                """, (row, index) -> row.getLong(1), command.deliveryId(), command.tenantId(), command.sourceAppId(),
                attempt.deliveryVersion()).isEmpty()) throw denied();
    }

    private static boolean matchesClaim(SendMessageCommand command, SendMessageCommand actual, TencentCloudSmsRequest request) {
        return actual.recipientType() == command.recipientType()
                && Objects.equals(actual.recipientId(), command.recipientId())
                && Objects.equals(actual.recipientAddressHash(), command.recipientAddressHash())
                && actual.directRecipientAddressAllowed() == command.directRecipientAddressAllowed()
                && Objects.equals(actual.accountId(), command.accountId())
                && Objects.equals(actual.providerRoute(), command.providerRoute())
                && actual.providerSendMode() == SmsProviderSendMode.TEMPLATE_CODE
                && actual.providerSendMode() == command.providerSendMode()
                && Objects.equals(actual.providerTemplateId(), command.providerTemplateId())
                && Objects.equals(actual.providerTemplateId(), request.templateId())
                && actual.variables().equals(command.variables())
                && List.copyOf(actual.variables().values()).equals(request.templateParameters())
                && Objects.equals(actual.traceId(), request.sessionContext());
    }

    private Selection selection(SendMessageCommand command) {
        var pin = store.findPin(command.tenantId(), command.sourceAppId(), command.deliveryId()).orElseThrow(Denied::new);
        var registration = store.findRegistration(pin.registrationId(), pin.revision()).orElseThrow(Denied::new);
        return new Selection(registration, pin);
    }

    private Optional<CredentialBinding> binding(TencentSmsRegistration registration) {
        return bindings.findActiveConsumer(OWNER, registration.consumer(), PURPOSE).filter(registration::matchesBinding);
    }

    private static boolean matchesPin(JdbcTencentSmsOwner.Pin pin, CredentialBinding binding) {
        return Objects.equals(pin.bindingId(), binding.id())
                && Objects.equals(pin.bindingGeneration(), binding.bindingGeneration());
    }

    private boolean existingEffect(Proof proof) {
        var command = proof.command();
        return store.find(command.tenantId(), command.sourceAppId(), command.deliveryId(), proof.execution().deliveryVersion())
                .isPresent();
    }

    private SecurityContext requireMaintainer(SecurityContext context) {
        users.requireSession(context);
        var current = users.require(context, NotificationCredentialExecutionAuthority.MANAGE,
                "credential:platform-binding:write", "credential:platform-material:use");
        if (!"ADMIN".equals(current.tenantContext().tenantType()) || !current.isSuperAdmin()
                || !current.hasDataScope("notification:message", DataScopeType.ALL)) throw denied();
        executions.requireActiveScope(current, ManagedTencentSmsCredentials::denied);
        return current;
    }

    private EffectIdentity identity(Proof proof, CredentialBinding binding) {
        var command = proof.command();
        var execution = proof.execution();
        var job = execution.job();
        var context = execution.context();
        var registration = proof.selection().registration();
        return new EffectIdentity(command.tenantId(), command.sourceAppId(), command.deliveryId(), execution.deliveryVersion(),
                registration.id(), registration.revision(), binding.id(), binding.bindingGeneration(), registration.target().providerCode(),
                proof.effectReference(), job == null ? null : job.jobId(), job == null ? null : job.physicalAttempt(),
                job == null ? context.sessionId() : null, job == null ? "SYS_USER" : "SYSTEM",
                job == null ? context.actor().actorId() : null);
    }

    private static CredentialException denied() {
        return new CredentialException(ErrorType.FORBIDDEN, "TENCENT_SMS_CREDENTIAL_DENIED");
    }

    private record Selection(TencentSmsRegistration registration, JdbcTencentSmsOwner.Pin pin) { }

    private record Proof(SendMessageCommand command, NotificationProviderExecution execution, TencentCloudSmsRequest request,
            Selection selection)
            implements CredentialExecution.AppProof {
        String reference() {
            return NotificationCredentialExecutionAuthority.reference("tencent-sms", command, execution);
        }

        String effectReference() {
            return NotificationCredentialExecutionAuthority.effectReference("tencent-sms", command, execution);
        }

        @Override
        public String toString() {
            return "TencentSmsProof[REDACTED]";
        }
    }

    public record EffectIdentity(Long tenantId, Long sourceAppId, Long deliveryId, long deliveryVersion, Long registrationId,
            long revision, Long bindingId, long bindingGeneration, String providerCode, String executionReference, Long jobId,
            Integer jobAttempt, Long sessionId, String actorType, Long actorId) { }

}
