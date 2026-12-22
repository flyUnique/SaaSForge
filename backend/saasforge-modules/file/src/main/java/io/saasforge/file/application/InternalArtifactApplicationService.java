package io.saasforge.file.application;

import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileAssetStatus;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.port.DirectFileStorageAuthority;
import io.saasforge.file.port.FileMutationGuard;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.domain.StorageWriteObligation;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PresignedUploadResponse;
import io.saasforge.file.port.PutObjectRequest;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

public class InternalArtifactApplicationService {
    private final FileStorageOwner storageOwner;
    private final FileRepository fileRepository;
    private final ObjectStoragePort storage;
    private final Supplier<Long> idSupplier;
    private final FileCodeGenerator fileCodeGenerator;
    private final Clock clock;
    private final FileProperties properties;
    private final FileObjectKeyFactory objectKeyFactory;
    private final InternalArtifactFilenamePolicy filenamePolicy;
    private final InternalArtifactBindingPolicyRegistry artifactPolicies;
    private final AppContextResolver appContextResolver;
    private final List<FileMutationGuard> mutationGuards;

    public InternalArtifactApplicationService(FileRepository fileRepository, ObjectStoragePort storage,
            Supplier<Long> idSupplier, FileCodeGenerator fileCodeGenerator, Clock clock, FileProperties properties,
            InternalArtifactBindingPolicyRegistry artifactPolicies, AppContextResolver appContextResolver, List<FileMutationGuard> mutationGuards) {
        this(fileRepository, storage, idSupplier, fileCodeGenerator, clock, properties, artifactPolicies, appContextResolver, mutationGuards, null);
    }

    public InternalArtifactApplicationService(FileRepository fileRepository, ObjectStoragePort storage,
            Supplier<Long> idSupplier, FileCodeGenerator fileCodeGenerator, Clock clock, FileProperties properties,
            InternalArtifactBindingPolicyRegistry artifactPolicies, AppContextResolver appContextResolver,
            List<FileMutationGuard> mutationGuards, FileStorageOwner storageOwner) {
        this.storageOwner = storageOwner;
        this.fileRepository = Objects.requireNonNull(fileRepository);
        this.storage = Objects.requireNonNull(storage);
        this.idSupplier = Objects.requireNonNull(idSupplier);
        this.fileCodeGenerator = Objects.requireNonNull(fileCodeGenerator);
        this.clock = Objects.requireNonNull(clock);
        this.properties = Objects.requireNonNull(properties);
        this.objectKeyFactory = new FileObjectKeyFactory(properties, clock);
        this.filenamePolicy = new InternalArtifactFilenamePolicy();
        this.artifactPolicies = Objects.requireNonNull(artifactPolicies);
        this.appContextResolver = Objects.requireNonNull(appContextResolver);
        this.mutationGuards = List.copyOf(mutationGuards);
    }

    @Transactional
    public InternalFileUploadResult createUpload(CreateInternalFileUploadCommand command) {
        Objects.requireNonNull(command);
        requireTenantId(command.tenantId());
        appContextResolver.requireAppContext(command.sourceAppId());
        validateTarget(command.targetBinding());
        validateSize(command.maximumBytes());
        if (storageOwner != null) storageOwner.requireOrdinaryDirect(command.targetBinding().bizType(),
                command.targetBinding().bizRole(), command.idempotencyKey());
        var existing = fileRepository.findAssetByIdempotencyKey(command.tenantId(), FileActorType.SYSTEM, null, command.idempotencyKey());
        if (existing.isPresent()) {
            var asset = existing.get();
            if (storageOwner != null) storageOwner.original(asset);
            var binding = uploadBinding(asset, command.sourceAppId());
            if (!Objects.equals(asset.uploadMaximumBytes(), command.maximumBytes())
                    || !binding.matchesRole(command.targetBinding().bizType(), command.targetBinding().bizId(), command.targetBinding().bizRole())
                    || !Objects.equals(binding.boundExecutionReference(), command.executionReference()))
                throw new FileValidationException("Internal upload idempotency conflict");
            return new InternalFileUploadResult(asset.fileCode(), asset.uploadExpiresAt(), asset.uploadMaximumBytes());
        }
        String fileCode = fileCodeGenerator.nextFileCode();
        Instant now = clock.instant();
        var execution = storageOwner == null ? null : Execution.system(command.tenantId(), command.sourceAppId(), command.executionReference());
        var target = storageOwner == null ? null : storageOwner.selectTarget(execution);
        var asset = FileAsset.pendingPresigned(idSupplier.get(), command.tenantId(), fileCode, filenamePolicy.filename(fileCode, "application/octet-stream"),
                "application/octet-stream", "bin", command.maximumBytes(), null, FileStorageOwner.assetProvider(target, properties.getStorage()), FileStorageOwner.assetBucket(target, properties.getStorage()),
                objectKeyFactory.objectKey(command.tenantId().toString(), fileCode, "bin"), now.plus(command.ttl()), command.idempotencyKey(),
                FileSensitivityLevel.RESTRICTED, FileActorType.SYSTEM, null, now).reserveUploadBudget(command.maximumBytes());
        var originalBinding = binding(asset, command.sourceAppId(), command.targetBinding().bizType(), command.targetBinding().bizId(),
                command.targetBinding().bizRole(), command.executionReference(), now);
        Runnable publish = () -> {
            fileRepository.saveAsset(asset);
            fileRepository.saveBinding(originalBinding);
        };
        if (storageOwner != null) storageOwner.reservePending(asset, originalBinding,
                execution, io.saasforge.file.domain.StorageWriteObligation.Mode.BOUNDED_PRESIGNED, target, publish);
        else publish.run();
        return new InternalFileUploadResult(fileCode, asset.uploadExpiresAt(), command.maximumBytes());
    }

