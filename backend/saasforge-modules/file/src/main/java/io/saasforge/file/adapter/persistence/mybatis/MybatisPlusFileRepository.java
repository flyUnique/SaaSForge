package io.saasforge.file.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.common.persistence.mybatis.MybatisPlusRepositorySupport;
import io.saasforge.file.application.TemporaryFileBindingCandidate;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.port.FileRepository;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

public class MybatisPlusFileRepository implements FileRepository {
    @Override
    public boolean isObjectDeletionCompleted(Long tenantId, Long sourceAppId, Long fileId) {
        io.saasforge.security.ExecutionScope.APP.validate(tenantId, sourceAppId);
        return assetMapper.objectDeletionCompleted(tenantId, sourceAppId, fileId) == 1;
    }


    private final FileAssetMapper assetMapper;
    private final FileBindingMapper bindingMapper;
    private final FileEntityConverter converter;

    public MybatisPlusFileRepository(FileAssetMapper assetMapper, FileBindingMapper bindingMapper) {
        this(assetMapper, bindingMapper, new FileEntityConverter());
    }

    public MybatisPlusFileRepository(
            FileAssetMapper assetMapper,
            FileBindingMapper bindingMapper,
            FileEntityConverter converter
    ) {
        this.assetMapper = Objects.requireNonNull(assetMapper, "assetMapper must not be null");
        this.bindingMapper = Objects.requireNonNull(bindingMapper, "bindingMapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void lockActiveRole(Long tenantId, Long sourceAppId, String bizType, String bizId, String bizRole) {
        io.saasforge.security.ExecutionScope.APP.validate(tenantId, sourceAppId);
        requireText(bizType, "bizType must not be blank");
        requireText(bizId, "bizId must not be blank");
        requireText(bizRole, "bizRole must not be blank");
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
                || org.springframework.transaction.support.TransactionSynchronizationManager.isCurrentTransactionReadOnly())
            throw new IllegalStateException("Active file role locking requires a write transaction");
        bindingMapper.lockActiveRole(tenantId, sourceAppId, bizType, bizId, bizRole);
    }

    @Override
    public void saveAsset(FileAsset asset) {
        MybatisPlusRepositorySupport.upsertById(assetMapper, converter.toAssetEntity(asset));
    }

