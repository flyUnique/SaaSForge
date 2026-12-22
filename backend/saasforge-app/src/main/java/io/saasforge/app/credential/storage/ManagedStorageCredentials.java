package io.saasforge.app.credential.storage;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.core.service.CredentialMaterialLease;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.error.ErrorType;
import io.saasforge.file.adapter.storage.ManagedObjectStoragePort;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.application.StorageWriteLifecycle;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.port.LegacyUploadVerification;
import io.saasforge.file.port.StorageCredentialExecution;
import io.saasforge.file.port.StorageManagedCredentialPort;
import io.saasforge.file.port.StorageWriteRepository;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteCallbackOwner;
import io.saasforge.security.SecurityContext;
import io.saasforge.retention.port.RetentionPhysicalCleanupGuard;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionResourceScope;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.TaskScheduler;

import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

import static io.saasforge.app.credential.storage.StorageCredentialPolicy.OBJECTS;
import static io.saasforge.app.credential.storage.StorageCredentialPolicy.consumer;
import static io.saasforge.app.credential.storage.StorageCredentialPolicy.policy;
import static io.saasforge.app.credential.storage.StorageCredentialPolicy.scheme;
import static io.saasforge.app.credential.storage.StorageExecutionAuthority.denied;

/** Registered App authority and explicit native transport composition. */
public final class ManagedStorageCredentials implements StorageManagedCredentialPort, ScopedCredentialConsumerPort {
    private final StorageWriteRepository targets;
    private final StorageWriteLifecycle writes;
    private final CredentialBindingRepository bindings;
    private final CredentialRepository records;
    private final CurrentCredentialUser users;
    private final StorageExecutionAuthority authority;
    private final ObjectProvider<CredentialAccessService> access;
    private final ObjectProvider<CredentialBindingService> bindingService;
    private final JdbcPlatformStorageTargets registrations;
    private final Clock clock;
    private final RetentionPhysicalCleanupGuard physical;

    ManagedStorageCredentials(StorageWriteRepository targets, StorageWriteLifecycle writes, CredentialBindingRepository bindings,
            CredentialRepository records, CurrentCredentialUser users, StorageExecutionAuthority authority,
            ObjectProvider<CredentialAccessService> access, ObjectProvider<CredentialBindingService> bindingService,
            JdbcPlatformStorageTargets registrations, Clock clock, RetentionPhysicalCleanupGuard physical) {
        this.targets = targets; this.writes = writes; this.bindings = bindings; this.records = records; this.users = users;
        this.authority = authority; this.access = access; this.bindingService = bindingService; this.registrations = registrations; this.clock = clock; this.physical = physical;
    }

    private record Proof(StorageCredentialExecution actual, FileStorageOperation operation, Target target,
                         Long bindingId, java.util.concurrent.atomic.AtomicReference<java.time.Instant> grantExpiresAt) implements CredentialExecution.AppProof { }

    @Override public String consumerType() { return StorageCredentialPolicy.TYPE; }

    @Override public boolean supportsCustomerSessionUse() { return true; }

    @Override
    public Optional<io.saasforge.file.port.DirectFileStorageAuthority> directFileStorageAuthority() {
        return Optional.of(authority);
    }

    /** Explicit composition for a File owner with a separately provided target selector. */
    public ManagedObjectStoragePort createObjectStorage(TaskScheduler scheduler) {
        return new ManagedObjectStoragePort(targets, this, authority::resolve, clock, scheduler);
    }

    /** Owning backend action for a maintenance-registered revision; generic HTTP binding API stays closed. */
    public CredentialBinding bind(SecurityContext manager, Long revisionId, Long credentialId) {
        var current = maintainer(manager);
        var target = targets.globalTarget(revisionId);
        var root = records.find(CredentialScope.global(), credentialId).orElseThrow(StorageExecutionAuthority::denied);
        return bindingService.getObject().bindScoped(current, new BindCredentialCommand(CredentialScope.global(), credentialId,
                CredentialScope.global(), consumer(target), OBJECTS, policy(target), scheme(target), root.currentVersion()));
    }