    @Transactional
    public InternalFileUploadUrl issueUploadUrl(IssueInternalFileUploadUrlCommand command) {
        if (storageOwner != null) return storageOwner.outsideTransaction(() -> issueManagedUploadUrl(command));
        var asset = lockedUpload(command.tenantId(), command.sourceAppId(), command.fileCode());
        requirePending(asset);
        String type = filenamePolicy.canonicalMimeType(command.contentType());
        if (command.ttl() == null || command.ttl().isNegative() || command.ttl().isZero()) throw new FileValidationException("Upload URL TTL must be positive");
        Instant now=clock.instant();
        Instant expiry = min(now.plus(command.ttl()), asset.uploadExpiresAt());
        if(command.expiresNoLaterThan()!=null)expiry=min(expiry,command.expiresNoLaterThan());
        if(!expiry.isAfter(now))throw new FileValidationException("Upload URL execution deadline has expired");
        var response = storage.createPresignedUpload(new PresignedUploadRequest(asset.fileCode(), asset.objectKey(), type, asset.uploadMaximumBytes(), null, expiry));
        return new InternalFileUploadUrl(asset.fileCode(), response.uploadUrl(), response.uploadMethod(), response.headers(),
                min(response.expiresAt(), expiry), uploadBinding(asset, command.sourceAppId()).bindingId());
    }

    private InternalFileUploadUrl issueManagedUploadUrl(IssueInternalFileUploadUrlCommand command) {
        var actual = io.saasforge.file.domain.StorageWriteObligation.Execution.system(command.tenantId(), command.sourceAppId(), command.executionReference());
        appContextResolver.requireAppContext(command.sourceAppId());
        var asset = fileRepository.findAssetByCode(command.tenantId(), command.fileCode()).orElseThrow(() -> new FileNotFoundException(command.fileCode()));
        var binding = uploadBinding(asset, command.sourceAppId());
        requirePending(asset);
        String type = filenamePolicy.canonicalMimeType(command.contentType());
        if (command.ttl() == null || command.ttl().isNegative() || command.ttl().isZero()) throw new FileValidationException("Upload URL TTL must be positive");
        Instant expiry = min(clock.instant().plus(command.ttl()), asset.uploadExpiresAt());
        if (command.expiresNoLaterThan() != null) expiry = min(expiry, command.expiresNoLaterThan());
        var response = storageOwner.signPending(asset, actual, binding, command,
                new PresignedUploadRequest(asset.fileCode(), asset.objectKey(), type, asset.uploadMaximumBytes(), null, expiry), () -> {
                    var current = fileRepository.findAssetByIdForUpdate(asset.tenantId(), asset.fileId()).orElseThrow();
                    if (!current.equals(asset)) throw new FileValidationException("Original upload changed before signing");
                    if (!binding.equals(uploadBinding(current, command.sourceAppId())))
                        throw new FileValidationException("Original upload binding changed before signing");
                    requirePending(current);
                });
        return new InternalFileUploadUrl(asset.fileCode(), response.uploadUrl(), response.uploadMethod(), response.headers(),
                response.expiresAt(), binding.bindingId());
    }

    /** Metadata-only publication fence for the original pending upload and exact signed binding. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void lockPendingUploadForPublication(Long tenantId, Long appId, String fileCode, ExpectedFileBinding expected,
            Long signedBindingId, String originalExecution, long maximumBytes, Instant originalExpiry) {
        var asset = lockedUpload(tenantId, appId, fileCode);
        requirePending(asset);
        var binding = uploadBinding(asset, appId);
        var locked = fileRepository.findBindingByIdForUpdate(tenantId, appId, signedBindingId).orElseThrow();
        if (asset.uploadMode() != io.saasforge.file.domain.FileUploadMode.PRESIGNED
                || !binding.equals(locked) || !binding.matchesRole(expected.bizType(), expected.bizId(), expected.bizRole())
                || !originalExecution.equals(binding.boundExecutionReference()) || maximumBytes != asset.uploadMaximumBytes()
                || java.time.Duration.between(originalExpiry, asset.uploadExpiresAt()).abs().compareTo(java.time.Duration.ofNanos(1000)) >= 0)
            throw new FileValidationException("Original pending output changed before publication");
    }

    /** Storage IO completes before the caller acquires its owner/publication locks. */
    public VerifiedInternalArtifactUpload verifyUpload(FinalizeInternalArtifactCommand command) {
        return verifyUpload(command,null,null);
    }

