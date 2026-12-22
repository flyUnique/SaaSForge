package io.saasforge.app.credential.esignbao;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;
import io.swagger.v3.oas.annotations.media.Schema;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static io.saasforge.app.credential.esignbao.EsignbaoCredentialTarget.CALLBACK;
import static io.saasforge.app.credential.esignbao.EsignbaoCredentialTarget.GLOBAL;
import static io.saasforge.app.credential.esignbao.EsignbaoCredentialTarget.OUTBOUND;
import static io.saasforge.app.credential.esignbao.EsignbaoCredentialTarget.SCHEME;

final class ManagedEsignbaoManagement {
    static final String RESOURCE = "credential:platform-record";
    static final String READ = RESOURCE + ":read";
    static final String WRITE = RESOURCE + ":write";
    private static final Duration CALLBACK_OVERLAP = Duration.ofMinutes(5);

    @Schema(name = "EsignbaoProviderBindingView")
    record BindingView(String id, String credentialId, String materialVersion, String version) { }

    @Schema(name = "EsignbaoProviderView")
    record View(String id, String revision, String providerAppId, String apiOrigin, String callbackUrl,
            EsignbaoCredentialTarget.Configuration configuration, List<String> authorizedApps, boolean selected,
            String selectionVersion, Instant previousCallbackUntil, BindingView outbound, BindingView callback) { }

    private final CurrentCredentialUser users;
    private final JdbcEsignbaoCredentials store;
    private final CredentialBindingRepository bindings;
    private final CredentialRepository records;
    private final CredentialBindingService bindingService;
    private final CredentialUnitOfWork transactions;
    private final Clock clock;

    ManagedEsignbaoManagement(CurrentCredentialUser users, JdbcEsignbaoCredentials store,
            CredentialBindingRepository bindings, CredentialRepository records, CredentialBindingService bindingService,
            CredentialUnitOfWork transactions, Clock clock) {
        this.users = users;
        this.store = store;
        this.bindings = bindings;
        this.records = records;
        this.bindingService = bindingService;
        this.transactions = transactions;
        this.clock = clock;
    }

    List<View> list(SecurityContext context) {
        users.requireRecord(context, GLOBAL, "read");
        var selected = store.selection(false);
        return store.targets().stream().map(target -> view(target, selected)).toList();
    }

    EsignbaoCredentialTarget register(SecurityContext context, String providerAppId, URI apiOrigin, URI callbackUrl,
            EsignbaoCredentialTarget.Configuration configuration, Set<Long> authorizedApps) {
        if (authorizedApps == null || authorizedApps.isEmpty() || authorizedApps.stream().anyMatch(app -> app == null || app <= 0)) {
            throw invalid();
        }
        return transactions.required(() -> {
            var current = users.requireRecord(context, GLOBAL, "write");
            store.lockManagement();
            EsignbaoCredentialTarget target;
            try {
                target = new EsignbaoCredentialTarget(MybatisPlusIdGenerator.nextId(), store.nextRevision(providerAppId),
                        providerAppId, apiOrigin, callbackUrl, configuration);
                target.properties();
            } catch (IllegalArgumentException | NullPointerException rejected) {
                throw invalid();
            }
            Instant now = clock.instant();
            store.insertRevision(target, current.actor().actorId(), now);
            for (Long app : authorizedApps.stream().sorted().toList()) {
                if (!store.insertGrant(app, target.id(), current.actor().actorId(), now)) throw invalid();
            }
            return target;
        });
    }

    View bind(SecurityContext context, Long targetId, boolean callback, Long credentialId, Long materialVersion) {
        var current = users.requireRecord(context, GLOBAL, "write");
        var target = store.target(targetId, false).orElseThrow(ManagedEsignbaoManagement::invalid);
        String purpose = callback ? CALLBACK : OUTBOUND;
        bindingService.bindScoped(current, new BindCredentialCommand(GLOBAL, credentialId, GLOBAL, target.consumer(),
                purpose, target.policy(purpose), SCHEME, materialVersion));
        return view(target, store.selection(false));
    }

