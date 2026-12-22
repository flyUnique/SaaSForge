package io.saasforge.app.credential.im;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.app.credential.web.CredentialBindingReferenceReader;
import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.app.im.channel.ImSignedProtocol;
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
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImBindingStatus;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImChannelStatus;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImDeliveryState;
import io.saasforge.im.core.ImExecutionIdentity;
import io.saasforge.im.core.ImExternalBinding;
import io.saasforge.im.core.ImMode;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.im.port.ImContentCodec;
import io.saasforge.im.port.ImConversationRepository;
import io.saasforge.im.port.ImDeliveryPort;
import io.saasforge.im.port.ImDeliveryRepository;
import io.saasforge.im.port.ImDispatchRepository;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.im.port.ImMessageRepository;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import static io.saasforge.app.credential.im.ImChannelCredentialPolicy.INGRESS;
import static io.saasforge.app.credential.im.ImChannelCredentialPolicy.OUTBOUND;
import static io.saasforge.app.credential.im.ImChannelCredentialPolicy.SCHEME;
import static io.saasforge.app.credential.im.ImChannelCredentialPolicy.TYPE;
import static io.saasforge.app.credential.im.ImChannelCredentialPolicy.imScope;
import static io.saasforge.app.credential.im.ImChannelCredentialPolicy.owns;
import static io.saasforge.app.credential.im.ImChannelCredentialPolicy.policy;
import static io.saasforge.app.credential.im.ImChannelCredentialPolicy.purposeAllowed;
import static io.saasforge.app.credential.im.ImChannelCredentialPolicy.scope;

public final class ImChannelCredentialAuthority implements ScopedCredentialConsumerPort, CredentialBindingReferenceReader {
    sealed interface Proof extends CredentialExecution.AppProof permits Verification, Outbound {
        ImChannel channel();
        String reference();
    }

    record Verification(ImChannel channel, ImSignedProtocol.VerificationWindow window, ImActor actor, UUID requestId) implements Proof {
        @Override public String reference() {
            return (actor == null ? "im:ingress:" : "im:binding:") + channel.id() + ":" + requestId;
        }
    }

    record Outbound(ImDeliveryPort.Delivery delivery, ImExternalBinding binding, ImOutboundClaimStore.Pin pin) implements Proof {
        @Override public ImChannel channel() { return delivery.channel(); }
        @Override public String reference() { return "im:delivery:" + delivery.claim().id() + ":" + delivery.claim().attempt(); }
    }

    private final ImConfigurationRepository channels;
    private final ImConversationRepository conversations;
    private final ImDeliveryRepository deliveries;
    private final ImMessageRepository messages;
    private final ImDispatchRepository dispatches;
    private final ImContentCodec payloads;
    private final ObjectProvider<ImIdentityPort> identities;
    private final ImChannelCredentialSlots slots;
    private final ImOutboundClaimStore claims;
    private final ImApplicationPolicy access;
    private final CurrentCredentialUser users;
    private final AuthorizationPort authorization;
    private final AppContextResolver apps;
    private final IamTenantService tenants;
    private final Clock clock;

    public ImChannelCredentialAuthority(ImConfigurationRepository channels, ImConversationRepository conversations,
            ImDeliveryRepository deliveries, ImMessageRepository messages, ImDispatchRepository dispatches, ImContentCodec payloads,
            ObjectProvider<ImIdentityPort> identities, ImChannelCredentialSlots slots, ImOutboundClaimStore claims,
            ImApplicationPolicy access, CurrentCredentialUser users, AuthorizationPort authorization, AppContextResolver apps,
            IamTenantService tenants, Clock clock) {
        this.channels = channels; this.conversations = conversations; this.deliveries = deliveries; this.messages = messages;
        this.dispatches = dispatches; this.payloads = payloads; this.identities = identities; this.slots = slots; this.claims = claims; this.access = access;
        this.users = users; this.authorization = authorization; this.apps = apps; this.tenants = tenants; this.clock = clock;
    }

    @Override public String consumerType() { return TYPE; }

    @Override public CredentialConsumerPolicy lockForBinding(SecurityContext original, BindCredentialCommand command) {
        var current = requireManager(original, "credential:binding:write", "credential:material:use");
        var owner = owner(current);
        if (!owner.equals(command.scope()) || !owner.equals(command.consumerScope()) || !TYPE.equals(command.consumer().type())
                || !purposeAllowed(command.purpose()) || command.scheme() != SCHEME || command.fixedMaterialVersion() != null) throw denied();
        var channel = lock(owner, command.consumer().id());
        if (slots.find(channel, command.purpose()).isPresent()) throw denied();
        return policy(channel, command.purpose());
    }

