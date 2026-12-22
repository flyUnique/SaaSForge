package io.saasforge.file.application;

import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileAssetStatus;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.domain.StorageWriteObligation;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.port.DirectFileStorageAuthority;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.FileMutationGuard;
import io.saasforge.file.port.GetObjectResponse;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.PresignedAccessRequest;
import io.saasforge.file.port.PresignedAccessResponse;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PresignedUploadResponse;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.file.port.SystemFileStorageProof;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TraceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public class FileApplicationService {

    private static final Logger log = LoggerFactory.getLogger(FileApplicationService.class);

    private final FileStorageOwner storageOwner;
    private final FileRepository repository;
    private final ObjectStoragePort storage;
    private final Supplier<Long> idSupplier;
    private final FileCodeGenerator fileCodeGenerator;
    private final Clock clock;
    private final FileProperties properties;
    private final FileObjectKeyFactory objectKeyFactory;
    private final List<FileMutationGuard> mutationGuards;

    public FileApplicationService(
            FileRepository repository,
            ObjectStoragePort storage,
            Supplier<Long> idSupplier,
            FileCodeGenerator fileCodeGenerator,
            Clock clock,
            FileProperties properties,
            List<FileMutationGuard> mutationGuards
    ) {
        this(repository, storage, idSupplier, fileCodeGenerator, clock, properties, mutationGuards, null);
    }

    public FileApplicationService(FileRepository repository, ObjectStoragePort storage, Supplier<Long> idSupplier,
            FileCodeGenerator fileCodeGenerator, Clock clock, FileProperties properties,
            List<FileMutationGuard> mutationGuards, FileStorageOwner storageOwner) {
        this.storageOwner = storageOwner;
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.storage = Objects.requireNonNull(storage, "storage must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.fileCodeGenerator = Objects.requireNonNull(fileCodeGenerator, "fileCodeGenerator must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.mutationGuards = List.copyOf(mutationGuards);
        this.objectKeyFactory = new FileObjectKeyFactory(properties, clock);
    }

    public boolean usesScopedStorageDispatch() {
        return storageOwner != null && storage.confirmsScopedDispatch();
    }

    /** Recovers an already adopted, confirmed output under its original application ownership. */
    public Optional<FileAsset> recoverAdoptedOwnedDirectBeforeContent(DirectFileStorageAuthority.Intent intent) {
        if (!usesScopedStorageDispatch()) throw new FileAccessDeniedException("FILE_STORAGE_AUTHORITY_DENIED");
        return storageOwner.recoverAdoptedOwnedDirectBeforeContent(intent);
    }

    public PresignedFileUploadResult createPresignedUpload(CreatePresignedFileUploadCommand command) {
        requireOrdinaryUploadVisibility(command.visibility());
        requireAllowedSize(command.sizeBytes());
        FileVisibility visibility = command.visibility();
        Instant now = clock.instant();
        String fileCode = fileCodeGenerator.nextFileCode();
        String extension = FileObjectKeyFactory.extensionOf(command.filename());
        String objectKey = objectKeyFactory.objectKey(command.context().tenantContext().tenantCode(), fileCode, extension);
        Instant expiresAt = now.plus(properties.getPresignedUploadTtl());
        var execution = storageExecution(command.context());
        var target = storageOwner == null ? null : storageOwner.selectTarget(execution);
        FileAsset asset = FileAsset.pendingPresigned(
                idSupplier.get(),
                command.context().tenantId(),
                fileCode,
                command.filename(),
                command.contentType(),
                extension,
                command.sizeBytes(),
                command.checksumSha256(),
                FileStorageOwner.assetProvider(target, properties.getStorage()),
                FileStorageOwner.assetBucket(target, properties.getStorage()),
                objectKey,
                expiresAt,
                command.idempotencyKey(),
                command.sensitivityLevel(),
                actorType(command.context()),
                command.context().actor().actorId(),
                now
        );
        var originalBinding = binding(command, asset, visibility, now);
        var request = new PresignedUploadRequest(fileCode, objectKey, command.contentType(), command.sizeBytes(), command.checksumSha256(), expiresAt);
        PresignedUploadResponse response;
        if (storageOwner != null) {
            response = storageOwner.createPresigned(asset, originalBinding,
                    execution, target, request, () -> {
                        repository.saveAsset(asset);
                        repository.saveBinding(originalBinding);
                    });
        } else {
            repository.saveAsset(asset);
            repository.saveBinding(originalBinding);
            response = storage.createPresignedUpload(request);
        }
        logFileOperation(
                command.context(),
                asset,
                "filePresignedUploadCreated",
                command.bizType(),
                command.bizId(),
                command.bizRole(),
                visibility
        );
        return new PresignedFileUploadResult(
                fileCode,
                response.uploadMethod(),
                response.uploadUrl(),
                response.headers(),
                response.expiresAt(),
                command.sizeBytes()
        );
    }

    public FileAsset completeUpload(CompleteFileUploadCommand command) {
        actorType(command.context());
        FileAsset asset = repository.findAssetByCode(command.context().tenantId(), command.fileCode())
                .orElseThrow(() -> new FileNotFoundException(command.fileCode()));
        requireAppBinding(command.context().tenantId(), command.context().appId(), asset);
        requireGenericFileAccess(command.context(), asset);
        if (asset.uploadMode() != io.saasforge.file.domain.FileUploadMode.PRESIGNED || asset.uploadMaximumBytes() != null)
            throw new FileValidationException("Only ordinary presigned uploads use external completion");
        if (storageOwner != null) {
            var predecessor = storageOwner.completeLegacyUpload(asset, storageExecution(command.context()),
                    command.checksumSha256(), clock);
            if (predecessor.isPresent()) {
                var completed = predecessor.orElseThrow();
                return asset.isAvailable() ? completed : logCompletedUpload(command, completed);
            }
        }
        if (asset.uploadExpiresAt() != null && clock.instant().isAfter(asset.uploadExpiresAt())) {
            throw new FileValidationException("upload expired: " + command.fileCode());
        }
        var execution = storageOwner == null ? null : storageExecution(command.context());
        var verified = storageOwner == null ? null : storageOwner.verifyPresignedVersion(asset, execution).orElse(null);
        ObjectMetadata metadata = verified != null ? verified.metadata() : storageOwner == null
                ? storage.getObjectMetadata(asset.objectKey()) : storageOwner.metadata(asset, execution);
        validateMetadata(asset, metadata, verified == null ? command.checksumSha256() : null);
        if (verified != null && command.checksumSha256() != null && !command.checksumSha256().isBlank()
                && !command.checksumSha256().equals(metadata.checksumSha256()))
            throw new FileValidationException("uploaded object checksum mismatch: " + command.fileCode());
        FileAsset completed = verified == null ? asset.complete(metadata, clock.instant())
                : asset.completeVersionedUpload(metadata, verified.objectVersion(), clock.instant());
        if (storageOwner == null) repository.saveAsset(completed);
        else {
            Runnable publish = () -> {
                var locked = repository.findAssetByIdForUpdate(asset.tenantId(), asset.fileId()).orElseThrow();
                if (!locked.equals(asset)) throw new FileValidationException("Upload changed before completion");
                repository.saveAsset(completed);
            };
            if (verified == null) {
                storageOwner.observe(asset, metadata, execution);
                storageOwner.adoptExisting(asset, execution, publish);
            } else {
                storageOwner.adoptPresignedVersion(asset, verified, execution, publish);
            }
        }
        return logCompletedUpload(command, completed);
    }

    private FileAsset logCompletedUpload(CompleteFileUploadCommand command, FileAsset completed) {
        log.info(
                "fileUploadCompleted tenantId={} fileCode={} status={} sensitivity={} traceId={}",
                completed.tenantId(),
                completed.fileCode(),
                completed.status(),
                completed.sensitivityLevel(),
                command.context().traceId()
        );
        return completed;
    }

    public FileAsset directUpload(DirectFileUploadCommand command) {
        requireOrdinaryUploadVisibility(command.visibility());
        requireAllowedSize(command.sizeBytes());
        if (storageOwner != null) storageOwner.requireOrdinaryDirect(command.bizType(), command.bizRole(), command.idempotencyKey());
        var proof = command.storageProof();
        if (proof != null) requireInternalUploadActor(command.context());
        DirectUploadContent uploadContent = proof == null ? directUploadContent(command) : verifyOwnedDirectContent(command);
        if (storageOwner != null) {
            var recovered = storageOwner.recoverDirect(storageExecution(command.context()),
                    command.idempotencyKey(), command.contentType(), command.sizeBytes(), uploadContent.checksumSha256(), command.bizType(), command.bizId(), command.bizRole());
            if (recovered.isPresent()) return recovered.get();
        }
        FileVisibility visibility = command.visibility();
        Instant now = clock.instant();
        String fileCode = fileCodeGenerator.nextFileCode();
        String extension = FileObjectKeyFactory.extensionOf(command.filename());
        String objectKey = objectKeyFactory.objectKey(command.context().tenantContext().tenantCode(), fileCode, extension);
        var execution = storageExecution(command.context());
        var target = storageOwner == null ? null : storageOwner.selectTarget(execution);
        FileAsset asset = FileAsset.availableDirect(
                idSupplier.get(),
                command.context().tenantId(),
                fileCode,
                command.filename(),
                command.contentType(),
                extension,
                command.sizeBytes(),
                uploadContent.checksumSha256(),
                FileStorageOwner.assetProvider(target, properties.getStorage()),
                FileStorageOwner.assetBucket(target, properties.getStorage()),
                objectKey,
                command.idempotencyKey(),
                command.sensitivityLevel(),
                actorType(command.context()),
                command.context().actor().actorId(),
                now
        );
        var originalBinding = binding(command, asset, visibility, now);
        if (storageOwner != null) {
            storageOwner.writeDirect(asset, originalBinding, execution, target,
                    uploadContent.inputStream(), proof, command.filePurpose(), () -> {
                        repository.saveAsset(asset);
                        repository.saveBinding(originalBinding);
                    });
        } else {
            storage.putObject(new PutObjectRequest(fileCode, objectKey, command.contentType(), command.sizeBytes(),
                    uploadContent.checksumSha256(), uploadContent.inputStream()));
            repository.saveAsset(asset);
            repository.saveBinding(originalBinding);
        }
        logFileOperation(
                command.context(),
                asset,
                "fileDirectUploadCompleted",
                command.bizType(),
                command.bizId(),
                command.bizRole(),
                visibility
        );
        return asset;
    }

    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public FileAsset reserveInternalDirectUpload(ReserveFileUploadCommand command) {
        requireInternalUploadTransaction();
        requireInternalUploadActor(command.context());
        requireAllowedSize(command.sizeBytes());
        FileVisibility visibility = command.visibility();
        var reference = command.binding();
        if (storageOwner != null) storageOwner.requireOrdinaryDirect(reference.bizType(), reference.bizRole(), command.idempotencyKey());
        var existing = repository.findAssetByIdempotencyKey(command.context().tenantId(), FileActorType.SYSTEM, null, command.idempotencyKey());
        if (existing.isPresent()) {
            var asset = requireInternalUploadReference(command.context(), existing.get().fileCode(), reference, false);
            if (storageOwner != null) storageOwner.original(asset);
            var bindings = repository.findBindingsByFileId(command.context().tenantId(), command.context().appId(), asset.fileId());
            var original = bindings.stream().filter(binding -> binding.matchesRole(reference.bizType(), reference.bizId(), reference.bizRole()))
                    .findFirst().orElseThrow(() -> new FileAccessDeniedException("Reserved upload binding missing"));
            if (!asset.originalFilename().equals(command.filename()) || !asset.contentType().equals(command.contentType())
                    || !asset.sizeBytes().equals(command.sizeBytes()) || !asset.checksumSha256().equals(command.checksumSha256())
                    || asset.sensitivityLevel() != command.sensitivity() || original.visibility() != visibility)
                throw new FileValidationException("Reserved upload identity conflict");
            return asset;
        }
        Instant now = clock.instant();
        String code = fileCodeGenerator.nextFileCode();
        String extension = FileObjectKeyFactory.extensionOf(command.filename());
        var execution = storageExecution(command.context());
        var target = storageOwner == null ? null : storageOwner.selectTarget(execution);
        var asset = FileAsset.pendingDirect(idSupplier.get(), command.context().tenantId(), code, command.filename(), command.contentType(),
                extension, command.sizeBytes(), command.checksumSha256(), FileStorageOwner.assetProvider(target, properties.getStorage()), FileStorageOwner.assetBucket(target, properties.getStorage()),
                objectKeyFactory.objectKey(command.context().tenantContext().tenantCode(), code, extension), command.idempotencyKey(),
                command.sensitivity(), FileActorType.SYSTEM, null, now);
        var originalBinding = new FileBinding(idSupplier.get(), command.context().tenantId(), command.context().appId(), asset.fileId(),
                reference.bizType(), reference.bizId(), reference.bizRole(), visibility, 0, FileActorType.SYSTEM, null, now, null,
                command.context().executionReference(), null, null, null);
        Runnable publish = () -> {
            repository.saveAsset(asset);
            repository.saveBinding(originalBinding);
        };
        if (storageOwner != null) storageOwner.reservePending(asset, originalBinding,
                execution, io.saasforge.file.domain.StorageWriteObligation.Mode.DIRECT, target, publish);
        else publish.run();
        return asset;
    }

    public enum ReservedInternalUploadState { CONFIRMED, NOT_STARTED, UNCONFIRMED }

    /** Reuses the original File proof after a caller lost its acknowledgment. */
    public ReservedInternalUploadState inspectReservedInternalUpload(SecurityContext context, String fileCode,
            ExpectedFileBinding reference) {
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new FileValidationException("Reserved upload inspection must run outside transaction");
        var asset = requireInternalUploadReference(context,fileCode,reference,false);
        if (asset.isAvailable()) return ReservedInternalUploadState.CONFIRMED;
        if (storageOwner != null) return storageOwner.inspectReservedDirect(asset,storageExecution(context));
        var metadata = storage.getObjectMetadata(asset.objectKey());
        return metadata != null && asset.objectKey().equals(metadata.objectKey())
                && asset.contentType().equals(metadata.contentType()) && asset.sizeBytes().equals(metadata.sizeBytes())
                && asset.checksumSha256().equals(metadata.checksumSha256())
                ? ReservedInternalUploadState.CONFIRMED : ReservedInternalUploadState.UNCONFIRMED;
    }

    public void writeReservedInternalUpload(SecurityContext context, String fileCode, ExpectedFileBinding reference, byte[] bytes) {
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new FileValidationException("Reserved upload storage write must run outside transaction");
        var asset = requireInternalUploadReference(context, fileCode, reference, false);
        if (bytes == null || bytes.length != asset.sizeBytes() || !sha256(bytes).equals(asset.checksumSha256()))
            throw new FileValidationException("Reserved upload content mismatch");
        if (asset.isAvailable()) return;
        if (storageOwner != null) {
            storageOwner.writeReserved(asset, storageExecution(context), new ByteArrayInputStream(bytes));
            if (!asset.equals(requireInternalUploadReference(context, fileCode, reference, false)))
                throw new FileValidationException("Reserved upload changed during storage write");
            return;
        }
        try {
            storage.putObject(new PutObjectRequest(fileCode, asset.objectKey(), asset.contentType(), asset.sizeBytes(),
                    asset.checksumSha256(), new ByteArrayInputStream(bytes)));
        } catch (RuntimeException unavailable) {
            throw new FileStorageException("Reserved upload storage write failed", null);
        }
        if (!asset.equals(requireInternalUploadReference(context, fileCode, reference, false)))
            throw new FileValidationException("Reserved upload changed during storage write");
    }

    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public FileAsset completeReservedInternalUpload(SecurityContext context, String fileCode, ExpectedFileBinding reference) {
        requireInternalUploadTransaction();
        var asset = requireInternalUploadReference(context, fileCode, reference, storageOwner == null);
        if (asset.isAvailable()) return asset;
        var completed = asset.complete(new ObjectMetadata(asset.objectKey(), asset.contentType(), asset.sizeBytes(), asset.checksumSha256()), clock.instant());
        if (storageOwner != null) {
            storageOwner.adoptExisting(asset, storageExecution(context), () -> {
                if (!asset.equals(requireInternalUploadReference(context, fileCode, reference, true)))
                    throw new FileValidationException("Reserved upload changed before adoption");
                repository.saveAsset(completed);
            });
        } else repository.saveAsset(completed);
        return completed;
    }

    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public FileAsset completeReservedInternalUploadReplacingActiveRole(SecurityContext context, String fileCode, ExpectedFileBinding reference) {
        requireInternalUploadTransaction();
        requireInternalUploadActor(context);
        repository.lockActiveRole(context.tenantId(), context.appId(), reference.bizType(), reference.bizId(), reference.bizRole());
        var current = requireInternalUploadReference(context, fileCode, reference, false);
        if (current.isAvailable()) return requireInternalUploadReference(context, fileCode, reference, true);
        if (storageOwner != null) storageOwner.lockOwner(current);
        var previous = new java.util.ArrayList<FileBinding>();
        var candidates = repository.findActiveBindingsByBizRef(context.tenantId(), context.appId(), reference.bizType(), reference.bizId()).stream()
                .filter(binding -> binding.matchesRole(reference.bizType(), reference.bizId(), reference.bizRole()))
                .toList();
        var lockedCandidates = lockMutationBindings(context.tenantId(), context.appId(), candidates);
        Instant now = clock.instant();
        for (var binding : lockedCandidates) {
            if (binding.fileId().equals(current.fileId())) continue;
            var asset = repository.findAssetById(context.tenantId(), binding.fileId()).orElseThrow(() -> new FileAccessDeniedException("Active role file unavailable"));
            if (!asset.isAvailable()) continue;
            mutationGuards.forEach(guard -> guard.requireMutable(asset, binding, FileAccessAction.REPLACE));
            previous.add(binding);
        }
        var completed = completeReservedInternalUpload(context, fileCode, reference);
        previous.stream().map(binding -> binding.unbind(FileActorType.SYSTEM, null, context.executionReference(), now)).forEach(repository::saveBinding);
        return completed;
    }

    private FileAsset requireInternalUploadReference(SecurityContext context, String fileCode, ExpectedFileBinding reference, boolean lock) {
        requireInternalUploadActor(context);
        var before = repository.findAssetByCode(context.tenantId(), fileCode).orElseThrow(() -> new FileNotFoundException(fileCode));
        if (lock && storageOwner != null) storageOwner.lockOwner(before);
        var asset = lock ? repository.findAssetByIdForUpdate(context.tenantId(), before.fileId()).orElseThrow(() -> new FileNotFoundException(fileCode)) : before;
        if (asset.createdByType() != FileActorType.SYSTEM || asset.createdById() != null || asset.uploadMode() != io.saasforge.file.domain.FileUploadMode.DIRECT
                || (asset.status() != FileAssetStatus.PENDING_UPLOAD && !asset.isAvailable())) throw new FileAccessDeniedException("Internal reserved upload unavailable");
        requireAllowedSize(asset.sizeBytes());
        var ownedBinding = repository.findBindingsByFileId(context.tenantId(), context.appId(), asset.fileId()).stream()
                .filter(value -> value.matchesRole(reference.bizType(), reference.bizId(), reference.bizRole()))
                .filter(value -> value.sourceAppId().equals(context.appId()) && value.tenantId().equals(context.tenantId()))
                .findFirst().orElseThrow(() -> new FileAccessDeniedException("Internal reserved upload binding unavailable"));
        requireOriginalSystemExecution(context, ownedBinding);
        return asset;
    }

    private static void requireInternalUploadActor(SecurityContext context) {
        if (context == null || context.actor().actorType() != PrincipalType.SYSTEM || context.actor().actorId() != null
                || context.authMethod() != io.saasforge.security.AuthenticationMethod.SYSTEM_EXECUTION
                || context.executionReference() == null || context.executionReference().isBlank())
            throw new FileAccessDeniedException("Internal reserved upload requires explicit SYSTEM execution");
    }

    private static void requireInternalUploadTransaction() {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new FileValidationException("Internal upload identity changes require a transaction");
    }

    private static void requireOriginalSystemExecution(SecurityContext context, FileBinding binding) {
        if (binding.boundByType() != FileActorType.SYSTEM || binding.boundById() != null
                || !Objects.equals(context.executionReference(), binding.boundExecutionReference()))
            throw new FileAccessDeniedException("Only the original SYSTEM execution may manage the upload");
    }

    @org.springframework.transaction.annotation.Transactional
    public FileAsset directUploadReplacingActiveRole(DirectFileUploadCommand command) {
        requireOrdinaryUploadVisibility(command.visibility());
        requireAllowedSize(command.sizeBytes());
        boolean owned = storageOwner != null && storageOwner.protectsDirect(command.bizType(), command.bizRole(), command.idempotencyKey());
        if (owned && command.storageProof() == null) throw new FileAccessDeniedException("FILE_STORAGE_AUTHORITY_DENIED");
        DirectUploadContent uploadContent = directUploadContent(command);
        var execution = storageExecution(command.context());
        DirectFileStorageAuthority.Intent intent = null;
        StorageWriteObligation original = null;
        if (owned) {
            var binding = new ExpectedFileBinding(command.bizType(), command.bizId(), command.bizRole());
            var content = new DirectFileStorageAuthority.Content(command.contentType(), command.sizeBytes(), uploadContent.checksumSha256());
            intent = new DirectFileStorageAuthority.Intent(execution, binding, command.idempotencyKey(), content,
                    command.storageProof(), command.filePurpose());
            var recovered = storageOwner.recoverOwnedDirect(intent);
            if (recovered.adopted() != null) return recovered.adopted();
            original = recovered.original();
        } else if (storageOwner != null) {
            var recovered = storageOwner.recoverDirect(execution,
                    command.idempotencyKey(), command.contentType(), command.sizeBytes(), uploadContent.checksumSha256(), command.bizType(), command.bizId(), command.bizRole());
            if (recovered.isPresent()) return recovered.get();
        }
        FileVisibility visibility = command.visibility();
        Instant now = clock.instant();
        var identity = original == null ? null : original.identity();
        String fileCode = identity == null ? fileCodeGenerator.nextFileCode() : identity.fileCode();
        String extension = FileObjectKeyFactory.extensionOf(command.filename());
        String objectKey = identity == null
                ? objectKeyFactory.objectKey(command.context().tenantContext().tenantCode(), fileCode, extension) : identity.objectKey();
        var target = original != null ? original.target() : storageOwner == null ? null : storageOwner.selectTarget(execution);
        FileAsset asset = FileAsset.availableDirect(
                identity == null ? idSupplier.get() : identity.fileId(),
                command.context().tenantId(),
                fileCode,
                command.filename(),
                command.contentType(),
                extension,
                command.sizeBytes(),
                uploadContent.checksumSha256(),
                FileStorageOwner.assetProvider(target, properties.getStorage()),
                FileStorageOwner.assetBucket(target, properties.getStorage()),
                objectKey,
                command.idempotencyKey(),
                command.sensitivityLevel(),
                actorType(command.context()),
                command.context().actor().actorId(),
                now
        );
        var originalBinding = binding(command, asset, visibility, now, identity == null ? idSupplier.get() : identity.bindingId());
        if (storageOwner != null) {
            Runnable publish = () -> {
                repository.saveAsset(asset);
                unbindActiveRole(command.context(), command.bizType(), command.bizId(), command.bizRole(), FileAccessAction.REPLACE);
                repository.saveBinding(originalBinding);
            };
            if (owned) {
                storageOwner.writeOwnedDirectReplacingActiveRole(asset, originalBinding, target, uploadContent.inputStream(), intent, original, publish);
            } else {
                storageOwner.writeDirect(asset, originalBinding, execution, target, uploadContent.inputStream(),
                        command.storageProof(), command.filePurpose(), publish);
            }
        } else {
            storage.putObject(new PutObjectRequest(fileCode, objectKey, command.contentType(), command.sizeBytes(),
                    uploadContent.checksumSha256(), uploadContent.inputStream()));
            repository.saveAsset(asset);
            unbindActiveRole(command.context(), command.bizType(), command.bizId(), command.bizRole(), FileAccessAction.REPLACE);
            repository.saveBinding(originalBinding);
        }
        logFileOperation(
                command.context(),
                asset,
                "fileDirectUploadReplacedActiveRole",
                command.bizType(),
                command.bizId(),
                command.bizRole(),
                visibility
        );
        return asset;
    }

    @org.springframework.transaction.annotation.Transactional
    public void unbindActiveRole(SecurityContext context, String bizType, String bizId, String bizRole) {
        unbindActiveRole(context, bizType, bizId, bizRole, FileAccessAction.DELETE);
    }

    private void unbindActiveRole(SecurityContext context, String bizType, String bizId, String bizRole,
            FileAccessAction action) {
        Objects.requireNonNull(context, "context must not be null");
        requireText(bizType, "bizType must not be blank");
        requireText(bizId, "bizId must not be blank");
        requireText(bizRole, "bizRole must not be blank");
        Instant now = clock.instant();
        List<FileBinding> candidates = repository.findActiveBindingsByBizRef(context.tenantId(), context.appId(), bizType, bizId).stream()
                .filter(binding -> binding.matchesRole(bizType, bizId, bizRole)).toList();
        var active = lockMutationBindings(context.tenantId(), context.appId(), candidates);
        for (var binding : active) {
            var asset = repository.findAssetById(context.tenantId(), binding.fileId()).orElseThrow();
            mutationGuards.forEach(guard -> {
                if (action==FileAccessAction.DELETE) guard.requireUnbind(asset,binding);
                else guard.requireMutable(asset,binding,action);
            });
        }
        List<FileBinding> unbound = active.stream()
                .map(binding -> binding.unbind(actorType(context), context.actor().actorId(), context.executionReference(), now)).toList();
        unbound.forEach(repository::saveBinding);
        if (!unbound.isEmpty()) {
            log.info(
                    "fileBindingUnbound tenantId={} bizType={} bizId={} bizRole={} unboundCount={} traceId={}",
                    context.tenantId(),
                    bizType,
                    bizId,
                    bizRole,
                    unbound.size(),
                    context.traceId()
            );
        }
    }

    public FileAccessUrlResult createAccessUrl(CreateFileAccessUrlCommand command) {
        actorType(command.context());
        FileAsset asset = repository.findAssetByCode(command.context().tenantId(), command.fileCode())
                .orElseThrow(() -> new FileNotFoundException(command.fileCode()));
        if (!asset.isAvailable()) {
            throw new FileValidationException("file is not available: " + command.fileCode());
        }
        requireAllowedSize(asset.sizeBytes());
        List<FileBinding> bindings = repository.findBindingsByFileId(command.context().tenantId(), command.context().appId(), asset.fileId());
        requireGenericFileAccess(bindings);
        FileBinding binding = bindings.stream()
                .filter(value -> value.matches(command.bizType(), command.bizId()))
                .findFirst()
                .orElseThrow(() -> new FileAccessDeniedException("file is not bound to requested business object"));
        Instant expiresAt = clock.instant().plus(properties.getPresignedAccessTtl());
        PresignedAccessResponse response = readStorage(asset, storageExecution(command.context()),
                binding.bizType(), binding.bizId(), binding.bizRole()).createPresignedAccess(new PresignedAccessRequest(
                asset.fileCode(),
                asset.objectKey(),
                asset.originalFilename(),
                asset.contentType(),
                command.action(),
                expiresAt
        ));
        log.info(
                "fileAccessUrlCreated tenantId={} fileCode={} bizType={} bizId={} action={} visibility={} sensitivity={} traceId={}",
                asset.tenantId(),
                asset.fileCode(),
                command.bizType(),
                command.bizId(),
                command.action(),
                binding.visibility(),
                asset.sensitivityLevel(),
                command.context().traceId()
        );
        return new FileAccessUrlResult(
                asset.fileCode(),
                command.action(),
                response.url(),
                response.method(),
                response.headers(),
                response.expiresAt(),
                asset.contentType(),
                asset.originalFilename()
        );
    }

    /** Joins the business lock transaction. Object deletion is a separate idempotent operation after commit. */
    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void discardOwnUpload(DiscardFileUploadCommand command) {
        FileAsset before = requireDiscardReference(command);
        if (storageOwner != null) storageOwner.lockOwner(before);
        FileAsset asset = repository.findAssetByIdForUpdate(command.context().tenantId(), before.fileId())
                .orElseThrow(() -> new FileNotFoundException(command.fileCode()));
        if (asset.status() == FileAssetStatus.DELETED) { return; }
        var bindings = repository.findAllActiveBindingsByFileIdForInternalExecution(command.context().tenantId(), asset.fileId());
        if (bindings.size() != 1 || !bindings.getFirst().sourceAppId().equals(command.context().appId()) || !bindings.getFirst().matches(command.bizType(), command.bizId())) {
            throw new FileAccessDeniedException("upload is not exclusively bound to the referenced draft");
        }
        mutationGuards.forEach(guard -> guard.requireMutable(asset, bindings.getFirst(), FileAccessAction.DELETE));
        Instant now = clock.instant();
        if (storageOwner == null) repository.saveAsset(asset.delete(now));
        else repository.saveAssetForObjectDeletion(asset.delete(now), command.context().appId());
        repository.saveBinding(bindings.getFirst().unbind(actorType(command.context()), command.context().actor().actorId(), command.context().executionReference(), now));
    }

    /** Logical deletion survives cleanup failure. Retrying the same exact reference retries physical cleanup. */
    public boolean cleanupDiscardedUpload(DiscardFileUploadCommand command) {
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new FileValidationException("discard cleanup must run after the business transaction commits");
        }
        FileAsset asset = requireDiscardReference(command);
        if (asset.status() != FileAssetStatus.DELETED) { throw new FileValidationException("upload has not been discarded"); }
        if (storageOwner != null) return repository.isObjectDeletionCompleted(asset.tenantId(), command.context().appId(), asset.fileId());
        try {
            storage.deleteObject(asset.objectKey());
            return true;
        } catch (RuntimeException unavailable) {
            log.warn("fileDiscardCleanupPending tenantId={} fileCode={} errorType={}", asset.tenantId(), asset.fileCode(), unavailable.getClass().getSimpleName());
            return false;
        }
    }

    private FileAsset requireDiscardReference(DiscardFileUploadCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        FileAsset asset = repository.findUploadForDiscard(command.context().tenantId(), command.fileCode())
                .orElseThrow(() -> new FileNotFoundException(command.fileCode()));
        FileBinding binding = repository.findUploadBindingForDiscard(command.context().tenantId(), command.context().appId(), asset.fileId(), command.bizType(), command.bizId()).orElseThrow(() -> new FileAccessDeniedException("file is not bound to the referenced draft"));
        if (asset.createdByType() == FileActorType.SYSTEM && asset.createdById() == null) {
            requireInternalUploadActor(command.context());
            requireOriginalSystemExecution(command.context(), binding);
        }
        return asset;
    }

    public FileAccessMetadata describeContentAccess(ReadFileContentForAccessCommand command) {
        FileAsset asset = requireReadableAsset(command);
        return new FileAccessMetadata(asset.fileCode(), asset.fileId(), asset.originalFilename(), asset.contentType(), asset.sizeBytes(), asset.checksumSha256());
    }

    public FileAccessMetadata describeOwnedContentAccess(ReadOwnedFileContentCommand command) {
        FileAsset asset = requireOwnedReadableAsset(command);
        return new FileAccessMetadata(asset.fileCode(), asset.fileId(), asset.originalFilename(), asset.contentType(),
                asset.sizeBytes(), asset.checksumSha256());
    }

    /** Short publication fence: exact physical asset and exact native role, without storage IO. */
    public FileAccessMetadata describeOwnedContentAccessForUpdate(ReadOwnedFileContentCommand command) {
        return lockOwnedContentMetadata(command, true);
    }

    /** Locks only the local asset and binding. The later content read must establish its storage authority. */
    public FileAccessMetadata lockOwnedContentMetadata(ReadOwnedFileContentCommand command) {
        return lockOwnedContentMetadata(command, false);
    }

    private FileAccessMetadata lockOwnedContentMetadata(ReadOwnedFileContentCommand command, boolean lockStorageOwner) {
        Objects.requireNonNull(command, "command");
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
                || org.springframework.transaction.support.TransactionSynchronizationManager.isCurrentTransactionReadOnly())
            throw new FileValidationException("Owned file publication fence requires a write transaction");
        var before = requireOwnedReadableAsset(command);
        var binding = requireOwnedContentBinding(command.context(), command.fileCode(), command.expectedBinding());
        if (!binding.tenantId().equals(command.ownerTenantId()) || !binding.fileId().equals(before.fileId()))
            throw new FileAccessDeniedException("Exact owned publication file mismatch");
        if (lockStorageOwner && storageOwner != null) storageOwner.lockOwner(before);
        var asset = repository.findAssetByIdForUpdate(command.ownerTenantId(), before.fileId())
                .orElseThrow(() -> new FileAccessDeniedException("Owned publication asset unavailable"));
        var locked = repository.findBindingByIdForUpdate(command.ownerTenantId(), command.context().appId(), binding.bindingId())
                .orElseThrow(() -> new FileAccessDeniedException("Owned publication role unavailable"));
        if (!asset.equals(before) || !locked.equals(binding) || !asset.isAvailable() || locked.unboundAt() != null)
            throw new FileAccessDeniedException("Owned publication file changed");
        if (!asset.equals(requireOwnedReadableAsset(command))) throw new FileAccessDeniedException("Owned publication authority changed");
        return new FileAccessMetadata(asset.fileCode(), asset.fileId(), asset.originalFilename(), asset.contentType(), asset.sizeBytes(), asset.checksumSha256());
    }

    public OwnedFileContentSource resolveOwnedContentAccess(SecurityContext original, String fileCode, ExpectedFileBinding expected, Set<String> allowedContentTypes) {
        var binding = requireOwnedContentBinding(original, fileCode, expected);
        var command = new ReadOwnedFileContentCommand(original, binding.tenantId(), fileCode, FileAccessAction.DOWNLOAD, expected, allowedContentTypes);
        return resolveOwnedSource(command, binding);
    }

    /** Exact bound metadata description; the stored media type is selected before any bytes are opened. */
    public OwnedFileContentSource describeOwnedContentSource(SecurityContext original, String fileCode, ExpectedFileBinding expected) {
        var binding = requireOwnedContentBinding(original, fileCode, expected);
        var asset = repository.findAssetById(binding.tenantId(), binding.fileId()).orElseThrow(() -> new FileAccessDeniedException("Exact owned file is missing"));
        var command = new ReadOwnedFileContentCommand(original, binding.tenantId(), fileCode, FileAccessAction.DOWNLOAD, expected, Set.of(asset.contentType()));
        return resolveOwnedSource(command, binding);
    }

    /** Resolves a frozen native file ID while retaining the original caller and the actual physical owner. */
    public OwnedFileContentSource describeOwnedContentSource(SecurityContext original, Long fileId, ExpectedFileBinding expected) {
        Objects.requireNonNull(original, "original"); Objects.requireNonNull(expected, "expected");
        if (fileId == null || fileId <= 0) throw new FileAccessDeniedException("Exact owned file identity required");
        var matches = repository.findOwnedMetadataBindingsByFileId(original.appId(), fileId, expected.bizType(), expected.bizId(), expected.bizRole());
        if (matches.size() != 1) throw new FileAccessDeniedException("Exact owned metadata file binding is missing or ambiguous");
        var binding = matches.getFirst();
        if (!binding.sourceAppId().equals(original.appId()) || !binding.fileId().equals(fileId)
                || !binding.matchesRole(expected.bizType(), expected.bizId(), expected.bizRole())) throw new FileAccessDeniedException("Exact owned metadata binding mismatch");
        var asset = repository.findAssetById(binding.tenantId(), fileId).orElseThrow(() -> new FileAccessDeniedException("Exact owned file is missing"));
        var command = new ReadOwnedFileContentCommand(original, binding.tenantId(), asset.fileCode(), FileAccessAction.DOWNLOAD, expected, Set.of(asset.contentType()));
        return resolveOwnedSource(command, binding);
    }

    private FileBinding requireOwnedContentBinding(SecurityContext original, String fileCode, ExpectedFileBinding expected) {
        Objects.requireNonNull(expected, "expected");
        var matches = repository.findOwnedMetadataBindings(original.appId(), fileCode, expected.bizType(), expected.bizId(), expected.bizRole());
        if (matches.size() != 1) throw new FileAccessDeniedException("Exact owned metadata file binding is missing or ambiguous");
        var binding = matches.getFirst();
        if (!binding.sourceAppId().equals(original.appId()) || !binding.matchesRole(expected.bizType(), expected.bizId(), expected.bizRole()))
            throw new FileAccessDeniedException("Exact owned metadata binding mismatch");
        return binding;
    }
    private OwnedFileContentSource resolveOwnedSource(ReadOwnedFileContentCommand command, FileBinding binding) {
        var metadata = describeOwnedContentAccess(command);
        if (!metadata.fileId().equals(binding.fileId())) throw new FileAccessDeniedException("Exact owned metadata file identity mismatch");
        return new OwnedFileContentSource(command, metadata);
    }

    public InputStream openOwnedContentForAccessBounded(ReadOwnedFileContentCommand command, int maxBytes) {
        requireBoundedStreamRead(maxBytes);
        FileAsset asset = requireOwnedReadableAsset(command);
        if (asset.sizeBytes() == null || asset.sizeBytes() < 0 || asset.sizeBytes() > maxBytes
                || asset.checksumSha256() == null || !asset.checksumSha256().matches("[0-9a-f]{64}")) {
            throw new FileValidationException("Exact bounded content metadata is unavailable");
        }
        InputStream stream = readStorage(asset, storageExecution(command.context()),
                command.expectedBinding().bizType(), command.expectedBinding().bizId(), command.expectedBinding().bizRole()).openObjectBounded(asset.objectKey(), (int) Math.max(1, asset.sizeBytes()));
        return new VerifiedFileContentStream(stream, asset.sizeBytes(), asset.checksumSha256(),
                () -> requireBoundedStreamRead(maxBytes),
                () -> {
                    if (!asset.equals(requireOwnedReadableAsset(command)))
                        throw new FileValidationException("File metadata changed during content read");
                });
    }

    private FileAsset requireOwnedReadableAsset(ReadOwnedFileContentCommand command) {
        Objects.requireNonNull(command, "command");
        actorType(command.context());
        return requireReadableAsset(command.accessCommand(), command.ownerTenantId(), command.expectedBinding().bizRole(), ContentOwnership.OWNED_METADATA);
    }

    private static void requireBoundedStreamRead(int maxBytes) {
        if (maxBytes < 1 || maxBytes > 128 * 1024 * 1024) throw new FileValidationException("invalid bounded stream limit");
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new FileValidationException("bounded content stream must run outside transaction");
    }

    private FileAsset requireReadableAsset(ReadFileContentForAccessCommand command) {
        return requireReadableAsset(command, command.context().tenantId(), null, ContentOwnership.CALLER_TENANT);
    }

    private enum ContentOwnership { CALLER_TENANT, APP_SHARED, OWNED_METADATA }

    private FileAsset requireReadableAsset(ReadFileContentForAccessCommand command, Long ownerTenantId, String sharedRole, ContentOwnership ownership) {
        return requireReadableFile(command, ownerTenantId, sharedRole, ownership).asset();
    }

    private ReadableFile requireReadableFile(ReadFileContentForAccessCommand command, Long ownerTenantId, String sharedRole, ContentOwnership ownership) {
        Objects.requireNonNull(command, "command must not be null");
        FileAsset asset = repository.findAssetByCode(ownerTenantId, command.fileCode())
                .orElseThrow(() -> new FileNotFoundException(command.fileCode()));
        if (!asset.isAvailable()) {
            throw new FileValidationException("file is not available: " + command.fileCode());
        }
        actorType(command.context());
        requireAllowedSize(asset.sizeBytes());
        List<FileBinding> bindings = repository.findBindingsByFileId(ownerTenantId, command.context().appId(), asset.fileId());
        if (ownership != ContentOwnership.OWNED_METADATA) requireGenericFileAccess(bindings);
        FileBinding binding = bindings.stream()
                .filter(value -> value.matches(command.bizType(), command.bizId()))
                .filter(value -> sharedRole == null || value.matchesRole(command.bizType(), command.bizId(), sharedRole))
                .filter(value -> value.tenantId().equals(ownerTenantId) && value.sourceAppId().equals(command.context().appId())
                        && value.fileId().equals(asset.fileId()) && asset.tenantId().equals(ownerTenantId))
                .findFirst()
                .orElseThrow(() -> new FileAccessDeniedException("file is not bound to requested business object"));
        String contentType = asset.contentType();
        if (!command.allowedContentTypes().contains(contentType)) {
            throw new FileValidationException("file content type is not supported for access: " + contentType);
        }
        return new ReadableFile(asset, binding);
    }

    public FileContentResult readContentForAccess(ReadFileContentForAccessCommand command) {
        var readable = requireReadableFile(command, command.context().tenantId(), null, ContentOwnership.CALLER_TENANT);
        var asset = readable.asset();
        var binding = readable.binding();
        String contentType = asset.contentType();
        GetObjectResponse response = readStorage(asset, storageExecution(command.context()),
                binding.bizType(), binding.bizId(), binding.bizRole(), binding.bindingId()).getObject(asset.objectKey());
        if (response == null) {
            throw new FileStorageException("stored object content not found: " + command.fileCode(), null);
        }
        log.info(
                "fileContentAccessed tenantId={} fileCode={} bizType={} bizId={} action={} sizeBytes={} sensitivity={} traceId={}",
                asset.tenantId(),
                asset.fileCode(),
                command.bizType(),
                command.bizId(),
                command.action(),
                response.sizeBytes(),
                asset.sensitivityLevel(),
                command.context().traceId()
        );
        return new FileContentResult(
                asset.fileCode(),
                asset.originalFilename(),
                contentType,
                response.sizeBytes(),
                response.content()
        );
    }

    /**
     * Metadata validation and bounded storage read, with the same current user audit contract.
     */
    public FileContentResult readContentForAccessBounded(
            ReadFileContentForAccessCommand command, int maxBytes) {
        requireBoundedRead(maxBytes);
        var file = requireReadableFile(command, command.context().tenantId(), null, ContentOwnership.CALLER_TENANT);
        return readBoundedContent(command, file, maxBytes);
    }

    public FileContentResult readAppSharedContentForAccessBounded(ReadAppSharedFileContentCommand command, int maxBytes) {
        Objects.requireNonNull(command, "command");
        requireBoundedRead(maxBytes);
        actorType(command.context());
        var access = command.accessCommand();
        var file = requireReadableFile(access, command.ownerTenantId(), command.expectedBinding().bizRole(), ContentOwnership.APP_SHARED);
        return readBoundedContent(access, file, maxBytes);
    }

    private static void requireBoundedRead(int maxBytes) {
        if (maxBytes < 1 || maxBytes > 16777216)
            throw new FileValidationException("invalid bounded read limit");
        if (org.springframework.transaction.support.TransactionSynchronizationManager
                .isActualTransactionActive()) {
            throw new FileValidationException("bounded content read must run outside transaction");
        }
    }

    private FileContentResult readBoundedContent(ReadFileContentForAccessCommand command, ReadableFile file, int maxBytes) {
        var asset = file.asset();
        var binding = file.binding();
        if (asset.sizeBytes() == null || asset.sizeBytes() > maxBytes)
            throw new FileValidationException("file exceeds bounded read limit");
        GetObjectResponse response = readStorage(asset, storageExecution(command.context()),
                binding.bizType(), binding.bizId(), binding.bizRole(), binding.bindingId()).getObjectBounded(asset.objectKey(), maxBytes);
        if (response == null
                || response.content().length > maxBytes
                || response.content().length != asset.sizeBytes()) {
            throw new FileValidationException("bounded content size mismatch");
        }
        return new FileContentResult(
                asset.fileCode(),
                asset.originalFilename(),
                asset.contentType(),
                response.sizeBytes(),
                response.content());
    }

    public List<FileAsset> listByBizRef(SecurityContext context, String bizType, String bizId) {
        Objects.requireNonNull(context, "context must not be null");
        requireText(bizType, "bizType must not be blank");
        requireText(bizId, "bizId must not be blank");
        actorType(context);
        return repository.findAssetsByBizRef(context.tenantId(), context.appId(), bizType, bizId).stream()
                .filter(asset -> permitsGenericFileAccess(repository.findBindingsByFileId(context.tenantId(), context.appId(), asset.fileId())))
                .toList();
    }

    public boolean isBoundToBizRef(SecurityContext context, String fileCode, String bizType, String bizId) {
        Objects.requireNonNull(context, "context must not be null");
        requireText(fileCode, "fileCode must not be blank");
        requireText(bizType, "bizType must not be blank");
        requireText(bizId, "bizId must not be blank");
        return repository.findAssetByCode(context.tenantId(), fileCode)
                .map(asset -> repository.findActiveBindingsByBizRef(context.tenantId(), context.appId(), bizType, bizId)
                        .stream()
                        .anyMatch(binding -> binding.fileId().equals(asset.fileId())
                                && binding.matches(bizType, bizId)))
                .orElse(false);
    }

    public List<FileAsset> listByBizRefAndRole(SecurityContext context, String bizType, String bizId, String bizRole) {
        actorType(context);
        Objects.requireNonNull(context, "context must not be null");
        requireText(bizType, "bizType must not be blank");
        requireText(bizId, "bizId must not be blank");
        requireText(bizRole, "bizRole must not be blank");
        Map<Long, FileBinding> bindingsByFileId = repository.findActiveBindingsByBizRef(context.tenantId(), context.appId(), bizType, bizId)
                .stream()
                .filter(binding -> binding.matchesRole(bizType, bizId, bizRole))
                .collect(Collectors.toMap(FileBinding::fileId, binding -> binding, (first, second) -> first));
        if (bindingsByFileId.isEmpty()) {
            return List.of();
        }
        return repository.findAssetsByBizRef(context.tenantId(), context.appId(), bizType, bizId)
                .stream()
                .filter(asset -> bindingsByFileId.containsKey(asset.fileId()))
                .filter(asset -> permitsGenericFileAccess(repository.findBindingsByFileId(context.tenantId(), context.appId(), asset.fileId())))
                .toList();
    }

    public FileAsset getByCode(SecurityContext context, String fileCode) {
        Objects.requireNonNull(context, "context must not be null");
        requireText(fileCode, "fileCode must not be blank");
        actorType(context);
        var asset = repository.findAssetByCode(context.tenantId(), fileCode)
                .orElseThrow(() -> new FileNotFoundException(fileCode));
        requireAppBinding(context.tenantId(), context.appId(), asset);
        requireGenericFileAccess(context, asset);
        return asset;
    }

    public Optional<FileAsset> findAvailableByIdempotencyKey(SecurityContext context, String idempotencyKey) {
        Objects.requireNonNull(context, "context must not be null");
        requireText(idempotencyKey, "idempotencyKey must not be blank");
        if (storageOwner != null) storageOwner.requireOrdinaryDirect(null, null, idempotencyKey);
        return repository.findAssetByIdempotencyKey(
                        context.tenantId(),
                        actorType(context),
                        context.actor().actorId(),
                        idempotencyKey
                )
                .filter(FileAsset::isAvailable)
                .filter(asset -> hasAppBinding(context.tenantId(), context.appId(), asset));
    }

    public InternalFileDescriptor describeInternalFile(DescribeInternalFileCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        FileAsset asset = switch (command.reference().format()) {
            case FILE_CODE -> repository.findAssetByCode(command.tenantId(), command.reference().fileCode())
                    .orElseThrow(() -> new FileNotFoundException(command.reference().fileCode()));
            case FILE_ID -> repository.findAssetById(command.tenantId(), command.reference().fileId())
                    .orElseThrow(() -> new FileNotFoundException(String.valueOf(command.reference().fileId())));
        };
        if (!asset.isAvailable()) {
            throw new FileValidationException("file is not available: " + asset.fileCode());
        }
        requireAppBinding(command.tenantId(), command.appContext().appId(), asset);
        if (command.expectedBinding() != null) {
            requireExpectedActiveBinding(command.expectedBinding(), command.tenantId(), command.appContext().appId(), asset);
        }
        return new InternalFileDescriptor(
                asset.fileCode(),
                asset.originalFilename(),
                asset.contentType(),
                asset.sizeBytes(),
                asset.checksumSha256()
        );
    }

    /** Human preview keeps the original caller and resolves the exact role, without storage I/O. */
    public InternalFileDescriptor describeFileForAccess(SecurityContext original, InternalFileReference reference, ExpectedFileBinding expected) {
        Objects.requireNonNull(original, "original");
        Objects.requireNonNull(expected, "expected");
        FileAsset referenced = (switch (reference.format()) {
            case FILE_CODE -> repository.findAssetByCode(original.tenantId(), reference.fileCode());
            case FILE_ID -> repository.findAssetById(original.tenantId(), reference.fileId());
        }).orElseThrow(() -> new FileAccessDeniedException("Exact file is unavailable"));
        var command = new ReadFileContentForAccessCommand(original, referenced.fileCode(), FileAccessAction.DOWNLOAD,
                expected.bizType(), expected.bizId(), Set.of(referenced.contentType()));
        var asset = requireReadableAsset(command, original.tenantId(), expected.bizRole(), ContentOwnership.CALLER_TENANT);
        return internalDescriptor(asset);
    }

    public FileProcessingSource describeProcessingSource(SecurityContext context, String fileCode,
            Set<String> allowedContentTypes) {
        return describeProcessingSource(context, fileCode, allowedContentTypes, null);
    }

    /** Locks and resolves an existing business source without creating a new binding or accessing storage. */
    public FileProcessingSource describeProcessingSource(SecurityContext context, String fileCode,
            Set<String> allowedContentTypes, Long expectedBindingId) {
        Objects.requireNonNull(context, "context must not be null");
        requireText(fileCode, "fileCode must not be blank");
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new FileValidationException("Processing source resolution requires a transaction");
        }
        var reference = repository.findAssetByCode(context.tenantId(), fileCode)
                .orElseThrow(() -> new FileNotFoundException(fileCode));
        if (storageOwner != null) storageOwner.lockOwner(reference);
        var asset = repository.findAssetByIdForUpdate(context.tenantId(), reference.fileId())
                .orElseThrow(() -> new FileNotFoundException(fileCode));
        if (!asset.isAvailable() || !asset.fileCode().equals(fileCode)) {
            throw new FileValidationException("Processing source file is unavailable");
        }
        requireProcessingContentType(asset, allowedContentTypes);
        var candidates = repository.findBindingsByFileId(context.tenantId(), context.appId(), asset.fileId()).stream()
                .filter(binding -> binding.unboundAt() == null)
                .filter(binding -> expectedBindingId == null || expectedBindingId.equals(binding.bindingId()))
                .sorted(java.util.Comparator.comparing(FileBinding::bindingId)).toList();
        for (var candidate : candidates) {
            var locked = repository.findBindingByIdForUpdate(context.tenantId(), context.appId(), candidate.bindingId())
                    .orElse(null);
            if (locked == null || !locked.equals(candidate) || !locked.tenantId().equals(context.tenantId())
                    || !locked.sourceAppId().equals(context.appId()) || !locked.fileId().equals(asset.fileId())
                    || locked.unboundAt() != null) continue;
            var expected = new ExpectedFileBinding(locked.bizType(), locked.bizId(), locked.bizRole());
            try {
                var descriptor = describeFileForAccess(context, InternalFileReference.fileCode(fileCode), expected);
                return new FileProcessingSource(descriptor, locked.bindingId(), expected);
            } catch (FileAccessDeniedException denied) {
                // A file may have several business bindings; only a current matching one is eligible.
            }
        }
        throw new FileAccessDeniedException("No current processing source binding is available");
    }

    public InternalFileDescriptor describeReferencedInternalFile(ReadReferencedInternalFileCommand command) {
        return internalDescriptor(requireReferencedInternalFile(command).asset());
    }

    public InternalFileDescriptor describeOwnedInternalFile(ReadOwnedInternalFileCommand command) {
        return internalDescriptor(requireOwnedInternalFile(command).asset());
    }

    /** Exact bounded bytes, current exact binding, EOF and checksum are all required. */
    public InternalFileContent readReferencedInternalFile(ReadReferencedInternalFileCommand command, int maxBytes) {
        return readExactInternalFile(() -> requireReferencedInternalFile(command), command.allowedContentTypes(), maxBytes,
                command.context(), command.runtimeTenantId(), command.expectedBinding(), command.purpose());
    }

    public InternalFileContent readOwnedInternalFile(ReadOwnedInternalFileCommand command, int maxBytes) {
        return readExactInternalFile(() -> requireOwnedInternalFile(command), command.allowedContentTypes(), maxBytes,
                command.context(), command.runtimeTenantId(), command.expectedBinding(), command.purpose());
    }

    private InternalFileContent readExactInternalFile(Supplier<BoundInternalFile> currentFile, Set<String> allowedContentTypes, int maxBytes,
            InternalFileExecutionContext context, Long runtimeTenantId, ExpectedFileBinding expected, String purpose) {
        requireBoundedStreamRead(maxBytes);
        if (allowedContentTypes.isEmpty()) throw new FileValidationException("Explicit allowed content types required");
        var file = currentFile.get();
        var asset = file.asset();
        if (asset.sizeBytes() > maxBytes || asset.checksumSha256() == null || !asset.checksumSha256().matches("[0-9a-f]{64}"))
            throw new FileValidationException("Exact bounded content metadata is unavailable");
        var actual = io.saasforge.file.domain.StorageWriteObligation.Execution.system(
                runtimeTenantId, context.appContext().appId(), context.executionReference());
        var selected = readStorage(asset, actual, expected.bizType(), expected.bizId(), expected.bizRole(),
                file.binding().bindingId(), context.storageProof(), purpose);
        try (var stream = new VerifiedFileContentStream(selected.openObjectBounded(asset.objectKey(), (int) Math.max(1, asset.sizeBytes())),
                asset.sizeBytes(), asset.checksumSha256(), () -> requireBoundedStreamRead(maxBytes),
                () -> {
                    if (!file.equals(currentFile.get())) throw new FileValidationException("File or binding changed during read");
                })) {
            return new InternalFileContent(asset.fileCode(), asset.originalFilename(), asset.contentType(),
                    asset.sizeBytes(), asset.checksumSha256(), stream.readAllBytes());
        } catch (java.io.IOException unavailable) {
            throw new FileStorageException("Referenced internal file read failed", null);
        }
    }

    private BoundInternalFile requireOwnedInternalFile(ReadOwnedInternalFileCommand command) {
        Objects.requireNonNull(command, "command");
        return requireScopedInternalFile(command.context(), command.ownerTenantId(), InternalFileReference.fileCode(command.fileCode()),
                command.expectedBinding(), command.allowedContentTypes());
    }

    private BoundInternalFile requireReferencedInternalFile(ReadReferencedInternalFileCommand command) {
        Objects.requireNonNull(command, "command");
        return requireScopedInternalFile(command.context(), command.runtimeTenantId(), command.reference(), command.expectedBinding(),
                command.allowedContentTypes());
    }

    private BoundInternalFile requireScopedInternalFile(InternalFileExecutionContext context, Long ownerTenantId,
            InternalFileReference reference, ExpectedFileBinding expected, Set<String> allowedContentTypes) {
        var asset = (reference.format() == InternalFileReference.Format.FILE_CODE
                ? repository.findAssetByCode(ownerTenantId, reference.fileCode())
                : repository.findAssetById(ownerTenantId, reference.fileId()))
                .orElseThrow(() -> new FileAccessDeniedException("Exact tenant file is unavailable"));
        var bindings = repository.findBindingsByFileId(ownerTenantId, context.appContext().appId(), asset.fileId())
                .stream().filter(binding -> binding.matchesRole(expected.bizType(), expected.bizId(), expected.bizRole()))
                .toList();
        if (bindings.size() != 1) throw new FileAccessDeniedException("Exact internal file binding is missing or ambiguous");
        var binding = bindings.getFirst();
        if (!asset.tenantId().equals(ownerTenantId) || !binding.tenantId().equals(ownerTenantId)
                || !binding.sourceAppId().equals(context.appContext().appId()) || !binding.fileId().equals(asset.fileId())
                || binding.unboundAt() != null
                || reference.format() == InternalFileReference.Format.FILE_CODE && !asset.fileCode().equals(reference.fileCode())
                || reference.format() == InternalFileReference.Format.FILE_ID && !asset.fileId().equals(reference.fileId()))
            throw new FileAccessDeniedException("Exact internal file identity mismatch");
        if (!asset.isAvailable()) throw new FileValidationException("Internal file is unavailable");
        requireAllowedSize(asset.sizeBytes());
        if (!allowedContentTypes.isEmpty() && !allowedContentTypes.contains(asset.contentType()))
            throw new FileValidationException("Internal file content type is forbidden");
        return new BoundInternalFile(asset, binding);
    }

    private record BoundInternalFile(FileAsset asset, FileBinding binding) { }

    private static InternalFileDescriptor internalDescriptor(FileAsset asset) {
        return new InternalFileDescriptor(asset.fileCode(), asset.originalFilename(), asset.contentType(), asset.sizeBytes(), asset.checksumSha256());
    }

    /** The native publisher's transaction owns the asset and binding locks; no object storage I/O occurs here. */
    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public FileBinding bindOwnedMetadataFile(BindOwnedMetadataFileCommand command) {
        Objects.requireNonNull(command, "command");
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
                || org.springframework.transaction.support.TransactionSynchronizationManager.isCurrentTransactionReadOnly())
            throw new FileValidationException("Native metadata file binding requires a publication write transaction");
        requireAllowedSize(command.sizeBytes());
        if (storageOwner != null) storageOwner.lockOwner(repository.findAssetById(command.fileOwnerTenantId(), command.fileId())
                .orElseThrow(() -> new FileAccessDeniedException("Publication material file unavailable")));
        var asset = repository.findAssetByIdForUpdate(command.fileOwnerTenantId(), command.fileId())
                .orElseThrow(() -> new FileAccessDeniedException("Publication material file unavailable"));
        if (!asset.isAvailable() || !asset.fileCode().equals(command.fileCode())
                || !asset.originalFilename().equals(command.filename()) || !asset.contentType().equals(command.contentType())
                || asset.sizeBytes() != command.sizeBytes() || !Objects.equals(asset.checksumSha256(), command.checksumSha256()))
            throw new FileValidationException("Publication material file descriptor mismatch");
        var bindings = repository.findBindingsByFileId(command.fileOwnerTenantId(), command.context().appId(), command.fileId());
        var expected = command.materialBinding();
        var inputs = bindings.stream().filter(value -> value.matchesRole(expected.bizType(), expected.bizId(), expected.bizRole())).toList();
        if (inputs.size() != 1) throw new FileAccessDeniedException("Exact publication material binding unavailable");
        var input = inputs.getFirst();
        if (input.visibility() == FileVisibility.OWNER_API)
            throw new FileAccessDeniedException("Owner API files cannot become publication material");
        var locked = repository.findBindingByIdForUpdate(command.fileOwnerTenantId(), command.context().appId(), input.bindingId())
                .orElseThrow(() -> new FileAccessDeniedException("Exact publication material binding unavailable"));
        if (!input.equals(locked) || !locked.tenantId().equals(command.fileOwnerTenantId())
                || !locked.sourceAppId().equals(command.context().appId()) || !locked.fileId().equals(command.fileId())
                || !locked.matchesRole(expected.bizType(), expected.bizId(), expected.bizRole()))
            throw new FileAccessDeniedException("Publication material binding changed");
        var existing = bindings.stream().filter(value -> value.matchesRole(command.bizType(), command.nativeResourceId().toString(), command.bizRole())).toList();
        if (existing.size() > 1) throw new FileAccessDeniedException("Ambiguous native publication file binding");
        if (!existing.isEmpty()) {
            var bound = existing.getFirst();
            if (!bound.tenantId().equals(command.fileOwnerTenantId()) || !bound.sourceAppId().equals(command.context().appId())
                    || !bound.fileId().equals(command.fileId()))
                throw new FileAccessDeniedException("Native publication file binding mismatch");
            return bound;
        }
        var now = clock.instant();
        var bound = new FileBinding(idSupplier.get(), command.fileOwnerTenantId(), command.context().appId(), command.fileId(),
                command.bizType(), command.nativeResourceId().toString(), command.bizRole(), FileVisibility.INTERNAL, 0,
                actorType(command.context()), command.context().actor().actorId(), now, null, command.context().executionReference(), null, null, null);
        repository.saveBinding(bound);
        return bound;
    }

    /**
     * Locks existing native references for a caller's audited release, without requiring readable bytes or
     * AVAILABLE state. This is not a read grant or a mutation: absent assets/bindings need no release lock.
     * Caller authorizes the business owner and holds its source/owner locks before entering here.
     */
    public void lockInternalReferencesForRelease(SecurityContext context, List<String> fileCodes) {
        Objects.requireNonNull(context, "context"); Objects.requireNonNull(fileCodes, "fileCodes");
        requireInternalUploadTransaction();
        var assets = fileCodes.stream().filter(Objects::nonNull).distinct()
                .flatMap(code -> repository.findUploadForDiscard(context.tenantId(), code).stream())
                .sorted(java.util.Comparator.comparing(FileAsset::fileId)).toList();
        for (var candidate : assets) {
            if (storageOwner != null) storageOwner.lockOwner(candidate);
            var asset = repository.findAssetByIdForUpdate(context.tenantId(), candidate.fileId());
            if (asset.isEmpty()) continue;
            var bindings = repository.findBindingsByFileId(context.tenantId(), context.appId(), candidate.fileId());
            for (var binding : bindings.stream().sorted(java.util.Comparator.comparing(FileBinding::bindingId)).toList())
                repository.findBindingByIdForUpdate(context.tenantId(), context.appId(), binding.bindingId());
        }
    }

    /** Exact trusted internal binding fence. The caller's transaction covers native publication and file lifecycle changes. */
    public InternalFileDescriptor lockInternalFile(DescribeInternalFileCommand command) {
        return lockInternalFile(command, null);
    }

    public InternalFileDescriptor lockInternalFile(DescribeInternalFileCommand command, Long signedBindingId) {
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(command.expectedBinding(), "expectedBinding");
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new FileValidationException("Internal file binding lock requires a transaction");
        var before = switch (command.reference().format()) {
            case FILE_CODE -> repository.findAssetByCode(command.tenantId(), command.reference().fileCode())
                    .orElseThrow(() -> new FileNotFoundException(command.reference().fileCode()));
            case FILE_ID -> repository.findAssetById(command.tenantId(), command.reference().fileId())
                    .orElseThrow(() -> new FileNotFoundException(String.valueOf(command.reference().fileId())));
        };
        if (storageOwner != null) storageOwner.lockOwner(before);
        var asset = repository.findAssetByIdForUpdate(command.tenantId(), before.fileId())
                .orElseThrow(() -> new FileNotFoundException(before.fileCode()));
        if (!asset.isAvailable()) throw new FileValidationException("Internal file binding unavailable");
        var expected = command.expectedBinding();
        var binding = repository.findActiveBinding(command.tenantId(), command.appContext().appId(), asset.fileId(),
                expected.bizType(), expected.bizId(), expected.bizRole()).orElseThrow(() -> new FileAccessDeniedException("Internal file binding unavailable"));
        if (signedBindingId != null && !signedBindingId.equals(binding.bindingId()))
            throw new FileAccessDeniedException("Original processing source binding is unavailable");
        var locked = repository.findBindingByIdForUpdate(command.tenantId(), command.appContext().appId(), binding.bindingId())
                .orElseThrow(() -> new FileAccessDeniedException("Internal file binding unavailable"));
        if (!locked.equals(binding) || locked.unboundAt() != null) throw new FileAccessDeniedException("Internal file binding unavailable");
        return new InternalFileDescriptor(asset.fileCode(), asset.originalFilename(), asset.contentType(), asset.sizeBytes(), asset.checksumSha256());
    }

    public InternalFileProcessingUrl createInternalProcessingUrl(
            CreateInternalFileProcessingUrlCommand command,
            InternalFileExecutionContext executionContext
    ) {
        return createInternalProcessingUrlFromSource(command, executionContext, null, false);
    }

    /** Rechecks the original binding identity, so unbind/rebind cannot substitute the source of an already accepted task. */
    public InternalFileProcessingUrl createInternalProcessingUrl(CreateInternalFileProcessingUrlCommand command,
            InternalFileExecutionContext executionContext, Long expectedBindingId) {
        if (expectedBindingId == null || expectedBindingId <= 0 || command == null || command.expectedBinding() == null) {
            throw new FileValidationException("Exact processing source binding is required");
        }
        return createInternalProcessingUrlFromSource(command, executionContext, expectedBindingId, true);
    }

    /** Selects and returns the original active binding for a downstream owned dispatch. */
    public InternalFileProcessingUrl createBoundInternalProcessingUrl(CreateInternalFileProcessingUrlCommand command,
            InternalFileExecutionContext executionContext) {
        if (command == null || command.expectedBinding() == null)
            throw new FileValidationException("Exact processing source binding is required");
        return createInternalProcessingUrlFromSource(command, executionContext, null, true);
    }

    private InternalFileProcessingUrl createInternalProcessingUrlFromSource(CreateInternalFileProcessingUrlCommand command,
            InternalFileExecutionContext executionContext, Long expectedBindingId, boolean exactBinding) {
        Objects.requireNonNull(command, "command must not be null");
        Objects.requireNonNull(executionContext, "executionContext must not be null");
        FileAsset asset = repository.findAssetByCode(command.tenantId(), command.fileCode())
                .orElseThrow(() -> new FileNotFoundException(command.fileCode()));
        if (!asset.isAvailable()) {
            throw new FileValidationException("file is not available: " + command.fileCode());
        }
        requireAppBinding(command.tenantId(), executionContext.appContext().appId(), asset);
        String contentType = requireProcessingContentType(asset, command.allowedContentTypes());
        Long signedBindingId = expectedBindingId;
        if (signedBindingId == null && command.expectedBinding() != null && (exactBinding || executionContext.storageProof() != null)) {
            var expected = command.expectedBinding();
            signedBindingId = repository.findActiveBinding(command.tenantId(), executionContext.appContext().appId(), asset.fileId(),
                    expected.bizType(), expected.bizId(), expected.bizRole())
                    .orElseThrow(() -> new FileAccessDeniedException("Original processing source binding is unavailable")).bindingId();
        }
        if (expectedBindingId != null) {
            var expected = command.expectedBinding();
            boolean active = repository.findBindingsByIds(command.tenantId(), executionContext.appContext().appId(), Set.of(expectedBindingId))
                    .stream().anyMatch(binding -> binding.bindingId().equals(expectedBindingId)
                            && binding.tenantId().equals(command.tenantId())
                            && binding.sourceAppId().equals(executionContext.appContext().appId())
                            && binding.fileId().equals(asset.fileId())
                            && binding.matchesRole(expected.bizType(), expected.bizId(), expected.bizRole()));
            if (!active) throw new FileAccessDeniedException("Original processing source binding is unavailable");
        } else if (signedBindingId == null && command.expectedBinding() != null) {
            requireExpectedActiveBinding(command.expectedBinding(), command.tenantId(), executionContext.appContext().appId(), asset);
        }
        Instant now = clock.instant();
        Instant expiresAt = now.plus(properties.getPresignedAccessTtl());
        if(command.expiresNoLaterThan()!=null && command.expiresNoLaterThan().isBefore(expiresAt))expiresAt=command.expiresNoLaterThan();
        if(!expiresAt.isAfter(now))throw new FileValidationException("Processing URL execution deadline has expired");
        var sourceBinding = command.expectedBinding();
        var actual = Execution.system(command.tenantId(), executionContext.appContext().appId(), executionContext.executionReference());
        var scoped = readStorage(asset, actual, sourceBinding == null ? null : sourceBinding.bizType(),
                sourceBinding == null ? null : sourceBinding.bizId(), sourceBinding == null ? null : sourceBinding.bizRole(),
                signedBindingId, executionContext.storageProof(), command.purpose());
        PresignedAccessResponse response = scoped.createPresignedAccess(new PresignedAccessRequest(
                asset.fileCode(), asset.objectKey(), asset.originalFilename(), contentType, FileAccessAction.PREVIEW, expiresAt
        ));
        log.info(
                "fileInternalProcessingUrlCreated tenantId={} fileCode={} purpose={} sensitivity={} traceId={}",
                command.tenantId(),
                asset.fileCode(),
                command.purpose(),
                asset.sensitivityLevel(),
                TraceContext.currentTraceId()
        );
        return new InternalFileProcessingUrl(response.url(), asset.originalFilename(), contentType, response.expiresAt(), signedBindingId);
    }

    private String requireProcessingContentType(FileAsset asset, Set<String> allowedContentTypes) {
        if (allowedContentTypes == null || allowedContentTypes.isEmpty()) {
            throw new FileValidationException("Explicit processing content types are required");
        }
        String contentType = FileContentTypeSupport.normalizeDeclared(asset.contentType());
        if (!FileContentTypeSupport.acceptsProcessingDeclaration(contentType, allowedContentTypes)) {
            throw new FileValidationException("File content type is not supported for internal processing");
        }
        return contentType;
    }

    public InternalFileContent readInternalContent(
            ReadInternalFileContentCommand command,
            InternalFileExecutionContext executionContext
    ) {
        Objects.requireNonNull(executionContext, "executionContext must not be null");
        return readInternalContent(command, executionContext, null);
    }

    public InternalFileContent readInternalContentBounded(
            ReadInternalFileContentCommand command, SecurityContext context, int maxBytes) {
        Objects.requireNonNull(command, "command must not be null");
        Objects.requireNonNull(context, "context must not be null");
        if (!command.tenantId().equals(context.tenantId()) || command.expectedBinding() == null) {
            throw new FileValidationException("bounded internal read requires matching tenant and expected binding");
        }
        requireBoundedReadLimit(maxBytes);
        return readInternalContent(
                command,
                new InternalFileExecutionContext(
                        context.appContext(),
                        command.expectedBinding().bizType() + ":" + command.expectedBinding().bizId()
                                + ":" + command.purpose()
                ),
                maxBytes, storageExecution(context)
        );
    }

    public InternalFileContent readOwnedInternalContentBounded(ReadInternalFileContentCommand command,
            InternalFileExecutionContext executionContext, int maxBytes) {
        Objects.requireNonNull(command, "command must not be null");
        Objects.requireNonNull(executionContext, "executionContext must not be null");
        if (command.expectedBinding() == null || executionContext.storageProof() == null) {
            throw new FileValidationException("bounded owned read requires an exact binding and execution proof");
        }
        requireBoundedReadLimit(maxBytes);
        return readInternalContent(command, executionContext, maxBytes);
    }

    private static void requireBoundedReadLimit(int maxBytes) {
        if (maxBytes < 1 || maxBytes > 16 * 1024 * 1024) {
            throw new FileValidationException("invalid bounded read limit");
        }
    }

    private InternalFileContent readInternalContent(
            ReadInternalFileContentCommand command,
            InternalFileExecutionContext executionContext,
            Integer maxBytes
    ) {
        return readInternalContent(command, executionContext, maxBytes,
                io.saasforge.file.domain.StorageWriteObligation.Execution.system(command.tenantId(), executionContext.appContext().appId(), executionContext.executionReference()));
    }

    private InternalFileContent readInternalContent(ReadInternalFileContentCommand command,
            InternalFileExecutionContext executionContext, Integer maxBytes,
            io.saasforge.file.domain.StorageWriteObligation.Execution actual) {
        Objects.requireNonNull(command, "command must not be null");
        Objects.requireNonNull(executionContext, "executionContext must not be null");
        FileAsset asset = repository.findAssetByCode(command.tenantId(), command.fileCode())
                .orElseThrow(() -> new FileNotFoundException(command.fileCode()));
        if (!asset.isAvailable()) {
            throw new FileValidationException("file is not available: " + command.fileCode());
        }
        requireAppBinding(command.tenantId(), executionContext.appContext().appId(), asset);
        String contentType = FileContentTypeSupport.normalizeDeclared(asset.contentType());
        boolean contentTypeAllowed = FileContentTypeSupport.matchesAllowedContentType(contentType, command.allowedContentTypes());
        boolean shouldSniffContent = !contentTypeAllowed
                && FileContentTypeSupport.isOctetStreamSniffCandidate(contentType, command.allowedContentTypes());
        if (!contentTypeAllowed && !shouldSniffContent) {
            throw new FileValidationException("file content type is not supported for internal processing: " + contentType);
        }
        if (command.expectedBinding() != null) {
            requireExpectedActiveBinding(command.expectedBinding(), command.tenantId(), executionContext.appContext().appId(), asset);
        }
        if (maxBytes != null && (asset.sizeBytes() == null || asset.sizeBytes() > maxBytes)) {
            throw new FileValidationException("file exceeds bounded read limit");
        }
        var expected = command.expectedBinding();
        var scoped = readStorage(asset, actual, expected == null ? null : expected.bizType(),
                expected == null ? null : expected.bizId(), expected == null ? null : expected.bizRole(), null, executionContext.storageProof(), command.purpose());
        GetObjectResponse response = maxBytes == null
                ? scoped.getObject(asset.objectKey()) : scoped.getObjectBounded(asset.objectKey(), maxBytes);
        if (response == null) {
            throw new FileStorageException("stored object content not found: " + command.fileCode(), null);
        }
        byte[] content = response.content();
        if (maxBytes != null && (content.length > maxBytes
                || content.length != asset.sizeBytes()
                || content.length != response.sizeBytes())) {
            throw new FileValidationException("bounded content size mismatch");
        }
        String responseContentType = FileContentTypeSupport.normalizeDeclared(response.contentType());
        if (shouldSniffContent || FileContentTypeSupport.OCTET_STREAM.equals(responseContentType)) {
            String detectedContentType = FileContentTypeSupport.detectContentType(content);
            if (FileContentTypeSupport.matchesAllowedContentType(detectedContentType, command.allowedContentTypes())) {
                responseContentType = detectedContentType;
            }
        }
        if (!FileContentTypeSupport.matchesAllowedContentType(responseContentType, command.allowedContentTypes())) {
            throw new FileValidationException(
                    "file content type is not supported for internal processing: " + responseContentType
            );
        }
        log.info(
                "fileInternalContentRead tenantId={} fileCode={} purpose={} sizeBytes={} sensitivity={} traceId={}",
                command.tenantId(),
                asset.fileCode(),
                command.purpose(),
                response.sizeBytes(),
                asset.sensitivityLevel(),
                TraceContext.currentTraceId()
        );
        return new InternalFileContent(
                asset.fileCode(),
                asset.originalFilename(),
                responseContentType,
                response.sizeBytes(),
                response.checksumSha256(),
                content
        );
    }

    @org.springframework.transaction.annotation.Transactional
    public void deleteInternal(DeleteInternalFilesCommand command, InternalFileExecutionContext executionContext) {
        Objects.requireNonNull(command, "command must not be null");
        Objects.requireNonNull(executionContext, "executionContext must not be null");
        Instant now = clock.instant();
        List<FileBinding> bindings = repository.findActiveBindingsByBizRef(command.tenantId(), executionContext.appContext().appId(), command.bizType(), command.bizId())
                .stream()
                .filter(binding -> command.bizRoles().contains(binding.bizRole()))
                .toList();
        if (bindings.isEmpty()) {
            return;
        }
        bindings = lockMutationBindings(command.tenantId(), executionContext.appContext().appId(), bindings);
        // Validate the complete locked batch before changing any binding or asset.
        for (FileBinding binding : bindings) {
            FileAsset asset = repository.findAssetById(command.tenantId(), binding.fileId()).orElse(null);
            if (asset != null && asset.status() != FileAssetStatus.DELETED) {
                mutationGuards.forEach(guard -> guard.requireMutable(asset, binding, FileAccessAction.DELETE));
            }
        }
        for (FileBinding binding : bindings) {
            FileAsset asset = repository.findAssetById(command.tenantId(), binding.fileId()).orElse(null);
            if (asset == null || asset.status() == FileAssetStatus.DELETED) {
                continue;
            }
            List<FileBinding> allActiveBindings = repository.findAllActiveBindingsByFileIdForInternalExecution(command.tenantId(), asset.fileId());
            repository.saveBinding(binding.unbind(FileActorType.SYSTEM, null, executionContext.executionReference(), now));
            boolean hasOtherBinding = allActiveBindings.stream().anyMatch(value -> !value.bindingId().equals(binding.bindingId()));
            if (hasOtherBinding) { continue; }
            // Explicitly delegate this committed tombstone to File under the last deleting App.
            repository.saveAssetForObjectDeletion(asset.delete(now), executionContext.appContext().appId());
            log.info(
                    "fileInternalDeleted tenantId={} fileCode={} bizType={} bizId={} bizRole={} sensitivity={} traceId={}",
                    command.tenantId(),
                    asset.fileCode(),
                    binding.bizType(),
                    binding.bizId(),
                    binding.bizRole(),
                    asset.sensitivityLevel(),
                    TraceContext.currentTraceId()
            );
        }
    }

    /** All mutators use physical file ID -> binding ID order and evaluate guards only after these fresh locks. */
    private List<FileBinding> lockMutationBindings(Long tenantId, Long appId, List<FileBinding> candidates) {
        var locked = new java.util.ArrayList<FileBinding>();
        var ordered = candidates.stream().sorted(java.util.Comparator.comparing(FileBinding::fileId)
                .thenComparing(FileBinding::bindingId)).toList();
        for (var before : ordered) {
            if (storageOwner != null) storageOwner.lockOwner(repository.findAssetById(tenantId, before.fileId())
                    .orElseThrow(() -> new FileAccessDeniedException("Active role file unavailable")));
            var asset = repository.findAssetByIdForUpdate(tenantId,before.fileId())
                    .orElseThrow(() -> new FileAccessDeniedException("Active role file unavailable"));
            var binding = repository.findBindingByIdForUpdate(tenantId,appId,before.bindingId())
                    .orElseThrow(() -> new FileAccessDeniedException("Active role binding unavailable"));
            if (!binding.tenantId().equals(tenantId) || !binding.sourceAppId().equals(appId)
                    || !binding.fileId().equals(asset.fileId()) || !binding.matchesRole(before.bizType(),before.bizId(),before.bizRole()))
                throw new FileAccessDeniedException("Active role binding changed");
            if (binding.unboundAt()==null) locked.add(binding);
        }
        return List.copyOf(locked);
    }

    private FileBinding binding(
            CreatePresignedFileUploadCommand command,
            FileAsset asset,
            FileVisibility visibility,
            Instant now
    ) {
        return new FileBinding(idSupplier.get(), command.context().tenantId(), command.context().appId(), asset.fileId(), command.bizType(), command.bizId(), command.bizRole(), visibility, 0, actorType(command.context()), command.context().actor().actorId(), now, null, command.context().executionReference(), null, null, null);
    }

    private FileBinding binding(
            DirectFileUploadCommand command, FileAsset asset, FileVisibility visibility, Instant now
    ) {
        return binding(command, asset, visibility, now, idSupplier.get());
    }

    private FileBinding binding(DirectFileUploadCommand command, FileAsset asset, FileVisibility visibility, Instant now, Long bindingId) {
        return new FileBinding(bindingId, command.context().tenantId(), command.context().appId(), asset.fileId(), command.bizType(), command.bizId(), command.bizRole(), visibility, 0, actorType(command.context()), command.context().actor().actorId(), now, null, command.context().executionReference(), null, null, null);
    }

    private static void logFileOperation(
            SecurityContext context,
            FileAsset asset,
            String eventName,
            String bizType,
            String bizId,
            String bizRole,
            FileVisibility visibility
    ) {
        log.info(
                "{} tenantId={} fileCode={} bizType={} bizId={} bizRole={} visibility={} sensitivity={} status={} traceId={}",
                eventName,
                asset.tenantId(),
                asset.fileCode(),
                bizType,
                bizId,
                bizRole,
                visibility,
                asset.sensitivityLevel(),
                asset.status(),
                context.traceId()
        );
    }

    private void validateMetadata(FileAsset asset, ObjectMetadata metadata, String commandChecksum) {
        if (metadata == null) {
            throw new FileValidationException("uploaded object metadata not found: " + asset.fileCode());
        }
        if (!asset.objectKey().equals(metadata.objectKey())) {
            throw new FileValidationException("uploaded object key mismatch: " + asset.fileCode());
        }
        if (!asset.sizeBytes().equals(metadata.sizeBytes())) {
            throw new FileValidationException("uploaded object size mismatch: " + asset.fileCode());
        }
        if (!asset.contentType().equals(metadata.contentType())) {
            throw new FileValidationException("uploaded object content type mismatch: " + asset.fileCode());
        }
        String actualChecksum = commandChecksum == null || commandChecksum.isBlank()
                ? metadata.checksumSha256()
                : commandChecksum;
        if (asset.checksumSha256() != null && actualChecksum != null && !asset.checksumSha256().equals(actualChecksum)) {
            throw new FileValidationException("uploaded object checksum mismatch: " + asset.fileCode());
        }
    }

    private DirectUploadContent directUploadContent(DirectFileUploadCommand command) {
        String declaredChecksum = optionalText(command.checksumSha256());
        if (declaredChecksum != null) {
            return new DirectUploadContent(declaredChecksum, command.inputStream());
        }
        byte[] content = readDirectUploadContent(command);
        if (content.length != command.sizeBytes()) {
            throw new FileValidationException("direct upload size mismatch declaration");
        }
        return new DirectUploadContent(sha256(content), new ByteArrayInputStream(content));
    }

    private DirectUploadContent verifyOwnedDirectContent(DirectFileUploadCommand command) {
        try (InputStream input = command.inputStream()) {
            if (command.sizeBytes() >= Integer.MAX_VALUE) {
                throw new FileValidationException("Owned direct upload content exceeds validation limit");
            }
            byte[] content = input.readNBytes(Math.toIntExact(command.sizeBytes() + 1));
            if (content.length != command.sizeBytes()) {
                throw new FileValidationException("direct upload size mismatch declaration");
            }
            String checksum = sha256(content);
            String expected = optionalText(command.checksumSha256());
            if (expected != null && !expected.equals(checksum)) {
                throw new FileValidationException("direct upload checksum mismatch declaration");
            }
            return new DirectUploadContent(checksum, new ByteArrayInputStream(content));
        } catch (IOException ex) {
            throw new FileStorageException("failed to read direct upload input stream", ex);
        }
    }

    private static byte[] readDirectUploadContent(DirectFileUploadCommand command) {
        try (InputStream input = command.inputStream()) {
            return input.readAllBytes();
        } catch (IOException ex) {
            throw new FileStorageException("failed to read direct upload input stream", ex);
        }
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 digest is not available", ex);
        }
    }

    private static String optionalText(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private void requireAllowedSize(long sizeBytes) {
        if (sizeBytes > properties.getMaxSizeBytes()) {
            throw new FileValidationException(
                    "file exceeds maximum allowed size of " + properties.getMaxSizeBytes() + " bytes");
        }
    }

    private boolean hasAppBinding(Long tenantId, Long appId, FileAsset asset) {
        return asset.tenantId().equals(tenantId) && repository.findBindingsByFileId(tenantId, appId, asset.fileId()).stream()
                .anyMatch(binding -> binding.unboundAt() == null && binding.tenantId().equals(tenantId)
                        && binding.sourceAppId().equals(appId) && binding.fileId().equals(asset.fileId()));
    }

    private static void requireOrdinaryUploadVisibility(FileVisibility visibility) {
        if (visibility == FileVisibility.OWNER_API)
            throw new FileAccessDeniedException("Owner API files require an internal reserved upload");
    }

    private void requireGenericFileAccess(SecurityContext context, FileAsset asset) {
        requireGenericFileAccess(repository.findBindingsByFileId(context.tenantId(), context.appId(), asset.fileId()));
    }

    private static void requireGenericFileAccess(List<FileBinding> bindings) {
        if (!permitsGenericFileAccess(bindings))
            throw new FileAccessDeniedException("File is available only through its owning API");
    }

    private static boolean permitsGenericFileAccess(List<FileBinding> bindings) {
        return bindings.stream().noneMatch(binding -> binding.unboundAt() == null && binding.visibility() == FileVisibility.OWNER_API);
    }

    private void requireAppBinding(Long tenantId, Long appId, FileAsset asset) {
        if (!hasAppBinding(tenantId, appId, asset)) throw new FileAccessDeniedException("File has no active binding in the current App and tenant");
    }

    private void requireExpectedActiveBinding(ExpectedFileBinding expected, Long tenantId, Long sourceAppId, FileAsset asset) {
        boolean active = repository.hasActiveBinding(tenantId, sourceAppId, asset.fileId(), expected.bizType(), expected.bizId(), expected.bizRole());
        if (!active) {
            throw new FileAccessDeniedException("file is not bound to expected business object");
        }
    }

    private static FileActorType actorType(SecurityContext context) {
        return switch (context.actor().actorType()) {
            case SYS_USER -> FileActorType.SYS_USER;
            case CUSTOMER -> FileActorType.CUSTOMER;
            case SYSTEM -> FileActorType.SYSTEM;
            case GRANT -> throw new FileAccessDeniedException("grant file access is not allowed");
            case ANONYMOUS -> throw new FileAccessDeniedException("anonymous file access is not allowed");
        };
    }

    private Execution storageExecution(SecurityContext context) {
        return storageOwner == null ? null : Execution.from(context);
    }

    private ObjectStoragePort readStorage(FileAsset asset, io.saasforge.file.domain.StorageWriteObligation.Execution actual,
            String bizType, String bizId, String bizRole) {
        return storageOwner == null ? storage : storageOwner.readStorage(asset, actual, bizType, bizId, bizRole);
    }

    private ObjectStoragePort readStorage(FileAsset asset, io.saasforge.file.domain.StorageWriteObligation.Execution actual,
            String bizType, String bizId, String bizRole, Long expectedBindingId) {
        return storageOwner == null ? storage : storageOwner.readStorage(asset, actual, bizType, bizId, bizRole, expectedBindingId);
    }

    private ObjectStoragePort readStorage(FileAsset asset, io.saasforge.file.domain.StorageWriteObligation.Execution actual,
            String bizType, String bizId, String bizRole, Long expectedBindingId, SystemFileStorageProof systemProof, String internalPurpose) {
        return storageOwner == null ? storage
                : storageOwner.readStorage(asset, actual, bizType, bizId, bizRole, expectedBindingId, systemProof, internalPurpose);
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }

    private record DirectUploadContent(String checksumSha256, InputStream inputStream) {
    }

    private record ReadableFile(FileAsset asset, FileBinding binding) { }
}
