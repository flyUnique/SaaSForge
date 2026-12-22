package io.saasforge.app.credential.broker;

import io.saasforge.app.credential.broker.BrokerCredentialPolicy.Slot;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.messaging.core.ConnectionAccess;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessagingNodeIdentity;
import io.saasforge.messaging.core.MessagingTargetResolver;
import io.saasforge.messaging.core.ResolvedSubscription;
import io.saasforge.messaging.port.MessageFrameProvenance;
import io.saasforge.messaging.core.config.BrokerConnectionSettings;
import io.saasforge.messaging.core.config.BrokerCredentials;
import io.saasforge.messaging.core.config.CredentialUpdate;
import io.saasforge.messaging.core.config.MessagingConfigurationStatus;
import io.saasforge.messaging.core.config.MessagingConnectionRevision;
import io.saasforge.messaging.core.config.SecretChange;
import io.saasforge.messaging.core.config.service.MessagingConfigurationAccess;
import io.saasforge.messaging.core.config.service.MessagingConfigurationErrors;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import io.saasforge.messaging.port.config.MessagingManagedCredentialPort;
import io.saasforge.messaging.port.config.MessagingSubscriptionCatalog;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;

import static io.saasforge.app.credential.broker.BrokerCredentialPolicy.owner;

final class ManagedBrokerCredentials implements MessagingManagedCredentialPort {
    private final BrokerCredentialSlots slots;
    private final MessagingConnectionRepository connections;
    private final ObjectProvider<MessagingTargetResolver> targets;
    private final ObjectProvider<MessagingSubscriptionCatalog> subscriptions;
    private final ObjectProvider<MessagingNodeIdentity> node;
    private final CurrentCredentialUser users;
    private final IamTenantService tenants;
    private final AppContextResolver apps;
    private final IamAppClientRepository appClients;
    private final CredentialRepository records;
    private final CredentialBindingRepository bindings;
    private final ObjectProvider<CredentialBindingService> bindingService;
    private final ObjectProvider<CredentialAccessService> access;
    private final ObjectProvider<CredentialUnitOfWork> transactions;
    private final ObjectProvider<MessageFrameProvenance> provenance;
    private final Clock clock;
    private final Consumer<CredentialBinding> invalidations;

    ManagedBrokerCredentials(BrokerCredentialSlots slots, MessagingConnectionRepository connections,
            ObjectProvider<MessagingTargetResolver> targets, ObjectProvider<MessagingSubscriptionCatalog> subscriptions,
            ObjectProvider<MessagingNodeIdentity> node, CurrentCredentialUser users, IamTenantService tenants, AppContextResolver apps,
            IamAppClientRepository appClients, CredentialRepository records, CredentialBindingRepository bindings, ObjectProvider<CredentialBindingService> bindingService,
            ObjectProvider<CredentialAccessService> access, ObjectProvider<CredentialUnitOfWork> transactions,
            ObjectProvider<MessageFrameProvenance> provenance, Clock clock, Consumer<CredentialBinding> invalidations) {
        this.slots = slots;
        this.connections = connections;
        this.targets = targets;
        this.subscriptions = subscriptions;
        this.node = node;
        this.users = users;
        this.tenants = tenants;
        this.apps = apps;
        this.appClients = appClients;
        this.records = records;
        this.bindings = bindings;
        this.bindingService = bindingService;
        this.access = access;
        this.transactions = transactions;
        this.provenance = provenance;
        this.clock = clock;
        this.invalidations = invalidations;
    }

    private record Proof(Execution operation, MessagingConnectionRevision revision, Slot slot, String reference,
            List<Pinned> receiving)
            implements CredentialExecution.AppProof, CredentialExecution.PlatformProof { }

    private record Selection(Slot slot, Long credentialId) { }
    private record Pinned(Slot slot, CredentialBinding binding) { }

    @Override public boolean manages(BrokerConnectionSettings settings) { return true; }

