package io.saasforge.app.credential.fileparsing;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.error.ErrorType;
import io.saasforge.fileparsing.application.delivery.FileParseDeliveryCredentials;
import io.saasforge.fileparsing.application.delivery.FileParseDeliveryJobPayload;
import io.saasforge.fileparsing.application.delivery.FileParseDeliveryManagementAccess;
import io.saasforge.fileparsing.application.delivery.FileParseDeliverySubscriptionRepository;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionFact;
import io.saasforge.fileparsing.core.delivery.FileParseDeliverySubscription;
import io.saasforge.security.SecurityContext;

import java.time.Clock;
import java.util.Base64;
import java.util.Optional;
import java.util.TreeSet;

import static io.saasforge.app.credential.fileparsing.FileParseDeliveryCredentialPolicy.PURPOSE;
import static io.saasforge.app.credential.fileparsing.FileParseDeliveryCredentialPolicy.SCHEME;
import static io.saasforge.app.credential.fileparsing.FileParseDeliveryCredentialPolicy.consumer;
import static io.saasforge.app.credential.fileparsing.FileParseDeliveryCredentialPolicy.owns;
import static io.saasforge.app.credential.fileparsing.FileParseDeliveryCredentialPolicy.policy;
import static io.saasforge.app.credential.fileparsing.FileParseDeliveryCredentialPolicy.scope;

public final class ManagedFileParseDeliveryCredentials implements FileParseDeliveryCredentials, FileParseDeliveryManagementAccess {
    private final FileParseDeliverySubscriptionRepository subscriptions;
    private final FileParseDeliveryAuthority authority;
    private final CredentialRepository records;
    private final CredentialBindingRepository bindings;
    private final CredentialBindingService bindingService;
    private final CredentialAccessService access;
    private final Clock clock;

    public ManagedFileParseDeliveryCredentials(FileParseDeliverySubscriptionRepository subscriptions,
            FileParseDeliveryAuthority authority, CredentialRepository records, CredentialBindingRepository bindings,
            CredentialBindingService bindingService, CredentialAccessService access, Clock clock) {
        this.subscriptions = subscriptions;
        this.authority = authority;
        this.records = records;
        this.bindings = bindings;
        this.bindingService = bindingService;
        this.access = access;
        this.clock = clock;
    }

    @Override public Optional<FileParseDeliveryJobPayload.Admission> admit(FileParseDeliverySubscription expected,
            FileParseCompletionFact.Kind eventKind) {
        var subscription = subscriptions.lock(expected.appId(), expected.tenantId(), expected.id()).orElse(null);
        if (subscription == null || !expected.code().equals(subscription.code()) || !subscription.definition().active()
                || !subscription.definition().kinds().contains(eventKind) || !authority.targetAllowed(subscription)) return Optional.empty();
        return binding(subscription).filter(binding -> binding.status() == CredentialBinding.Status.ACTIVE)
                .flatMap(binding -> records.find(scope(subscription), binding.credentialId())
                        .filter(root -> root.status() == CredentialStatus.ACTIVE && root.policyGeneration() == binding.policyGeneration()
                                && (root.expiresAt() == null || clock.instant().isBefore(root.expiresAt())))
                        .filter(root -> records.version(root.scope(), root.id(), root.currentVersion())
                                .filter(version -> FileParseDeliveryAuthority.usableSigningMaterial(version.materialFacts())).isPresent())
                        .map(root -> new FileParseDeliveryJobPayload.Admission(subscription.id(), subscription.versionNo(),
                                subscription.definition().digest(), binding.id(), binding.bindingGeneration(), root.id(),
                                root.policyGeneration(), root.currentVersion())));
    }

    @Override public Lease open(AsyncJob job, FileParseDeliverySubscription subscription,
            FileParseDeliveryJobPayload.Admission accepted) {
        var lease = access.openMaterial(authority.context(job, subscription, accepted), accepted.bindingId(), (root, binding) -> {
            if (!root.id().equals(accepted.credentialId()) || root.currentVersion() != accepted.materialVersion()
                    || root.policyGeneration() != accepted.credentialPolicyGeneration()) {
                throw new CredentialException(ErrorType.CONFLICT, "FILE_PARSE_DELIVERY_MATERIAL_CHANGED");
            }
        });
        return new Lease() {
            @Override public byte[] signingKey() {
                if (!(lease.material() instanceof CredentialMaterial.SigningKey key)
                        || !SCHEME.acceptsSigningAlgorithm(key.algorithm())) {
                    throw new CredentialException(ErrorType.CONFLICT, "FILE_PARSE_DELIVERY_SIGNING_SCHEME_CHANGED");
                }
                return Base64.getDecoder().decode(key.key());
            }
            @Override public void consumePermit() { lease.permit().consume(); }
            @Override public void close() { lease.close(); }
        };
    }

    @Override public SecurityContext require(SecurityContext context, String permission) {
        return authority.require(context, permission);
    }

    @Override public void requireTargetAllowed(FileParseDeliverySubscription subscription) {
        authority.requireTargetAllowed(subscription);
    }

    @Override public Long visibleCredential(SecurityContext context, FileParseDeliverySubscription subscription) {
        if (!authority.mayReadCredential(context)) return null;
        return binding(subscription).map(CredentialBinding::credentialId).orElse(null);
    }

    @Override public boolean matchesCredential(FileParseDeliverySubscription subscription, Long credentialId) {
        if (credentialId == null) return subscription.bindingId() == null;
        return binding(subscription).filter(binding -> binding.status() == CredentialBinding.Status.ACTIVE)
                .map(CredentialBinding::credentialId).filter(credentialId::equals).isPresent();
    }

    @Override public void unbind(SecurityContext context, FileParseDeliverySubscription subscription, Long replacementCredentialId) {
        var previous = binding(subscription).orElseThrow(() ->
                new CredentialException(ErrorType.CONFLICT, "FILE_PARSE_DELIVERY_BINDING_CHANGED"));
        var ordered = new TreeSet<Long>();
        ordered.add(previous.credentialId());
        if (replacementCredentialId != null) ordered.add(replacementCredentialId);
        ordered.forEach(id -> records.findForUpdate(scope(subscription), id).orElseThrow(() ->
                new CredentialException(ErrorType.NOT_FOUND, "CREDENTIAL_NOT_FOUND")));
        bindingService.unbindScoped(context, scope(subscription), previous.id(), previous.versionNo());
    }

    @Override public Long bind(SecurityContext context, FileParseDeliverySubscription subscription, Long credentialId) {
        var owner = scope(subscription);
        var binding = bindingService.bindScoped(context, new BindCredentialCommand(owner, credentialId, owner,
                consumer(subscription), PURPOSE, policy(subscription), SCHEME, null));
        return binding.id();
    }

    private Optional<CredentialBinding> binding(FileParseDeliverySubscription subscription) {
        if (subscription.bindingId() == null) return Optional.empty();
        return bindings.find(scope(subscription), subscription.bindingId()).filter(binding -> owns(subscription, binding));
    }
}