    View select(SecurityContext context, Long targetId, long expectedVersion, boolean overlap) {
        return transactions.required(() -> {
            var current = users.requireRecord(context, GLOBAL, "write");
            store.lockManagement();
            var target = store.target(targetId, true).orElseThrow(ManagedEsignbaoManagement::invalid);
            var previous = store.selection(true);
            long actualVersion = previous == null ? 0L : previous.version();
            if (actualVersion != expectedVersion) throw conflict();
            if (previous != null && previous.targetId().equals(targetId)) return view(target, previous);
            Instant now = clock.instant();
            if (previous != null && previous.overlapUntil() != null && now.isBefore(previous.overlapUntil())) throw conflict();
            var outbound = active(target, OUTBOUND);
            var callback = active(target, CALLBACK);
            if (outbound == null || callback == null || outbound.credentialId().equals(callback.credentialId())
                    || store.apps(targetId).isEmpty()) throw invalid();
            List.of(outbound, callback).stream().sorted(java.util.Comparator.comparing(CredentialBinding::credentialId))
                    .forEach(binding -> requireUsableMaterial(binding, now));
            Long previousId = null;
            Instant overlapUntil = null;
            if (previous != null) {
                var before = store.target(previous.targetId(), true).orElseThrow(ManagedEsignbaoManagement::invalid);
                boolean sameInbound = before.providerAppId().equals(target.providerAppId())
                        && before.callbackUrl().equals(target.callbackUrl());
                if (store.hasActiveFlowsForDifferentCallback(target)) throw conflict();
                if (overlap) {
                    var oldCallback = active(before, CALLBACK);
                    if (!sameInbound || oldCallback == null) throw invalid();
                    requireUsableMaterial(oldCallback, now);
                    previousId = before.id();
                    overlapUntil = now.plus(CALLBACK_OVERLAP);
                }
            } else if (overlap) {
                throw invalid();
            }
            store.select(targetId, previous, previousId, overlapUntil, current.actor().actorId(), now);
            return view(target, store.selection(false));
        });
    }

    View read(SecurityContext context, Long targetId) {
        users.requireRecord(context, GLOBAL, "read");
        return view(store.target(targetId, false).orElseThrow(ManagedEsignbaoManagement::invalid), store.selection(false));
    }

    private View view(EsignbaoCredentialTarget target, JdbcEsignbaoCredentials.Selection selection) {
        return new View(target.id().toString(), Long.toString(target.revision()), target.providerAppId(),
                target.apiOrigin().toASCIIString(), target.callbackUrl().toASCIIString(), target.configuration(),
                store.apps(target.id()).stream().map(String::valueOf).toList(), selection != null && selection.targetId().equals(target.id()),
                Long.toString(selection == null ? 0 : selection.version()), selection == null ? null : selection.overlapUntil(),
                bindingView(active(target, OUTBOUND)), bindingView(active(target, CALLBACK)));
    }

    private CredentialBinding active(EsignbaoCredentialTarget target, String purpose) {
        return bindings.findActiveConsumer(GLOBAL, target.consumer(), purpose)
                .filter(binding -> target.owns(binding, purpose)).orElse(null);
    }

    private void requireUsableMaterial(CredentialBinding binding, Instant now) {
        var root = records.findForUpdate(GLOBAL, binding.credentialId()).orElseThrow(ManagedEsignbaoManagement::invalid);
        if (root.status() != CredentialStatus.ACTIVE || root.currentVersion() != binding.fixedMaterialVersion()
                || root.policyGeneration() != binding.policyGeneration()
                || root.expiresAt() != null && !now.isBefore(root.expiresAt())) throw invalid();
    }

    private static BindingView bindingView(CredentialBinding binding) {
        return binding == null ? null : new BindingView(binding.id().toString(), binding.credentialId().toString(),
                binding.fixedMaterialVersion().toString(), Long.toString(binding.versionNo()));
    }

    private static CredentialException invalid() {
        return new CredentialException(ErrorType.BAD_REQUEST, "ESIGNBAO_REGISTRATION_INVALID");
    }

    private static CredentialException conflict() {
        return new CredentialException(ErrorType.CONFLICT, "ESIGNBAO_SELECTION_CONFLICT");
    }
}
