package io.saasforge.app.credential.im;

import io.saasforge.app.im.channel.ImHttpReceipt;
import io.saasforge.app.im.channel.ImSignedChannelKeys;
import io.saasforge.app.im.channel.ImSignedProtocol;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.core.service.CredentialMaterialLease;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImDelivery;
import io.saasforge.im.core.ImExternalBinding;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.port.ImChannelCredentials;
import io.saasforge.im.port.ImDeliveryPort;
import io.saasforge.im.port.ImVerifiedChannelProof;
import io.saasforge.security.SecurityContext;

import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;

import static io.saasforge.app.credential.im.ImChannelCredentialAuthority.denied;
import static io.saasforge.app.credential.im.ImChannelCredentialPolicy.INGRESS;
import static io.saasforge.app.credential.im.ImChannelCredentialPolicy.OUTBOUND;
import static io.saasforge.app.credential.im.ImChannelCredentialPolicy.SCHEME;
import static io.saasforge.app.credential.im.ImChannelCredentialPolicy.consumer;
import static io.saasforge.app.credential.im.ImChannelCredentialPolicy.owns;
import static io.saasforge.app.credential.im.ImChannelCredentialPolicy.policy;
import static io.saasforge.app.credential.im.ImChannelCredentialPolicy.scope;

public final class ManagedImChannelCredentials implements ImChannelCredentials, ImSignedChannelKeys {
    public record View(boolean ingressConfigured, boolean outboundConfigured, Long ingressCredentialId, Long outboundCredentialId) { }

    private final ImChannelCredentialSlots slots;
    private final ImOutboundClaimStore claims;
    private final ImChannelCredentialAuthority authority;
    private final CredentialRepository records;
    private final CredentialBindingRepository bindings;
    private final CredentialBindingService writes;
    private final CredentialAccessService access;
    private final CredentialUnitOfWork transactions;
    private final ImSignedProtocol protocol;
    private final ImHttpReceipt receipts;
    private final Clock clock;

    public ManagedImChannelCredentials(ImChannelCredentialSlots slots, ImOutboundClaimStore claims,
            ImChannelCredentialAuthority authority, CredentialRepository records, CredentialBindingRepository bindings,
            CredentialBindingService writes, CredentialAccessService access, CredentialUnitOfWork transactions,
            ImSignedProtocol protocol, ImHttpReceipt receipts, Clock clock) {
        this.slots = slots; this.claims = claims; this.authority = authority; this.records = records;
        this.bindings = bindings; this.writes = writes; this.access = access; this.transactions = transactions;
        this.protocol = protocol; this.receipts = receipts; this.clock = clock;
    }

    @Override public void bind(SecurityContext original, ImChannel channel, Selection selection) {
        var context = authority.requireManager(original, "credential:binding:write", "credential:material:use");
        var owner = scope(channel);
        var replacement = Map.of(INGRESS, selection.ingressCredentialId(), OUTBOUND, selection.outboundCredentialId());
        var roots = new TreeSet<>(replacement.values());
        for (String purpose : List.of(INGRESS, OUTBOUND)) binding(channel, purpose).map(CredentialBinding::credentialId).ifPresent(roots::add);
        roots.forEach(id -> records.findForUpdate(owner, id).orElseThrow(ImChannelCredentialAuthority::denied));
        for (String purpose : List.of(INGRESS, OUTBOUND)) {
            var previous = binding(channel, purpose);
            Long credentialId = replacement.get(purpose);
            if (previous.filter(value -> value.credentialId().equals(credentialId) && active(value)).isPresent()) continue;
            previous.ifPresent(binding -> {
                writes.unbindScoped(context, owner, binding.id(), binding.versionNo());
                if (!slots.delete(channel, purpose, binding.id())) throw denied();
            });
            var next = writes.bindScoped(context, new BindCredentialCommand(owner, credentialId, owner, consumer(channel),
                    purpose, policy(channel, purpose), SCHEME, null));
            slots.insert(channel, purpose, next.id());
        }
    }

    @Override public void requireBound(SecurityContext context, ImChannel channel) {
        var selected = List.of(binding(channel, INGRESS).orElseThrow(ImChannelCredentialAuthority::denied),
                binding(channel, OUTBOUND).orElseThrow(ImChannelCredentialAuthority::denied));
        selected.stream().map(CredentialBinding::credentialId).distinct().sorted()
                .forEach(id -> records.findForUpdate(scope(channel), id).orElseThrow(ImChannelCredentialAuthority::denied));
        if (!selected.stream().allMatch(this::active)) throw denied();
    }