    @Override
    public void bind(SecurityContext context, MessagingConnectionRevision revision, CredentialUpdate update, MessagingConnectionRevision previous) {
        var required = requiredSlots(revision);
        if (required.isEmpty()) {
            if (update.change() != SecretChange.CLEAR && update.change() != SecretChange.KEEP) throw denied();
            return;
        }
        if (update.change() == SecretChange.BIND
                && (update.managementCredentialId() != null) != required.contains(Slot.RABBITMQ_MANAGEMENT)) throw denied();
        var current = manager(context, revision, "write");
        var scope = owner(revision);
        var selections = required.stream().map(slot -> new Selection(slot, switch (update.change()) {
            case BIND -> slot == Slot.RABBITMQ_MANAGEMENT ? update.managementCredentialId() : update.credentialId();
            case KEEP -> {
                if (previous == null || !slot.applies(previous.settings())
                        || !slot.policy(previous).target().equals(slot.policy(revision).target())) throw denied();
                yield liveBinding(previous, slot).credentialId();
            }
            case CLEAR -> throw denied();
        })).sorted(Comparator.comparing(Selection::credentialId)).toList();
        for (var selection : selections) {
            var slot = selection.slot();
            var credential = records.find(scope, selection.credentialId()).orElseThrow(ManagedBrokerCredentials::denied);
            var binding = bindingService.getObject().bindScoped(current, new BindCredentialCommand(scope, credential.id(),
                    scope, slot.consumer(revision), slot.purpose(), slot.policy(revision), slot.scheme(), credential.currentVersion()));
            slots.insert(revision, slot, binding.id());
        }
    }

    @Override
    public void requireActivatable(SecurityContext context, MessagingConnectionRevision revision) {
        var required = requiredSlots(revision);
        if (required.isEmpty()) return;
        manager(context, revision, "activate");
        lockPinned(revision, required.stream().map(slot -> new Pinned(slot, liveBinding(revision, slot))).toList());
    }

    @Override
    public boolean configured(MessagingConnectionRevision revision) {
        var required = requiredSlots(revision);
        try {
            for (var slot : required) liveBinding(revision, slot);
            return !required.isEmpty();
        } catch (io.saasforge.error.ApplicationException unavailable) {
            return false;
        }
    }

    @Override
    public ConnectionAccess access(MessagingConnectionRevision revision, Execution operation) {
        Slot primary = Slot.primary(revision.settings());
        boolean probe = operation instanceof Probe;
        var subscriber = operation instanceof Subscribe subscribe ? subscribe : null;
        if (!primary.applies(revision.settings())) {
            var proof = proof(revision, operation, primary);
            var local = new ConnectionAccess(revision.connectionId(), revision.id(), revision.owner(), revision.settings(), () -> {
                requireNetworkBoundary();
                transactions.getObject().required(() -> verify(proof, true));
                return BrokerCredentials.none();
            });
            return new ConnectionAccess(local.key(), local.settings(), local.lease(), () -> requireCurrent(revision, probe, subscriber, List.of()));
        }

        var binding = liveBinding(revision, primary);
        var pinned = new ArrayList<Pinned>();
        pinned.add(new Pinned(primary, binding));
        CredentialBinding management = null;
        var managementSlot = Slot.RABBITMQ_MANAGEMENT;
        if ((subscriber != null || operation instanceof Frame) && managementSlot.applies(revision.settings())) {
            management = liveBinding(revision, managementSlot);
            pinned.add(new Pinned(managementSlot, management));
        }
        var key = new ConnectionAccess.Key(revision.owner(), revision.connectionId(), revision.id(), generation(binding),
                management == null ? null : generation(management));
        var topology = management != null && subscriber != null ? lease(management, proof(revision, operation, managementSlot)) : null;
        var expected = List.copyOf(pinned);
        var proof = operation instanceof Frame && management != null
                ? new Proof(operation, revision, primary, executionReference(operation, revision), expected)
                : proof(revision, operation, primary);
        return new ConnectionAccess(key, revision.settings(), lease(binding, proof),
                () -> requireCurrent(revision, probe, subscriber, expected), topology);
    }

    private Proof proof(MessagingConnectionRevision revision, Execution operation, Slot slot) {
        return new Proof(operation, revision, slot, executionReference(operation, revision), List.of());
    }

    private ConnectionAccess.MaterialLease lease(CredentialBinding binding, Proof proof) {
        return new ConnectionAccess.MaterialLease() {
            @Override
            public <T> T withMaterial(Function<BrokerCredentials, T> use) {
                return access.getObject().withMaterial(context(binding, proof), binding.id(), (material, permit) -> {
                    var credentials = proof.slot().sdkCredentials(material);
                    permit.consume();
                    return use.apply(credentials);
                });
            }

            @Override
            public void admit() {
                access.getObject().withMaterial(context(binding, proof), binding.id(), (material, permit) -> {
                    permit.consume();
                    return null;
                });
            }
        };
    }

    private void requireCurrent(MessagingConnectionRevision revision, boolean probe, Subscribe subscriber, List<Pinned> expected) {
        if (subscriber == null) {
            checkRevision(revision, probe);
            for (var pin : expected) requireGeneration(revision, pin);
            return;
        }
        transactions.getObject().required(() -> {
            subscription(subscriber.node(), subscriber.subscription());
            lockPinned(revision, expected);
            for (var pin : expected) requireGeneration(revision, pin);
            return null;
        });
    }