    @Override public void lockForUnbinding(SecurityContext original, CredentialBinding binding) {
        var current = requireManager(original, "credential:binding:write");
        var channel = lock(owner(current), binding.consumer().id());
        if (!owns(channel, binding.purpose(), binding)
                || slots.find(channel, binding.purpose()).filter(binding.id()::equals).isEmpty()) throw denied();
    }

    @Override public void validateSigningMaterial(String purpose, CredentialAuthenticationScheme scheme, CredentialMaterialFacts material) {
        if (!purposeAllowed(purpose) || scheme != SCHEME
                || !SCHEME.acceptsSigningAlgorithm(material.signingAlgorithm())
                || !ImChannelCredentialPolicy.keyLengthAllowed(material.symmetricSigningKeyBytes())) {
            throw new CredentialException(ErrorType.BAD_REQUEST, "IM_CHANNEL_SIGNING_MATERIAL_INVALID");
        }
    }

    @Override public boolean mayRead(SecurityContext original, CredentialScope owner, Long consumerId) {
        if (!owner.equals(owner(original))) return false;
        try {
            requireManager(original, "credential:record:read");
            var channel = channels.findChannel(new ImScope(owner.tenantId(), owner.appId()), consumerId);
            return channel != null && channel.type() == ImChannelType.SIGNED_HTTP;
        } catch (ApplicationException failure) {
            if (isDenied(failure)) return false;
            throw failure;
        }
    }

    SecurityContext requireManager(SecurityContext original, String... permissions) {
        var current = users.require(original, permissions);
        access.requireConfigurationManager(current);
        for (String permission : permissions) {
            String resource = permission.substring(0, permission.lastIndexOf(':'));
            if (!authorization.authorize(current, new AuthorizationRequest(permission, resource,
                    DataScopeType.ALL, current.tenantId())).isAllowed()) throw denied();
        }
        return current;
    }

    CredentialExecution.App execution(Proof proof, SecurityContext requester) {
        var channel = proof.channel();
        access.requireOperationalScope(imScope(channel));
        SecurityContext context = requester == null ? SecurityContext.systemExecution(
                tenants.requireActiveTenantContext(channel.tenantId()), apps.requireAppContext(channel.sourceAppId()),
                proof.reference(), proof.reference()) : requester;
        return new CredentialExecution.App(context, proof.reference(), proof);
    }

    void requireVerificationCurrent(Verification proof, SecurityContext context, ImChannel channel) {
        if (!proof.channel().equals(channel) || channel.status() != ImChannelStatus.ACTIVE
                || !clock.instant().isBefore(proof.window().deadline())) throw denied();
        access.requireOperationalScope(imScope(channel));
        if (proof.actor() != null) {
            if (!proof.actor().equals(ImActor.from(access.current(context)))
                    || slots.legacySelfBindingCutoff(channel).filter(cutoff -> !proof.window().signedAt().isAfter(cutoff)).isPresent()) {
                throw denied();
            }
            access.require(context, "im:binding:manage");
        }
    }

    @Override public CredentialConsumerPolicy lockForAppUse(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.App execution) {
        return lockForAppAdmission(context, binding, execution).policy();
    }

    @Override public AppAdmission lockForAppAdmission(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.App execution) {
        if (!(execution.proof() instanceof Proof proof) || !proof.reference().equals(execution.reference())
                || !scope(proof.channel()).equals(owner(execution.securityContext()))) throw denied();
        var security = execution.securityContext();
        Instant deadline;
        ImChannel channel;
        switch (proof) {
            case Verification verification -> {
                if (!INGRESS.equals(context.purpose())
                        || verification.actor() == null && security.authMethod() != AuthenticationMethod.SYSTEM_EXECUTION
                        || verification.actor() != null && !verification.actor().equals(ImActor.from(security))) throw denied();
                channel = lock(scope(verification.channel()), verification.channel().id());
                requireVerificationCurrent(verification, security, channel);
                deadline = verification.window().deadline();
            }
            case Outbound outbound -> {
                if (!OUTBOUND.equals(context.purpose()) || security.authMethod() != AuthenticationMethod.SYSTEM_EXECUTION) throw denied();
                channel = requireOutbound(outbound, false);
                deadline = outbound.delivery().claim().until();
            }
        }
        if (!owns(channel, context.purpose(), binding)
                || slots.find(channel, context.purpose()).filter(binding.id()::equals).isEmpty()) throw denied();
        return new AppAdmission(policy(channel, context.purpose()), deadline);
    }

