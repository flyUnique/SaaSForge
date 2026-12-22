package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.request.FileParseSubmissionBatch;
import io.saasforge.fileparsing.core.request.FileParseSubmissionItem;

import java.util.List;
import java.util.Optional;

public interface FileParseSubmissionBatchRepository {

    void saveBatch(FileParseSubmissionBatch batch);

    void saveItems(List<FileParseSubmissionItem> items);

    Optional<FileParseSubmissionBatch> findById(Long tenantId, Long sourceAppId, Long batchId);

    Optional<FileParseSubmissionBatch> findByIdempotencyKey(
            Long tenantId,
            Long sourceAppId,
            String idempotencyKey
    );

    List<FileParseSubmissionItem> listItems(Long tenantId, Long sourceAppId, Long batchId);

    boolean updateBatch(FileParseSubmissionBatch batch, long expectedVersionNo);

    boolean updateItem(FileParseSubmissionItem item, long expectedVersionNo);
}