    private void lockPinned(MessagingConnectionRevision revision, List<Pinned> expected) {
        for (var pin : expected.stream().sorted(Comparator.comparing(value -> value.binding().credentialId())).toList()) {
            var binding = pin.binding();
            records.findForUpdate(binding.scope(), binding.credentialId()).orElseThrow(ManagedBrokerCredentials::denied);
        }
        for (var pin : expected.stream().sorted(Comparator.comparing(value -> value.binding().id())).toList()) {
            var binding = pin.binding();
            if (bindings.findForUpdate(binding.scope(), binding.id()).filter(binding::equals).isEmpty()
                    || !liveBinding(revision, pin.slot()).equals(binding)) throw denied();
        }
    }

    private void requireGeneration(MessagingConnectionRevision revision, Pinned expected) {
        var binding = liveBinding(revision, expected.slot());
        if (!generation(expected.binding()).equals(generation(binding))
                || records.secret(binding.scope(), binding.credentialId(), binding.fixedMaterialVersion()).isEmpty()) throw denied();
    }

    ScopedCredentialConsumerPort consumerPort(Slot slot) {
        return new ScopedCredentialConsumerPort() {
            @Override public String consumerType() { return slot.consumerType(); }

            @Override
            public CredentialConsumerPolicy lockForBinding(SecurityContext context, BindCredentialCommand command) {
                var scope = command.consumerScope();
                var revision = connections.findRevision(new io.saasforge.metadata.MetadataOwner(scope.ownerScope(), scope.appId(), scope.tenantId()),
                        command.consumerPolicy().revision()).orElseThrow(ManagedBrokerCredentials::denied);
                manager(context, revision, "write");
                var root = lockRevision(revision);
                if (!slot.applies(revision.settings()) || revision.credential() != null || slots.find(revision, slot).isPresent()
                        || revision.revisionNo() < root.latestRevisionNo() || revision.id().equals(root.activeRevisionId())
                        || !slot.consumer(revision).equals(command.consumer()) || !owner(revision).equals(scope) || !scope.equals(command.scope())
                        || !slot.purpose().equals(command.purpose()) || command.scheme() != slot.scheme() || command.fixedMaterialVersion() == null) throw denied();
                return slot.policy(revision);
            }

            @Override
            public void lockForUnbinding(SecurityContext context, CredentialBinding binding) {
                var scope = binding.consumerScope();
                var revision = connections.findRevision(new io.saasforge.metadata.MetadataOwner(scope.ownerScope(), scope.appId(), scope.tenantId()),
                        binding.consumerPolicy().revision()).orElseThrow(ManagedBrokerCredentials::denied);
                manager(context, revision, "write");
                connections.lock(revision.owner(), revision.connectionId()).orElseThrow(ManagedBrokerCredentials::denied);
                if (!identityMatches(binding, revision, slot) || slots.stillReferenced(revision)) throw denied();
            }

            @Override
            public void bindingInvalidated(CredentialBinding binding) {
                if (!TransactionSynchronizationManager.isSynchronizationActive()) return;
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCommit() { invalidations.accept(binding); }
                });
            }

            @Override
            public CredentialConsumerPolicy lockForAppUse(CredentialUseContext context, CredentialBinding binding, CredentialExecution.App execution) {
                if (slot == Slot.RABBITMQ_MANAGEMENT) throw denied();
                var proof = requireProof(binding, execution.proof(), execution.reference());
                var expected = verify(proof, true);
                if (!(expected instanceof CredentialExecution.App app) || !app.tenantId().equals(execution.tenantId())
                        || !app.sourceAppId().equals(execution.sourceAppId())
                        || !app.securityContext().actor().equals(execution.securityContext().actor())) throw denied();
                return slot.policy(proof.revision());
            }

            @Override
            public CredentialConsumerPolicy lockForPlatformUse(CredentialUseContext context, CredentialBinding binding,
                    CredentialExecution.Platform execution) {
                var proof = requireProof(binding, execution.proof(), execution.reference());
                if (slot == Slot.RABBITMQ_MANAGEMENT && !(proof.operation() instanceof Subscribe)) throw denied();
                var expected = verify(proof, true);
                if (!(expected instanceof CredentialExecution.Platform platform) || !platform.tenantId().equals(execution.tenantId())) throw denied();
                return slot.policy(proof.revision());
            }

