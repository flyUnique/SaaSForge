package io.saasforge.credential.core.service;

import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialPurpose;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialSecret;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialUseActor;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.model.CredentialUseLog;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialCipherPort;
import io.saasforge.credential.port.CredentialMaterialCodec;
import io.saasforge.credential.port.CredentialMaterialConsumer;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.port.CredentialUseConstraint;
import io.saasforge.credential.port.ScopedCredentialConsumerPort.AppAdmission;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;

import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

public final class CredentialAccessService {
    private record Admission(CredentialRecord root, CredentialBinding binding, CredentialSecret secret,
            Instant deadline, CredentialException denied) { }
    private final CredentialRepository records;
    private final CredentialBindingRepository bindings;
    private final RegisteredCredentialConsumers consumers;
    private final CredentialCipherPort cipher;
    private final CredentialMaterialCodec codec;
    private final CredentialUnitOfWork transactions;
    private final Supplier<Long> ids;
    private final Clock clock;

    public CredentialAccessService(CredentialRepository records, CredentialBindingRepository bindings,
            RegisteredCredentialConsumers consumers, CredentialCipherPort cipher, CredentialMaterialCodec codec,
            CredentialUnitOfWork transactions, Supplier<Long> ids, Clock clock) {
        this.records = Objects.requireNonNull(records);
        this.bindings = Objects.requireNonNull(bindings);
        this.consumers = Objects.requireNonNull(consumers);
        this.cipher = Objects.requireNonNull(cipher);
        this.codec = Objects.requireNonNull(codec);
        this.transactions = Objects.requireNonNull(transactions);
        this.ids = Objects.requireNonNull(ids);
        this.clock = Objects.requireNonNull(clock);
    }

    public record MaterialRequest(CredentialUseContext context, Long bindingId, CredentialUseConstraint constraint) {
        public MaterialRequest(CredentialUseContext context, Long bindingId) { this(context, bindingId, (root, binding) -> { }); }
        public MaterialRequest { Objects.requireNonNull(context); io.saasforge.credential.core.model.CredentialValues.id(bindingId); Objects.requireNonNull(constraint); }
        @Override public String toString() { return "CredentialMaterialRequest[REDACTED]"; }
    }
    private record LockedBundle(Map<Long, Admission> entries, Instant deadline) { }
    private record BundleAdmission(Map<Long, Admission> entries, Instant deadline, CredentialException denied) { }
    private record BundleDispatch(Instant deadline, CredentialException denied) { }

