package io.saasforge.fileparsing.application.request;

import io.saasforge.fileparsing.application.request.FileParseArchiveExpansionService.ExpandedArchiveInput;
import io.saasforge.fileparsing.application.request.FileParseArchiveExpansionService.InspectedArchiveInput;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.business.FileParseSourceBinding;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionBatch;
import io.saasforge.fileparsing.core.request.FileParseSubmissionBatchStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionItem;
import io.saasforge.fileparsing.core.request.FileParseSubmissionItemStatus;
import io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind;
import io.saasforge.fileparsing.port.FileParseSubmissionBatchRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileParseBatchBusinessSubmissionServiceTest {

    private static final String DIGEST = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String SECOND_DIGEST = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789";
    private static final Instant NOW = Instant.parse("2026-09-17T02:00:00Z");

    private final FileParseBusinessSubmissionService singleSubmission = mock(FileParseBusinessSubmissionService.class);
    private final FileParseArchiveExpansionService archiveExpansion = mock(FileParseArchiveExpansionService.class);
    private InMemoryBatchRepository repository;
    private FileParseBatchBusinessSubmissionService service;

    @BeforeEach
    void setUp() {
        repository = new InMemoryBatchRepository();
        AtomicLong ids = new AtomicLong(1000);
        FileParseSubmissionBatchService batches = new FileParseSubmissionBatchService(
                repository, ids::incrementAndGet, Clock.fixed(NOW, ZoneOffset.UTC)
        );
        service = new FileParseBatchBusinessSubmissionService(singleSubmission, archiveExpansion, batches);
    }

    @Test
    void persistsAcceptedBatchAndEverySubmittedItem() {
        when(singleSubmission.submit(any())).thenReturn(result(101L, 201L), result(102L, 202L));

        SubmitBatchFileParseRequestResult result = service.submit(command(
                "batch-ordinary",
                List.of(input("file-a", "a.pdf", "application/pdf", DIGEST, 0),
                        input("file-b", "b.pdf", "application/pdf", SECOND_DIGEST, 1))
        ));

        assertThat(result.status()).isEqualTo(FileParseSubmissionBatchStatus.ACCEPTED);
        assertThat(result.items()).extracting(SubmitBatchFileParseRequestResult.SubmittedFileParseRequestItemResult::requestId)
                .containsExactly(101L, 102L);
        assertThat(repository.batch).isNotNull();
        assertThat(repository.items).hasSize(2);
    }

    @Test
    void perItemGroupingKeepsOrdinaryImagesAndPdfInIndependentRequests() {
        when(singleSubmission.submit(any())).thenReturn(
                result(101L, 201L), result(102L, 202L), result(103L, 203L)
        );

        SubmitBatchFileParseRequestResult result = service.submit(command(
                "batch-ordinary-mixed-per-item",
                List.of(
                        input("image-a", "a.png", "image/png", DIGEST, 0),
                        input("image-b", "b.jpg", "image/jpeg", SECOND_DIGEST, 1),
                        input("pdf-a", "statement.pdf", "application/pdf", DIGEST.replace('0', '2'), 2)
                ),
                FileParseBatchRequestGroupingMode.PER_ITEM
        ));

        assertThat(result.items()).extracting(
                        SubmitBatchFileParseRequestResult.SubmittedFileParseRequestItemResult::requestId)
                .containsExactly(101L, 102L, 103L);
        assertThat(result.items()).extracting(
                        SubmitBatchFileParseRequestResult.SubmittedFileParseRequestItemResult::requestGroupKey)
                .containsExactly("item-0", "item-1", "item-2");
    }

    @Test
    void sameIdempotencyAndRequestDigestReplaysThePersistedBatch() {
        when(singleSubmission.submit(any())).thenReturn(result(101L, 201L));
        SubmitBatchBusinessFileParseCommand command = command(
                "batch-replay", List.of(input("file-a", "a.pdf", "application/pdf", DIGEST, 0))
        );

        SubmitBatchFileParseRequestResult first = service.submit(command);
        SubmitBatchFileParseRequestResult replay = service.submit(command);

        assertThat(replay.batchId()).isEqualTo(first.batchId());
        assertThat(replay.reusedExisting()).isTrue();
        verify(singleSubmission, times(1)).submit(any());
    }

    @Test
    void partialFailureIsDurableAndRetryOnlyProcessesFailedItems() {
        when(singleSubmission.submit(any())).thenReturn(result(101L, 201L))
                .thenThrow(new IllegalStateException("storage unavailable"))
                .thenReturn(result(103L, 203L));
        SubmitBatchFileParseRequestResult partial = service.submit(command(
                "batch-partial",
                List.of(input("file-a", "a.pdf", "application/pdf", DIGEST, 0),
                        input("file-b", "b.pdf", "application/pdf", SECOND_DIGEST, 1))
        ));

        assertThat(partial.status()).isEqualTo(FileParseSubmissionBatchStatus.PARTIAL);
        assertThat(partial.acceptedItemCount()).isEqualTo(1);
        assertThat(partial.failedItemCount()).isEqualTo(1);

        SubmitBatchFileParseRequestResult retried = service.retryFailed(context(), partial.batchId(), 0);

        assertThat(retried.status()).isEqualTo(FileParseSubmissionBatchStatus.ACCEPTED);
        assertThat(retried.items()).extracting(SubmitBatchFileParseRequestResult.SubmittedFileParseRequestItemResult::attemptNo)
                .containsExactly(1, 2);
        verify(singleSubmission, times(3)).submit(any());
    }

    @Test
    void zipMemberClientIdentityIncludesNormalizedPathDigest() {
        InspectedArchiveInput first = inspected("folder-a/receipt.png", 0, 0);
        InspectedArchiveInput second = inspected("folder-b/receipt.png", 1, 1);
        when(archiveExpansion.inspect(any())).thenReturn(List.of(first, second));
        when(archiveExpansion.materialize(any())).thenReturn(
                expanded("derived-a", "folder-a/receipt.png", 0),
                expanded("derived-b", "folder-b/receipt.png", 1)
        );
        when(singleSubmission.submit(any())).thenReturn(result(301L, 401L), result(302L, 402L));

        SubmitBatchFileParseRequestResult result = service.submit(command(
                "batch-zip", List.of(input("zip-file", "client-zip", "application/zip", DIGEST, 0))
        ));

        assertThat(result.items()).extracting(SubmitBatchFileParseRequestResult.SubmittedFileParseRequestItemResult::clientFileId)
                .allSatisfy(clientId -> assertThat(clientId).startsWith("client-zip:"))
                .doesNotHaveDuplicates();
        assertThat(result.items()).extracting(SubmitBatchFileParseRequestResult.SubmittedFileParseRequestItemResult::memberPathDigest)
                .doesNotContainNull().doesNotHaveDuplicates();
    }

    @Test
    void aggregatesImagesButKeepsEachPdfAsAnIndependentRequest() {
        when(singleSubmission.submit(any())).thenReturn(
                result(101L, 201L),
                result(102L, 202L),
                result(103L, 203L)
        );

        SubmitBatchFileParseRequestResult result = service.submit(command(
                "batch-mixed",
                List.of(
                        input("pdf-a", "a.pdf", "application/pdf", DIGEST, 0),
                        input("image-a", "a.png", "image/png", SECOND_DIGEST, 1),
                        input("image-b", "b.jpg", "image/jpeg", DIGEST, 2),
                        input("pdf-b", "b.pdf", "application/pdf", SECOND_DIGEST, 3)
                ),
                FileParseBatchRequestGroupingMode.AGGREGATE_IMAGES
        ));

        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<SubmitBusinessFileParseCommand> captor =
                org.mockito.ArgumentCaptor.forClass(SubmitBusinessFileParseCommand.class);
        verify(singleSubmission, times(3)).submit(captor.capture());
        assertThat(captor.getAllValues())
                .extracting(command -> command.inputItems().stream()
                        .map(SubmitFileParseInputItemCommand::clientFileId)
                        .toList())
                .containsExactly(
                        List.of("a.pdf"),
                        List.of("a.png", "b.jpg"),
                        List.of("b.pdf")
                );
        assertThat(result.items()).extracting(
                        SubmitBatchFileParseRequestResult.SubmittedFileParseRequestItemResult::requestId)
                .containsExactly(101L, 102L, 102L, 103L);
        assertThat(result.items()).extracting(
                        SubmitBatchFileParseRequestResult.SubmittedFileParseRequestItemResult::requestGroupKey)
                .containsExactly("item-0", "images", "images", "item-3");
    }

    @Test
    void usesTheImageRequestGroupForASingleImage() {
        when(singleSubmission.submit(any())).thenReturn(result(101L, 201L));

        SubmitBatchFileParseRequestResult result = service.submit(command(
                "batch-single-image",
                List.of(input("image-a", "a.png", "image/png", DIGEST, 0)),
                FileParseBatchRequestGroupingMode.AGGREGATE_IMAGES
        ));

        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.requestGroupKey()).isEqualTo("images");
            assertThat(item.requestId()).isEqualTo(101L);
        });
        verify(singleSubmission).submit(any());
    }

    @Test
    void retriesTheWholeImageGroupWithTheSameIdempotencyIdentity() {
        when(singleSubmission.submit(any()))
                .thenThrow(new IllegalStateException("temporary submit failure"))
                .thenReturn(result(201L, 301L));
        SubmitBatchBusinessFileParseCommand command = command(
                "batch-image-retry",
                List.of(
                        input("image-a", "a.png", "image/png", DIGEST, 0),
                        input("image-b", "b.png", "image/png", SECOND_DIGEST, 1)
                ),
                FileParseBatchRequestGroupingMode.AGGREGATE_IMAGES
        );

        SubmitBatchFileParseRequestResult failed = service.submit(command);
        SubmitBatchFileParseRequestResult retried = service.retryFailed(context(), failed.batchId(), 0);

        assertThat(failed.status()).isEqualTo(FileParseSubmissionBatchStatus.FAILED);
        assertThat(failed.items()).extracting(
                        SubmitBatchFileParseRequestResult.SubmittedFileParseRequestItemResult::attemptNo)
                .containsOnly(1);
        assertThat(retried.status()).isEqualTo(FileParseSubmissionBatchStatus.ACCEPTED);
        assertThat(retried.items()).extracting(
                        SubmitBatchFileParseRequestResult.SubmittedFileParseRequestItemResult::requestId)
                .containsOnly(201L);
        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<SubmitBusinessFileParseCommand> captor =
                org.mockito.ArgumentCaptor.forClass(SubmitBusinessFileParseCommand.class);
        verify(singleSubmission, times(2)).submit(captor.capture());
        assertThat(captor.getAllValues()).allSatisfy(submit -> {
            assertThat(submit.inputItems()).hasSize(2);
            assertThat(submit.idempotencyKey()).startsWith("batch:").endsWith(":images");
            assertThat(submit.idempotencyKey()).hasSize(77);
        });
        verify(archiveExpansion, never()).materialize(any());
    }

    @Test
    void expandsZipBeforeGroupingPdfMembersAndImages() {
        when(archiveExpansion.inspect(any())).thenReturn(List.of(
                inspected("docs/statement.pdf", "statement.pdf", "application/pdf", DIGEST, 0, 0),
                inspected("images/page-1.png", "page-1.png", "image/png", SECOND_DIGEST, 1, 1)
        ));
        when(archiveExpansion.materialize(any())).thenReturn(
                expanded("derived-pdf", "statement.pdf", "application/pdf", DIGEST, "docs/statement.pdf", 0),
                expanded("derived-image", "page-1.png", "image/png", SECOND_DIGEST, "images/page-1.png", 1)
        );
        when(singleSubmission.submit(any())).thenReturn(result(501L, 601L), result(502L, 602L));

        SubmitBatchFileParseRequestResult result = service.submit(command(
                "batch-zip-mixed",
                List.of(
                        input("zip-file", "bundle.zip", "application/zip", DIGEST, 0),
                        input("direct-image", "outside.jpg", "image/jpeg", SECOND_DIGEST, 1)
                ),
                FileParseBatchRequestGroupingMode.AGGREGATE_IMAGES
        ));

        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<SubmitBusinessFileParseCommand> captor =
                org.mockito.ArgumentCaptor.forClass(SubmitBusinessFileParseCommand.class);
        verify(singleSubmission, times(2)).submit(captor.capture());
        assertThat(captor.getAllValues())
                .extracting(command -> command.inputItems().stream()
                        .map(SubmitFileParseInputItemCommand::fileCode)
                        .toList())
                .containsExactly(
                        List.of("derived-pdf"),
                        List.of("derived-image", "direct-image")
                );
        assertThat(result.items()).extracting(
                        SubmitBatchFileParseRequestResult.SubmittedFileParseRequestItemResult::requestId)
                .containsExactly(501L, 502L, 502L);
    }

    @Test
    void perItemGroupingKeepsEveryMixedZipMemberInAnIndependentRequest() {
        when(archiveExpansion.inspect(any())).thenReturn(List.of(
                inspected("docs/statement.pdf", "statement.pdf", "application/pdf", DIGEST, 0, 0),
                inspected("images/page-1.png", "page-1.png", "image/png", SECOND_DIGEST, 1, 1)
        ));
        when(archiveExpansion.materialize(any())).thenReturn(
                expanded("derived-pdf", "statement.pdf", "application/pdf", DIGEST, "docs/statement.pdf", 0),
                expanded("derived-image", "page-1.png", "image/png", SECOND_DIGEST, "images/page-1.png", 1)
        );
        when(singleSubmission.submit(any())).thenReturn(result(501L, 601L), result(502L, 602L));

        SubmitBatchFileParseRequestResult result = service.submit(command(
                "batch-zip-mixed-per-item",
                List.of(input("zip-file", "bundle.zip", "application/zip", DIGEST, 0)),
                FileParseBatchRequestGroupingMode.PER_ITEM
        ));

        assertThat(result.items()).extracting(
                        SubmitBatchFileParseRequestResult.SubmittedFileParseRequestItemResult::requestId)
                .containsExactly(501L, 502L);
        assertThat(result.items()).extracting(
                        SubmitBatchFileParseRequestResult.SubmittedFileParseRequestItemResult::requestGroupKey)
                .containsExactly("item-0", "item-1");
    }

    @Test
    void aggregatesSamePathImageMembersFromDifferentZipFiles() {
        when(archiveExpansion.inspect(any())).thenReturn(
                List.of(inspected("images/page-1.png", "page-1.png", "image/png", DIGEST, 0, 0)),
                List.of(inspected("images/page-1.png", "page-1.png", "image/png", SECOND_DIGEST, 0, 1))
        );
        when(archiveExpansion.materialize(any())).thenReturn(
                expanded("derived-a", "page-1.png", "image/png", DIGEST, "images/page-1.png", 0),
                expanded("derived-b", "page-1.png", "image/png", SECOND_DIGEST, "images/page-1.png", 1)
        );
        when(singleSubmission.submit(any())).thenReturn(result(301L, 401L));

        SubmitBatchFileParseRequestResult result = service.submit(command(
                "batch-two-zips",
                List.of(
                        input("zip-a", "client-zip-a", "application/zip", DIGEST, 0),
                        input("zip-b", "client-zip-b", "application/zip", SECOND_DIGEST, 1)
                ),
                FileParseBatchRequestGroupingMode.AGGREGATE_IMAGES
        ));

        assertThat(result.items()).extracting(
                        SubmitBatchFileParseRequestResult.SubmittedFileParseRequestItemResult::sourceClientFileId)
                .containsExactly("client-zip-a", "client-zip-b");
        assertThat(result.items()).extracting(
                        SubmitBatchFileParseRequestResult.SubmittedFileParseRequestItemResult::requestId)
                .containsOnly(301L);
        verify(archiveExpansion, times(2)).materialize(any());
        verify(singleSubmission).submit(any());
    }

    private static SubmitBatchBusinessFileParseCommand command(
            String idempotencyKey,
            List<SubmitFileParseInputItemCommand> items
    ) {
        return command(idempotencyKey, items, FileParseBatchRequestGroupingMode.PER_ITEM);
    }

    private static SubmitBatchBusinessFileParseCommand command(
            String idempotencyKey,
            List<SubmitFileParseInputItemCommand> items,
            FileParseBatchRequestGroupingMode groupingMode
    ) {
        return new SubmitBatchBusinessFileParseCommand(
                context(), "app-b.invoice.v1", items, businessReference(), idempotencyKey, 0, groupingMode
        );
    }

    private static SubmitFileParseRequestResult result(Long requestId, Long asyncJobId) {
        return new SubmitFileParseRequestResult(requestId, asyncJobId, 7001L, FileParseRequestStatus.CREATED, false);
    }

    private static SubmitFileParseInputItemCommand input(
            String fileCode,
            String clientFileId,
            String contentType,
            String checksumSha256,
            int itemOrder
    ) {
        return new SubmitFileParseInputItemCommand(
                fileCode, clientFileId, clientFileId, contentType, 1024L, checksumSha256, itemOrder,
                FileParseInputSourceKind.BOUND_FILE, sourceBinding()
        );
    }

    private static InspectedArchiveInput inspected(String path, int memberOrder, int itemOrder) {
        return inspected(path, "receipt.png", "image/png", DIGEST, memberOrder, itemOrder);
    }

    private static InspectedArchiveInput inspected(
            String path,
            String filename,
            String contentType,
            String digest,
            int memberOrder,
            int itemOrder
    ) {
        return new InspectedArchiveInput(path, filename, contentType, 128L, digest, new byte[]{1}, memberOrder, itemOrder);
    }

    private static ExpandedArchiveInput expanded(String fileCode, String path, int itemOrder) {
        return expanded(fileCode, "receipt.png", "image/png", DIGEST, path, itemOrder);
    }

    private static ExpandedArchiveInput expanded(
            String fileCode,
            String filename,
            String contentType,
            String digest,
            String path,
            int itemOrder
    ) {
        return new ExpandedArchiveInput(fileCode, filename, contentType, 128L, digest, path, itemOrder);
    }

    private static FileParseBusinessReference businessReference() {
        return new FileParseBusinessReference("SECONDARY_APP_ACCOUNTING_BOOK", "4001");
    }

    private static FileParseSourceBinding sourceBinding() {
        return new FileParseSourceBinding("SECONDARY_APP_ACCOUNTING_BOOK", "4001", "INVOICE_SOURCE");
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(7L, "tenant-7", "PLATFORM", "Tenant 7", 0L),
                new AppContext(2L, "app-b", "Secondary App", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of("FINANCE"), Set.of("file-parse:submit"), List.of(), "trace-1"
        ).withSessionId(601L);
    }

    private static final class InMemoryBatchRepository implements FileParseSubmissionBatchRepository {
        private FileParseSubmissionBatch batch;
        private final List<FileParseSubmissionItem> items = new ArrayList<>();

        @Override
        public void saveBatch(FileParseSubmissionBatch value) {
            batch = value;
        }

        @Override
        public void saveItems(List<FileParseSubmissionItem> values) {
            items.addAll(values);
        }

        @Override
        public Optional<FileParseSubmissionBatch> findById(Long tenantId, Long sourceAppId, Long batchId) {
            return Optional.ofNullable(batch).filter(value -> value.tenantId().equals(tenantId)
                    && value.sourceAppId().equals(sourceAppId) && value.id().equals(batchId));
        }

        @Override
        public Optional<FileParseSubmissionBatch> findByIdempotencyKey(
                Long tenantId,
                Long sourceAppId,
                String idempotencyKey
        ) {
            return Optional.ofNullable(batch).filter(value -> value.tenantId().equals(tenantId)
                    && value.sourceAppId().equals(sourceAppId) && value.idempotencyKey().equals(idempotencyKey));
        }

        @Override
        public List<FileParseSubmissionItem> listItems(Long tenantId, Long sourceAppId, Long batchId) {
            return items.stream().filter(item -> item.tenantId().equals(tenantId)
                    && item.sourceAppId().equals(sourceAppId) && item.batchId().equals(batchId))
                    .sorted(java.util.Comparator.comparingInt(FileParseSubmissionItem::itemOrder)).toList();
        }

        @Override
        public boolean updateBatch(FileParseSubmissionBatch value, long expectedVersionNo) {
            if (batch == null || batch.versionNo() != expectedVersionNo) return false;
            batch = value;
            return true;
        }

        @Override
        public boolean updateItem(FileParseSubmissionItem value, long expectedVersionNo) {
            for (int index = 0; index < items.size(); index++) {
                if (items.get(index).id().equals(value.id()) && items.get(index).versionNo() == expectedVersionNo) {
                    items.set(index, value);
                    return true;
                }
            }
            return false;
        }
    }
}