    @Override
    public void saveAssetForObjectDeletion(FileAsset asset, Long sourceAppId) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("File cleanup delegation requires a write transaction");
        }
        if (sourceAppId == null || sourceAppId <= 0 || asset.status() != io.saasforge.file.domain.FileAssetStatus.DELETED || asset.deletedAt() == null) {
            throw new IllegalArgumentException("File cleanup delegation requires a deleted asset and trusted App");
        }
        saveAsset(asset);
        if (assetMapper.requestObjectDeletion(asset.tenantId(), sourceAppId, asset.fileId()) != 1) {
            throw new IllegalStateException("File cleanup owner must match the deleting App binding");
        }
    }

    @Override
    public void saveBinding(FileBinding binding) {
        MybatisPlusRepositorySupport.upsertById(bindingMapper, converter.toBindingEntity(binding));
    }

    @Override
    public Optional<FileAsset> findAssetByCode(Long tenantId, String fileCode) {
        if (tenantId == null || fileCode == null || fileCode.isBlank()) {
            return Optional.empty();
        }
        return assetMapper.selectList(Wrappers.lambdaQuery(FileAssetEntity.class)
                        .eq(FileAssetEntity::getTenantId, tenantId)
                        .eq(FileAssetEntity::getFileCode, fileCode)
                        .isNull(FileAssetEntity::getDeletedAt))
                .stream()
                .findFirst()
                .map(converter::toAssetDomain);
    }

    @Override
    public Optional<FileAsset> findUploadForDiscard(Long tenantId, String fileCode) {
        if (tenantId == null || fileCode == null || fileCode.isBlank()) { return Optional.empty(); }
        return assetMapper.selectList(Wrappers.lambdaQuery(FileAssetEntity.class)
                        .eq(FileAssetEntity::getTenantId, tenantId)
                        .eq(FileAssetEntity::getFileCode, fileCode))
                .stream().findFirst().map(converter::toAssetDomain);
    }

    @Override
    public Optional<FileBinding> findUploadBindingForDiscard(Long tenantId, Long sourceAppId, Long fileId, String bizType, String bizId) {
        io.saasforge.security.ExecutionScope.APP.validate(tenantId, sourceAppId);
        if (tenantId == null || fileId == null || bizType == null || bizId == null) { return Optional.empty(); }
        return bindingMapper.selectList(Wrappers.lambdaQuery(FileBindingEntity.class)
                        .eq(FileBindingEntity::getTenantId, tenantId)
                        .eq(FileBindingEntity::getSourceAppId, sourceAppId)
                        .eq(FileBindingEntity::getFileId, fileId)
                        .eq(FileBindingEntity::getBizType, bizType)
                        .eq(FileBindingEntity::getBizId, bizId)
                        .orderByDesc(FileBindingEntity::getBoundAt))
                .stream().findFirst().map(converter::toBindingDomain);
    }

    @Override
    public Optional<FileAsset> findAssetById(Long tenantId, Long fileId) {
        if (tenantId == null || fileId == null) {
            return Optional.empty();
        }
        return assetMapper.selectList(Wrappers.lambdaQuery(FileAssetEntity.class)
                        .eq(FileAssetEntity::getTenantId, tenantId)
                        .eq(FileAssetEntity::getId, fileId)
                        .isNull(FileAssetEntity::getDeletedAt))
                .stream()
                .findFirst()
                .map(converter::toAssetDomain);
    }

    @Override
    public Optional<FileAsset> findAssetByIdempotencyKey(
            Long tenantId,
            FileActorType createdByType,
            Long createdById,
            String idempotencyKey
    ) {
        if (tenantId == null
                || createdByType == null
                || createdById == null && createdByType != FileActorType.SYSTEM
                || idempotencyKey == null
                || idempotencyKey.isBlank()) {
            return Optional.empty();
        }
        return assetMapper.selectList(Wrappers.lambdaQuery(FileAssetEntity.class)
                        .eq(FileAssetEntity::getTenantId, tenantId)
                        .eq(FileAssetEntity::getCreatedByType, createdByType.name())
                        .eq(createdById != null, FileAssetEntity::getCreatedById, createdById)
                        .isNull(createdById == null, FileAssetEntity::getCreatedById)
                        .eq(FileAssetEntity::getIdempotencyKey, idempotencyKey)
                        .isNull(FileAssetEntity::getDeletedAt))
                .stream()
                .findFirst()
                .map(converter::toAssetDomain);
    }

    @Override
    public List<FileBinding> findBindingsByFileId(Long tenantId, Long sourceAppId, Long fileId) {
        io.saasforge.security.ExecutionScope.APP.validate(tenantId, sourceAppId);
        if (tenantId == null || fileId == null) {
            return List.of();
        }
        return bindingMapper.selectList(Wrappers.lambdaQuery(FileBindingEntity.class)
                        .eq(FileBindingEntity::getTenantId, tenantId)
                        .eq(FileBindingEntity::getSourceAppId, sourceAppId)
                        .eq(FileBindingEntity::getFileId, fileId)
                        .isNull(FileBindingEntity::getUnboundAt)
                        .orderByAsc(FileBindingEntity::getSortOrder)
                        .orderByAsc(FileBindingEntity::getBoundAt))
                .stream()
                .map(converter::toBindingDomain)
                .toList();
    }

    @Override
    public List<FileBinding> findActiveBindingsByBizRef(Long tenantId, Long sourceAppId, String bizType, String bizId) {
        io.saasforge.security.ExecutionScope.APP.validate(tenantId, sourceAppId);
        if (tenantId == null || bizType == null || bizType.isBlank() || bizId == null || bizId.isBlank()) {
            return List.of();
        }
        return bindingMapper.selectList(Wrappers.lambdaQuery(FileBindingEntity.class)
                        .eq(FileBindingEntity::getTenantId, tenantId)
                        .eq(FileBindingEntity::getSourceAppId, sourceAppId)
                        .eq(FileBindingEntity::getBizType, bizType)
                        .eq(FileBindingEntity::getBizId, bizId)
                        .isNull(FileBindingEntity::getUnboundAt)
                        .orderByAsc(FileBindingEntity::getSortOrder)
                        .orderByAsc(FileBindingEntity::getBoundAt))
                .stream()
                .map(converter::toBindingDomain)
                .toList();
    }

    @Override public List<FileBinding> findOwnedMetadataBindingsByFileId(Long sourceAppId, Long fileId, String bizType, String bizId, String bizRole) {
        if (sourceAppId == null || sourceAppId <= 0 || fileId == null || fileId <= 0 || bizType == null || bizType.isBlank()
                || bizId == null || bizId.isBlank() || bizRole == null || bizRole.isBlank()) throw new IllegalArgumentException("Exact owned file identity required");
        return bindingMapper.findOwnedMetadataBindingsByFileId(sourceAppId, fileId, bizType, bizId, bizRole).stream().map(converter::toBindingDomain).toList();
    }

    @Override public List<FileBinding> findOwnedMetadataBindings(Long sourceAppId, String fileCode, String bizType, String bizId, String bizRole) {
        if (sourceAppId == null || sourceAppId <= 0 || fileCode == null || fileCode.isBlank() || bizType == null || bizType.isBlank()
                || bizId == null || bizId.isBlank() || bizRole == null || bizRole.isBlank()) throw new IllegalArgumentException("Exact owned file binding required");
        return bindingMapper.findOwnedMetadataBindings(sourceAppId, fileCode, bizType, bizId, bizRole).stream().map(converter::toBindingDomain).toList();
    }

    @Override
    public List<FileAsset> findAssetsByBizRef(Long tenantId, Long sourceAppId, String bizType, String bizId) {
        io.saasforge.security.ExecutionScope.APP.validate(tenantId, sourceAppId);
        if (tenantId == null || bizType == null || bizType.isBlank() || bizId == null || bizId.isBlank()) {
            return List.of();
        }
        List<Long> fileIds = bindingMapper.selectList(Wrappers.lambdaQuery(FileBindingEntity.class)
                        .eq(FileBindingEntity::getTenantId, tenantId)
                        .eq(FileBindingEntity::getSourceAppId, sourceAppId)
                        .eq(FileBindingEntity::getBizType, bizType)
                        .eq(FileBindingEntity::getBizId, bizId)
                        .isNull(FileBindingEntity::getUnboundAt)
                        .orderByAsc(FileBindingEntity::getSortOrder)
                        .orderByAsc(FileBindingEntity::getBoundAt))
                .stream()
                .map(FileBindingEntity::getFileId)
                .distinct()
                .toList();
        if (fileIds.isEmpty()) {
            return List.of();
        }
        Map<Long, FileAsset> assetsById = assetMapper.selectList(Wrappers.lambdaQuery(FileAssetEntity.class)
                        .eq(FileAssetEntity::getTenantId, tenantId)
                        .in(FileAssetEntity::getId, fileIds)
                        .isNull(FileAssetEntity::getDeletedAt))
                .stream()
                .map(converter::toAssetDomain)
                .collect(Collectors.toMap(FileAsset::fileId, Function.identity()));
        return fileIds.stream()
                .map(assetsById::get)
                .filter(Objects::nonNull)
                .toList();
    }

    @Override
    public List<TemporaryFileBindingCandidate> findExpiredActiveBindings(
            Long tenantId, Long sourceAppId,
            String bizType,
            String bizRole,
            Instant cutoff,
            Instant cursorBoundAt,
            Long cursorBindingId,
            int limit
    ) {
        if (sourceAppId == null || sourceAppId <= 0) { throw new IllegalArgumentException("sourceAppId must be positive"); }
        if (tenantId == null) {
            throw new IllegalArgumentException("tenantId must not be null");
        }
        requireText(bizType, "bizType must not be blank");
        requireText(bizRole, "bizRole must not be blank");
        Objects.requireNonNull(cutoff, "cutoff must not be null");
        if ((cursorBoundAt == null) != (cursorBindingId == null)) {
            throw new IllegalArgumentException("cursorBoundAt and cursorBindingId must both be present or absent");
        }
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive");
        }
        return List.copyOf(bindingMapper.findExpiredActiveBindings(
                tenantId,
                sourceAppId,
                bizType,
                bizRole,
                cutoff,
                cursorBoundAt,
                cursorBindingId,
                limit
        ));
    }

    @Override
    public List<FileBinding> findActiveBindingsByBizTypeBefore(
            Long tenantId, Long sourceAppId,
            String bizType,
            Instant cutoff,
            Long afterBindingId,
            int limit
    ) {
        if (sourceAppId == null || sourceAppId <= 0) { throw new IllegalArgumentException("sourceAppId must be positive"); }
        if (tenantId == null || bizType == null || bizType.isBlank() || cutoff == null
                || limit < 1) {
            return List.of();
        }
        return bindingMapper.findActiveByBizTypeBefore(
                        tenantId, sourceAppId, bizType, cutoff, afterBindingId, limit)
                .stream()
                .map(converter::toBindingDomain)
                .toList();
    }

    @Override
    public List<FileBinding> findBindingsByIds(Long tenantId, Long sourceAppId, Set<Long> bindingIds) {
        if (sourceAppId == null || sourceAppId <= 0) { throw new IllegalArgumentException("sourceAppId must be positive"); }
        if (tenantId == null || bindingIds == null || bindingIds.isEmpty()) {
            return List.of();
        }
        Set<Long> ids = bindingIds.stream()
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return List.of();
        }
        return bindingMapper.selectList(Wrappers.lambdaQuery(FileBindingEntity.class)
                        .eq(FileBindingEntity::getTenantId, tenantId)
                        .eq(FileBindingEntity::getSourceAppId, sourceAppId)
                        .in(FileBindingEntity::getId, ids)
                        .isNull(FileBindingEntity::getUnboundAt)
                        .orderByAsc(FileBindingEntity::getId))
                .stream()
                .map(converter::toBindingDomain)
                .toList();
    }

    @Override
    public Optional<FileBinding> findBindingByIdForUpdate(Long tenantId, Long sourceAppId, Long bindingId) {
        io.saasforge.security.ExecutionScope.APP.validate(tenantId, sourceAppId);
        if (tenantId == null || bindingId == null) {
            return Optional.empty();
        }
        return bindingMapper.selectList(Wrappers.lambdaQuery(FileBindingEntity.class)
                        .eq(FileBindingEntity::getTenantId, tenantId)
                        .eq(FileBindingEntity::getSourceAppId, sourceAppId)
                        .eq(FileBindingEntity::getId, bindingId)
                        .last("FOR UPDATE"))
                .stream()
                .findFirst()
                .map(converter::toBindingDomain);
    }

    @Override
    public Optional<FileAsset> findAssetByIdForUpdate(Long tenantId, Long fileId) {
        if (tenantId == null || fileId == null) {
            return Optional.empty();
        }
        return assetMapper.selectList(Wrappers.lambdaQuery(FileAssetEntity.class)
                        .eq(FileAssetEntity::getTenantId, tenantId)
                        .eq(FileAssetEntity::getId, fileId)
                        .last("FOR UPDATE"))
                .stream()
                .findFirst()
                .map(converter::toAssetDomain);
    }

    @Override
    public Optional<FileBinding> findActiveBinding(Long tenantId, Long sourceAppId, Long fileId, String bizType, String bizId, String bizRole) {
        io.saasforge.security.ExecutionScope.APP.validate(tenantId, sourceAppId);
        if (tenantId == null || fileId == null || isBlank(bizType) || isBlank(bizId) || isBlank(bizRole)) {
            return Optional.empty();
        }
        return Optional.ofNullable(bindingMapper.findActiveBinding(tenantId, sourceAppId, fileId, bizType, bizId, bizRole))
                .map(converter::toBindingDomain);
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
    @Override
    public List<FileBinding> findAllBindingsByFileIdForCleanup(Long tenantId, Long fileId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(fileId, "fileId must not be null");
        return bindingMapper.selectList(Wrappers.lambdaQuery(FileBindingEntity.class)
                        .eq(FileBindingEntity::getTenantId, tenantId).eq(FileBindingEntity::getFileId, fileId)
                        .orderByAsc(FileBindingEntity::getSourceAppId).orderByAsc(FileBindingEntity::getId))
                .stream().map(converter::toBindingDomain).toList();
    }

    @Override
    public List<FileBinding> findAllActiveBindingsByFileIdForInternalExecution(Long tenantId, Long fileId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(fileId, "fileId must not be null");
        return bindingMapper.selectList(Wrappers.lambdaQuery(FileBindingEntity.class)
                        .eq(FileBindingEntity::getTenantId, tenantId)
                        .eq(FileBindingEntity::getFileId, fileId)
                        .isNull(FileBindingEntity::getUnboundAt))
                .stream().map(converter::toBindingDomain).toList();
    }
}