    SecurityContext maintainer(SecurityContext original) {
        var current = users.requireSession(original);
        if (!"ADMIN".equals(current.tenantContext().tenantType()) || !current.isSuperAdmin()
                || !current.hasPermission("credential:platform-binding:write")
                || !current.hasPermission("credential:platform-material:use")) throw denied();
        return current;
    }

    @Override public CredentialConsumerPolicy lockForBinding(SecurityContext context, BindCredentialCommand command) {
        maintainer(context);
        var target = registrations.lockRevision(command.consumerPolicy().revision());
        if (!CredentialScope.global().equals(command.scope()) || !CredentialScope.global().equals(command.consumerScope())
                || !consumer(target).equals(command.consumer()) || !OBJECTS.equals(command.purpose())
                || scheme(target) != command.scheme() || command.fixedMaterialVersion() == null
                || bindingWasRegistered(target)) throw denied();
        return policy(target);
    }

    @Override public void lockForUnbinding(SecurityContext context, CredentialBinding binding) {
        maintainer(context);
        var selection = registrations.lockSelection();
        var target = registrations.lockRevision(binding.consumer().id());
        if (registrations.isStaged(binding.id()) || !matchesBinding(target, binding, policy(target))) throw denied();
        if (target.revisionId().equals(selection.revisionId()))
            throw new CredentialException(ErrorType.CONFLICT, "FILE_STORAGE_TARGET_IS_CURRENT");
        if (registrations.hasOpenInventory(target.revisionId()))
            throw new CredentialException(ErrorType.CONFLICT, "FILE_STORAGE_TARGET_HAS_ORIGINAL_INVENTORY");
    }

    void lockPredecessorCompletion(FileStorageOperation operation, LegacyUploadVerification verification) {
        var proof = operation.legacyRead();
        if (proof == null) throw denied();
        LegacyUploadAdmission observed = null;
        if (operation.action() == FileStorageOperation.Action.VERIFY_LEGACY_UPLOAD) {
            if (verification == null || !(verification.admission() instanceof LegacyUploadAdmission exact)
                    || exact.operation() != operation || !exact.nativeVersion().equals(verification.nativeVersion())) throw denied();
            observed = exact;
        } else if (verification != null || operation.action() != FileStorageOperation.Action.READ || proof.pin().completedVersion() == null) {
            throw denied();
        }
        var admitted = authority.verify(authority.resolve(operation), operation, true);
        if (!registrations.lockRevision(operation.targetRevisionId()).equals(operation.target())) throw denied();
        var pin = proof.pin();
        var global = CredentialScope.global();
        var root = records.findForUpdate(global, pin.credentialId()).orElseThrow(StorageExecutionAuthority::denied);
        var current = bindings.findForUpdate(global, pin.credentialBindingId()).orElseThrow(StorageExecutionAuthority::denied);
        var now = clock.instant();
        if (!admitted.deadline().isAfter(now) || !current.equals(binding(operation.target(), operation))
                || root.status() != CredentialStatus.ACTIVE || root.expiresAt() != null && !root.expiresAt().isAfter(now)
                || root.currentVersion() != pin.materialVersion() || root.policyGeneration() != current.policyGeneration()
                || current.scheme().kind() != root.kind() || !current.scheme().acceptsCloudVendor(root.cloudVendor())
                || observed != null && (observed.credentialVersion() != root.versionNo()
                        || observed.bindingVersion() != current.versionNo())) throw denied();
    }

    private record LegacyUploadAdmission(FileStorageOperation operation, String nativeVersion, long credentialVersion,
            long bindingVersion) implements LegacyUploadVerification.Admission { }

    @FunctionalInterface
    private interface AdmittedAwsUse<T> {
        T use(String key, char[] secret, char[] token, Validity validity, CredentialMaterialLease material);
    }