    /** A verified original execution may accept existing bytes after URL expiry; it cannot reopen or renew the upload. */
    public VerifiedInternalArtifactUpload verifyUploadForExecution(FinalizeInternalArtifactCommand command, ExpectedFileBinding expectedBinding, String originalExecutionReference) {
        Objects.requireNonNull(expectedBinding,"Original execution binding required");
        requireText(originalExecutionReference,"Original execution source required");
        return verifyUpload(command,expectedBinding,originalExecutionReference);
    }

    private VerifiedInternalArtifactUpload verifyUpload(FinalizeInternalArtifactCommand command, ExpectedFileBinding expectedBinding, String originalExecutionReference) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new FileValidationException("Upload verification must run outside a transaction");
        Objects.requireNonNull(command);
        requireTenantId(command.tenantId());
        appContextResolver.requireAppContext(command.sourceAppId());
        var actual = storageOwner == null ? null : io.saasforge.file.domain.StorageWriteObligation.Execution.system(
                command.tenantId(), command.sourceAppId(), command.executionReference());
        var asset = fileRepository.findAssetByCode(command.tenantId(), command.fileCode())
                .orElseThrow(() -> new FileNotFoundException(command.fileCode()));
        if (!command.tenantId().equals(asset.tenantId()) || !command.fileCode().equals(asset.fileCode()))
            throw new FileValidationException("Internal upload scope mismatch");
        var binding = uploadBinding(asset, command.sourceAppId());
        boolean originalResult=expectedBinding!=null;
        if(originalResult && (!binding.matchesRole(expectedBinding.bizType(),expectedBinding.bizId(),expectedBinding.bizRole())
                || !originalExecutionReference.equals(binding.boundExecutionReference())))throw new FileValidationException("Original upload execution binding mismatch");
        String type = filenamePolicy.canonicalMimeType(command.contentType());
        requireText(command.checksumSha256(), "Artifact checksum required");
        ObjectMetadata metadata;
        InternalFileDescriptor descriptor;
        if (asset.isAvailable()) {
            requireFinalizedMetadata(asset, type, command);
            metadata = new ObjectMetadata(asset.objectKey(), type, command.sizeBytes(), command.checksumSha256());
            descriptor = descriptor(asset);
        } else {
            if(originalResult)requirePendingState(asset);else requirePending(asset);
            metadata = verifyUploadedMetadata(asset, type, command, true);
            descriptor = new InternalFileDescriptor(asset.fileCode(), filenamePolicy.filename(asset.fileCode(), type), type,
                    command.sizeBytes(), command.checksumSha256());
        }
        if (storageOwner != null && !asset.isAvailable()) storageOwner.observe(asset, metadata, actual);
        return new VerifiedInternalArtifactUpload(this, asset, binding, metadata, descriptor,originalResult?
                VerifiedInternalArtifactUpload.CompletionWindow.ORIGINAL_EXECUTION_RESULT:VerifiedInternalArtifactUpload.CompletionWindow.ACTIVE_UPLOAD, actual);
    }

    /** Verify the original managed bounded upload in one provider response carrying its immutable version. */
    public VerifiedInternalArtifactUpload verifyVersionedUploadForExecution(FinalizeInternalArtifactCommand command,
            ExpectedFileBinding expectedBinding, String originalExecutionReference, String purpose,
            io.saasforge.file.port.SystemFileStorageProof proof) {
        if (storageOwner == null || TransactionSynchronizationManager.isActualTransactionActive())
            throw new FileValidationException("Managed versioned upload verification requires an unlocked caller");
        Objects.requireNonNull(proof, "Storage verification proof required");
        requireTenantId(command.tenantId());
        appContextResolver.requireAppContext(command.sourceAppId());
        var asset = fileRepository.findAssetByCode(command.tenantId(), command.fileCode())
                .orElseThrow(() -> new FileNotFoundException(command.fileCode()));
        requirePendingState(asset);
        var binding = uploadBinding(asset, command.sourceAppId());
        if (!binding.matchesRole(expectedBinding.bizType(), expectedBinding.bizId(), expectedBinding.bizRole())
                || !originalExecutionReference.equals(binding.boundExecutionReference()))
            throw new FileValidationException("Original upload execution binding mismatch");
        var type = filenamePolicy.canonicalMimeType(command.contentType());
        if (!type.equals(command.contentType()) || command.sizeBytes() < 1 || command.sizeBytes() > asset.uploadMaximumBytes()
                || command.checksumSha256() == null || !command.checksumSha256().matches("[0-9a-f]{64}"))
            throw new FileValidationException("Invalid versioned upload declaration");
        var execution = io.saasforge.file.domain.StorageWriteObligation.Execution.system(
                command.tenantId(), command.sourceAppId(), command.executionReference());
        var expected = new FileStorageOperation.BoundedUploadVerification(type, command.sizeBytes(), command.checksumSha256());
        var verified = storageOwner.verifyBoundedUploadVersion(asset, binding, execution, purpose, proof, expected);
        var metadata = verified.version().metadata();
        if (!asset.objectKey().equals(metadata.objectKey()) || !type.equals(metadata.contentType())
                || !Objects.equals(command.sizeBytes(), metadata.sizeBytes())
                || !command.checksumSha256().equals(metadata.checksumSha256()))
            throw new FileValidationException("Verified versioned upload metadata mismatch");
        var descriptor = new InternalFileDescriptor(asset.fileCode(), filenamePolicy.filename(asset.fileCode(), type), type,
                command.sizeBytes(), command.checksumSha256());
        return new VerifiedInternalArtifactUpload(this, asset, binding, metadata, descriptor,
                VerifiedInternalArtifactUpload.CompletionWindow.ORIGINAL_EXECUTION_RESULT, execution, verified);
    }

    /** A versioned observation is inert until the owning writeback transaction authorizes publication. */
    public InternalFileDescriptor finalizeVerifiedUpload(VerifiedInternalArtifactUpload verified,
            io.saasforge.file.port.SystemFileStorageProof publication) {
        if (verified == null || !verified.issuedBy(this) || verified.boundedVersion() == null
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly())
            throw new FileValidationException("Current owner transaction and versioned observation required");
        storageOwner.adoptBoundedUploadVersion(verified.boundedVersion(), publication, () -> {
            var asset = lockedUpload(verified.tenantId(), verified.sourceAppId(), verified.fileCode());
            if (!asset.equals(verified.asset()) || !verified.binding().equals(uploadBinding(asset, verified.sourceAppId())))
                throw new FileValidationException("Original upload changed after verification");
            requirePendingState(asset);
            String type = verified.metadata().contentType();
            fileRepository.saveAsset(asset.completeVersionedInternalUpload(verified.metadata(), verified.descriptor().filename(),
                    filenamePolicy.extension(type), verified.boundedVersion().version().objectVersion(), clock.instant()));
        });
        return verified.descriptor();
    }

    /** Metadata-only completion; the owning application repeats its own current execution fence in this transaction. */
    @Transactional
    public InternalFileDescriptor finalizeVerifiedUpload(VerifiedInternalArtifactUpload verified) {
        if (verified == null || !verified.issuedBy(this) || verified.boundedVersion() != null)
            throw new FileValidationException("Local upload verification required");
        var asset = lockedUpload(verified.tenantId(), verified.sourceAppId(), verified.fileCode());
        if (!verified.binding().equals(uploadBinding(asset, verified.sourceAppId())))
            throw new FileValidationException("Internal upload binding changed after verification");
        var original = verified.asset();
        String type = verified.metadata().contentType();
        if (asset.isAvailable()) {
            if (!asset.equals(original) && (original.isAvailable() || !asset.equals(original.completeInternalUpload(
                    verified.metadata(), filenamePolicy.filename(original.fileCode(), type), filenamePolicy.extension(type), asset.updatedAt()))))
                throw new FileValidationException("Internal upload changed after verification");
            return descriptor(asset);
        }
        if (!asset.equals(original)) throw new FileValidationException("Internal upload changed after verification");
        if(verified.window()==VerifiedInternalArtifactUpload.CompletionWindow.ORIGINAL_EXECUTION_RESULT)requirePendingState(asset);else requirePending(asset);
        var completed = asset.completeInternalUpload(verified.metadata(), filenamePolicy.filename(asset.fileCode(), type),
                filenamePolicy.extension(type), clock.instant());
        if (storageOwner == null) fileRepository.saveAsset(completed);
        else storageOwner.adoptExisting(asset, verified.actualExecution(), () -> fileRepository.saveAsset(completed));
        return descriptor(completed);
    }

    @Transactional
    public InternalFileDescriptor finalizeUpload(FinalizeInternalArtifactCommand command) {
        if (storageOwner != null) {
            var verified = storageOwner.outsideTransaction(() -> verifyUpload(command));
            return finalizeVerifiedUpload(verified);
        }
        var asset = lockedUpload(command.tenantId(), command.sourceAppId(), command.fileCode());
        String type = filenamePolicy.canonicalMimeType(command.contentType());
        requireText(command.checksumSha256(), "Artifact checksum required");
        if (asset.isAvailable()) {
            requireFinalizedMetadata(asset, type, command);
            return descriptor(asset);
        }
        requirePending(asset);
        ObjectMetadata metadata = verifyUploadedMetadata(asset, type, command);
        FileAsset completed = asset.completeInternalUpload(
                new ObjectMetadata(asset.objectKey(), type, command.sizeBytes(), command.checksumSha256()),
                filenamePolicy.filename(asset.fileCode(), type), filenamePolicy.extension(type), clock.instant());
        fileRepository.saveAsset(completed);
        return descriptor(completed);
    }

    private static void requireFinalizedMetadata(FileAsset asset, String type, FinalizeInternalArtifactCommand command) {
        if (!asset.contentType().equals(type) || asset.sizeBytes() != command.sizeBytes() || !Objects.equals(asset.checksumSha256(), command.checksumSha256()))
            throw new FileValidationException("Finalized artifact metadata conflicts");
    }

    private ObjectMetadata verifyUploadedMetadata(FileAsset asset, String type, FinalizeInternalArtifactCommand command) {
        return verifyUploadedMetadata(asset,type,command,false);
    }

    private ObjectMetadata verifyUploadedMetadata(FileAsset asset, String type, FinalizeInternalArtifactCommand command, boolean verifyActualBytes) {
        var actual = storageOwner == null ? null : io.saasforge.file.domain.StorageWriteObligation.Execution.system(
                command.tenantId(), command.sourceAppId(), command.executionReference());
        ObjectMetadata metadata = storageOwner == null ? storage.getObjectMetadata(asset.objectKey()) : storageOwner.metadata(asset, actual);
        if (metadata == null || metadata.sizeBytes() == null || command.sizeBytes() < 1 || command.sizeBytes() > asset.uploadMaximumBytes()
                || command.sizeBytes() != metadata.sizeBytes() || !asset.objectKey().equals(metadata.objectKey())
                || !type.equals(filenamePolicy.canonicalMimeType(metadata.contentType())))
            throw new FileValidationException("Uploaded artifact metadata mismatch");
        if(verifyActualBytes) {
            // Strict provider-owned bounded stream; never fall back to an unbounded download or trust client metadata.
            var content=readAndVerifyContent(storageOwner == null ? storage.openObjectBounded(asset.objectKey(),Math.toIntExact(command.sizeBytes()))
                    : storageOwner.openPending(asset, actual, Math.toIntExact(command.sizeBytes())),command.sizeBytes(),command.checksumSha256());
            if(metadata.checksumSha256()!=null && !metadata.checksumSha256().equals(content.checksumSha256()))
                throw new FileValidationException("Uploaded artifact checksum metadata mismatch");
            return new ObjectMetadata(asset.objectKey(),type,command.sizeBytes(),content.checksumSha256());
        }
        if(!Objects.equals(command.checksumSha256(),metadata.checksumSha256()))throw new FileValidationException("Uploaded artifact metadata mismatch");
        return new ObjectMetadata(asset.objectKey(), type, command.sizeBytes(), command.checksumSha256());
    }

    @Transactional
    public void cancelUpload(CancelInternalFileUploadCommand command) {
        var asset = lockedUpload(command.tenantId(), command.sourceAppId(), command.fileCode());
        var binding = uploadBinding(asset, command.sourceAppId());
        if (!Objects.equals(binding.boundExecutionReference(), command.executionReference())) throw new FileValidationException("Upload execution source mismatch");
        if (asset.isAvailable()) return;
        mutationGuards.forEach(guard -> guard.requireMutable(asset, binding, FileAccessAction.DELETE));
        fileRepository.saveAsset(asset.cancelUpload(clock.instant()));
        if (storageOwner != null) return; // Original URL/effect remains durable for retention and positive drain reconciliation.
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    cleanupCancelledUpload(asset.objectKey());
                }
            });
        } else {
            cleanupCancelledUpload(asset.objectKey());
        }
    }

    private void cleanupCancelledUpload(String objectKey) {
        try {
            storage.deleteObject(objectKey);
        } catch (RuntimeException unavailable) {
            // BLOCKED preserves a durable retry candidate for expiry cleanup.
        }
    }

    private FileAsset lockedUpload(Long tenantId, Long sourceAppId, String fileCode) {
        requireTenantId(tenantId);
        appContextResolver.requireAppContext(sourceAppId);
        var before = fileRepository.findAssetByCode(tenantId, fileCode).orElseThrow(() -> new FileNotFoundException(fileCode));
        if (storageOwner != null) storageOwner.lockOwner(before);
        var asset = fileRepository.findAssetByIdForUpdate(tenantId, before.fileId()).orElseThrow(() -> new FileNotFoundException(fileCode));
        uploadBinding(asset, sourceAppId);
        return asset;
    }

    private FileBinding uploadBinding(FileAsset asset, Long sourceAppId) {
        if (asset.uploadMaximumBytes() == null || asset.createdByType() != FileActorType.SYSTEM || asset.createdById() != null)
            throw new FileValidationException("Internal upload reservation required");
        var bindings = fileRepository.findBindingsByFileId(asset.tenantId(), sourceAppId, asset.fileId());
        if (bindings.size() != 1) throw new FileValidationException("Exact internal upload binding required");
        var binding = bindings.getFirst();
        if (!binding.sourceAppId().equals(sourceAppId) || !binding.tenantId().equals(asset.tenantId()) || !binding.fileId().equals(asset.fileId())
                || binding.unboundAt() != null || binding.boundByType() != FileActorType.SYSTEM || binding.boundById() != null
                || binding.boundExecutionReference() == null || binding.boundExecutionReference().isBlank())
            throw new FileValidationException("Internal upload scope or execution source mismatch");
        return binding;
    }

    private void requirePending(FileAsset asset) {
        requirePendingState(asset);
        if(!asset.uploadExpiresAt().isAfter(clock.instant()))throw new FileValidationException("Internal upload is not pending and unexpired");
    }

    private static void requirePendingState(FileAsset asset) {
        if(asset.status()!=FileAssetStatus.PENDING_UPLOAD || asset.uploadExpiresAt()==null)
            throw new FileValidationException("Internal upload is not pending");
    }

    /** Internal execution only, never exposed as a client upload endpoint. The exact target
     * binding identifies the persisted execution; its requester is a separate business fact. */
    @Transactional
    public InternalFileDescriptor createDirect(CreateInternalArtifactCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        Objects.requireNonNull(command.appContext(), "trusted App context is required for internal execution");
        return createDirect(command, null, null, false);
    }

    @Transactional
    public InternalFileDescriptor createDirectForExecution(CreateInternalArtifactCommand command) {
        return createDirect(command);
    }

    /** Publishes a local owner association inside the protected direct write's adoption transaction.
     * An already adopted File returns its original descriptor without republishing the association. */
    @Transactional
    public InternalFileDescriptor createOwnedDirectAndPublish(CreateInternalArtifactCommand command,
            Consumer<InternalFileDescriptor> publishOwner) {
        return createDirect(command, null, Objects.requireNonNull(publishOwner, "owner publication is required"), false);
    }

    /** Adopts an exact, confirmed original without target selection, reservation, or object-store access. */
    @Transactional
    public InternalFileDescriptor recoverConfirmedOwnedDirectAndPublish(CreateInternalArtifactCommand command,
            Consumer<InternalFileDescriptor> publishOwner) {
        return createDirect(command, null, Objects.requireNonNull(publishOwner, "owner publication is required"), true);
    }

    public boolean protectsOwnedDirect(String bizType, String bizRole) {
        return storageOwner != null && storageOwner.protectsDirect(bizType, bizRole);
    }

    /** Recover a managed result by its current owning execution before regenerating content. */
    public Optional<InternalFileDescriptor> recoverOwnedDirectForExecution(DirectFileStorageAuthority.Intent intent) {
        var binding = intent.binding();
        if (storageOwner == null || !storageOwner.protectsDirect(binding.bizType(), binding.bizRole(), intent.idempotencyKey())) return Optional.empty();
        validateTarget(binding);
        return Optional.ofNullable(storageOwner.recoverOwnedDirect(intent).adopted()).map(this::descriptor);
    }

    private InternalFileDescriptor createDirect(CreateInternalArtifactCommand command, Long systemActorId,
            Consumer<InternalFileDescriptor> publishOwner, boolean confirmedOnly) {
        Objects.requireNonNull(command, "command must not be null");
        requireTenantId(command.tenantId());
        validateTarget(command.targetBinding());
        validateSize(command.sizeBytes());
        requireText(command.idempotencyKey(), "idempotencyKey must not be blank");
        requireText(command.checksumSha256(), "checksumSha256 must not be blank");
        String canonicalType = filenamePolicy.canonicalMimeType(command.contentType());
        var binding = command.targetBinding();
        var execution = storageOwner == null ? null : Execution.system(command.tenantId(), command.appContext().appId(), command.executionReference());
        DirectFileStorageAuthority.Intent owned = null;
        StorageWriteObligation reserved = null;
        if (storageOwner != null && storageOwner.protectsDirect(binding.bizType(), binding.bizRole(), command.idempotencyKey())) {
            owned = new DirectFileStorageAuthority.Intent(execution, binding, command.idempotencyKey(),
                    new DirectFileStorageAuthority.Content(canonicalType, command.sizeBytes(), command.checksumSha256()),
                    command.storageProof(), command.storagePurpose());
            var original = storageOwner.recoverOwnedDirect(owned, confirmedOnly);
            if (original.adopted() != null) return descriptor(original.adopted());
            reserved = original.original();
        } else {
            if (publishOwner != null) throw new FileAccessDeniedException("Protected direct File publication required");
            if (storageOwner != null) {
                var original = storageOwner.recoverDirect(execution, command.idempotencyKey(), canonicalType, command.sizeBytes(),
                        command.checksumSha256(), binding.bizType(), binding.bizId(), binding.bizRole());
                if (original.isPresent()) return matchingDirectArtifactDescriptor(command, original.get(), canonicalType);
            }
            FileAsset existing = fileRepository.findAssetByIdempotencyKey(
                    command.tenantId(), FileActorType.SYSTEM, systemActorId, command.idempotencyKey()
            ).orElse(null);
            if (existing != null) {
                if (storageOwner != null) storageOwner.original(existing);
                return matchingDirectArtifactDescriptor(command, existing, canonicalType);
            }
        }
        var identity = reserved == null ? null : reserved.identity();
        if (confirmedOnly && identity == null) throw new FileAccessDeniedException("Confirmed original direct File write required");
        VerifiedContent verifiedContent = confirmedOnly ? null : readAndVerifyContent(
                command.content(), command.sizeBytes(), command.checksumSha256());
        String checksum = confirmedOnly ? identity.checksumSha256() : verifiedContent.checksumSha256();
        String fileCode = identity == null ? fileCodeGenerator.nextFileCode() : identity.fileCode();
        String objectKey = identity == null ? objectKeyFactory.objectKey(String.valueOf(command.tenantId()), fileCode, "artifact") : identity.objectKey();
        Instant now = clock.instant();
        var target = reserved != null ? reserved.target() : storageOwner == null ? null : storageOwner.selectTarget(execution);
        Long fileId = identity == null ? idSupplier.get() : identity.fileId();
        FileAsset asset = FileAsset.availableDirect(fileId, command.tenantId(), fileCode, filenamePolicy.filename(fileCode, canonicalType), canonicalType, filenamePolicy.extension(canonicalType),
                command.sizeBytes(), checksum, FileStorageOwner.assetProvider(target, properties.getStorage()),
                FileStorageOwner.assetBucket(target, properties.getStorage()),
                objectKey, command.idempotencyKey(), io.saasforge.file.domain.FileSensitivityLevel.RESTRICTED, FileActorType.SYSTEM, systemActorId, now);
        if (storageOwner != null) {
            Long bindingId = identity == null ? idSupplier.get() : identity.bindingId();
            var originalBinding = binding(bindingId, asset, command.appContext().appId(), binding.bizType(),
                    binding.bizId(), binding.bizRole(), command.executionReference(), now);
            Runnable publish = () -> {
                fileRepository.saveAsset(asset);
                fileRepository.saveBinding(originalBinding);
                if (publishOwner != null) publishOwner.accept(descriptor(asset));
            };
            if (owned == null) {
                storageOwner.writeDirect(asset, originalBinding, execution, target, new ByteArrayInputStream(verifiedContent.content()),
                        command.storageProof(), command.storagePurpose(), publish);
            } else if (confirmedOnly) {
                storageOwner.adoptConfirmedOwnedDirect(originalBinding, reserved, owned, publish);
            } else {
                storageOwner.writeOwnedDirect(asset, originalBinding, target, new ByteArrayInputStream(verifiedContent.content()),
                        owned, reserved, publishOwner != null, publish);
            }
            return descriptor(asset);
        }
        AtomicBoolean cleanupRequired = new AtomicBoolean();
        try {
            storage.putObject(new PutObjectRequest(fileCode, objectKey, canonicalType, command.sizeBytes(), asset.checksumSha256(),
                    new ByteArrayInputStream(verifiedContent.content())));
            registerRollbackObjectCleanup(objectKey, cleanupRequired);
            fileRepository.saveAsset(asset);
            fileRepository.saveBinding(new FileBinding(idSupplier.get(), asset.tenantId(), command.appContext().appId(), asset.fileId(), command.targetBinding().bizType(), command.targetBinding().bizId(), command.targetBinding().bizRole(), FileVisibility.COMPLIANCE, 0, FileActorType.SYSTEM, systemActorId, now, null, command.executionReference(), null, null, null));
            return descriptor(asset);
        } catch (RuntimeException exception) {
            deleteObjectOnce(objectKey, cleanupRequired);
            throw exception;
        }
    }

    @Transactional
    public void deleteExclusive(DeleteExclusiveInternalArtifactsCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        requireTenantId(command.tenantId());
        appContextResolver.requireAppContext(command.sourceAppId());
        if (command.artifactRoles().isEmpty()) {
            throw new FileValidationException("artifactRoles must not be empty");
        }
        command.artifactRoles().forEach(role -> artifactPolicies.requireDeletable(command.bizType(), role));
        Instant now = clock.instant();
        List<FileAsset> assets = fileRepository.findAssetsByBizRef(command.tenantId(), command.sourceAppId(), command.bizType(), command.bizId());
        for (FileAsset candidate : assets) {
            FileAsset asset = fileRepository.findAssetByIdForUpdate(command.tenantId(), candidate.fileId()).orElse(null);
            if (asset == null) {
                continue;
            }
            List<FileBinding> activeBindings = fileRepository.findAllActiveBindingsByFileIdForInternalExecution(command.tenantId(), asset.fileId());
            boolean selected = activeBindings.stream().anyMatch(binding -> binding.matchesRole(
                    command.bizType(), command.bizId(), binding.bizRole()) && command.artifactRoles().contains(binding.bizRole()));
            if (!selected) {
                continue;
            }
            if (activeBindings.isEmpty() || activeBindings.stream().anyMatch(binding -> !binding.sourceAppId().equals(command.sourceAppId()) || !binding.matches(
                    command.bizType(), command.bizId()) || !command.artifactRoles().contains(binding.bizRole()))) {
                throw new FileAccessDeniedException("internal artifact has a shared or unselected active binding");
            }
            activeBindings.forEach(binding -> mutationGuards.forEach(guard -> guard.requireMutable(asset, binding, FileAccessAction.DELETE)));
            activeBindings.stream().map(binding -> binding.unbind(FileActorType.SYSTEM, null, command.executionReference(), now)).forEach(fileRepository::saveBinding);
            fileRepository.saveAssetForObjectDeletion(asset.delete(now), command.sourceAppId());
        }
    }

    private InternalFileDescriptor matchingDirectArtifactDescriptor(
            CreateInternalArtifactCommand command,
            FileAsset existing,
            String canonicalType
    ) {
        boolean metadataMatches = existing.isAvailable()
                && Objects.equals(existing.contentType(), canonicalType)
                && existing.sizeBytes() == command.sizeBytes()
                && existing.checksumSha256() != null
                && existing.checksumSha256().equalsIgnoreCase(command.checksumSha256());
        boolean bindingMatches = fileRepository.hasActiveBinding(command.tenantId(), command.appContext().appId(), existing.fileId(), command.targetBinding().bizType(), command.targetBinding().bizId(), command.targetBinding().bizRole());
        if (!metadataMatches || !bindingMatches) {
            throw new FileValidationException("idempotencyKey conflicts with an existing internal artifact");
        }
        return descriptor(existing);
    }

    private void validateTarget(ExpectedFileBinding target) {
        if (target == null) {
            throw new FileValidationException("internal artifact target must not be null");
        }
        artifactPolicies.requireCreatable(target.bizType(), target.bizRole());
    }

    private void validateSize(long sizeBytes) {
        if (sizeBytes < 1 || sizeBytes > properties.getMaxSizeBytes()) {
            throw new FileValidationException("internal artifact size exceeds configured limit");
        }
    }

    private static void requireTenantId(Long tenantId) {
        if (tenantId == null || tenantId < 1) {
            throw new FileValidationException("tenantId must be positive");
        }
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new FileValidationException(message);
        }
    }

    private FileBinding binding(FileAsset asset, Long sourceAppId, String bizType, String bizId, String bizRole, String executionReference, Instant now) {
        return binding(idSupplier.get(), asset, sourceAppId, bizType, bizId, bizRole, executionReference, now);
    }

    private static FileBinding binding(Long bindingId, FileAsset asset, Long sourceAppId, String bizType, String bizId,
            String bizRole, String executionReference, Instant now) {
        return new FileBinding(bindingId, asset.tenantId(), sourceAppId, asset.fileId(), bizType, bizId, bizRole,
                FileVisibility.COMPLIANCE, 0, FileActorType.SYSTEM, null, now, null, executionReference, null, null, null);
    }

    private InternalFileDescriptor descriptor(FileAsset asset) {
        return new InternalFileDescriptor(asset.fileCode(), asset.originalFilename(), asset.contentType(), asset.sizeBytes(),
                asset.checksumSha256());
    }

    private static Instant min(Instant first, Instant second) {
        return first.isBefore(second) ? first : second;
    }

    private static MessageDigest sha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private VerifiedContent readAndVerifyContent(InputStream input, long expectedSize, String expectedChecksum) {
        Objects.requireNonNull(input, "content must not be null");
        requireText(expectedChecksum, "checksumSha256 must not be blank");
        try (InputStream source = input;
             ByteArrayOutputStream content = new ByteArrayOutputStream((int) Math.min(expectedSize, 8192L))) {
            byte[] buffer = new byte[8192];
            MessageDigest digest = sha256Digest();
            long total = 0;
            int read;
            while ((read = source.read(buffer)) != -1) {
                total += read;
                if (total > expectedSize) {
                    throw new FileValidationException("direct artifact content exceeds declared size");
                }
                content.write(buffer, 0, read);
                digest.update(buffer, 0, read);
            }
            if (total != expectedSize) {
                throw new FileValidationException("direct artifact content size does not match declaration");
            }
            byte[] verified = content.toByteArray();
            String checksum = java.util.HexFormat.of().formatHex(digest.digest());
            if (!expectedChecksum.equalsIgnoreCase(checksum)) {
                throw new FileValidationException("direct artifact checksum does not match declaration");
            }
            return new VerifiedContent(verified, checksum);
        } catch (IOException exception) {
            throw new FileStorageException("failed to read direct artifact content", exception);
        }
    }

    private void registerRollbackObjectCleanup(String objectKey, AtomicBoolean cleanupRequired) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != TransactionSynchronization.STATUS_COMMITTED) {
                    deleteObjectOnce(objectKey, cleanupRequired);
                }
            }
        });
    }

    private void deleteObjectOnce(String objectKey, AtomicBoolean cleanupRequired) {
        if (!cleanupRequired.compareAndSet(false, true)) {
            return;
        }
        try {
            storage.deleteObject(objectKey);
        } catch (RuntimeException ignored) {
            // Preserve the original persistence failure.
        }
    }

    private record VerifiedContent(byte[] content, String checksumSha256) {
    }
}