    @Override public void pinOutbound(ImChannel channel, ImDelivery claimed) {
        var binding = binding(channel, OUTBOUND).orElse(null);
        var root = binding == null ? null : records.findForUpdate(scope(channel), binding.credentialId())
                .filter(record -> active(record, binding)).orElse(null);
        claims.pin(channel, claimed, binding, root);
    }

    public View view(SecurityContext context, ImChannel channel) {
        var selected = slots.view(channel);
        boolean reveal = (selected.ingressBindingId() != null || selected.outboundBindingId() != null)
                && authority.mayRead(context, scope(channel), channel.id());
        return new View(selected.ingressBindingId() != null, selected.outboundBindingId() != null,
                reveal ? visibleId(channel, INGRESS, selected.ingressBindingId()) : null,
                reveal ? visibleId(channel, OUTBOUND, selected.outboundBindingId()) : null);
    }

    private Long visibleId(ImChannel channel, String purpose, Long bindingId) {
        return bindingId == null ? null : bindings.find(scope(channel), bindingId)
                .filter(binding -> owns(channel, purpose, binding)).map(CredentialBinding::credentialId).orElse(null);
    }

    @Override public ImVerifiedChannelProof verify(ImChannel channel, SecurityContext requester,
            ImSignedProtocol.VerificationWindow window, Consumer<byte[]> verifier) {
        var proof = new ImChannelCredentialAuthority.Verification(channel, window,
                requester == null ? null : ImActor.from(requester), UUID.randomUUID());
        var binding = binding(channel, INGRESS).orElseThrow(ImChannelCredentialAuthority::denied);
        try (var lease = access.openMaterial(useContext(proof, requester, INGRESS, window.deadline(), binding), binding.id())) {
            lease.permit().consume();
            byte[] key = key(lease);
            try {
                verifier.accept(key);
            } finally {
                Arrays.fill(key, (byte) 0);
            }
            var root = lease.credential();
            var admitted = lease.binding();
            Instant verifiedUntil = lease.permit().expiresAt();
            return (context, locked) -> requireVerified(proof, context, locked, root, admitted, verifiedUntil);
        }
    }

    private void requireVerified(ImChannelCredentialAuthority.Verification proof, SecurityContext context, ImChannel locked,
            CredentialRecord expected, CredentialBinding binding, Instant deadline) {
        authority.requireVerificationCurrent(proof, context, locked);
        var scope = scope(locked);
        var root = records.findForUpdate(scope, expected.id()).orElseThrow(ImChannelCredentialAuthority::denied);
        var current = bindings.findForUpdate(scope, binding.id()).orElseThrow(ImChannelCredentialAuthority::denied);
        if (!expected.equals(root) || !binding.equals(current) || !active(root, current)
                || slots.find(locked, INGRESS).filter(binding.id()::equals).isEmpty()
                || !clock.instant().isBefore(deadline)) throw denied();
    }

    @Override public ImDeliveryPort.Result send(ImDeliveryPort.Delivery delivery, ImExternalBinding recipient,
            byte[] body, SignedTransport transport) {
        ImRules.require(body != null && body.length <= ImSignedProtocol.MAX_BODY_BYTES, "IM_DELIVERY_BODY_TOO_LARGE");
        var pin = claims.current(delivery).orElseThrow(ImChannelCredentialAuthority::denied);
        var proof = new ImChannelCredentialAuthority.Outbound(delivery, recipient, pin);
        try (var lease = authorizeOutbound(proof)) {
            byte[] key = key(lease);
            try {
                Instant deadline = lease.permit().expiresAt();
                String timestamp = Long.toString(clock.instant().getEpochSecond());
                String publicKey = delivery.channel().publicKey();
                String signature = protocol.sign(key, "delivery", "POST", publicKey, timestamp, body);
                var response = transport.post(timestamp, signature, deadline);
                try {
                    if (clock.instant().isBefore(deadline)) {
                        return receipts.interpret(key, publicKey, delivery.deliveryKey(), response);
                    }
                } catch (RuntimeException unusable) {
                    // The network call completed, so a local receipt failure cannot establish nonacceptance.
                }
                return new ImDeliveryPort.Result(ImDeliveryPort.Outcome.UNKNOWN, null, "IM_HTTP_ACCEPTANCE_UNKNOWN");
            } finally {
                Arrays.fill(key, (byte) 0);
            }
        } catch (KnownUnsentRotation retry) {
            return new ImDeliveryPort.Result(ImDeliveryPort.Outcome.RETRYABLE, null, "IM_DELIVERY_MATERIAL_ROTATED");
        }
    }

