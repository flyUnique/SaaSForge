package io.saasforge.fileparsing.application.request;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.fileparsing.core.request.FileParseSubmissionBatch;
import io.saasforge.fileparsing.core.request.FileParseSubmissionBatchStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionItem;
import io.saasforge.fileparsing.core.request.FileParseSubmissionItemStatus;
import io.saasforge.fileparsing.port.FileParseSubmissionBatchRepository;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

public class FileParseSubmissionBatchService {

    private final FileParseSubmissionBatchRepository repository;
    private final Supplier<Long> idSupplier;
    private final Clock clock;

    public FileParseSubmissionBatchService(
            FileParseSubmissionBatchRepository repository,
            Supplier<Long> idSupplier,
            Clock clock
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public Optional<Snapshot> findByIdempotencyKey(SecurityContext context, String idempotencyKey) {
        requireContext(context);
        return repository.findByIdempotencyKey(context.tenantId(), context.appId(), idempotencyKey)
                .map(this::snapshot);
    }

    @Transactional
    public Snapshot create(CreateCommand command) {
        CreateCommand required = Objects.requireNonNull(command, "command must not be null");
        Optional<FileParseSubmissionBatch> existing = repository.findByIdempotencyKey(
                required.context().tenantId(),
                required.context().appId(),
                required.idempotencyKey()
        );
        if (existing.isPresent()) {
            requireSameDigest(existing.get(), required.requestDigest());
            return snapshot(existing.get());
        }
        Instant now = clock.instant();
        Long batchId = nextId();
        FileParseSubmissionBatch batch = new FileParseSubmissionBatch(
                batchId,
                required.context().tenantId(),
                required.context().appId(),
                required.profileCode(),
                required.bizType(),
                required.bizId(),
                required.idempotencyKey(),
                required.requestDigest(),
                FileParseSubmissionBatchStatus.PREPARING,
                required.items().size(),
                0,
                0,
                required.context().actor().actorType().name(),
                required.context().actor().actorId(),
                now,
                now,
                0
        );
        List<FileParseSubmissionItem> items = required.items().stream()
                .map(item -> item.toDomain(nextId(), batchId, required.context(), now))
                .toList();
        repository.saveBatch(batch);
        repository.saveItems(items);
        return new Snapshot(batch, items);
    }

    public Snapshot get(SecurityContext context, Long batchId) {
        requireContext(context);
        FileParseSubmissionBatch batch = repository.findById(context.tenantId(), context.appId(), batchId)
                .orElseThrow(() -> notFound("submission batch does not exist"));
        return snapshot(batch);
    }

    @Transactional
    public FileParseSubmissionItem markSubmitting(FileParseSubmissionItem item) {
        FileParseSubmissionItem updated = Objects.requireNonNull(item, "item must not be null").submitting(clock.instant());
        updateItem(updated, item.versionNo());
        return updated;
    }

    @Transactional
    public List<FileParseSubmissionItem> markSubmitting(List<FileParseSubmissionItem> items) {
        return Objects.requireNonNull(items, "items must not be null").stream()
                .map(this::markSubmittingWithoutTransactionBoundary)
                .toList();
    }

    @Transactional
    public FileParseSubmissionItem recordMaterialized(FileParseSubmissionItem item, String fileCode) {
        FileParseSubmissionItem updated = Objects.requireNonNull(item, "item must not be null")
                .materialized(fileCode, clock.instant());
        updateItem(updated, item.versionNo());
        return updated;
    }

    @Transactional
    public FileParseSubmissionItem recordAccepted(
            FileParseSubmissionItem item,
            String fileCode,
            Long requestId,
            Long asyncJobId
    ) {
        FileParseSubmissionItem updated = Objects.requireNonNull(item, "item must not be null")
                .accepted(fileCode, requestId, asyncJobId, clock.instant());
        updateItem(updated, item.versionNo());
        return updated;
    }

    @Transactional
    public List<FileParseSubmissionItem> recordAccepted(
            List<FileParseSubmissionItem> items,
            Long requestId,
            Long asyncJobId
    ) {
        Instant now = clock.instant();
        return Objects.requireNonNull(items, "items must not be null").stream()
                .map(item -> {
                    FileParseSubmissionItem updated = item.accepted(
                            Objects.requireNonNull(item.fileCode(), "materialized fileCode must not be null"),
                            requestId,
                            asyncJobId,
                            now
                    );
                    updateItem(updated, item.versionNo());
                    return updated;
                })
                .toList();
    }

    @Transactional
    public FileParseSubmissionItem recordFailed(FileParseSubmissionItem item, String errorCode, String safeSummary) {
        FileParseSubmissionItem updated = Objects.requireNonNull(item, "item must not be null")
                .failed(errorCode, safeSummary, clock.instant());
        updateItem(updated, item.versionNo());
        return updated;
    }

    @Transactional
    public List<FileParseSubmissionItem> recordFailed(
            List<FileParseSubmissionItem> items,
            String errorCode,
            String safeSummary
    ) {
        Instant now = clock.instant();
        return Objects.requireNonNull(items, "items must not be null").stream()
                .map(item -> {
                    FileParseSubmissionItem updated = item.failed(errorCode, safeSummary, now);
                    updateItem(updated, item.versionNo());
                    return updated;
                })
                .toList();
    }

    @Transactional
    public Snapshot refreshBatch(SecurityContext context, Long batchId) {
        Snapshot current = get(context, batchId);
        int accepted = (int) current.items().stream()
                .filter(item -> item.status() == FileParseSubmissionItemStatus.ACCEPTED).count();
        int failed = (int) current.items().stream()
                .filter(item -> item.status() == FileParseSubmissionItemStatus.FAILED).count();
        FileParseSubmissionBatchStatus status;
        if (accepted == current.batch().expectedItemCount()) {
            status = FileParseSubmissionBatchStatus.ACCEPTED;
        } else if (failed == current.batch().expectedItemCount()) {
            status = FileParseSubmissionBatchStatus.FAILED;
        } else if (accepted > 0 && failed > 0) {
            status = FileParseSubmissionBatchStatus.PARTIAL;
        } else {
            status = FileParseSubmissionBatchStatus.SUBMITTING;
        }
        FileParseSubmissionBatch updated = current.batch().withState(status, accepted, failed, clock.instant());
        if (!repository.updateBatch(updated, current.batch().versionNo())) {
            throw conflict("submission batch changed concurrently");
        }
        return snapshot(updated);
    }

    private Snapshot snapshot(FileParseSubmissionBatch batch) {
        return new Snapshot(
                batch,
                repository.listItems(batch.tenantId(), batch.sourceAppId(), batch.id())
        );
    }

    private void updateItem(FileParseSubmissionItem item, long expectedVersionNo) {
        if (!repository.updateItem(item, expectedVersionNo)) {
            throw conflict("submission item changed concurrently");
        }
    }

    private FileParseSubmissionItem markSubmittingWithoutTransactionBoundary(FileParseSubmissionItem item) {
        FileParseSubmissionItem required = Objects.requireNonNull(item, "item must not be null");
        FileParseSubmissionItem updated = required.submitting(clock.instant());
        updateItem(updated, required.versionNo());
        return updated;
    }

    private Long nextId() {
        Long id = idSupplier.get();
        if (id == null || id < 1) throw new IllegalStateException("file parsing id supplier returned an invalid id");
        return id;
    }

    private static void requireSameDigest(FileParseSubmissionBatch existing, String requestDigest) {
        if (!existing.requestDigest().equals(requestDigest)) {
            throw conflict("idempotency key was already used for different submission content");
        }
    }

    private static void requireContext(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.sessionId() == null) throw new IllegalArgumentException("context sessionId must not be null");
    }

