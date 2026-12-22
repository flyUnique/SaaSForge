package io.saasforge.file.application;

import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.StorageWriteObligation;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.domain.StorageWriteObligation.Identity;
import io.saasforge.file.domain.StorageWriteObligation.Mode;
import io.saasforge.file.domain.StorageWriteObligation.Ownership;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.port.SystemFileStorageProof;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.LegacyStorageReadPins;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PresignedUploadResponse;
import io.saasforge.file.port.DirectFileStorageAuthority;
import io.saasforge.file.port.StorageTargetAdmission;
import io.saasforge.file.port.VerifiedUploadVersion;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.port.RetentionPhysicalCleanupGuard;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/** Explicitly wired owner lifecycle. No automatic activation or ambient target/credential fallback. */
public final class FileStorageOwner {
    private final StorageWriteLifecycle lifecycle;
    private final FileRepository files;
    private final ObjectStoragePort storage;
    private final StorageTargetAdmission targets;
    private final LegacyStorageReadPins legacyReads;
    private final Supplier<Long> ids;
    private final TransactionTemplate business;
    private final TransactionTemplate directRecovery;

    public FileStorageOwner(StorageWriteLifecycle lifecycle, FileRepository files, ObjectStoragePort storage,
                            StorageTargetAdmission targets, Supplier<Long> ids, PlatformTransactionManager manager) {
        this(lifecycle, files, storage, targets, ids, manager, null);
    }

