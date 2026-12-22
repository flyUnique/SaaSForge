package io.saasforge.im.application;

import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImBindingHistory;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImBindingStatus;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImChannelStatus;
import io.saasforge.im.core.ImExternalBinding;
import io.saasforge.im.core.ImExecutionIdentity;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.im.port.ImChannelCredentials;
import io.saasforge.im.port.ImAuthorizationPort;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;
import java.time.Clock;
import java.util.UUID;
import java.util.List;
import java.util.function.Supplier;
import java.util.function.Function;

/** Routes are immutable: create a new channel to change Agent route or delivery destination. */
public final class ImConfigurationService {
    private final ImConfigurationRepository repository;
    private final ImAuthorizationPort authorization;
    private final ImIdentityPort identities;
    private final ImChannelCredentials credentials;
    private final TransactionOperations transactions;
    private final Supplier<Long> ids;
    private final Clock clock;
    public ImConfigurationService(ImConfigurationRepository repository, ImAuthorizationPort authorization,
            ImIdentityPort identities, ImChannelCredentials credentials, TransactionOperations transactions, Supplier<Long> ids, Clock clock) {
        this.repository = repository; this.authorization = authorization; this.identities = identities; this.credentials = credentials;
        this.transactions = transactions; this.ids = ids; this.clock = clock;
    }
    public record CreateChannel(ImChannelType type, Long definitionId, String alias,
                                String destination, boolean receiverDedupe, ImChannelCredentials.Selection credentials) { }
    public ImChannel create(SecurityContext context, CreateChannel command) {
        return create(context, command, Function.identity());
    }

    /** Project the response while the owner write and its related configuration are still fenced. */
    public <T> T create(SecurityContext context, CreateChannel command, Function<ImChannel, T> project) {
        ImActor actor = ImActor.from(context); authorization.requireConfigurationManager(context);
        ImRules.id(command.definitionId()); ImRules.text(command.alias(), 128);
        java.util.Objects.requireNonNull(command.type());
        if (command.type() == ImChannelType.SIGNED_HTTP) {
            ImRules.text(command.destination(), 2048);
            requireSelection(command.credentials());
        } else {
            ImRules.require(command.credentials() == null && command.destination() == null, "IM_NATIVE_CONFIGURATION_INVALID");
        }
        ImRules.require(command.type() != ImChannelType.PROVIDER || !command.receiverDedupe(), "IM_PROVIDER_CONFIGURATION_INVALID");
        return transactions.execute(status -> {
            var now = clock.instant();
            ImChannel channel = new ImChannel(ids.get(), actor.scope().tenantId(), actor.scope().sourceAppId(),
                    UUID.randomUUID().toString(), command.type(), ImChannelStatus.ACTIVE, command.definitionId(),
                    command.alias(), command.destination(), command.receiverDedupe(),
                    actor.principalId(), actor.principalId(), now, now, 0);
            ImAccess.changed(repository.insertChannel(channel));
            if (command.type() == ImChannelType.SIGNED_HTTP) credentials.bind(context, channel, command.credentials());
            return project.apply(channel);
        });
    }
    public List<ImChannel> list(SecurityContext context, Long afterId, int limit) {
        ImActor actor = ImActor.from(context); authorization.requireConfigurationManager(context);
        ImRules.require(afterId != null && afterId >= 0, "IM_INVALID_CURSOR");
        return repository.channels(actor.scope(), afterId, ImRules.limit(limit));
    }
    public <T> List<T> listProjected(SecurityContext context, Long afterId, int limit, Function<ImChannel, T> project) {
        ImActor actor = ImActor.from(context);
        authorization.requireConfigurationManager(context);
        ImRules.require(afterId != null && afterId >= 0, "IM_INVALID_CURSOR");
        return transactions.execute(tx -> repository.channelsForShare(actor.scope(), afterId, ImRules.limit(limit)).stream()
                .map(project).toList());
    }

    public ImChannel setStatus(SecurityContext context, Long id, ImChannelStatus status, long version) {
        return setStatus(context, id, status, version, Function.identity());
    }