    @Override public void requireBoundedUploadPublication(StorageCredentialExecution execution, FileStorageOperation operation,
            CredentialRevision verifiedWith) {
        if (!(operation.systemProof() instanceof FileParseRemoteCallbackOwner.Publication) || verifiedWith == null) throw denied();
        var admission = authority.verify(execution, operation, true);
        var target = registrations.lockRevision(operation.targetRevisionId());
        if (!target.equals(operation.target())) throw denied();
        var binding = activeBinding(target).orElseThrow(StorageExecutionAuthority::denied);
        var root = records.findForUpdate(binding.scope(), binding.credentialId()).orElseThrow(StorageExecutionAuthority::denied);
        var lockedBinding = bindings.findForUpdate(binding.scope(), binding.id()).orElseThrow(StorageExecutionAuthority::denied);
        var now = clock.instant();
        if (root.status() != CredentialStatus.ACTIVE || !lockedBinding.equals(binding)
                || root.currentVersion() != binding.fixedMaterialVersion()
                || !verifiedWith.equals(revision(root, lockedBinding, verifiedWith.materialExpiry()))
                || !admission.grantExpiresAt().isAfter(now)
                || root.expiresAt() != null && !root.expiresAt().isAfter(now)
                || verifiedWith.materialExpiry() != null && !verifiedWith.materialExpiry().isAfter(now)) throw denied();
    }

    @Override public Lease authorize(StorageCredentialExecution execution, FileStorageOperation operation, Target transportTarget) {
        Objects.requireNonNull(execution); Objects.requireNonNull(operation); Objects.requireNonNull(transportTarget);
        if (operation.systemProof() instanceof FileParseRemoteCallbackOwner.Publication) throw denied();
        var target = targets.globalTarget(operation.targetRevisionId());
        if (!target.equals(operation.target()) || !target.equals(transportTarget)) throw denied();
        var admission = authority.verify(execution, operation, false);
        var binding = binding(target, operation);
        var proof = new Proof(execution, operation, target, binding.id(), new java.util.concurrent.atomic.AtomicReference<>(admission.grantExpiresAt()));
        var use = new CredentialUseContext(binding.scope(), binding.consumerScope(), binding.consumer(), OBJECTS,
                operationPolicy(target, operation), admission.deadline(), new CredentialExecution.App(admission.context(), admission.reference(), proof),
                binding.bindingGeneration());
        var generation = new Generation(binding.id(), binding.bindingGeneration(), binding.fixedMaterialVersion(), binding.policyGeneration());
        return new Lease() {
            @Override public Generation generation() { return generation; }
            @Override public <T> T withAws(AwsUse<T> callback) {
                return withAdmittedAws((key, secret, token, validity, material) -> callback.use(key, secret, token, validity));
            }

            @Override public LegacyUploadVerification verifyLegacyMinioUpload(AwsUse<String> verifier) {
                if (operation.action() != FileStorageOperation.Action.VERIFY_LEGACY_UPLOAD || operation.legacyRead() == null) throw denied();
                return withAdmittedAws((key, secret, token, validity, material) -> {
                    // Permit consumption already matched these lease snapshots under the vault locks.
                    long credentialVersion = material.credential().versionNo();
                    long bindingVersion = material.binding().versionNo();
                    String version = verifier.use(key, secret, token, validity);
                    return new LegacyUploadVerification(version,
                            new LegacyUploadAdmission(operation, version, credentialVersion, bindingVersion));
                });
            }

            private <T> T withAdmittedAws(AdmittedAwsUse<T> callback) {
                if (!"MINIO".equals(target.provider())) throw denied();
                return guarded(operation, () -> {
                    try (var material = access.getObject().openMaterial(use, binding.id())) {
                        if (!(material.material() instanceof CredentialMaterial.AwsAccessKey key)) throw denied();
                        char[] secret = key.secretAccessKey().toCharArray();
                        char[] token = key.sessionToken() == null ? null : key.sessionToken().toCharArray();
                        try {
                            material.permit().consume();
                            operation.markCommittedWriteAdmission();
                            requireActiveInheritedLocks(operation);
                            return callback.use(key.accessKeyId(), secret, token,
                                    validity(material, key.expiresAt(), proof.grantExpiresAt().get()), material);
                        } finally { erase(secret, token); }
                    }
                });
            }
            @Override public <T> T withTencent(TencentUse<T> callback) {
                if (!"COS".equals(target.provider())) throw denied();
                return guarded(operation, () -> {
                    try (var material = access.getObject().openMaterial(use, binding.id())) {
                        if (!(material.material() instanceof CredentialMaterial.CloudAccessKey key)
                                || key.vendor() != CredentialMaterial.CloudVendor.TENCENT) throw denied();
                        char[] secret = key.secretAccessKey().toCharArray();
                        char[] token = key.sessionToken() == null ? null : key.sessionToken().toCharArray();
                        try {
                            material.permit().consume();
                            operation.markCommittedWriteAdmission();
                            requireActiveInheritedLocks(operation);
                            return callback.use(key.accessKeyId(), secret, token,
                                    validity(material, key.expiresAt(), proof.grantExpiresAt().get()));
                        } finally { erase(secret, token); }
                    }
                });
            }

        };
    }

