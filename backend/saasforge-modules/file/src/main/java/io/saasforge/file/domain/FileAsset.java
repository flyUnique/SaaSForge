package io.saasforge.file.domain;

import io.saasforge.file.port.ObjectMetadata;

import java.time.Instant;
import java.util.Objects;

public record FileAsset(
        Long fileId,
        Long tenantId,
        String fileCode,
        String originalFilename,
        String contentType,
        String extension,
        Long sizeBytes,
        String checksumSha256,
        String storageProvider,
        String storageBucket,
        String objectKey,
        String objectVersion,
        FileUploadMode uploadMode,
        Instant uploadExpiresAt,
        Long uploadMaximumBytes,
        String idempotencyKey,
        FileAssetStatus status,
        FileSensitivityLevel sensitivityLevel,
        FileActorType createdByType,
        Long createdById,
        Instant createdAt,
        Instant updatedAt,
        Instant deletedAt,
        Long versionNo
) {

    public FileAsset {
        Objects.requireNonNull(fileId, "fileId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        requireText(fileCode, "fileCode must not be blank");
        requireText(originalFilename, "originalFilename must not be blank");
        requireText(contentType, "contentType must not be blank");
        requireText(extension, "extension must not be blank");
        Objects.requireNonNull(sizeBytes, "sizeBytes must not be null");
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must not be negative");
        }
        requireText(storageProvider, "storageProvider must not be blank");
        requireText(storageBucket, "storageBucket must not be blank");
        requireText(objectKey, "objectKey must not be blank");
        Objects.requireNonNull(uploadMode, "uploadMode must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(sensitivityLevel, "sensitivityLevel must not be null");
        Objects.requireNonNull(createdByType, "createdByType must not be null");
        if (createdByType != FileActorType.SYSTEM) Objects.requireNonNull(createdById, "createdById must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        Objects.requireNonNull(versionNo, "versionNo must not be null");
    }

    public static FileAsset pendingPresigned(
            Long fileId,
            Long tenantId,
            String fileCode,
            String originalFilename,
            String contentType,
            String extension,
            Long sizeBytes,
            String checksumSha256,
            String storageProvider,
            String storageBucket,
            String objectKey,
            Instant uploadExpiresAt,
            String idempotencyKey,
            FileSensitivityLevel sensitivityLevel,
            FileActorType createdByType,
            Long createdById,
            Instant now
    ) {
        return new FileAsset(
                fileId,
                tenantId,
                fileCode,
                originalFilename,
                contentType,
                extension,
                sizeBytes,
                checksumSha256,
                storageProvider,
                storageBucket,
                objectKey,
                null,
                FileUploadMode.PRESIGNED,
                uploadExpiresAt,
                null,
                idempotencyKey,
                FileAssetStatus.PENDING_UPLOAD,
                sensitivityLevel,
                createdByType,
                createdById,
                now,
                now,
                null,
                0L
        );
    }

    public static FileAsset availableDirect(
            Long fileId,
            Long tenantId,
            String fileCode,
            String originalFilename,
            String contentType,
            String extension,
            Long sizeBytes,
            String checksumSha256,
            String storageProvider,
            String storageBucket,
            String objectKey,
            String idempotencyKey,
            FileSensitivityLevel sensitivityLevel,
            FileActorType createdByType,
            Long createdById,
            Instant now
    ) {
        return new FileAsset(
                fileId,
                tenantId,
                fileCode,
                originalFilename,
                contentType,
                extension,
                sizeBytes,
                checksumSha256,
                storageProvider,
                storageBucket,
                objectKey,
                null,
                FileUploadMode.DIRECT,
                null,
                null,
                idempotencyKey,
                FileAssetStatus.AVAILABLE,
                sensitivityLevel,
                createdByType,
                createdById,
                now,
                now,
                null,
                0L
        );
    }

    public static FileAsset availableInternalPresigned(
            Long fileId,
            Long tenantId,
            String fileCode,
            String contentType,
            Long sizeBytes,
            String checksumSha256,
            String storageProvider,
            String storageBucket,
            String objectKey,
            String idempotencyKey,
            Instant now
    ) {
        String extension = internalExtension(contentType);
        return new FileAsset(fileId, tenantId, fileCode, "internal-" + fileCode + "." + extension, contentType, extension,
                sizeBytes, checksumSha256, storageProvider, storageBucket, objectKey, null, FileUploadMode.PRESIGNED, null,
                null,
                idempotencyKey, FileAssetStatus.AVAILABLE, FileSensitivityLevel.RESTRICTED,
                FileActorType.SYSTEM, null, now, now, null, 0L);
    }

    public static FileAsset pendingDirect(Long fileId, Long tenantId, String fileCode, String filename, String contentType,
            String extension, Long sizeBytes, String checksum, String provider, String bucket, String objectKey,
            String idempotencyKey, FileSensitivityLevel sensitivity, FileActorType actorType, Long actorId, Instant now) {
        return new FileAsset(fileId, tenantId, fileCode, filename, contentType, extension, sizeBytes, checksum,
                provider, bucket, objectKey, null, FileUploadMode.DIRECT, null,
                null, idempotencyKey, FileAssetStatus.PENDING_UPLOAD,
                sensitivity, actorType, actorId, now, now, null, 0L);
    }

    public static FileAsset availableInternalDirect(
            Long fileId,
            Long tenantId,
            String fileCode,
            String contentType,
            Long sizeBytes,
            String checksumSha256,
            String storageProvider,
            String storageBucket,
            String objectKey,
            String idempotencyKey,
            Instant now
    ) {
        String extension = internalExtension(contentType);
        return new FileAsset(fileId, tenantId, fileCode, "internal-" + fileCode + "." + extension, contentType, extension,
                sizeBytes, checksumSha256, storageProvider, storageBucket, objectKey, null, FileUploadMode.DIRECT, null,
                null,
                idempotencyKey, FileAssetStatus.AVAILABLE, FileSensitivityLevel.RESTRICTED,
                FileActorType.SYSTEM, null, now, now, null, 0L);
    }

    public FileAsset complete(ObjectMetadata metadata, Instant now) {
        return complete(metadata, originalFilename, extension, objectVersion, now);
    }

    public FileAsset completeVersionedUpload(ObjectMetadata metadata, String verifiedVersion, Instant now) {
        if (uploadMode != FileUploadMode.PRESIGNED || uploadMaximumBytes != null || objectVersion != null) {
            throw new IllegalStateException("Ordinary pending presigned upload required");
        }
        requireText(verifiedVersion, "verified object version required");
        return complete(metadata, originalFilename, extension, verifiedVersion, now);
    }

    public FileAsset completeVerifiedPredecessorUpload(String nativeVersion, Instant now) {
        if (status != FileAssetStatus.PENDING_UPLOAD || uploadMode != FileUploadMode.PRESIGNED || uploadMaximumBytes != null
                || uploadExpiresAt == null || !uploadExpiresAt.isAfter(now) || objectVersion != null
                || !LegacyStorageReadPin.nativeVersion(nativeVersion) || !LegacyStorageReadPin.reliableChecksum(checksumSha256))
            throw new IllegalStateException("Pending predecessor upload and immutable version required");
        return new FileAsset(fileId, tenantId, fileCode, originalFilename, contentType, extension, sizeBytes, checksumSha256,
                storageProvider, storageBucket, objectKey, nativeVersion, uploadMode, uploadExpiresAt, uploadMaximumBytes,
                idempotencyKey, FileAssetStatus.AVAILABLE, sensitivityLevel, createdByType, createdById, createdAt, now,
                deletedAt, versionNo + 1);
    }

    public FileAsset completeInternalUpload(ObjectMetadata metadata, String filename, String extension, Instant now) {
        if (uploadMaximumBytes == null) {
            throw new IllegalStateException("Internal upload reservation required");
        }
        requireText(filename, "filename must not be blank");
        requireText(extension, "extension must not be blank");
        return complete(metadata, filename, extension, objectVersion, now);
    }

    public FileAsset completeVersionedInternalUpload(ObjectMetadata metadata, String filename, String extension,
            String verifiedVersion, Instant now) {
        if (uploadMode != FileUploadMode.PRESIGNED || uploadMaximumBytes == null || objectVersion != null) {
            throw new IllegalStateException("Internal pending presigned upload required");
        }
        requireText(filename, "filename must not be blank");
        requireText(extension, "extension must not be blank");
        requireText(verifiedVersion, "verified object version required");
        return complete(metadata, filename, extension, verifiedVersion, now);
    }

    private FileAsset complete(ObjectMetadata metadata, String filename, String completedExtension, String completedVersion, Instant now) {
        Objects.requireNonNull(metadata, "metadata must not be null");
        if (status != FileAssetStatus.PENDING_UPLOAD && status != FileAssetStatus.UPLOADING) {
            throw new IllegalStateException("file is not pending upload: " + fileCode);
        }
        return new FileAsset(
                fileId,
                tenantId,
                fileCode,
                filename,
                metadata.contentType(),
                completedExtension,
                metadata.sizeBytes(),
                metadata.checksumSha256() == null ? checksumSha256 : metadata.checksumSha256(),
                storageProvider,
                storageBucket,
                objectKey,
                completedVersion,
                uploadMode,
                uploadMaximumBytes == null ? null : uploadExpiresAt,
                uploadMaximumBytes,
                idempotencyKey,
                FileAssetStatus.AVAILABLE,
                sensitivityLevel,
                createdByType,
                createdById,
                createdAt,
                now,
                deletedAt,
                versionNo + 1
        );
    }

    public FileAsset reserveUploadBudget(long maximumBytes) {
        if (status != FileAssetStatus.PENDING_UPLOAD || maximumBytes < 1) throw new IllegalStateException("Pending upload budget required");
        return new FileAsset(fileId, tenantId, fileCode, originalFilename, contentType, extension, sizeBytes, checksumSha256,
                storageProvider, storageBucket, objectKey, objectVersion, uploadMode, uploadExpiresAt, maximumBytes,
                idempotencyKey, status, sensitivityLevel, createdByType, createdById, createdAt, updatedAt, deletedAt, versionNo);
    }

    public FileAsset cancelUpload(Instant now) {
        if (status == FileAssetStatus.BLOCKED || status == FileAssetStatus.AVAILABLE) return this;
        if (status != FileAssetStatus.PENDING_UPLOAD) throw new IllegalStateException("Upload is not pending");
        return new FileAsset(fileId, tenantId, fileCode, originalFilename, contentType, extension, sizeBytes, checksumSha256,
                storageProvider, storageBucket, objectKey, objectVersion, uploadMode, uploadExpiresAt, uploadMaximumBytes,
                idempotencyKey, FileAssetStatus.BLOCKED, sensitivityLevel, createdByType, createdById, createdAt, now, deletedAt, versionNo + 1);
    }

    public boolean isAvailable() {
        return status == FileAssetStatus.AVAILABLE;
    }

    public FileAsset delete(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        if (status == FileAssetStatus.DELETED) {
            return this;
        }
        return new FileAsset(
                fileId,
                tenantId,
                fileCode,
                originalFilename,
                contentType,
                extension,
                sizeBytes,
                checksumSha256,
                storageProvider,
                storageBucket,
                objectKey,
                objectVersion,
                uploadMode,
                uploadExpiresAt,
                uploadMaximumBytes,
                idempotencyKey,
                FileAssetStatus.DELETED,
                sensitivityLevel,
                createdByType,
                createdById,
                createdAt,
                now,
                now,
                versionNo + 1
        );
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }

    private static String internalExtension(String contentType) {
        return switch (contentType) {
            case "image/jpeg" -> "jpg";
            case "image/png" -> "png";
            case "image/webp" -> "webp";
            case "application/pdf" -> "pdf";
            case "application/zip" -> "zip";
            case "application/octet-stream" -> "bin";
            case "application/json" -> "json";
            case "text/plain" -> "txt";
            case "text/csv" -> "csv";
            default -> throw new IllegalArgumentException("unsupported internal artifact content type");
        };
    }
}