            private Proof requireProof(CredentialBinding binding, Object candidate, String reference) {
                if (!(candidate instanceof Proof proof) || proof.slot() != slot || !proof.reference().equals(reference)
                        || !identityMatches(binding, proof.revision(), slot)) throw denied();
                return proof;
            }
        };
    }

    private CredentialUseContext context(CredentialBinding binding, Proof proof) {
        requireNetworkBoundary();
        return new CredentialUseContext(binding.scope(), binding.consumerScope(), binding.consumer(), proof.slot().purpose(),
                binding.consumerPolicy(), clock.instant().plusSeconds(60), verify(proof, false), binding.bindingGeneration());
    }

    private CredentialExecution verify(Proof proof, boolean lock) {
        var revision = proof.revision();
        return switch (proof.operation()) {
            case Probe probe -> {
                var current = manager(probe.context(), revision, "test");
                if (lock) lockRevision(revision); else checkRevision(revision, true);
                yield new CredentialExecution.App(current, proof.reference(), proof);
            }
            case Send send -> message(proof, send.envelope());
            case Subscribe subscribe -> {
                subscription(subscribe.node(), subscribe.subscription());
                if (!subscribe.subscription().target().reference().connectionRevisionId().equals(revision.id())
                        || !subscribe.subscription().target().connectionOwner().equals(revision.owner())) throw denied();
                yield new CredentialExecution.Platform(subscribe.node().tenantId(), proof.reference(), proof);
            }
            case Frame frame -> {
                var execution = frame(proof, frame);
                if (lock && !proof.receiving().isEmpty()) {
                    lockPinned(revision, proof.receiving());
                    for (var pin : proof.receiving()) requireGeneration(revision, pin);
                }
                yield execution;
            }
        };
    }

    private CredentialExecution frame(Proof proof, Frame frame) {
        var revision = proof.revision();
        var envelope = frame.envelope();
        var receiver = frame.subscription().target();
        if (!receiver.reference().connectionId().equals(revision.connectionId())
                || !receiver.reference().connectionRevisionId().equals(revision.id())
                || !receiver.connectionOwner().equals(revision.owner())
                || !envelope.target().connectionId().equals(revision.connectionId())
                || envelope.brokerType() != receiver.channel().brokerType()
                || !envelope.channelCode().equals(receiver.channel().channelCode())) throw denied();
        // The business adapter locks the Job before any target or subscription resource.
        provenance.orderedStream().filter(check -> check.channelCode().equals(envelope.channelCode()))
                .forEach(check -> check.requireProvenance(envelope));
        var published = targets.getObject().restore(envelope.executionScope(), envelope.tenantId(), envelope.sourceAppId(), envelope.target());
        if (published.channel().brokerType() != receiver.channel().brokerType()
                || !published.channel().channelCode().equals(receiver.channel().channelCode())
                || !published.channel().destination().equals(receiver.channel().destination())) throw denied();
        subscription(frame.node(), frame.subscription());
        return origin(proof, envelope);
    }

    private CredentialExecution message(Proof proof, MessageEnvelope envelope) {
        var revision = proof.revision();
        var resolved = targets.getObject().restore(envelope.executionScope(), envelope.tenantId(), envelope.sourceAppId(), envelope.target());
        if (!revision.owner().equals(resolved.connectionOwner()) || !revision.id().equals(resolved.reference().connectionRevisionId())
                || !revision.connectionId().equals(resolved.reference().connectionId()) || !revision.settings().equals(resolved.settings())
                || !envelope.channelCode().equals(resolved.channel().channelCode()) || envelope.brokerType() != resolved.channel().brokerType()) throw denied();
        return origin(proof, envelope);
    }

    private CredentialExecution origin(Proof proof, MessageEnvelope envelope) {
        var tenant = tenants.requireActiveTenantContext(envelope.tenantId());
        if (envelope.executionScope() == ExecutionScope.PLATFORM) {
            if (!"ADMIN".equals(tenant.tenantType())) throw denied();
            return new CredentialExecution.Platform(tenant.tenantId(), proof.reference(), proof);
        }
        if (!appClients.isTenantAppActive(tenant.tenantId(), envelope.sourceAppId())) throw denied();
        var origin = SecurityContext.systemExecution(tenant, apps.requireAppContext(envelope.sourceAppId()), envelope.traceId(), proof.reference());
        return new CredentialExecution.App(origin, proof.reference(), proof);
    }

    private void subscription(MessagingNodeIdentity candidate, ResolvedSubscription source) {
        if (!candidate.equals(node.getIfAvailable()) || !"ADMIN".equals(tenants.requireActiveTenantContext(candidate.tenantId()).tenantType())) throw denied();
        var catalog = subscriptions.getObject();
        var root = catalog.current(candidate, source.root().owner(), source.root().id()).orElseThrow(ManagedBrokerCredentials::denied);
        var current = catalog.resolve(candidate, root);
        if (!source.revision().id().equals(current.revision().id()) || !source.target().equals(current.target())) throw denied();
    }

    private SecurityContext manager(SecurityContext original, MessagingConnectionRevision revision, String action) {
        var current = users.requireSession(original);
        MessagingConfigurationAccess.require(current, revision.owner(), "connection", action);
        if (!current.hasDataScope("messaging:connection", DataScopeType.ALL)) throw denied();
        return current;
    }

    private io.saasforge.messaging.core.config.MessagingConnection lockRevision(MessagingConnectionRevision revision) {
        var root = connections.lock(revision.owner(), revision.connectionId()).orElseThrow(ManagedBrokerCredentials::denied);
        if (root.status() == MessagingConfigurationStatus.ARCHIVED) throw denied();
        requireExactRevision(revision);
        return root;
    }

    private void checkRevision(MessagingConnectionRevision revision, boolean probe) {
        var root = connections.find(revision.owner(), revision.connectionId()).orElseThrow(ManagedBrokerCredentials::denied);
        if (probe ? root.status() == MessagingConfigurationStatus.ARCHIVED
                : root.status() != MessagingConfigurationStatus.ACTIVE || !revision.id().equals(root.activeRevisionId())
                    && !connections.wasActivated(revision.owner(), revision.connectionId(), revision.id())) throw denied();
        requireExactRevision(revision);
    }

    private void requireExactRevision(MessagingConnectionRevision revision) {
        if (connections.findRevision(revision.owner(), revision.id()).filter(revision::equals).isEmpty()) throw denied();
    }

    private CredentialBinding liveBinding(MessagingConnectionRevision revision, Slot slot) {
        var binding = slots.find(revision, slot).flatMap(id -> bindings.find(owner(revision), id))
                .filter(value -> value.status() == CredentialBinding.Status.ACTIVE && identityMatches(value, revision, slot))
                .orElseThrow(ManagedBrokerCredentials::denied);
        records.find(binding.scope(), binding.credentialId()).filter(root -> root.kind() == slot.scheme().kind()
                && root.status() == CredentialStatus.ACTIVE && root.policyGeneration() == binding.policyGeneration()
                && Objects.equals(binding.fixedMaterialVersion(), root.currentVersion())
                && (root.expiresAt() == null || clock.instant().isBefore(root.expiresAt()))).orElseThrow(ManagedBrokerCredentials::denied);
        return binding;
    }

    private boolean identityMatches(CredentialBinding binding, MessagingConnectionRevision revision, Slot slot) {
        return slot.applies(revision.settings()) && binding.scope().equals(owner(revision)) && binding.consumerScope().equals(binding.scope())
                && binding.consumer().equals(slot.consumer(revision)) && slot.purpose().equals(binding.purpose()) && binding.scheme() == slot.scheme()
                && binding.fixedMaterialVersion() != null && slot.policy(revision).equals(binding.consumerPolicy())
                && slots.find(revision, slot).filter(binding.id()::equals).isPresent();
    }

    private static List<Slot> requiredSlots(MessagingConnectionRevision revision) {
        return Arrays.stream(Slot.values()).filter(slot -> slot.applies(revision.settings())).toList();
    }

    private static ConnectionAccess.Generation generation(CredentialBinding binding) {
        return new ConnectionAccess.Generation(binding.id(), binding.bindingGeneration(), binding.fixedMaterialVersion(), binding.policyGeneration());
    }

    private static String executionReference(Execution operation, MessagingConnectionRevision revision) {
        return switch (operation) {
            case Probe ignored -> "messaging:probe:" + revision.id();
            case Send send -> "messaging:send:" + Sha256Digests.framed(send.envelope().messageId(), revision.id().toString());
            case Subscribe subscribe -> "messaging:subscribe:" + subscribe.subscription().revision().id() + ":" + subscribe.node().bootRef();
            case Frame frame -> "messaging:frame:" + Sha256Digests.framed(frame.envelope().messageId(),
                    frame.subscription().revision().id().toString(), revision.id().toString());
        };
    }

    private static void requireNetworkBoundary() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("MESSAGING_NETWORK_TRANSACTION_ACTIVE");
    }

    private static io.saasforge.error.ApplicationException denied() {
        return MessagingConfigurationErrors.conflict();
    }
}