    @Override public CredentialConsumerPolicy lockForAppUse(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.App execution) { return lockForAppAdmission(context, binding, execution).policy(); }

    @Override public AppAdmission lockForAppAdmission(CredentialUseContext context, CredentialBinding selected,
            CredentialExecution.App execution) {
        try {
            var proof = proof(execution, selected);
            var admission = authority.verify(proof.actual(), proof.operation(), true);
            proof.grantExpiresAt().accumulateAndGet(admission.grantExpiresAt(), StorageExecutionAuthority::earlier);
            if (!admission.reference().equals(execution.reference())
                    || !admission.context().actor().equals(execution.securityContext().actor())
                    || !Objects.equals(admission.context().sessionId(), execution.securityContext().sessionId())
                    || !admission.context().tenantId().equals(execution.tenantId())
                    || !admission.context().appId().equals(execution.sourceAppId())) throw denied();
            if (!registrations.lockRevision(proof.target().revisionId()).equals(proof.target())
                    || !binding(proof.target(), proof.operation()).equals(selected)) throw denied();
            var deadline = admission.deadline();
            var operation = proof.operation();
            if (operation.action() == FileStorageOperation.Action.WRITE || operation.action() == FileStorageOperation.Action.SIGN_UPLOAD) {
                var ownerDeadline = operation.signingPermit() == null ? writes.find(operation.identity()).dispatchDeadline()
                        : operation.signingPermit().deadline();
                deadline = StorageExecutionAuthority.earlier(deadline, ownerDeadline);
            }
            if (operation.action() == FileStorageOperation.Action.VERIFY_UPLOAD_VERSION
                    && operation.boundedUploadVerification() == null)
                deadline = StorageExecutionAuthority.earlier(deadline, operation.identity().presignExpiresAt());
            return new AppAdmission(operationPolicy(proof.target(), operation), deadline);
        } catch (IllegalStateException | IllegalArgumentException invalidOwner) { throw denied(); }
    }

    @Override public void confirmAppDispatch(CredentialUseContext context, CredentialBinding binding, CredentialExecution.App execution) {
        try { authority.confirm(proof(execution, binding).operation()); }
        catch (IllegalStateException | IllegalArgumentException invalidOwner) { throw denied(); }
    }

    private Proof proof(CredentialExecution.App execution, CredentialBinding binding) {
        if (!(execution.proof() instanceof Proof proof) || !proof.bindingId().equals(binding.id())
                || !binding.consumer().equals(consumer(proof.target())) || !OBJECTS.equals(binding.purpose())) throw denied();
        return proof;
    }
    private CredentialBinding binding(Target target, FileStorageOperation operation) {
        var legacy = operation.legacyRead();
        if (legacy == null) return activeBinding(target).orElseThrow(StorageExecutionAuthority::denied);
        var pin = legacy.pin();
        return bindings.find(CredentialScope.global(), pin.credentialBindingId())
                .filter(value -> value.status() == CredentialBinding.Status.ACTIVE && value.credentialId().equals(pin.credentialId())
                        && value.bindingGeneration() == pin.bindingGeneration()
                        && Objects.equals(value.fixedMaterialVersion(), pin.materialVersion())
                        && matchesBinding(target, value, operationPolicy(target, operation)))
                .orElseThrow(StorageExecutionAuthority::denied);
    }