    public <T> T setStatus(SecurityContext context, Long id, ImChannelStatus status, long version, Function<ImChannel, T> project) {
        ImActor actor = ImActor.from(context); authorization.requireConfigurationManager(context);
        java.util.Objects.requireNonNull(status);
        return transactions.execute(tx -> {
            ImChannel old = lock(actor.scope(), id);
            ImRules.require(old.version() == version, "IM_CONCURRENT_CHANGE");
            if (old.type() == ImChannelType.SIGNED_HTTP && status == ImChannelStatus.ACTIVE) {
                ImRules.require(credentials != null, "IM_CHANNEL_CREDENTIAL_UNAVAILABLE");
                credentials.requireBound(context, old);
            }
            ImChannel changed = new ImChannel(old.id(), old.tenantId(), old.sourceAppId(), old.publicKey(), old.type(),
                    status, old.definitionId(), old.alias(), old.destination(), old.receiverDedupe(),
                    old.createdBy(), actor.principalId(), old.createdAt(), clock.instant(), version + 1);
            ImAccess.changed(repository.updateChannel(changed, version));
            return project.apply(changed);
        });
    }
    public ImChannel bindCredentials(SecurityContext context, Long id, long version, ImChannelCredentials.Selection selection) {
        return bindCredentials(context, id, version, selection, Function.identity());
    }

    public <T> T bindCredentials(SecurityContext context, Long id, long version, ImChannelCredentials.Selection selection,
            Function<ImChannel, T> project) {
        ImActor actor = ImActor.from(context);
        authorization.requireConfigurationManager(context);
        requireSelection(selection);
        return transactions.execute(tx -> {
            ImChannel old = lock(actor.scope(), id);
            ImRules.require(old.type() == ImChannelType.SIGNED_HTTP, "IM_SIGNED_CHANNEL_DENIED");
            ImRules.require(old.version() == version, "IM_CONCURRENT_CHANGE");
            credentials.bind(context, old, selection);
            ImChannel changed = new ImChannel(old.id(), old.tenantId(), old.sourceAppId(), old.publicKey(), old.type(),
                    old.status(), old.definitionId(), old.alias(), old.destination(), old.receiverDedupe(),
                    old.createdBy(), actor.principalId(), old.createdAt(), clock.instant(), version + 1);
            ImAccess.changed(repository.updateChannel(changed, version));
            return project.apply(changed);
        });
    }

    private void requireSelection(ImChannelCredentials.Selection selection) {
        ImRules.require(credentials != null && selection != null, "IM_CHANNEL_CREDENTIAL_UNAVAILABLE");
        ImRules.id(selection.ingressCredentialId());
        ImRules.id(selection.outboundCredentialId());
    }

