package io.saasforge.file.adapter.persistence.mybatis;

import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileAssetStatus;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileUploadMode;
import io.saasforge.file.domain.FileVisibility;

import java.util.Objects;

public class FileEntityConverter {

    public FileAssetEntity toAssetEntity(FileAsset asset) {
        Objects.requireNonNull(asset, "asset must not be null");
        FileAssetEntity entity = new FileAssetEntity();
        entity.setId(asset.fileId());
        entity.setTenantId(asset.tenantId());
        entity.setFileCode(asset.fileCode());
        entity.setOriginalFilename(asset.originalFilename());
        entity.setContentType(asset.contentType());
        entity.setExtension(asset.extension());
        entity.setSizeBytes(asset.sizeBytes());
        entity.setChecksumSha256(asset.checksumSha256());
        entity.setStorageProvider(asset.storageProvider());
        entity.setStorageBucket(asset.storageBucket());
        entity.setObjectKey(asset.objectKey());
        entity.setObjectVersion(asset.objectVersion());
        entity.setUploadMode(asset.uploadMode().name());
        entity.setUploadExpiresAt(asset.uploadExpiresAt());
        entity.setUploadMaximumBytes(asset.uploadMaximumBytes());
        entity.setIdempotencyKey(asset.idempotencyKey());
        entity.setStatus(asset.status().name());
        entity.setSensitivityLevel(asset.sensitivityLevel().name());
        entity.setCreatedByType(asset.createdByType().name());
        entity.setCreatedById(asset.createdById());
        entity.setCreatedAt(asset.createdAt());
        entity.setUpdatedAt(asset.updatedAt());
        entity.setDeletedAt(asset.deletedAt());
        entity.setVersionNo(asset.versionNo());
        return entity;
    }

    public FileAsset toAssetDomain(FileAssetEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new FileAsset(
                entity.getId(),
                entity.getTenantId(),
                entity.getFileCode(),
                entity.getOriginalFilename(),
                entity.getContentType(),
                entity.getExtension(),
                entity.getSizeBytes(),
                entity.getChecksumSha256(),
                entity.getStorageProvider(),
                entity.getStorageBucket(),
                entity.getObjectKey(),
                entity.getObjectVersion(),
                FileUploadMode.valueOf(entity.getUploadMode()),
                entity.getUploadExpiresAt(),
                entity.getUploadMaximumBytes(),
                entity.getIdempotencyKey(),
                FileAssetStatus.valueOf(entity.getStatus()),
                FileSensitivityLevel.valueOf(entity.getSensitivityLevel()),
                FileActorType.valueOf(entity.getCreatedByType()),
                entity.getCreatedById(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getDeletedAt(),
                entity.getVersionNo()
        );
    }

    public FileBindingEntity toBindingEntity(FileBinding binding) {
        Objects.requireNonNull(binding, "binding must not be null");
        FileBindingEntity entity = new FileBindingEntity();
        entity.setId(binding.bindingId());
        entity.setTenantId(binding.tenantId());
        entity.setSourceAppId(binding.sourceAppId());
        entity.setFileId(binding.fileId());
        entity.setBizType(binding.bizType());
        entity.setBizId(binding.bizId());
        entity.setBizRole(binding.bizRole());
        entity.setVisibility(binding.visibility().name());
        entity.setSortOrder(binding.sortOrder());
        entity.setBoundByType(binding.boundByType().name());
        entity.setBoundById(binding.boundById());
        entity.setBoundAt(binding.boundAt());
        entity.setUnboundAt(binding.unboundAt());
        entity.setBoundExecutionReference(binding.boundExecutionReference());
        entity.setUnboundByType(binding.unboundByType() == null ? null : binding.unboundByType().name());
        entity.setUnboundById(binding.unboundById());
        entity.setUnboundExecutionReference(binding.unboundExecutionReference());
        return entity;
    }

    public FileBinding toBindingDomain(FileBindingEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new FileBinding(
                entity.getId(),
                entity.getTenantId(),
                entity.getSourceAppId(),
                entity.getFileId(),
                entity.getBizType(),
                entity.getBizId(),
                entity.getBizRole(),
                FileVisibility.valueOf(entity.getVisibility()),
                entity.getSortOrder(),
                FileActorType.valueOf(entity.getBoundByType()),
                entity.getBoundById(),
                entity.getBoundAt(),
                entity.getUnboundAt(),
                entity.getBoundExecutionReference(),
                entity.getUnboundByType() == null ? null : FileActorType.valueOf(entity.getUnboundByType()),
                entity.getUnboundById(),
                entity.getUnboundExecutionReference()
        );
    }
}