    public CredentialMaterialBundle openMaterials(List<MaterialRequest> supplied) {
        if (supplied == null || supplied.isEmpty() || supplied.size() > 16) throw bundleInvalid();
        var requests = List.copyOf(supplied);
        var first = requests.getFirst().context();
        if (first.scoped()) transactions.requireNoTransaction();
        var identifiers = new HashSet<Long>();
        for (var request : requests) {
            var context = request.context();
            if (context.scoped() != first.scoped() || !identifiers.add(request.bindingId())
                    || !context.scope().equals(first.scope()) || !sameBundleAuthority(first, context)) {
                throw bundleInvalid();
            }
            actor(context);
        }
        var snapshots = new LinkedHashMap<Long,CredentialBinding>();
        for (var request : requests) {
            var snapshot = bindings.find(first.scope(), request.bindingId()).orElseThrow(CredentialAccessService::notFound);
            if (snapshot.scoped() != first.scoped()) throw bundleInvalid();
            snapshots.put(request.bindingId(), snapshot);
        }
        Instant maximum = clock.instant().plusSeconds(60);
        Instant expiry = requests.stream().map(request -> request.context().deadline()).min(Instant::compareTo).orElseThrow();
        if (maximum.isBefore(expiry)) expiry = maximum;
        final Instant requestedDeadline = expiry;
        Long permitId = ids.get();
        var admission = transactions.required(() -> {
            var locked = lockBundle(requests, snapshots, requestedDeadline);
            Instant ownerDeadline = locked.deadline();
            try {
                for (var request : requests) {
                    var entry = locked.entries().get(request.bindingId());
                    validate(request.context(), entry.root(), entry.binding(), ownerDeadline);
                    request.constraint().check(entry.root(), entry.binding());
                }
                for (var entry : locked.entries().values()) {
                    CredentialUsePermit.requireUnexpired(materialDeadline(entry.root(), ownerDeadline), clock);
                }
            } catch (CredentialException denied) {
                for (var request : requests) {
                    var entry = locked.entries().get(request.bindingId());
                    append(request.context(), entry.root(), entry.binding(), permitId, actor(request.context()), "DENIED");
                }
                return new BundleAdmission(locked.entries(), ownerDeadline, denied);
            }
            var selected = new LinkedHashMap<Long,Admission>();
            for (var request : requests) {
                var entry = locked.entries().get(request.bindingId());
                var secret = records.secret(first.scope(), entry.root().id(), entry.root().currentVersion())
                        .orElseThrow(() -> new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_SECRET_UNAVAILABLE"));
                selected.put(request.bindingId(), new Admission(entry.root(), entry.binding(), secret, ownerDeadline, null));
                append(request.context(), entry.root(), entry.binding(), permitId, actor(request.context()), "ADMITTED");
            }
            return new BundleAdmission(Map.copyOf(selected), ownerDeadline, null);
        });
        if (admission.denied() != null) throw admission.denied();
        Instant deadline = admission.entries().values().stream().map(entry -> entry.root().expiresAt())
                .filter(Objects::nonNull).reduce(admission.deadline(), CredentialAccessService::earlier);
        var permit = CredentialUsePermit.capped(permitId, deadline, clock, () -> dispatchBundle(requests, admission, permitId, deadline));
        var decrypted = new LinkedHashMap<Long,CredentialMaterialBundle.Entry>();
        try {
            for (var request : requests) {
                CredentialUsePermit.requireUnexpired(deadline, clock);
                var entry = admission.entries().get(request.bindingId());
                byte[] bytes = cipher.decrypt(first.scope(), entry.root().id(), entry.root().currentVersion(), entry.root().kind().name(), CredentialPurpose.LONG_TERM, entry.secret().envelope());
                try {
                    var material = decodeMaterial(entry, bytes);
                    decrypted.put(request.bindingId(), new CredentialMaterialBundle.Entry(entry.root(), entry.binding(), material));
                }
                finally { Arrays.fill(bytes, (byte) 0); }
            }
            CredentialUsePermit.requireUnexpired(deadline, clock);
            return new CredentialMaterialBundle(decrypted, permit);
        } catch (RuntimeException | Error rejected) { permit.close(); throw rejected; }
        finally { decrypted.clear(); }
    }

    private static boolean sameBundleAuthority(CredentialUseContext first, CredentialUseContext context) {
        if (first.scoped()) {
            return first.consumerScope().equals(context.consumerScope()) && first.consumer().equals(context.consumer())
                    && first.execution().equals(context.execution());
        }
        return context.securityContext().actor().equals(first.securityContext().actor())
                && context.securityContext().authMethod() == first.securityContext().authMethod()
                && Objects.equals(context.securityContext().sessionId(), first.securityContext().sessionId())
                && context.executionReference().equals(first.executionReference());
    }

    private LockedBundle lockBundle(List<MaterialRequest> requests, Map<Long,CredentialBinding> snapshots,
            Instant deadline) {
        var first = requests.getFirst().context();
        if (first.scoped()) {
            for (var request : requests) {
                deadline = lockScopedConsumer(request.context(), snapshots.get(request.bindingId()), deadline);
            }
        }
        var scope = first.scope();
        var roots = new LinkedHashMap<Long,CredentialRecord>();
        snapshots.values().stream().map(CredentialBinding::credentialId).distinct().sorted().forEach(id -> roots.put(id,
                records.findForUpdate(scope, id).orElseThrow(() -> new CredentialException(ErrorType.NOT_FOUND, "CREDENTIAL_NOT_FOUND"))));
        var locked = new LinkedHashMap<Long,Admission>();
        snapshots.keySet().stream().sorted().forEach(id -> {
            var binding = bindings.findForUpdate(scope, id).orElseThrow(CredentialAccessService::notFound);
            var snapshot = snapshots.get(id);
            if (binding.scoped() != first.scoped() || !binding.credentialId().equals(snapshot.credentialId())) throw bundleInvalid();
            if (first.scoped() && !binding.equals(snapshot)) {
                throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_PERMIT_STALE");
            }
            locked.put(id, new Admission(roots.get(binding.credentialId()), binding, null, null, null));
        });
        return new LockedBundle(Map.copyOf(locked), deadline);
    }

    private Instant dispatchBundle(List<MaterialRequest> requests, BundleAdmission admitted, Long permitId, Instant deadline) {
        var snapshots = new LinkedHashMap<Long,CredentialBinding>();
        admitted.entries().forEach((id, entry) -> snapshots.put(id, entry.binding()));
        if (requests.getFirst().context().scoped()) transactions.requireNoTransaction();
        BundleDispatch dispatch;
        try {
            dispatch = transactions.required(() -> {
                var locked = lockBundle(requests, snapshots, deadline);
                Instant ownerDeadline = locked.deadline();
                try {
                    for (var request : requests) {
                        var live = locked.entries().get(request.bindingId());
                        verifyDispatch(request.context(), admitted.entries().get(request.bindingId()), live.root(),
                                live.binding(), ownerDeadline, request.constraint());
                    }
                } catch (CredentialException rejected) {
                    appendBundleDenial(requests, admitted, permitId);
                    return new BundleDispatch(ownerDeadline, rejected);
                }
                for (var request : requests) {
                    var entry = locked.entries().get(request.bindingId());
                    confirmAppDispatch(request.context(), entry.binding());
                    append(request.context(), entry.root(), entry.binding(), permitId, actor(request.context()), "DISPATCH_ADMITTED");
                }
                CredentialUsePermit.requireUnexpired(ownerDeadline, clock);
                return new BundleDispatch(ownerDeadline, null);
            });
        } catch (ApplicationException rejected) {
            if (requests.getFirst().context().scoped() && authorityDenial(rejected)) {
                transactions.required(() -> {
                    appendBundleDenial(requests, admitted, permitId);
                    return null;
                });
            }
            throw rejected;
        }
        if (dispatch.denied() != null) throw dispatch.denied();
        return dispatch.deadline();
    }

    private void appendBundleDenial(List<MaterialRequest> requests, BundleAdmission admitted, Long permitId) {
        for (var request : requests) {
            var prior = admitted.entries().get(request.bindingId());
            append(request.context(), prior.root(), prior.binding(), permitId, actor(request.context()), "DENIED");
        }
    }

    private static boolean authorityDenial(ApplicationException rejected) {
        return switch (rejected.errorType()) {
            case UNAUTHORIZED, FORBIDDEN, NOT_FOUND, CONFLICT -> true;
            case BAD_REQUEST -> rejected instanceof CredentialException;
            case BUSINESS, INTERNAL -> false;
        };
    }

    private static CredentialException bundleInvalid() { return new CredentialException(ErrorType.BAD_REQUEST, "CREDENTIAL_BUNDLE_INVALID"); }

    public <T> T withMaterial(CredentialUseContext context, Long bindingId, CredentialMaterialConsumer<T> consumer) {
        Objects.requireNonNull(consumer);
        try (var lease = openMaterial(context, bindingId)) {
            return consumer.use(lease.material(), lease.permit());
        }
    }

    public CredentialMaterialLease openMaterial(CredentialUseContext context, Long bindingId) {
        return openMaterial(context, bindingId, (record, binding) -> { });
    }

    public CredentialMaterialLease openMaterial(CredentialUseContext context, Long bindingId, CredentialUseConstraint constraint) {
        Objects.requireNonNull(constraint);
        if (context.scoped()) transactions.requireNoTransaction();
        var actor = actor(context);
        var snapshot = bindings.find(context.scope(), bindingId).orElseThrow(CredentialAccessService::notFound);
        Long permitId = ids.get();
        Instant requestedDeadline = earlier(context.deadline(), clock.instant().plusSeconds(60));
        var admission = transactions.required(() -> {
            Instant ownerDeadline = lockScopedConsumer(context, snapshot, requestedDeadline);
            var root = root(context, snapshot);
            var binding = current(context, snapshot);
            try {
                validate(context, root, binding, ownerDeadline);
                constraint.check(root, binding);
                CredentialUsePermit.requireUnexpired(materialDeadline(root, ownerDeadline), clock);
            } catch (CredentialException denied) {
                append(context, root, binding, permitId, actor, "DENIED");
                return new Admission(root, binding, null, ownerDeadline, denied);
            }
            var secret = records.secret(context.scope(), root.id(), root.currentVersion())
                    .orElseThrow(() -> new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_SECRET_UNAVAILABLE"));
            append(context, root, binding, permitId, actor, "ADMITTED");
            return new Admission(root, binding, secret, ownerDeadline, null);
        });
        if (admission.denied() != null) throw admission.denied();
        Instant expiry = materialDeadline(admission.root(), admission.deadline());
        var permit = CredentialUsePermit.capped(permitId, expiry, clock,
                () -> admitDispatch(context, admission, permitId, actor, expiry, constraint));
        try {
            CredentialUsePermit.requireUnexpired(expiry, clock);
            byte[] plaintext = cipher.decrypt(context.scope(), admission.root().id(), admission.root().currentVersion(),
                    admission.root().kind().name(), CredentialPurpose.LONG_TERM, admission.secret().envelope());
            try {
                var material = decodeMaterial(admission, plaintext);
                CredentialUsePermit.requireUnexpired(expiry, clock);
                return new CredentialMaterialLease(admission.root(), admission.binding(), material, permit);
            } finally {
                Arrays.fill(plaintext, (byte) 0);
            }
        } catch (RuntimeException | Error failure) {
            permit.close();
            throw failure;
        }
    }

    private Instant admitDispatch(CredentialUseContext context, Admission admission, Long permitId,
            CredentialUseActor actor, Instant expiry, CredentialUseConstraint constraint) {
        if (context.scoped()) {
            return admitScopedDispatch(context, admission, permitId, actor, expiry, constraint);
        }
        // Preserve the tenant callers' existing transaction and denial behavior.
        var denied = transactions.required(() -> {
            var root = root(context, admission.binding());
            var binding = current(context, admission.binding());
            try {
                verifyDispatch(context, admission, root, binding, expiry, constraint);
            } catch (CredentialException rejected) {
                append(context, admission.root(), admission.binding(), permitId, actor, "DENIED");
                return rejected;
            }
            append(context, root, binding, permitId, actor, "DISPATCH_ADMITTED");
            CredentialUsePermit.requireUnexpired(expiry, clock);
            return null;
        });
        if (denied != null) throw denied;
        return expiry;
    }

    private Instant admitScopedDispatch(CredentialUseContext context, Admission admission, Long permitId,
            CredentialUseActor actor, Instant expiry, CredentialUseConstraint constraint) {
        transactions.requireNoTransaction();
        try {
            return transactions.required(() -> {
                Instant ownerDeadline = lockScopedConsumer(context, admission.binding(), expiry);
                var root = root(context, admission.binding());
                var binding = current(context, admission.binding());
                verifyDispatch(context, admission, root, binding, ownerDeadline, constraint);
                confirmAppDispatch(context, binding);
                append(context, root, binding, permitId, actor, "DISPATCH_ADMITTED");
                CredentialUsePermit.requireUnexpired(ownerDeadline, clock);
                return ownerDeadline;
            });
        } catch (ApplicationException rejected) {
            if (!authorityDenial(rejected)) throw rejected;
            // The owning verifier can mark the dispatch transaction rollback-only.
            // Record the refusal afterward using the proof and coordinates committed at admission.
            transactions.required(() -> {
                append(context, admission.root(), admission.binding(), permitId, actor, "DENIED");
                return null;
            });
            throw rejected;
        }
    }

    private void confirmAppDispatch(CredentialUseContext context, CredentialBinding binding) {
        if (context.scoped() && context.execution() instanceof CredentialExecution.App app) {
            consumers.requireScoped(binding.consumer().type()).confirmAppDispatch(context, binding, app);
        }
    }

    private void verifyDispatch(CredentialUseContext context, Admission admission, CredentialRecord root,
            CredentialBinding binding, Instant expiry, CredentialUseConstraint constraint) {
        validate(context, root, binding, expiry);
        if (root.currentVersion() != admission.root().currentVersion()
                || root.versionNo() != admission.root().versionNo()
                || root.policyGeneration() != admission.root().policyGeneration()
                || binding.bindingGeneration() != admission.binding().bindingGeneration()
                || binding.versionNo() != admission.binding().versionNo()) {
            throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_PERMIT_STALE");
        }
        constraint.check(root, binding);
        CredentialUsePermit.requireUnexpired(expiry, clock);
    }

    private CredentialRecord root(CredentialUseContext context, CredentialBinding binding) {
        return records.findForUpdate(context.scope(), binding.credentialId())
                .orElseThrow(() -> new CredentialException(ErrorType.NOT_FOUND, "CREDENTIAL_NOT_FOUND"));
    }

    private CredentialBinding current(CredentialUseContext context, CredentialBinding binding) {
        var locked = bindings.findForUpdate(context.scope(), binding.id()).orElseThrow(CredentialAccessService::notFound);
        if (context.scoped() && !locked.equals(binding)) {
            throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_PERMIT_STALE");
        }
        return locked;
    }

    private Instant lockScopedConsumer(CredentialUseContext context, CredentialBinding snapshot, Instant deadline) {
        if (context.scoped() != snapshot.scoped()) throw mismatch();
        if (!context.scoped()) return deadline;
        CredentialUsePermit.requireUnexpired(deadline, clock);
        if (snapshot.status() != CredentialBinding.Status.ACTIVE) {
            throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_BINDING_INACTIVE");
        }
        requireBindingIdentity(context, snapshot);
        CredentialSecurity.requireCompatibleOwners(snapshot.scope(), snapshot.consumerScope());
        CredentialSecurity.requireExecutionOwner(context.execution(), snapshot.consumerScope());
        var consumer = consumers.requireScoped(snapshot.consumer().type());
        var verified = switch (context.execution()) {
            case CredentialExecution.App app -> consumer.lockForAppAdmission(context, snapshot, app);
            case CredentialExecution.Platform platform -> new AppAdmission(
                    consumer.lockForPlatformUse(context, snapshot, platform), deadline);
        };
        if (!snapshot.consumerPolicy().equals(verified.policy())) {
            throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_CONSUMER_POLICY_MISMATCH");
        }
        return earlier(deadline, verified.deadline());
    }

    private static void requireBindingIdentity(CredentialUseContext context, CredentialBinding binding) {
        if (!binding.scope().equals(context.scope()) || !binding.consumerScope().equals(context.consumerScope())
                || !binding.consumer().equals(context.consumer()) || !binding.purpose().equals(context.purpose())
                || !binding.target().equals(context.credentialTarget())
                || !Objects.equals(binding.consumerPolicy(), context.consumerPolicy())
                || context.scoped() && binding.bindingGeneration() != context.bindingGeneration()) {
            throw mismatch();
        }
    }

    private CredentialMaterial decodeMaterial(Admission admission, byte[] plaintext) {
        var root = admission.root();
        var material = codec.decode(root.kind(), plaintext);
        if (material.kind() != root.kind()) throw mismatch();
        if (material instanceof CredentialMaterial.CloudAccessKey cloud) {
            if (root.cloudVendor() != cloud.vendor() || cloud.expiresAt() != null
                    && (root.expiresAt() == null || root.expiresAt().isAfter(cloud.expiresAt()))) {
                throw mismatch();
            }
        }
        return material;
    }

    private static Instant materialDeadline(CredentialRecord root, Instant deadline) {
        return root.expiresAt() == null ? deadline : earlier(root.expiresAt(), deadline);
    }

    private static Instant earlier(Instant first, Instant second) {
        return first.isBefore(second) ? first : second;
    }

    private void validate(CredentialUseContext context, CredentialRecord root, CredentialBinding binding, Instant expiry) {
        actor(context);
        CredentialUsePermit.requireUnexpired(expiry, clock);
        if (root.status() != CredentialStatus.ACTIVE || root.expiresAt() != null && !root.expiresAt().isAfter(clock.instant())) {
            throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_INACTIVE");
        }
        if (binding.status() != CredentialBinding.Status.ACTIVE) {
            throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_BINDING_INACTIVE");
        }
        requireBindingIdentity(context, binding);
        if (!root.scope().equals(context.scope()) || !binding.credentialId().equals(root.id())
                || binding.policyGeneration() != root.policyGeneration() || binding.scheme().kind() != root.kind()
                || !binding.scheme().acceptsCloudVendor(root.cloudVendor())
                || binding.fixedMaterialVersion() != null && binding.fixedMaterialVersion() != root.currentVersion()) {
            throw mismatch();
        }
        if (!context.scoped()) consumers.require(binding.consumer().type()).authorizeUse(context, binding);
        // The owning adapter's lookup/lock wait consumes the same original budget.
        CredentialUsePermit.requireUnexpired(expiry, clock);
    }

    private CredentialUseActor actor(CredentialUseContext context) {
        if (context.execution() instanceof CredentialExecution.Platform platform) {
            return CredentialUseActor.system(platform.reference());
        }
        var security = context.securityContext();
        if (security.actor().actorType() == PrincipalType.CUSTOMER) {
            if (!context.scoped() || security.authMethod() != AuthenticationMethod.BEARER || security.sessionId() == null
                    || !(context.execution() instanceof CredentialExecution.App app) || app.proof() == null
                    || !consumers.requireScoped(context.consumer().type()).supportsCustomerSessionUse()) {
                throw new CredentialException(ErrorType.FORBIDDEN, "CREDENTIAL_CUSTOMER_USE_FORBIDDEN");
            }
            return new CredentialUseActor(PrincipalType.CUSTOMER, security.actor().actorId(), context.executionReference());
        }
        if (security.authMethod() == AuthenticationMethod.SYSTEM_EXECUTION) {
            if (!context.executionReference().equals(security.executionReference())) {
                throw new CredentialException(ErrorType.FORBIDDEN, "CREDENTIAL_EXECUTION_REFERENCE_MISMATCH");
            }
            return CredentialUseActor.system(security.executionReference());
        }
        var user = context.scoped() ? CredentialSecurity.sessionActor(security)
                : CredentialSecurity.maintainer(security, context.scope(), "credential:material:use");
        return new CredentialUseActor(user.type(), user.id(), null);
    }

    private void append(CredentialUseContext context, CredentialRecord root, CredentialBinding binding, Long permitId,
            CredentialUseActor actor, String phase) {
        bindings.appendUseLog(new CredentialUseLog(ids.get(), context.scope(), root.id(), root.currentVersion(), binding.id(),
                binding.bindingGeneration(), permitId, binding.consumer(), phase,
                phase.equals("DENIED") ? "CREDENTIAL_USE_DENIED" : "CREDENTIAL_USE_ADMITTED", actor,
                context.executionReference(), clock.instant(), binding.consumerScope(), context.execution().scope(),
                context.execution().sourceAppId(), context.execution().tenantId()));
    }

    private static CredentialException mismatch() {
        return new CredentialException(ErrorType.FORBIDDEN, "CREDENTIAL_BINDING_MISMATCH");
    }

    private static CredentialException notFound() {
        return new CredentialException(ErrorType.NOT_FOUND, "CREDENTIAL_BINDING_NOT_FOUND");
    }
}