    public ImExternalBinding proposeBinding(SecurityContext context, Long channelId, String externalSubject, Long targetId) {
        ImActor actor = ImActor.from(context); authorization.requireConfigurationManager(context);
        ImRules.text(externalSubject, 256); ImRules.id(targetId); required(actor.scope(), channelId);
        return transactions.execute(tx -> {
            ImExternalBinding binding = new ImExternalBinding(ids.get(), actor.scope().tenantId(), actor.scope().sourceAppId(),
                    channelId, externalSubject, targetId, ImBindingStatus.PENDING, null, null, actor.principalId(), clock.instant(),
                    null, null, null, null);
            ImAccess.changed(repository.insertExternalBinding(binding, null));
            bindingHistory(actor, binding.id(), binding.status().equals(ImBindingStatus.PENDING) ? "PROPOSED" : "SELF_BOUND"); return binding;
        });
    }
    public ImExternalBinding bindSelf(SecurityContext context, Long channelId, String externalSubject, String proof) {
        ImActor actor = ImActor.from(context); ImChannel channel = required(actor.scope(), channelId);
        ImRules.text(externalSubject, 256);
        var verified = identities.verifyBinding(context, channel, externalSubject, proof);
        ImExecutionIdentity identity = identities.capture(context); identity.matches(actor);
        return transactions.execute(tx -> {
            verified.authority().requireCurrent(context, lock(actor.scope(), channelId));
            ImRules.require(!repository.bindingProofUsed(actor.scope(), channelId, verified.fingerprint()),
                    "IM_BINDING_PROOF_REPLAYED");
            var now = clock.instant();
            ImExternalBinding binding = new ImExternalBinding(ids.get(), actor.scope().tenantId(), actor.scope().sourceAppId(),
                    channelId, externalSubject, actor.principalId(), ImBindingStatus.ACTIVE, identity.reference(), identity.sessionId(),
                    actor.principalId(), now, actor.principalId(), now, null, null);
            ImAccess.changed(repository.insertExternalBinding(binding, verified.fingerprint()));
            bindingHistory(actor, binding.id(), binding.status().equals(ImBindingStatus.PENDING) ? "PROPOSED" : "SELF_BOUND"); return binding;
        });
    }
    public ImExternalBinding activateBinding(SecurityContext context, Long id) {
        ImActor actor = ImActor.from(context); ImExecutionIdentity identity = identities.capture(context); identity.matches(actor);
        return transactions.execute(tx -> {
            ImExternalBinding old = repository.lockBinding(actor.scope(), id);
            ImRules.require(old != null && old.principalId().equals(actor.principalId()) && old.status().equals(ImBindingStatus.PENDING),
                    "IM_BINDING_ACTIVATION_DENIED");
            ImExternalBinding activated = new ImExternalBinding(old.id(), old.tenantId(), old.sourceAppId(), old.channelId(),
                    old.externalSubject(), old.principalId(), ImBindingStatus.ACTIVE, identity.reference(), identity.sessionId(),
                    old.boundBy(), old.boundAt(), actor.principalId(), clock.instant(), null, null);
            ImAccess.changed(repository.updateExternalBinding(activated));
            bindingHistory(actor, activated.id(), "ACTIVATED"); return activated;
        });
    }
    public void revokeBinding(SecurityContext context, Long id) {
        ImActor actor = ImActor.from(context);
        transactions.executeWithoutResult(tx -> {
            ImExternalBinding old = repository.lockBinding(actor.scope(), id);
            ImRules.require(old != null && !old.status().equals(ImBindingStatus.REVOKED), "IM_BINDING_NOT_ACTIVE");
            if (!old.principalId().equals(actor.principalId())) { authorization.requireConfigurationManager(context); }
            ImAccess.changed(repository.updateExternalBinding(new ImExternalBinding(old.id(), old.tenantId(), old.sourceAppId(),
                    old.channelId(), old.externalSubject(), old.principalId(), ImBindingStatus.REVOKED, old.identityReference(), old.sessionId(),
                    old.boundBy(), old.boundAt(), old.activatedBy(), old.activatedAt(), actor.principalId(), clock.instant())));
            bindingHistory(actor, old.id(), "REVOKED");
        });
    }
    public List<ImBindingHistory> bindingHistory(SecurityContext context, Long bindingId, Long afterId, int limit) {
        ImActor actor = ImActor.from(context); authorization.requireConfigurationManager(context);
        ImRules.require(afterId != null && afterId >= 0, "IM_INVALID_CURSOR");
        return repository.bindingHistory(actor.scope(), bindingId, afterId, ImRules.limit(limit));
    }
    private void bindingHistory(ImActor actor, Long id, String action) {
        ImAccess.changed(repository.insertBindingHistory(new ImBindingHistory(ids.get(), actor.scope().tenantId(),
                actor.scope().sourceAppId(), id, action, actor.principalId(), clock.instant())));
    }
    private ImChannel lock(ImScope scope, Long id) {
        ImChannel channel = repository.lockChannel(scope, id);
        ImRules.require(channel != null, "IM_CHANNEL_NOT_FOUND");
        return channel;
    }
    private ImChannel required(ImScope scope, Long id) {
        ImChannel channel = repository.findChannel(scope, id);
        ImRules.require(channel != null, "IM_CHANNEL_NOT_FOUND"); return channel;
    }
}
