package io.saasforge.credential.core.service;

import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.port.CredentialBindingLifecyclePort;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.SecurityContext;

import java.time.Clock;
import java.util.Objects;
import java.util.function.Supplier;

public final class CredentialBindingService {
    private final CredentialRepository records;
    private final CredentialBindingRepository bindings;
    private final RegisteredCredentialConsumers consumers;
    private final CredentialUnitOfWork transactions;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final CredentialBindingLifecyclePort lifecycle;

    public CredentialBindingService(CredentialRepository records, CredentialBindingRepository bindings,
            RegisteredCredentialConsumers consumers, CredentialUnitOfWork transactions, Supplier<Long> ids, Clock clock) {
        this(records, bindings, consumers, transactions, ids, clock, binding -> { });
    }
    public CredentialBindingService(CredentialRepository records, CredentialBindingRepository bindings,
            RegisteredCredentialConsumers consumers, CredentialUnitOfWork transactions, Supplier<Long> ids, Clock clock,
            CredentialBindingLifecyclePort lifecycle) {
        this.records = Objects.requireNonNull(records);
        this.bindings = Objects.requireNonNull(bindings);
        this.consumers = Objects.requireNonNull(consumers);
        this.transactions = Objects.requireNonNull(transactions);
        this.ids = Objects.requireNonNull(ids);
        this.clock = Objects.requireNonNull(clock);
        this.lifecycle = Objects.requireNonNull(lifecycle);
    }

    public CredentialBinding bind(SecurityContext context, BindCredentialCommand command) {
        return bindCreatingConsumer(context, command, binding -> { });
    }

    /**
     * Inserts a new owning consumer with its actual nonnull binding ID inside this transaction.
     * Authorization still runs after staging; any rejection rolls back consumer and binding together.
     * The callback is an internal application composition point, never a public request field.
     */
    public CredentialBinding bindCreatingConsumer(SecurityContext context, BindCredentialCommand command,
            java.util.function.Consumer<CredentialBinding> stageConsumer) {
        Objects.requireNonNull(stageConsumer);
        if (command.scoped()) throw legacyBindingRequired();
        var actor = CredentialSecurity.maintainer(context, command.scope(), "credential:binding:write");
        CredentialSecurity.maintainer(context, command.scope(), "credential:material:use");
        return transactions.required(() -> {
            var root = CredentialBindingPreparation.activeRoot(command, records, clock);
            String origin = HttpsOrigins.canonical(command.target());
            var binding = new CredentialBinding(ids.get(), command.scope(), root.id(), command.consumer(), command.purpose(),
                    origin, command.scheme(), root.policyGeneration(), Math.addExact(bindings.lastGeneration(command.scope(),
                    command.consumer(), command.purpose(), origin), 1), command.oauthConnectionId(), command.allowedScopes(),
                    command.audience(), CredentialBinding.Status.ACTIVE, 0, actor, clock.instant(), null, null);
            stageConsumer.accept(binding);
            consumers.require(command.consumer().type()).authorizeBinding(context, command);
            bindings.insert(binding);
            return binding;
        });
    }

    public CredentialBinding bindScoped(SecurityContext context, BindCredentialCommand command) {
        if (!command.scoped()) throw scopedBindingRequired();
        var actor = CredentialSecurity.scopedBindingMaintainer(context, command.scope());
        CredentialSecurity.requireScopedMaterialUse(context, command.scope());
        CredentialSecurity.requireCompatibleOwners(command.scope(), command.consumerScope());
        var consumer = consumers.requireScoped(command.consumer().type());
        return transactions.required(() -> {
            var policy = consumer.lockForBinding(context, command);
            if (!command.consumerPolicy().equals(policy)) {
                throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_CONSUMER_POLICY_MISMATCH");
            }
            var binding = CredentialBindingPreparation.scoped(command, records, bindings, actor, ids, clock,
                    facts -> consumer.validateSigningMaterial(command.purpose(), command.scheme(), facts));
            bindings.insert(binding);
            return binding;
        });
    }

    public CredentialBinding unbindScoped(SecurityContext context, CredentialScope scope, Long id, long expectedVersion) {
        var actor = CredentialSecurity.scopedBindingMaintainer(context, scope);
        var snapshot = bindings.find(scope, id)
                .orElseThrow(() -> new CredentialException(ErrorType.NOT_FOUND, "CREDENTIAL_BINDING_NOT_FOUND"));
        if (!snapshot.scoped()) throw scopedBindingRequired();
        var consumer = consumers.requireScoped(snapshot.consumer().type());
        return transactions.required(() -> {
            consumer.lockForUnbinding(context, snapshot);
            records.findForUpdate(scope, snapshot.credentialId())
                    .orElseThrow(() -> new CredentialException(ErrorType.NOT_FOUND, "CREDENTIAL_NOT_FOUND"));
            var current = bindings.findForUpdate(scope, id)
                    .orElseThrow(() -> new CredentialException(ErrorType.NOT_FOUND, "CREDENTIAL_BINDING_NOT_FOUND"));
            if (!current.equals(snapshot)) throw conflict();
            return unbind(current, expectedVersion, actor);
        });
    }

    public CredentialBinding unbind(SecurityContext context, CredentialScope scope, Long id, long expectedVersion) {
        var actor = CredentialSecurity.maintainer(context, scope, "credential:binding:write");
        var snapshot = bindings.find(scope, id)
                .orElseThrow(() -> new CredentialException(ErrorType.NOT_FOUND, "CREDENTIAL_BINDING_NOT_FOUND"));
        if (snapshot.scoped()) throw legacyBindingRequired();
        return transactions.required(() -> {
            // Owner is immutable. Lock order is credential -> binding -> owning consumer resource.
            records.findForUpdate(scope, snapshot.credentialId())
                    .orElseThrow(() -> new CredentialException(ErrorType.NOT_FOUND, "CREDENTIAL_NOT_FOUND"));
            var current = bindings.findForUpdate(scope, id)
                    .orElseThrow(() -> new CredentialException(ErrorType.NOT_FOUND, "CREDENTIAL_BINDING_NOT_FOUND"));
            consumers.require(current.consumer().type()).authorizeUnbinding(context, current);
            return unbind(current, expectedVersion, actor);
        });
    }

    private CredentialBinding unbind(CredentialBinding current, long expectedVersion, MetadataMaintenanceActor actor) {
        if (current.versionNo() != expectedVersion) throw conflict();
        if (current.status() == CredentialBinding.Status.UNBOUND) return current;
        var unbound = current.unbind(actor, clock.instant());
        if (!bindings.unbind(unbound, expectedVersion)) throw conflict();
        lifecycle.unbound(unbound);
        if (current.scoped()) {
            consumers.findScoped(current.consumer().type()).ifPresent(consumer -> consumer.bindingInvalidated(current));
        }
        return unbound;
    }

    private static CredentialException legacyBindingRequired() {
        return new CredentialException(ErrorType.FORBIDDEN, "CREDENTIAL_LEGACY_BINDING_REQUIRED");
    }

    private static CredentialException scopedBindingRequired() {
        return new CredentialException(ErrorType.FORBIDDEN, "CREDENTIAL_SCOPED_BINDING_REQUIRED");
    }

    private static CredentialException conflict() {
        return new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_BINDING_CONFLICT");
    }
}