    public FileStorageOwner(StorageWriteLifecycle lifecycle, FileRepository files, ObjectStoragePort storage,
                            StorageTargetAdmission targets, Supplier<Long> ids, PlatformTransactionManager manager,
                            LegacyStorageReadPins legacyReads) {
        this.legacyReads = legacyReads;
        this.lifecycle = Objects.requireNonNull(lifecycle);
        this.files = Objects.requireNonNull(files);
        this.storage = Objects.requireNonNull(storage);
        this.targets = Objects.requireNonNull(targets);
        this.ids = Objects.requireNonNull(ids);
        business = new TransactionTemplate(Objects.requireNonNull(manager));
        directRecovery = new TransactionTemplate(manager);
        directRecovery.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    boolean protectsDirect(String bizType, String bizRole) {
        return protectsDirect(bizType, bizRole, null);
    }

    boolean protectsDirect(String bizType, String bizRole, String key) {
        return directAuthority(bizType, bizRole, key).isPresent();
    }

    void requireOrdinaryDirect(String bizType, String bizRole, String key) {
        if (protectsDirect(bizType, bizRole, key)) throw new FileAccessDeniedException("FILE_STORAGE_AUTHORITY_DENIED");
    }

    private Optional<DirectFileStorageAuthority> directAuthority(String bizType, String bizRole, String key) {
        return storage.directFileStorageAuthority().filter(authority -> authority.protects(bizType, bizRole, key));
    }

    record DirectRecovery(StorageWriteObligation original, FileAsset adopted) { }

    Optional<FileAsset> recoverAdoptedOwnedDirectBeforeContent(DirectFileStorageAuthority.Intent intent) {
        if (intent.content() != null) throw new FileAccessDeniedException("FILE_STORAGE_AUTHORITY_DENIED");
        var recovered = recoverOwnedDirect(intent);
        if (recovered.original() == null) return Optional.empty();
        if (recovered.adopted() == null || !confirmedDirectReturn(recovered.original()))
            throw new FileValidationException("Original storage write requires reconciliation before generating new content");
        return Optional.of(recovered.adopted());
    }

    DirectRecovery recoverOwnedDirect(DirectFileStorageAuthority.Intent intent) {
        return recoverOwnedDirect(intent, false);
    }

    DirectRecovery recoverOwnedDirect(DirectFileStorageAuthority.Intent intent, boolean confirmedOnly) {
        var binding = intent.binding();
        var authority = directAuthority(binding.bizType(), binding.bizRole(), intent.idempotencyKey())
                .orElseThrow(() -> new FileAccessDeniedException("FILE_STORAGE_AUTHORITY_DENIED"));
        var execution = intent.execution();
        return directRecovery.execute(status -> {
            var admission = confirmedOnly ? authority.lockConfirmedRecovery(intent) : authority.lockCurrent(intent);
            files.lockActiveRole(execution.tenantId(), execution.sourceAppId(), binding.bizType(), binding.bizId(), binding.bizRole());
            admission.requireLive();
            var found = lifecycle.findByIdempotency(execution, intent.idempotencyKey());
            if (found.isEmpty()) {
                if (confirmedOnly) throw confirmedRecoveryDenied();
                var legacy = files.findAssetByIdempotencyKey(execution.tenantId(), execution.actorType(), execution.actorId(), intent.idempotencyKey());
                admission.requireLive();
                if (legacy.isPresent()) throw new FileValidationException("Original internal artifact requires a verified storage handoff");
                return new DirectRecovery(null, null);
            }
            var row = lifecycle.lockForDirectRecovery(found.get().identity());
            admission.requireLive();
            var id = row.identity();
            var content = intent.content();
            if (!row.requestedBy().equals(execution) || id.mode() != Mode.DIRECT || !binding.bizType().equals(id.bizType())
                    || !binding.bizId().equals(id.bizId()) || !binding.bizRole().equals(id.bizRole()))
                throw new FileValidationException("Original storage write identity conflicts");
            if (row.ownership() != Ownership.ADOPTED && (row.wireResult() == StorageWriteObligation.WireResult.UNKNOWN
                    || row.wireResult() == StorageWriteObligation.WireResult.NONE && row.wireStartedAt() != null))
                throw new FileStorageWriteUnknownException();
            if (confirmedOnly && !confirmedDirectReturn(row)) throw confirmedRecoveryDenied();
            if (content != null && (!id.contentType().equals(content.contentType()) || id.sizeBytes() != content.sizeBytes()
                    || !Objects.equals(id.checksumSha256(), content.checksumSha256())))
                throw new FileValidationException("Original storage write identity conflicts");
            if (row.ownership() == Ownership.ADOPTED) {
                var asset = requireAdoptedDirectAsset(id, binding.bizType(), binding.bizId(), binding.bizRole());
                var storedBinding = files.findBindingByIdForUpdate(id.ownerTenantId(), id.sourceAppId(), id.bindingId());
                admission.requireLive();
                var originalBinding = storedBinding.orElseThrow(() -> new FileValidationException("Original file binding is unavailable"));
                if (!id.fileId().equals(originalBinding.fileId()) || originalBinding.unboundAt() != null
                        || originalBinding.boundByType() != FileActorType.SYSTEM || originalBinding.boundById() != null
                        || !execution.executionReference().equals(originalBinding.boundExecutionReference())
                        || asset.createdByType() != FileActorType.SYSTEM || asset.createdById() != null
                        || !originalBinding.matchesRole(id.bizType(), id.bizId(), id.bizRole())
                        || !id.contentType().equals(asset.contentType()) || !id.sizeBytes().equals(asset.sizeBytes())
                        || !id.checksumSha256().equals(asset.checksumSha256())
                        || !row.target().provider().equals(providerIdentity(asset.storageProvider()))
                        || !row.target().bucket().equals(asset.storageBucket()))
                    throw new FileValidationException("Original adopted write facts have changed");
                admission.requireLive();
                return new DirectRecovery(row, asset);
            }
            if (row.ownership() != Ownership.UNADOPTED || !confirmedDirectReturn(row)
                    && (row.wireResult() != StorageWriteObligation.WireResult.NONE || row.wireStartedAt() != null))
                throw new FileValidationException("Original storage write requires reconciliation; replay is forbidden");
            admission.requireLive();
            return new DirectRecovery(row, null);
        });
    }

    /** Existing durable intent always wins over new ID allocation, even after business rollback. */
    public Optional<FileAsset> recoverDirect(Execution execution, String key, String contentType, long size,
            String checksum, String bizType, String bizId, String bizRole) {
        requireOrdinaryDirect(bizType, bizRole, key);
        var existing = lifecycle.findByIdempotency(execution, key);
        if (existing.isEmpty()) return Optional.empty();
        var row = existing.get();
        var identity = row.identity();
        if (!sameRequester(row.requestedBy(), execution) || identity.mode() != Mode.DIRECT
                || !identity.contentType().equals(contentType) || identity.sizeBytes() != size
                || (checksum != null && !Objects.equals(identity.checksumSha256(), checksum))
                || !identity.bizType().equals(bizType) || !identity.bizId().equals(bizId) || !identity.bizRole().equals(bizRole))
            throw new FileValidationException("Original storage write identity conflicts");
        if (row.ownership() != Ownership.ADOPTED)
            throw new FileValidationException("Original storage write requires reconciliation; replay is forbidden");
        return Optional.of(requireAdoptedDirectAsset(identity, bizType, bizId, bizRole));
    }

    private FileAsset requireAdoptedDirectAsset(Identity identity, String bizType, String bizId, String bizRole) {
        var asset = files.findAssetById(identity.ownerTenantId(), identity.fileId())
                .filter(FileAsset::isAvailable).orElseThrow(() -> new FileValidationException("Original file is unavailable"));
        if (!asset.fileCode().equals(identity.fileCode()) || !asset.objectKey().equals(identity.objectKey())
                || !files.hasActiveBinding(identity.ownerTenantId(), identity.sourceAppId(), identity.fileId(), bizType, bizId, bizRole))
            throw new FileValidationException("Original file binding is unavailable");
        return asset;
    }

    Target selectTarget(Execution execution) {
        if (legacyReads != null) throw new FileAccessDeniedException("Verified predecessor fixture permits reads only");
        return Objects.requireNonNull(targets.currentTarget(execution), "registered storage target required");
    }

    static String assetProvider(Target target, FileProperties.Storage legacy) {
        if (target == null) return legacy.getProvider();
        return "COS".equals(target.provider()) ? "tencent-cos" : "minio";
    }

    static String assetBucket(Target target, FileProperties.Storage legacy) {
        return target == null ? legacy.getBucket() : target.bucket();
    }

    private StorageWriteObligation reserve(FileAsset asset, FileBinding binding, Execution execution, Mode mode, Target target) {
        requireOrdinaryDirect(binding.bizType(), binding.bizRole(), asset.idempotencyKey());
        return reserve(asset, binding, execution, mode, target, () -> () -> {});
    }

    private StorageWriteObligation reserve(FileAsset asset, FileBinding binding, Execution execution, Mode mode, Target target,
            Supplier<DirectFileStorageAuthority.Admission> ownerAdmission) {
        if (!providerIdentity(asset.storageProvider()).equals(target.provider()) || !asset.storageBucket().equals(target.bucket())
                || !asset.tenantId().equals(binding.tenantId()) || !asset.fileId().equals(binding.fileId())
                || !execution.sourceAppId().equals(binding.sourceAppId()) || !execution.tenantId().equals(asset.tenantId()))
            throw new FileValidationException("Registered storage target and exact file binding required");
        var identity = new Identity(ids.get(), asset.tenantId(), binding.sourceAppId(), asset.fileId(), binding.bindingId(),
                target.revisionId(), asset.objectKey(), asset.fileCode(), binding.bizType(), binding.bizId(), binding.bizRole(),
                asset.contentType(), asset.sizeBytes(), asset.checksumSha256(), mode, asset.uploadExpiresAt(), asset.idempotencyKey());
        var reserved = lifecycle.reserve(identity, execution, () -> {
            var admission = ownerAdmission.get();
            targets.requireReservation(execution, target);
            return admission;
        });
        if (!reserved.target().equals(target)) throw new FileValidationException("Registered storage target revision conflicts");
        return reserved;
    }

    void writeDirect(FileAsset asset, FileBinding binding, Execution execution, Target target, InputStream input, Runnable publish) {
        writeDirect(asset, binding, execution, target, input, null, null, publish);
    }

    void writeDirect(FileAsset asset, FileBinding binding, Execution execution, Target target, InputStream input,
            SystemFileStorageProof systemProof, String filePurpose, Runnable publish) {
        var row = reserve(asset, binding, execution, Mode.DIRECT, target);
        dispatchDirect(asset, row, execution, input, systemProof, filePurpose, null);
        adoptDirect(binding, row, execution, null, publish);
    }

    void writeOwnedDirectReplacingActiveRole(FileAsset asset, FileBinding binding, Target target, InputStream input,
            DirectFileStorageAuthority.Intent intent, StorageWriteObligation original, Runnable publish) {
        writeOwnedDirect(asset, binding, target, input, intent, original, true, publish);
    }

    void writeOwnedDirect(FileAsset asset, FileBinding binding, Target target, InputStream input,
            DirectFileStorageAuthority.Intent intent, StorageWriteObligation original, boolean recheckAtAdoption, Runnable publish) {
        var authority = directAuthority(binding.bizType(), binding.bizRole(), intent.idempotencyKey())
                .orElseThrow(() -> new FileAccessDeniedException("FILE_STORAGE_AUTHORITY_DENIED"));
        Supplier<DirectFileStorageAuthority.Admission> ownerAdmission = () -> authority.lockCurrent(intent);
        var execution = intent.execution();
        var row = original == null ? reserve(asset, binding, execution, Mode.DIRECT, target, ownerAdmission) : original;
        if (confirmedDirectReturn(row)) {
            adoptDirect(binding, row, execution, ownerAdmission, publish);
            return;
        }
        dispatchDirect(asset, row, execution, input, intent.proof(), intent.purpose(), ownerAdmission);
        // A replacement or an owner association publishes business visibility under the current owner lock.
        adoptDirect(binding, row, execution, recheckAtAdoption ? ownerAdmission : null, publish);
    }

    void adoptConfirmedOwnedDirect(FileBinding binding, StorageWriteObligation original,
            DirectFileStorageAuthority.Intent intent, Runnable publish) {
        if (original == null || !confirmedDirectReturn(original)) throw confirmedRecoveryDenied();
        var authority = directAuthority(binding.bizType(), binding.bizRole(), intent.idempotencyKey())
                .orElseThrow(FileStorageOwner::confirmedRecoveryDenied);
        adoptDirect(binding, original, intent.execution(), () -> authority.lockConfirmedRecovery(intent), publish);
    }

    private static FileAccessDeniedException confirmedRecoveryDenied() {
        return new FileAccessDeniedException("Confirmed original direct File write required");
    }

    private static boolean confirmedDirectReturn(StorageWriteObligation row) {
        return row.identity().mode() == Mode.DIRECT && row.wireResult() == StorageWriteObligation.WireResult.RETURNED
                && row.wireStartedAt() != null && row.returnedAt() != null;
    }

    private void adoptDirect(FileBinding binding, StorageWriteObligation row, Execution execution,
            Supplier<DirectFileStorageAuthority.Admission> ownerAdmission, Runnable publish) {
        business.executeWithoutResult(status -> {
            var admission = ownerAdmission == null ? null : ownerAdmission.get();
            files.lockActiveRole(binding.tenantId(), binding.sourceAppId(), binding.bizType(), binding.bizId(), binding.bizRole());
            if (admission != null) admission.requireLive();
            lifecycle.adopt(row.identity(), execution, () -> {
                if (admission != null) admission.requireLive();
                publish.run();
            });
        });
    }

    PresignedUploadResponse createPresigned(FileAsset asset, FileBinding binding, Execution execution, Target target,
            PresignedUploadRequest request, Runnable publish) {
        if (lifecycle.findByIdempotency(execution, asset.idempotencyKey()).isPresent())
            throw new FileValidationException("Original storage upload exists; a new object is forbidden");
        var row = reserve(asset, binding, execution, Mode.PRESIGNED, target);
        var bounded = new PresignedUploadRequest(request.fileCode(), request.objectKey(), request.contentType(),
                request.sizeBytes(), request.checksumSha256(), row.identity().presignExpiresAt());
        var dispatch = lifecycle.admit(row.identity(), execution, Duration.ofSeconds(60));
        var operation = new FileStorageOperation(FileStorageOperation.Action.SIGN_UPLOAD, execution, row.identity(), row.target(), dispatch);
        var response = dispatchSigning(operation, bounded, () -> lifecycle.requireWriteDispatch(dispatch, execution));
        if (response == null || response.expiresAt() == null || response.expiresAt().isAfter(row.identity().presignExpiresAt()))
            throw new FileStorageException("Storage signing exceeded original upload lifetime", null);
        business.executeWithoutResult(status -> lifecycle.publishPending(row.identity(), execution, publish));
        return response;
    }

    public StorageWriteObligation original(FileAsset asset) {
        return originalIfPresent(asset).orElseThrow(() -> new FileValidationException("Exact original storage obligation required"));
    }

    private Optional<StorageWriteObligation> originalIfPresent(FileAsset asset) {
        var result = lifecycle.findOriginalByFileForInternalExecution(asset.tenantId(), asset.fileId());
        if (result.isEmpty()) return result;
        var row = result.orElseThrow();
        if (!row.identity().fileCode().equals(asset.fileCode()) || !row.identity().objectKey().equals(asset.objectKey())
                || !row.target().provider().equals(providerIdentity(asset.storageProvider())) || !row.target().bucket().equals(asset.storageBucket()))
            throw new FileValidationException("Original storage object identity changed");
        return result;
    }

    public void lockOwner(FileAsset asset) {
        if (io.saasforge.file.adapter.storage.ClasspathObjectStorageObjects.supports(asset.objectKey())) return;
        var identity = original(asset).identity();
        files.lockActiveRole(identity.ownerTenantId(), identity.sourceAppId(), identity.bizType(), identity.bizId(), identity.bizRole());
        lifecycle.lockOwner(identity);
    }

    void reservePending(FileAsset asset, FileBinding binding, Execution execution, Mode mode, Target target, Runnable publish) {
        if (lifecycle.findByIdempotency(execution, asset.idempotencyKey()).isPresent())
            throw new FileValidationException("Original storage reservation already exists");
        var row = reserve(asset, binding, execution, mode, target);
        business.executeWithoutResult(status -> lifecycle.publishPending(row.identity(), execution, publish));
    }

    FileApplicationService.ReservedInternalUploadState inspectReservedDirect(FileAsset asset, Execution execution) {
        var row = original(asset);
        if (!row.requestedBy().equals(execution) || row.identity().mode() != Mode.DIRECT)
            throw new FileAccessDeniedException("Original direct write execution required");
        if (row.ownership() != Ownership.UNADOPTED) return FileApplicationService.ReservedInternalUploadState.UNCONFIRMED;
        if (confirmedDirectReturn(row) || row.observedAt() != null && row.wireStartedAt() != null)
            return FileApplicationService.ReservedInternalUploadState.CONFIRMED;
        if (row.dispatchToken() == null && row.wireStartedAt() == null
                && row.wireResult() == StorageWriteObligation.WireResult.NONE)
            return FileApplicationService.ReservedInternalUploadState.NOT_STARTED;
        return FileApplicationService.ReservedInternalUploadState.UNCONFIRMED;
    }

    public void writeReserved(FileAsset asset, Execution execution, InputStream input) {
        var row = original(asset);
        if (!row.requestedBy().equals(execution) || row.identity().mode() != Mode.DIRECT)
            throw new FileAccessDeniedException("Original direct write execution required");
        var id = row.identity();
        requireOrdinaryDirect(id.bizType(), id.bizRole(), id.idempotencyKey());
        dispatchDirect(asset, row, execution, input, null, null, null);
    }

    private void dispatchDirect(FileAsset asset, StorageWriteObligation row, Execution execution, InputStream input,
            SystemFileStorageProof systemProof, String filePurpose, Supplier<DirectFileStorageAuthority.Admission> ownerAdmission) {
        var dispatch = ownerAdmission == null ? lifecycle.admit(row.identity(), execution, Duration.ofSeconds(60))
                : lifecycle.admitOwnedDirect(row.identity(), execution, Duration.ofSeconds(60), ownerAdmission);
        boolean scoped = storage.confirmsScopedDispatch();
        var operation = new FileStorageOperation(FileStorageOperation.Action.WRITE, execution, row.identity(), row.target(),
                dispatch, null, null, null, systemProof, filePurpose, null);
        lifecycle.outsideTransaction(() -> {
            if (!scoped) lifecycle.requireWriteDispatch(dispatch, execution);
            try {
                storage.putObject(operation,
                        new PutObjectRequest(asset.fileCode(), asset.objectKey(), asset.contentType(), asset.sizeBytes(), asset.checksumSha256(), input));
            } catch (RuntimeException failure) {
                if (scoped && operation.sealBeforeNativeWrite()) {
                    if (ownerAdmission == null || operation.committedWriteAdmission()) lifecycle.recordDirectNoWire(dispatch, execution);
                    throw failure;
                }
                if (!lifecycle.unknownIfStarted(dispatch)) throw failure;
                throw new FileStorageWriteUnknownException();
            }
            lifecycle.returned(dispatch);
            return null;
        });
    }

    Optional<FileAsset> completeLegacyUpload(FileAsset asset, Execution actual, String suppliedChecksum, Clock clock) {
        if (legacyReads == null || originalIfPresent(asset).isPresent()) return Optional.empty();
        var pin = legacyReads.find(asset.tenantId(), asset.fileId(), false).orElse(null);
        if (pin == null) return Optional.empty();
        if (!pin.matchesCaller(actual) || suppliedChecksum != null && !suppliedChecksum.isBlank()
                && !suppliedChecksum.equalsIgnoreCase(asset.checksumSha256()))
            throw new FileAccessDeniedException("Exact predecessor upload scope and checksum required");
        var originalBinding = files.findBindingsByFileId(asset.tenantId(), actual.sourceAppId(), asset.fileId()).stream()
                .filter(value -> value.unboundAt() == null && value.visibility() != io.saasforge.file.domain.FileVisibility.OWNER_API
                        && pin.matchesOriginalBinding(asset, value))
                .findFirst().orElseThrow(() -> new FileAccessDeniedException("Exact predecessor upload binding required"));
        if (pin.completedVersion() != null && pin.matchesAsset(asset)) {
            var operation = new FileStorageOperation(FileStorageOperation.Action.READ, actual, pin, asset, originalBinding);
            return Optional.of(business.execute(status -> {
                legacyReads.requireCompletedUpload(operation);
                return asset;
            }));
        }
        if (!pin.matchesPendingUpload(asset) || !pin.originalUploadExpiry().isAfter(clock.instant()))
            throw new FileAccessDeniedException("Exact predecessor upload within its original window required");
        var operation = new FileStorageOperation(FileStorageOperation.Action.VERIFY_LEGACY_UPLOAD, actual, pin, asset, originalBinding);
        var verification = lifecycle.outsideTransaction(() -> storage.verifyLegacyUpload(operation));
        return Optional.of(business.execute(status -> legacyReads.publishCompletion(operation, verification, () -> {
            var completed = asset.completeVerifiedPredecessorUpload(verification.nativeVersion(), clock.instant().truncatedTo(ChronoUnit.MICROS));
            files.saveAsset(completed);
            var persisted = files.findAssetByIdForUpdate(asset.tenantId(), asset.fileId()).orElseThrow();
            if (!completed.equals(persisted)) throw new FileValidationException("Predecessor completion facts changed");
            return completed;
        })));
    }

    public void adoptExisting(FileAsset asset, Execution execution, Runnable publish) {
        var identity = original(asset).identity();
        business.executeWithoutResult(status -> {
            files.lockActiveRole(identity.ownerTenantId(), identity.sourceAppId(), identity.bizType(), identity.bizId(), identity.bizRole());
            lifecycle.adopt(identity, execution, publish);
        });
    }

    public <T> T outsideTransaction(Supplier<T> action) { return lifecycle.outsideTransaction(action); }

    public io.saasforge.file.port.ObjectMetadata metadata(FileAsset asset, Execution actual) {
        var row = original(asset);
        requireCurrentBinding(asset, actual);
        return lifecycle.outsideTransaction(() -> storage.getObjectMetadata(
                new FileStorageOperation(FileStorageOperation.Action.STAT, actual, row.identity(), row.target(), originalDispatch(row)), asset.objectKey()));
    }

    Optional<VerifiedUploadVersion> verifyPresignedVersion(FileAsset asset, Execution actual) {
        if (!storage.confirmsScopedDispatch()) return Optional.empty();
        var row = original(asset);
        if (!"COS".equals(row.target().provider())) return Optional.empty();
        requireCurrentBinding(asset, actual);
        var operation = new FileStorageOperation(FileStorageOperation.Action.VERIFY_UPLOAD_VERSION, actual,
                row.identity(), row.target(), originalDispatch(row));
        return Optional.of(lifecycle.outsideTransaction(() -> storage.verifyUploadVersion(operation, asset.objectKey())));
    }

    void adoptPresignedVersion(FileAsset asset, VerifiedUploadVersion verified, Execution actual, Runnable publish) {
        var row = original(asset);
        var identity = row.identity();
        business.executeWithoutResult(status -> {
            files.lockActiveRole(identity.ownerTenantId(), identity.sourceAppId(), identity.bizType(), identity.bizId(), identity.bizRole());
            lifecycle.observeAndAdoptVersion(originalDispatch(row), verified.metadata(), actual, () -> {
                publish.run();
                var binding = files.findBindingByIdForUpdate(identity.ownerTenantId(), identity.sourceAppId(), identity.bindingId())
                        .orElseThrow(() -> new FileAccessDeniedException("Current exact upload binding required"));
                if (binding.unboundAt() != null || !binding.fileId().equals(identity.fileId())
                        || !binding.matchesRole(identity.bizType(), identity.bizId(), identity.bizRole()))
                    throw new FileAccessDeniedException("Current exact upload binding required");
            });
        });
    }

    record VerifiedBoundedUpload(FileStorageOperation verification, VerifiedUploadVersion version) { }

    VerifiedBoundedUpload verifyBoundedUploadVersion(FileAsset asset, FileBinding binding, Execution actual,
            String purpose, io.saasforge.file.port.SystemFileStorageProof proof,
            FileStorageOperation.BoundedUploadVerification expected) {
        var row = original(asset);
        if (!storage.confirmsScopedDispatch() || !"MINIO".equals(row.target().provider())
                || row.identity().mode() != StorageWriteObligation.Mode.BOUNDED_PRESIGNED
                || !row.identity().bindingId().equals(binding.bindingId()) || !binding.fileId().equals(asset.fileId())) {
            throw new FileAccessDeniedException("Exact versioned internal upload required");
        }
        var operation = new FileStorageOperation(FileStorageOperation.Action.VERIFY_UPLOAD_VERSION, actual,
                row.identity(), row.target(), originalDispatch(row), binding, null, null, proof, purpose,
                null, null, expected);
        return new VerifiedBoundedUpload(operation, storage.verifyUploadVersion(operation, asset.objectKey()));
    }

    void adoptBoundedUploadVersion(VerifiedBoundedUpload verified, io.saasforge.file.port.SystemFileStorageProof publication,
            Runnable publish) {
        var operation = verified.verification();
        storage.requireBoundedUploadPublication(operation.forBoundedUploadPublication(publication),
                verified.version().credentialRevision());
        var identity = operation.identity();
        files.lockActiveRole(identity.ownerTenantId(), identity.sourceAppId(), identity.bizType(), identity.bizId(), identity.bizRole());
        lifecycle.observeAndAdoptVersion(operation.dispatch(), verified.version().metadata(), operation.execution(), true, publish);
    }

    public InputStream openPending(FileAsset asset, Execution actual, int maximum) {
        var row = original(asset);
        requireCurrentBinding(asset, actual);
        return lifecycle.outsideTransaction(() -> storage.openObjectBounded(
                new FileStorageOperation(FileStorageOperation.Action.READ, actual, row.identity(), row.target(), originalDispatch(row)),
                asset.objectKey(), maximum));
    }

    public void observe(FileAsset asset, io.saasforge.file.port.ObjectMetadata metadata, Execution actual) {
        var row = original(asset);
        lifecycle.observed(originalDispatch(row), metadata, actual);
    }

    PresignedUploadResponse signPending(FileAsset asset, Execution actual, FileBinding binding,
            IssueInternalFileUploadUrlCommand command, PresignedUploadRequest request, Runnable currentOwnerCheck) {
        var row = original(asset);
        Runnable validate = () -> {
            requireCurrentBinding(asset, actual);
            currentOwnerCheck.run();
        };
        var permit = lifecycle.authorizeSigning(row.identity(), actual, request.expiresAt(), validate);
        var bounded = new PresignedUploadRequest(request.fileCode(), request.objectKey(), request.contentType(),
                request.sizeBytes(), request.checksumSha256(), permit.expiresAt());
        var operation = new FileStorageOperation(FileStorageOperation.Action.SIGN_UPLOAD, actual,
                row.identity(), row.target(), permit.dispatch(), binding, null, permit,
                command.storageProof(), command.purpose(), null, request.contentType());
        var response = dispatchSigning(operation, bounded, () -> lifecycle.requireSigningDispatch(permit));
        if (response == null || response.expiresAt() == null || response.expiresAt().isAfter(permit.expiresAt()))
            throw new FileStorageException("Storage signature exceeds original upload lifetime", null);
        return response;
    }

    private PresignedUploadResponse dispatchSigning(FileStorageOperation operation, PresignedUploadRequest request, Runnable legacyCheck) {
        boolean scoped = storage.confirmsScopedDispatch();
        var response = lifecycle.outsideTransaction(() -> {
            if (!scoped) legacyCheck.run();
            try {
                return storage.createPresignedUpload(operation, request);
            } catch (RuntimeException failure) {
                // Managed signing is local. A failed call did not return a grant.
                if (scoped) throw failure;
                lifecycle.unknown(operation.dispatch());
                throw new FileStorageException("Storage signing outcome is unknown", null);
            }
        });
        lifecycle.returned(operation.dispatch());
        return response;
    }

    private void requireCurrentBinding(FileAsset asset, Execution actual) {
        if (!asset.tenantId().equals(actual.tenantId()) || files.findBindingsByFileId(asset.tenantId(), actual.sourceAppId(), asset.fileId()).stream()
                .noneMatch(binding -> binding.unboundAt() == null && binding.sourceAppId().equals(actual.sourceAppId())
                        && binding.tenantId().equals(asset.tenantId()) && binding.fileId().equals(asset.fileId())))
            throw new FileAccessDeniedException("Current exact upload binding required");
    }

    private static StorageWriteObligation.Dispatch originalDispatch(StorageWriteObligation row) {
        if (row.dispatchToken() == null) throw new FileValidationException("Original storage dispatch is absent");
        return new StorageWriteObligation.Dispatch(row.identity(), row.target(), row.dispatchToken());
    }

    /** Caller and physical owner remain separate for APP_SHARED and OWNED_METADATA access. */
    public ObjectStoragePort readStorage(FileAsset asset, Execution actual, String bizType, String bizId, String bizRole) {
        return readStorage(asset, actual, bizType, bizId, bizRole, null);
    }

    public ObjectStoragePort readStorage(FileAsset asset, Execution actual, String bizType, String bizId, String bizRole, Long expectedBindingId) {
        return readStorage(asset, actual, bizType, bizId, bizRole, expectedBindingId, null, null);
    }

    ObjectStoragePort readStorage(FileAsset asset, Execution actual, String bizType, String bizId, String bizRole,
            Long expectedBindingId, SystemFileStorageProof systemProof, String internalPurpose) {
        if (io.saasforge.file.adapter.storage.ClasspathObjectStorageObjects.supports(asset.objectKey())) return storage;
        var row = originalIfPresent(asset).orElse(null);
        var predecessor = row == null && legacyReads != null
                ? legacyReads.find(asset.tenantId(), asset.fileId(), false).filter(pin -> pin.matchesAsset(asset)).orElse(null) : null;
        if (row == null && predecessor == null) throw new FileValidationException("Exact original storage obligation required");
        if (predecessor != null && !predecessor.matchesCaller(actual))
            throw new FileAccessDeniedException("Exact predecessor App and tenant required");
        var binding = files.findBindingsByFileId(asset.tenantId(), actual.sourceAppId(), asset.fileId()).stream()
                .filter(value -> value.unboundAt() == null && value.tenantId().equals(asset.tenantId()) && value.fileId().equals(asset.fileId())
                        && value.sourceAppId().equals(actual.sourceAppId()) && (bizType == null || value.matches(bizType, bizId))
                        && (bizRole == null || value.bizRole().equals(bizRole))
                        && (expectedBindingId == null || value.bindingId().equals(expectedBindingId)))
                .findFirst().orElseThrow(() -> new FileAccessDeniedException("Current validated storage binding required"));
        if (!asset.isAvailable() || row != null && row.ownership() != Ownership.ADOPTED)
            throw new FileAccessDeniedException("Adopted available file required");
        return new ObjectStoragePort() {
            private FileStorageOperation proof(FileStorageOperation.Action action, String key) {
                if (!asset.objectKey().equals(key)) throw new FileAccessDeniedException("Exact storage object required");
                if (predecessor != null) {
                    return action == FileStorageOperation.Action.READ
                            ? new FileStorageOperation(action, actual, predecessor, asset, binding, systemProof, internalPurpose)
                            : new FileStorageOperation(action, actual, predecessor, asset, binding);
                }
                return new FileStorageOperation(action, actual, row.identity(), row.target(),
                        row.dispatchToken() == null ? null : originalDispatch(row), binding, null, null,
                        systemProof, internalPurpose, asset.objectVersion());
            }
            public io.saasforge.file.port.GetObjectResponse getObject(String key) {
                return lifecycle.outsideTransaction(() -> storage.getObject(proof(FileStorageOperation.Action.READ, key), key));
            }
            public io.saasforge.file.port.GetObjectResponse getObjectBounded(String key, int maximum) {
                return lifecycle.outsideTransaction(() -> storage.getObjectBounded(proof(FileStorageOperation.Action.READ, key), key, maximum));
            }
            public InputStream openObjectBounded(String key, int maximum) {
                return lifecycle.outsideTransaction(() -> storage.openObjectBounded(proof(FileStorageOperation.Action.READ, key), key, maximum));
            }
            public io.saasforge.file.port.ObjectMetadata getObjectMetadata(String key) {
                return lifecycle.outsideTransaction(() -> storage.getObjectMetadata(proof(FileStorageOperation.Action.STAT, key), key));
            }
            public io.saasforge.file.port.PresignedAccessResponse createPresignedAccess(io.saasforge.file.port.PresignedAccessRequest request) {
                return lifecycle.outsideTransaction(() -> storage.createPresignedAccess(proof(FileStorageOperation.Action.SIGN_ACCESS, request.objectKey()), request));
            }
            public void putObject(PutObjectRequest request) { throw new FileAccessDeniedException("Read proof cannot write"); }
            public io.saasforge.file.port.PresignedUploadResponse createPresignedUpload(io.saasforge.file.port.PresignedUploadRequest request) {
                throw new FileAccessDeniedException("Read proof cannot sign uploads");
            }
            public void deleteObject(String key) { throw new FileAccessDeniedException("Read proof cannot delete"); }
        };
    }

    public java.util.List<StorageWriteObligation> findOrphans(io.saasforge.retention.core.RetentionCleanupContext context,
            java.time.Instant afterTime, Long afterFileId, int limit) {
        return lifecycle.findOrphans(context.tenantId(), context.sourceAppId(), context.cutoff(), afterTime, afterFileId, limit);
    }

    public boolean cleanupOrphan(RetentionCleanupContext context, Long fileId, RetentionPhysicalCleanupGuard.Proof inheritedLocks) {
        var row = lifecycle.findOriginalByFileForInternalExecution(context.tenantId(), fileId).orElse(null);
        if (row == null || !row.identity().sourceAppId().equals(context.sourceAppId()) || row.reservedAt().isAfter(context.cutoff())
                || files.findUploadForDiscard(context.tenantId(), row.identity().fileCode()).isPresent() || row.ownership() == Ownership.CLEANED) return false;
        var claim = lifecycle.claimCleanup(row.identity(), context.currentJobId());
        lifecycle.requireCleanupDispatch(claim);
        lifecycle.outsideTransaction(() -> {
            storage.deleteObject(new FileStorageOperation(FileStorageOperation.Action.DELETE, cleanupExecution(context), row.identity(), row.target(),
                    null, null, new FileStorageOperation.StorageCleanup(claim, context.currentJobId(), false, inheritedLocks)), row.identity().objectKey());
            return null;
        });
        lifecycle.completeCleanup(claim);
        return true;
    }

    public Long originalApp(Long tenantId, Long fileId) {
        return lifecycle.findOriginalByFileForInternalExecution(tenantId, fileId)
                .orElseThrow(() -> new FileValidationException("Original storage obligation required")).identity().sourceAppId();
    }

    public boolean cleanupTombstone(RetentionCleanupContext context, Long fileId,
            io.saasforge.file.port.FileObjectDeletionRepository intents, RetentionPhysicalCleanupGuard.Proof inheritedLocks) {
        if (!intents.isPending(context.tenantId(), context.sourceAppId(), fileId)) return false;
        var row = lifecycle.findOriginalByFileForInternalExecution(context.tenantId(), fileId).orElseThrow();
        var asset = files.findUploadForDiscard(context.tenantId(), row.identity().fileCode()).orElseThrow();
        original(asset);
        StorageWriteObligation.Cleanup claim = null;
        if (row.ownership() == Ownership.ADOPTED) lifecycle.requireAdoptedDeletion(row.identity());
        else if (row.ownership() != Ownership.CLEANED) {
            claim = lifecycle.claimCleanup(row.identity(), context.currentJobId());
            lifecycle.requireCleanupDispatch(claim);
        }
        var exactClaim = claim;
        if (row.ownership() != Ownership.CLEANED) lifecycle.outsideTransaction(() -> {
            storage.deleteObject(new FileStorageOperation(FileStorageOperation.Action.DELETE, cleanupExecution(context), row.identity(), row.target(),
                    null, null, new FileStorageOperation.StorageCleanup(exactClaim, context.currentJobId(), true, inheritedLocks),
                    null, null, null, asset.objectVersion()), row.identity().objectKey());
            return null;
        });
        if (claim != null) lifecycle.completeCleanup(claim);
        business.executeWithoutResult(status -> {
            files.findAssetByIdForUpdate(context.tenantId(), fileId).orElseThrow();
            intents.completed(context.tenantId(), context.sourceAppId(), fileId, context.currentJobId(), context.now());
        });
        return true;
    }

    private static Execution cleanupExecution(io.saasforge.retention.core.RetentionCleanupContext context) {
        if (context.currentJobId() == null || context.currentJobId() <= 0) throw new IllegalArgumentException("Actual cleanup Job required");
        return Execution.system(context.tenantId(), context.sourceAppId(), "retention-job:" + context.currentJobId());
    }

    /** Persisted selector spelling remains unchanged; only these supported provider identities are equivalent. */
    private static String providerIdentity(String selector) {
        return switch (Objects.requireNonNull(selector).toLowerCase(java.util.Locale.ROOT)) {
            case "minio" -> "MINIO";
            case "tencent-cos", "cos" -> "COS";
            default -> throw new FileValidationException("Unsupported stored storage provider");
        };
    }

    private static boolean sameRequester(Execution original, Execution actual) {
        return original.tenantId().equals(actual.tenantId()) && original.sourceAppId().equals(actual.sourceAppId())
                && original.actorType() == actual.actorType() && Objects.equals(original.actorId(), actual.actorId())
                && (original.actorType() != io.saasforge.file.domain.FileActorType.SYSTEM
                    || Objects.equals(original.executionReference(), actual.executionReference()));
    }
}