    ImChannel lockKnownUnsent(Outbound proof) {
        return requireOutbound(proof, true);
    }

    private ImChannel requireOutbound(Outbound outbound, boolean knownUnsent) {
        var delivery = outbound.delivery();
        var scope = delivery.scope();
        var claim = delivery.claim();
        if (!scope.equals(imScope(delivery.channel()))) throw denied();
        var conversation = conversations.lock(scope, delivery.conversationId());
        var current = deliveries.findDelivery(scope, claim.id());
        if (conversation == null || current == null || !current.conversationId().equals(conversation.id())
                || !conversation.externalKey().equals(delivery.externalConversationKey()) || current.state() != ImDeliveryState.CLAIMED
                || (knownUnsent && current.unresolvedAcceptance())
                || current.version() != claim.version() || current.attempts() != claim.attempt()
                || !Objects.equals(current.claimToken(), claim.token()) || !Objects.equals(current.claimUntil(), claim.until())
                || !clock.instant().isBefore(current.claimUntil()) || !current.messageId().equals(delivery.messageId())
                || !current.channelId().equals(conversation.channelId()) || !current.deliveryKey().equals(delivery.deliveryKey())
                || conversation.mode() != ImMode.BOT && current.releasedBy() == null) throw denied();
        var channel = lock(scope(delivery.channel()), current.channelId());
        if (!channel.equals(delivery.channel()) || channel.status() != ImChannelStatus.ACTIVE
                || claims.current(delivery).filter(outbound.pin()::equals).isEmpty()) throw denied();
        access.requireOperationalScope(imScope(channel));
        var recipient = channels.lockBinding(scope, delivery.externalBindingId());
        var message = messages.findMessage(scope, current.messageId());
        var dispatch = dispatches.findDispatch(scope, current.dispatchId());
        var member = conversations.participant(scope, conversation.id(), delivery.recipientId());
        if (recipient == null || !recipient.equals(outbound.binding()) || recipient.status() != ImBindingStatus.ACTIVE
                || !recipient.channelId().equals(channel.id()) || !recipient.principalId().equals(delivery.recipientId())
                || !recipient.sessionId().equals(delivery.recipientSessionId())
                || message == null || message.draft() || !message.conversationId().equals(conversation.id())
                || !delivery.recipientId().equals(message.recipientId()) || member == null || !member.active()
                || dispatch == null || !dispatch.conversationId().equals(conversation.id())
                || !Objects.equals(dispatch.externalBindingId(), recipient.id())
                || !dispatch.requestedBy().equals(delivery.recipientId())
                || !dispatch.sessionId().equals(delivery.recipientSessionId())
                || !dispatch.identityReference().equals(delivery.identityReference())) throw denied();
        if (!payloads.decode(message.content()).equals(delivery.content())) throw denied();
        var identity = new ImExecutionIdentity(dispatch.identityReference(), scope, dispatch.requestedBy(), dispatch.sessionId());
        var requester = identities.getObject().validate(identity);
        identity.matches(ImActor.from(requester));
        access.currentForRead(requester);
        return channel;
    }

    @Override public void confirmAppDispatch(CredentialUseContext context, CredentialBinding binding, CredentialExecution.App execution) {
        if (execution.proof() instanceof Outbound proof) claims.markDispatched(proof.delivery());
    }

    private ImChannel lock(CredentialScope owner, Long channelId) {
        var channel = channels.lockChannel(new ImScope(owner.tenantId(), owner.appId()), channelId);
        if (channel == null || channel.type() != ImChannelType.SIGNED_HTTP) throw denied();
        return channel;
    }

    private static CredentialScope owner(SecurityContext context) { return new CredentialScope(context.appId(), context.tenantId()); }

    static boolean isDenied(ApplicationException failure) {
        return switch (failure.errorType()) {
            case FORBIDDEN, UNAUTHORIZED, NOT_FOUND, CONFLICT -> true;
            default -> false;
        };
    }

    static CredentialException denied() { return new CredentialException(ErrorType.FORBIDDEN, "IM_CHANNEL_CREDENTIAL_DENIED"); }
}