    private CredentialMaterialLease authorizeOutbound(ImChannelCredentialAuthority.Outbound proof) {
        var delivery = proof.delivery();
        var channel = delivery.channel();
        var binding = binding(channel, OUTBOUND).orElseThrow(ImChannelCredentialAuthority::denied);
        var context = useContext(proof, null, OUTBOUND, delivery.claim().until(), binding);
        try {
            var lease = access.openMaterial(context, binding.id(), (root, current) -> {
                if (!proof.pin().matches(channel, current, root)) {
                    throw new CredentialException(ErrorType.CONFLICT, "IM_DELIVERY_MATERIAL_PIN_STALE");
                }
                requireSigningMaterial(root);
            });
            try {
                lease.permit().consume();
                return lease;
            } catch (RuntimeException | Error failure) {
                lease.close();
                throw failure;
            }
        } catch (CredentialException rejected) {
            if (switch (rejected.errorCode()) {
                case "IM_DELIVERY_MATERIAL_PIN_STALE", "CREDENTIAL_PERMIT_STALE", "CREDENTIAL_PERMIT_EXPIRED" -> true;
                default -> false;
            } && newerMaterialForKnownUnsent(proof)) throw new KnownUnsentRotation();
            throw rejected;
        }
    }

    private boolean newerMaterialForKnownUnsent(ImChannelCredentialAuthority.Outbound proof) {
        try {
            return transactions.required(() -> {
                var channel = authority.lockKnownUnsent(proof);
                var snapshot = binding(channel, OUTBOUND).orElseThrow(ImChannelCredentialAuthority::denied);
                if (!proof.pin().matchesBinding(channel, snapshot)) return false;
                var scope = scope(channel);
                var root = records.findForUpdate(scope, snapshot.credentialId()).orElseThrow(ImChannelCredentialAuthority::denied);
                var live = bindings.findForUpdate(scope, snapshot.id()).orElseThrow(ImChannelCredentialAuthority::denied);
                if (!snapshot.equals(live) || !active(root, live) || root.currentVersion() <= proof.pin().materialVersion()) return false;
                requireSigningMaterial(root);
                return records.secret(scope, root.id(), root.currentVersion()).isPresent()
                        && clock.instant().isBefore(proof.delivery().claim().until());
            });
        } catch (ApplicationException rejected) {
            if (ImChannelCredentialAuthority.isDenied(rejected) || rejected.errorType() == ErrorType.BAD_REQUEST) return false;
            throw rejected;
        }
    }

    private void requireSigningMaterial(CredentialRecord root) {
        var version = records.version(root.scope(), root.id(), root.currentVersion()).orElseThrow(ImChannelCredentialAuthority::denied);
        authority.validateSigningMaterial(OUTBOUND, SCHEME, version.materialFacts());
    }

    private static final class KnownUnsentRotation extends RuntimeException { }

    private CredentialUseContext useContext(ImChannelCredentialAuthority.Proof proof, SecurityContext requester,
            String purpose, Instant deadline, CredentialBinding binding) {
        var channel = proof.channel();
        var owner = scope(channel);
        return new CredentialUseContext(owner, owner, consumer(channel), purpose, policy(channel, purpose),
                deadline, authority.execution(proof, requester), binding.bindingGeneration());
    }

    private static byte[] key(CredentialMaterialLease lease) {
        if (!(lease.material() instanceof CredentialMaterial.SigningKey signing) || !SCHEME.acceptsSigningAlgorithm(signing.algorithm())) {
            throw denied();
        }
        byte[] key = Base64.getDecoder().decode(signing.key());
        if (!ImChannelCredentialPolicy.keyLengthAllowed(key.length)) {
            Arrays.fill(key, (byte) 0);
            throw denied();
        }
        return key;
    }

    private Optional<CredentialBinding> binding(ImChannel channel, String purpose) {
        return slots.find(channel, purpose).map(id -> bindings.find(scope(channel), id)
                .filter(binding -> owns(channel, purpose, binding)).orElseThrow(ImChannelCredentialAuthority::denied));
    }

    private boolean active(CredentialBinding binding) {
        return records.find(binding.scope(), binding.credentialId()).filter(record -> active(record, binding)).isPresent();
    }

    private boolean active(CredentialRecord root, CredentialBinding binding) {
        return binding.status() == CredentialBinding.Status.ACTIVE && root.status() == CredentialStatus.ACTIVE
                && root.policyGeneration() == binding.policyGeneration()
                && (root.expiresAt() == null || clock.instant().isBefore(root.expiresAt()));
    }
}
