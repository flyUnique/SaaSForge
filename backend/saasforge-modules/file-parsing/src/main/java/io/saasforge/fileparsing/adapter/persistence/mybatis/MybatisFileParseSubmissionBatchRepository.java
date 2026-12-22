package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import io.saasforge.fileparsing.core.request.FileParseSubmissionBatch;
import io.saasforge.fileparsing.core.request.FileParseSubmissionBatchStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionItem;
import io.saasforge.fileparsing.core.request.FileParseSubmissionItemStatus;
import io.saasforge.fileparsing.port.FileParseSubmissionBatchRepository;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisFileParseSubmissionBatchRepository implements FileParseSubmissionBatchRepository {

    private final FileParseSubmissionBatchMapper batchMapper;
    private final FileParseSubmissionItemMapper itemMapper;

    public MybatisFileParseSubmissionBatchRepository(
            FileParseSubmissionBatchMapper batchMapper,
            FileParseSubmissionItemMapper itemMapper
    ) {
        this.batchMapper = Objects.requireNonNull(batchMapper, "batchMapper must not be null");
        this.itemMapper = Objects.requireNonNull(itemMapper, "itemMapper must not be null");
    }

    @Override
    public void saveBatch(FileParseSubmissionBatch batch) {
        batchMapper.insert(toEntity(batch));
    }

    @Override
    public void saveItems(List<FileParseSubmissionItem> items) {
        Objects.requireNonNull(items, "items must not be null").forEach(item -> itemMapper.insert(toEntity(item)));
    }

    @Override
    public Optional<FileParseSubmissionBatch> findById(Long tenantId, Long sourceAppId, Long batchId) {
        return Optional.ofNullable(batchMapper.selectOne(new QueryWrapper<FileParseSubmissionBatchEntity>()
                        .eq("tenant_id", requireId(tenantId, "tenantId"))
                        .eq("source_app_id", requireId(sourceAppId, "sourceAppId"))
                        .eq("id", requireId(batchId, "batchId"))))
                .map(MybatisFileParseSubmissionBatchRepository::toDomain);
    }

    @Override
    public Optional<FileParseSubmissionBatch> findByIdempotencyKey(
            Long tenantId,
            Long sourceAppId,
            String idempotencyKey
    ) {
        return Optional.ofNullable(batchMapper.selectOne(new QueryWrapper<FileParseSubmissionBatchEntity>()
                        .eq("tenant_id", requireId(tenantId, "tenantId"))
                        .eq("source_app_id", requireId(sourceAppId, "sourceAppId"))
                        .eq("idempotency_key", requireText(idempotencyKey, "idempotencyKey"))))
                .map(MybatisFileParseSubmissionBatchRepository::toDomain);
    }

    @Override
    public List<FileParseSubmissionItem> listItems(Long tenantId, Long sourceAppId, Long batchId) {
        return itemMapper.selectList(new QueryWrapper<FileParseSubmissionItemEntity>()
                        .eq("tenant_id", requireId(tenantId, "tenantId"))
                        .eq("source_app_id", requireId(sourceAppId, "sourceAppId"))
                        .eq("batch_id", requireId(batchId, "batchId"))
                        .orderByAsc("item_order", "id"))
                .stream().map(MybatisFileParseSubmissionBatchRepository::toDomain).toList();
    }

    @Override
    public boolean updateBatch(FileParseSubmissionBatch batch, long expectedVersionNo) {
        return batchMapper.update(null, new UpdateWrapper<FileParseSubmissionBatchEntity>()
                .set("status", batch.status().name())
                .set("accepted_item_count", batch.acceptedItemCount())
                .set("failed_item_count", batch.failedItemCount())
                .set("updated_at", batch.updatedAt())
                .set("version_no", batch.versionNo())
                .eq("tenant_id", batch.tenantId())
                .eq("source_app_id", batch.sourceAppId())
                .eq("id", batch.id())
                .eq("version_no", expectedVersionNo)) == 1;
    }

    @Override
    public boolean updateItem(FileParseSubmissionItem item, long expectedVersionNo) {
        return itemMapper.update(null, new UpdateWrapper<FileParseSubmissionItemEntity>()
                .set("status", item.status().name())
                .set("file_code", item.fileCode())
                .set("request_id", item.requestId())
                .set("async_job_id", item.asyncJobId())
                .set("error_code", item.errorCode())
                .set("error_summary", item.errorSummary())
                .set("attempt_no", item.attemptNo())
                .set("updated_at", item.updatedAt())
                .set("version_no", item.versionNo())
                .eq("tenant_id", item.tenantId())
                .eq("source_app_id", item.sourceAppId())
                .eq("id", item.id())
                .eq("batch_id", item.batchId())
                .eq("version_no", expectedVersionNo)) == 1;
    }

    private static FileParseSubmissionBatchEntity toEntity(FileParseSubmissionBatch value) {
        FileParseSubmissionBatchEntity entity = new FileParseSubmissionBatchEntity();
        entity.id = value.id();
        entity.tenantId = value.tenantId();
        entity.sourceAppId = value.sourceAppId();
        entity.profileCode = value.profileCode();
        entity.bizType = value.bizType();
        entity.bizId = value.bizId();
        entity.idempotencyKey = value.idempotencyKey();
        entity.requestDigest = value.requestDigest();
        entity.status = value.status().name();
        entity.expectedItemCount = value.expectedItemCount();
        entity.acceptedItemCount = value.acceptedItemCount();
        entity.failedItemCount = value.failedItemCount();
        entity.requestedByType = value.requestedByType();
        entity.requestedById = value.requestedById();
        entity.createdAt = value.createdAt();
        entity.updatedAt = value.updatedAt();
        entity.versionNo = value.versionNo();
        return entity;
    }

    private static FileParseSubmissionItemEntity toEntity(FileParseSubmissionItem value) {
        FileParseSubmissionItemEntity entity = new FileParseSubmissionItemEntity();
        entity.id = value.id();
        entity.batchId = value.batchId();
        entity.tenantId = value.tenantId();
        entity.sourceAppId = value.sourceAppId();
        entity.itemOrder = value.itemOrder();
        entity.sourceItemOrder = value.sourceItemOrder();
        entity.clientFileId = value.clientFileId();
        entity.sourceClientFileId = value.sourceClientFileId();
        entity.sourceFileCode = value.sourceFileCode();
        entity.safeFilename = value.safeFilename();
        entity.memberPathDigest = value.memberPathDigest();
        entity.contentType = value.contentType();
        entity.sizeBytes = value.sizeBytes();
        entity.checksumSha256 = value.checksumSha256();
        entity.bizRole = value.bizRole();
        entity.requestGroupKey = value.requestGroupKey();
        entity.status = value.status().name();
        entity.fileCode = value.fileCode();
        entity.requestId = value.requestId();
        entity.asyncJobId = value.asyncJobId();
        entity.errorCode = value.errorCode();
        entity.errorSummary = value.errorSummary();
        entity.attemptNo = value.attemptNo();
        entity.createdAt = value.createdAt();
        entity.updatedAt = value.updatedAt();
        entity.versionNo = value.versionNo();
        return entity;
    }

    private static FileParseSubmissionBatch toDomain(FileParseSubmissionBatchEntity entity) {
        return new FileParseSubmissionBatch(
                entity.id, entity.tenantId, entity.sourceAppId, entity.profileCode, entity.bizType, entity.bizId,
                entity.idempotencyKey, entity.requestDigest, FileParseSubmissionBatchStatus.valueOf(entity.status),
                entity.expectedItemCount, entity.acceptedItemCount, entity.failedItemCount,
                entity.requestedByType, entity.requestedById, entity.createdAt, entity.updatedAt, entity.versionNo
        );
    }

    private static FileParseSubmissionItem toDomain(FileParseSubmissionItemEntity entity) {
        return new FileParseSubmissionItem(
                entity.id, entity.batchId, entity.tenantId, entity.sourceAppId, entity.itemOrder,
                entity.sourceItemOrder, entity.clientFileId, entity.sourceClientFileId, entity.sourceFileCode,
                entity.safeFilename, entity.memberPathDigest, entity.contentType, entity.sizeBytes,
                entity.checksumSha256, entity.bizRole, entity.requestGroupKey,
                FileParseSubmissionItemStatus.valueOf(entity.status),
                entity.fileCode, entity.requestId, entity.asyncJobId, entity.errorCode, entity.errorSummary,
                entity.attemptNo, entity.createdAt, entity.updatedAt, entity.versionNo
        );
    }

    private static Long requireId(Long value, String name) {
        if (value == null || value < 1) throw new IllegalArgumentException(name + " must be positive");
        return value;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " must not be blank");
        return value.trim();
    }
}