    private static ApplicationException notFound(String message) {
        return new ApplicationException(ErrorType.NOT_FOUND, "FILE_PARSE_SUBMISSION_BATCH_NOT_FOUND", message);
    }

    private static ApplicationException conflict(String message) {
        return new ApplicationException(ErrorType.CONFLICT, "FILE_PARSE_SUBMISSION_BATCH_CONFLICT", message);
    }

    public record CreateCommand(
            SecurityContext context,
            String profileCode,
            String bizType,
            String bizId,
            String idempotencyKey,
            String requestDigest,
            List<NewItem> items
    ) {
        public CreateCommand {
            requireContext(context);
            profileCode = requireText(profileCode, "profileCode");
            bizType = requireText(bizType, "bizType");
            bizId = requireText(bizId, "bizId");
            idempotencyKey = requireText(idempotencyKey, "idempotencyKey");
            requestDigest = requireText(requestDigest, "requestDigest");
            items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
            if (items.isEmpty()) throw new IllegalArgumentException("items must not be empty");
        }
    }

    public record NewItem(
            int itemOrder,
            int sourceItemOrder,
            String clientFileId,
            String sourceClientFileId,
            String sourceFileCode,
            String safeFilename,
            String memberPathDigest,
            String contentType,
            long sizeBytes,
            String checksumSha256,
            String bizRole,
            String requestGroupKey,
            String fileCode
    ) {
        private FileParseSubmissionItem toDomain(Long id, Long batchId, SecurityContext context, Instant now) {
            return new FileParseSubmissionItem(
                    id, batchId, context.tenantId(), context.appId(), itemOrder, sourceItemOrder, clientFileId,
                    sourceClientFileId, sourceFileCode, safeFilename, memberPathDigest, contentType, sizeBytes,
                    checksumSha256, bizRole, requestGroupKey, FileParseSubmissionItemStatus.PREPARING, fileCode,
                    null, null, null, null, 0, now, now, 0
            );
        }
    }

    public record Snapshot(FileParseSubmissionBatch batch, List<FileParseSubmissionItem> items) {
        public Snapshot {
            batch = Objects.requireNonNull(batch, "batch must not be null");
            items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " must not be blank");
        return value.trim();
    }
}
