package io.saasforge.file.domain;

import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.domain.StorageWriteObligation.Target;

import java.time.Instant;
import java.util.Locale;
import java.util.Objects;

/** Exact staged predecessor affinity and the verified version of a completed upload. */
public record LegacyStorageReadPin(Long attemptId, Long credentialId, Long credentialBindingId,
        long bindingGeneration, long materialVersion, Target target,
        Long tenantId, Long sourceAppId, Long fileId, Long bindingId, String fileCode, String objectKey,
        String nativeObjectPath, String bizType, String bizId, String bizRole,
        FileAssetStatus sourceStatus, FileUploadMode sourceMode, Instant originalUploadExpiry,
        String completedVersion, String relatedFingerprint) {

    public boolean matchesCaller(Execution caller) {
        return tenantId.equals(caller.tenantId()) && sourceAppId.equals(caller.sourceAppId());
    }

    public boolean matchesAsset(FileAsset asset) {
        if (!matchesCoordinates(asset) || !asset.isAvailable()) return false;
        if (sourceStatus == FileAssetStatus.AVAILABLE && sourceMode == FileUploadMode.DIRECT) {
            return asset.uploadExpiresAt() == null && asset.objectVersion() == null && completedVersion == null;
        }
        return ordinaryMinioUpload(asset) && nativeVersion(completedVersion) && completedVersion.equals(asset.objectVersion());
    }

    public boolean matchesPendingUpload(FileAsset asset) {
        return matchesCoordinates(asset) && ordinaryMinioUpload(asset) && asset.status() == FileAssetStatus.PENDING_UPLOAD
                && asset.objectVersion() == null && completedVersion == null;
    }

    private boolean ordinaryMinioUpload(FileAsset asset) {
        return sourceStatus == FileAssetStatus.PENDING_UPLOAD && sourceMode == FileUploadMode.PRESIGNED
                && "MINIO".equals(target.provider()) && asset.uploadMaximumBytes() == null && originalUploadExpiry != null
                && originalUploadExpiry.equals(asset.uploadExpiresAt()) && reliableChecksum(asset.checksumSha256());
    }

    private boolean matchesCoordinates(FileAsset asset) {
        String provider = asset.storageProvider().toLowerCase(Locale.ROOT);
        return tenantId.equals(asset.tenantId()) && fileId.equals(asset.fileId()) && fileCode.equals(asset.fileCode())
                && objectKey.equals(asset.objectKey()) && target.bucket().equals(asset.storageBucket())
                && ("MINIO".equals(target.provider()) ? "minio".equals(provider) : "cos".equals(provider) || "tencent-cos".equals(provider))
                && asset.uploadMode() == sourceMode && asset.deletedAt() == null;
    }

    public static boolean reliableChecksum(String value) {
        return value != null && value.matches("[0-9A-Fa-f]{64}");
    }

    public static boolean nativeVersion(String value) {
        return value != null && !"null".equalsIgnoreCase(value) && value.matches("[A-Za-z0-9._-]{1,160}");
    }

    public boolean matchesOriginalBinding(FileAsset asset, FileBinding binding) {
        return bindingId.equals(binding.bindingId()) && tenantId.equals(binding.tenantId()) && sourceAppId.equals(binding.sourceAppId())
                && fileId.equals(binding.fileId()) && bizType.equals(binding.bizType()) && bizId.equals(binding.bizId())
                && bizRole.equals(binding.bizRole()) && asset.createdAt().equals(binding.boundAt())
                && asset.createdByType() == binding.boundByType() && Objects.equals(asset.createdById(), binding.boundById());
    }
}