    private static CredentialConsumerPolicy operationPolicy(Target target, FileStorageOperation operation) {
        return operation.legacyRead() == null ? policy(target) : StorageCredentialPolicy.legacyPolicy(target);
    }

    Optional<CredentialBinding> activeBinding(Target target) {
        return bindings.findActiveConsumer(CredentialScope.global(), consumer(target), OBJECTS)
                .filter(binding -> !registrations.isStaged(binding.id()) && matchesBinding(target, binding, policy(target)));
    }

    boolean bindingWasRegistered(Target target) {
        return bindings.lastGeneration(CredentialScope.global(), consumer(target), OBJECTS, policy(target).target()) != 0;
    }

    private static boolean matchesBinding(Target target, CredentialBinding binding, CredentialConsumerPolicy expectedPolicy) {
        return CredentialScope.global().equals(binding.scope()) && CredentialScope.global().equals(binding.consumerScope())
                && consumer(target).equals(binding.consumer()) && OBJECTS.equals(binding.purpose()) && binding.scheme() == scheme(target)
                && binding.fixedMaterialVersion() != null && expectedPolicy.equals(binding.consumerPolicy());
    }

    private <T> T guarded(FileStorageOperation operation, java.util.function.Supplier<T> action) {
        if (operation.action() != FileStorageOperation.Action.DELETE) return action.get();
        if (operation.cleanup().inheritedLocks() != null) {
            authority.requireInherited(operation);
            return action.get();
        }
        var now = clock.instant();
        var current = new RetentionCleanupContext(operation.execution().tenantId(), operation.execution().sourceAppId(),
                operation.cleanup().actualJobId(), now, now, false, RetentionResourceScope.APP);
        var result = new java.util.concurrent.atomic.AtomicReference<T>();
        boolean executed = physical.executeIfNotHeld(current, "file-internal-upload", operation.identity().fileId(), () -> {
            if (current.sourceAppId().equals(operation.identity().sourceAppId())) {
                result.set(action.get()); return true;
            }
            var original = new RetentionCleanupContext(operation.identity().ownerTenantId(), operation.identity().sourceAppId(),
                    current.currentJobId(), now, now, false, RetentionResourceScope.APP);
            return physical.tryExecuteIfNotHeld(original, "file-internal-upload", operation.identity().fileId(), () -> {
                result.set(action.get()); return true;
            });
        });
        if (!executed) throw denied();
        return result.get();
    }

    private static Validity validity(io.saasforge.credential.core.service.CredentialMaterialLease material,
            java.time.Instant materialExpiry, java.time.Instant ownerExpiry) {
        var grant = ownerExpiry;
        if (material.credential().expiresAt() != null) grant = StorageExecutionAuthority.earlier(grant, material.credential().expiresAt());
        if (materialExpiry != null) grant = StorageExecutionAuthority.earlier(grant, materialExpiry);
        return new Validity(material.permit().expiresAt(), grant, revision(material.credential(), material.binding(), materialExpiry));
    }

    private static CredentialRevision revision(CredentialRecord root, CredentialBinding binding, Instant materialExpiry) {
        return new CredentialRevision(root.id(), root.versionNo(), root.currentVersion(), root.policyGeneration(),
                binding.id(), binding.versionNo(), binding.bindingGeneration(), binding.policyGeneration(), materialExpiry);
    }

    private void requireActiveInheritedLocks(FileStorageOperation operation) {
        if (operation.cleanup() != null && operation.cleanup().inheritedLocks() != null) authority.requireInherited(operation);
    }

    private static void erase(char[] secret, char[] token) {
        Arrays.fill(secret, '\0'); if (token != null) Arrays.fill(token, '\0');
    }
}
