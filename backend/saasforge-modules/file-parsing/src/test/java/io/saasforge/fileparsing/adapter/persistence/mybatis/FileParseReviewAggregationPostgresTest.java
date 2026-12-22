package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import io.saasforge.fileparsing.adapter.crypto.Sha256FileParseCandidateDigest;
import io.saasforge.fileparsing.application.review.AcceptFileParseCandidateItemCommand;
import io.saasforge.fileparsing.application.review.DeleteFileParseCandidateItemCommand;
import io.saasforge.fileparsing.application.review.DeleteFileParseCandidateItemsResult;
import io.saasforge.fileparsing.application.review.FileParseReviewApplicationService;
import io.saasforge.fileparsing.application.review.RejectFileParseCandidateItemCommand;
import io.saasforge.fileparsing.core.business.BusinessAdoptionResult;
import io.saasforge.fileparsing.core.business.BusinessValidationResult;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.review.FileParseReviewDecision;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;
import io.saasforge.fileparsing.port.FileParseCandidateItemRepository.StateCounts;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseReviewSnapshot;
import org.apache.ibatis.mapping.Environment;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileParseReviewAggregationPostgresTest extends FileParseDebugSourcePostgresSupport {

    private MybatisFileParseCandidateItemRepository candidates;
    private MybatisFileParseReviewRepository reviews;
    private FileParseReviewApplicationService reviewService;

    @BeforeEach
    void prepareReview() {
        jdbc.execute("TRUNCATE file_parse_candidate_item, file_parse_review");
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.setEnvironment(new Environment("review-aggregation",
                new SpringManagedTransactionFactory(), jdbc.getDataSource()));
        configuration.addMapper(FileParseCandidateItemMapper.class);
        configuration.addMapper(FileParseReviewMapper.class);
        var session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(configuration));
        var converter = new FileParsingEntityConverter(JSON);
        candidates = new MybatisFileParseCandidateItemRepository(
                session.getMapper(FileParseCandidateItemMapper.class), converter, new FileParsePayloadJsonCodec(JSON));
        reviews = new MybatisFileParseReviewRepository(session.getMapper(FileParseReviewMapper.class), converter);
        reviewService = reviewService(requests);
        jdbc.update("UPDATE file_parse_request SET status = 'PARTIALLY_READY', candidate_item_count = 2, "
                + "candidate_ready_at = ?, terminal_at = NULL WHERE id = 100", Timestamp.from(NOW));
    }

    @Test
    void deletingLastPendingCandidateFinalizesAcceptedAndPreservesReviewAndHistoricalTotal() {
        candidates.save(candidate(10001, FileParseCandidateItemState.ACCEPTED));
        candidates.save(candidate(10002, FileParseCandidateItemState.READY));
        var acceptedReview = new FileParseReviewSnapshot(20001L, 7L, 10L, 100L, 10001L, 31L,
                FileParseReviewDecision.ACCEPTED, 9L, "{\"value\":1}", candidate(10001,
                FileParseCandidateItemState.ACCEPTED).candidateDigest(), List.of(), null, null,
                "GENERIC", "accepted-1", null, NOW.minusSeconds(10), null);
        reviews.save(acceptedReview);
        var persistedReview = reviews.findByCandidateItemId(7L, 10L, 100L, 10001L).orElseThrow();

        var result = tx.execute(status -> reviewService.deleteItem(deleteCommand(10002), context(10, 7)));

        assertThat(result.deletedIds()).containsExactly(10002L);
        assertRequestTerminal(FileParseRequestStatus.ACCEPTED);
        assertThat(requests.findSnapshotById(7L, 10L, 100L).orElseThrow().candidateItemCount()).isEqualTo(2);
        assertThat(reviews.findByCandidateItemId(7L, 10L, 100L, 10001L)).contains(persistedReview);
        assertThat(jdbc.queryForObject("SELECT updated_by_id FROM file_parse_candidate_item WHERE candidate_item_id = 10002", Long.class))
                .isEqualTo(9L);
        verify(handler, never()).adopt(any(), any(), any());
    }

    @Test
    void deletingEveryCandidateCancelsWithoutInventingReviewAndRepeatedDeleteDoesNotAdvanceVersion() {
        candidates.save(candidate(10001, FileParseCandidateItemState.READY));
        candidates.save(candidate(10002, FileParseCandidateItemState.FAILED));
        var commands = List.of(deleteCommand(10001), deleteCommand(10002));

        var first = tx.execute(status -> reviewService.deleteItems(context(10, 7), 100L, commands));

        assertThat(first.deletedIds()).containsExactly(10001L, 10002L);
        assertRequestTerminal(FileParseRequestStatus.CANCELLED);
        long version = requests.findSnapshotById(7L, 10L, 100L).orElseThrow().versionNo();
        var repeated = tx.execute(status -> reviewService.deleteItems(context(10, 7), 100L, commands));
        assertThat(repeated.deletedIds()).isEmpty();
        assertThat(repeated.skippedIds()).containsExactly(10001L, 10002L);
        assertThat(requests.findSnapshotById(7L, 10L, 100L).orElseThrow().versionNo()).isEqualTo(version);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM file_parse_review", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM messaging_outbox_message", Integer.class)).isZero();
        verify(handler, never()).adopt(any(), any(), any());
    }

    @Test
    void repeatedDeletionFinalizesPreviouslyStrandedOpenRequestWithoutInventingReviewOrAdoption() {
        candidates.save(candidate(10001, FileParseCandidateItemState.ACCEPTED));
        candidates.save(candidate(10002, FileParseCandidateItemState.DELETED));

        var repeated = tx.execute(status -> reviewService.deleteItem(deleteCommand(10002), context(10, 7)));

        assertThat(repeated.deletedIds()).isEmpty();
        assertThat(repeated.skippedIds()).containsExactly(10002L);
        assertRequestTerminal(FileParseRequestStatus.ACCEPTED);
        assertThat(candidates.findById(7L, 10L, 100L, 10002L).orElseThrow().versionNo()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM file_parse_review", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM messaging_outbox_message", Integer.class)).isZero();
        verify(handler, never()).adopt(any(), any(), any());
    }

    @Test
    void deletingLastPendingCandidatePreservesMixedAcceptedRejectedOutcome() {
        candidates.save(candidate(10001, FileParseCandidateItemState.ACCEPTED));
        candidates.save(candidate(10002, FileParseCandidateItemState.REJECTED));
        candidates.save(candidate(10003, FileParseCandidateItemState.READY));

        tx.executeWithoutResult(status -> reviewService.deleteItem(deleteCommand(10003), context(10, 7)));

        assertRequestTerminal(FileParseRequestStatus.PARTIALLY_ACCEPTED);
    }

    @Test
    void deletingLastPendingCandidateFinalizesRejectedWhenAllRemainingCandidatesWereRejected() {
        candidates.save(candidate(10001, FileParseCandidateItemState.REJECTED));
        candidates.save(candidate(10002, FileParseCandidateItemState.READY));

        tx.executeWithoutResult(status -> reviewService.deleteItem(deleteCommand(10002), context(10, 7)));

        assertRequestTerminal(FileParseRequestStatus.REJECTED);
    }

    @ParameterizedTest
    @EnumSource(FileParseReviewDecision.class)
    void reviewingLastEffectiveCandidateIgnoresEarlierDeletedCandidate(FileParseReviewDecision decision) {
        candidates.save(candidate(10001, FileParseCandidateItemState.READY));
        var lastCandidate = candidate(10002, FileParseCandidateItemState.READY);
        candidates.save(lastCandidate);
        tx.executeWithoutResult(status -> reviewService.deleteItem(deleteCommand(10001), context(10, 7)));
        when(handler.validate(any(), any(), any())).thenReturn(BusinessValidationResult.valid());
        when(handler.adopt(any(), any(), any())).thenReturn(new BusinessAdoptionResult("GENERIC", "accepted-2", null));

        tx.executeWithoutResult(status -> {
            if (decision == FileParseReviewDecision.ACCEPTED) {
                reviewService.acceptItem(new AcceptFileParseCandidateItemCommand(context(10, 7), 100L, 10002L,
                        0, lastCandidate.candidateDigest(), lastCandidate.candidatePayload()));
            } else {
                reviewService.rejectItem(new RejectFileParseCandidateItemCommand(context(10, 7), 100L, 10002L,
                        0, lastCandidate.candidateDigest(), "INVALID", "invalid candidate"));
            }
        });

        assertRequestTerminal(decision == FileParseReviewDecision.ACCEPTED
                ? FileParseRequestStatus.ACCEPTED : FileParseRequestStatus.REJECTED);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM file_parse_review", Integer.class)).isEqualTo(1);
    }

    @ParameterizedTest
    @EnumSource(value = FileParseCandidateItemState.class, names = {"DRAFT", "READY", "FAILED"})
    void deletionDoesNotFinalizeWhileAnotherPendingCandidateRemains(FileParseCandidateItemState pendingState) {
        candidates.save(candidate(10001, pendingState));
        candidates.save(candidate(10002, FileParseCandidateItemState.READY));

        tx.executeWithoutResult(status -> reviewService.deleteItem(deleteCommand(10002), context(10, 7)));

        var request = requests.findSnapshotById(7L, 10L, 100L).orElseThrow();
        assertThat(request.status()).isEqualTo(FileParseRequestStatus.PARTIALLY_READY);
        assertThat(request.terminalAt()).isNull();
        assertThat(request.versionNo()).isEqualTo(1);
    }

    @ParameterizedTest
    @EnumSource(value = FileParseRequestStatus.class, names = {"CANCELLED", "FAILED", "PARTIALLY_ACCEPTED"})
    void deletingHistoricalCandidatePreservesAlreadyTerminalRequest(FileParseRequestStatus terminalStatus) {
        var terminalAt = NOW.minusSeconds(20);
        jdbc.update("UPDATE file_parse_request SET status = ?, terminal_at = ? WHERE id = 100", terminalStatus.name(), Timestamp.from(terminalAt));
        candidates.save(candidate(10001, FileParseCandidateItemState.ACCEPTED));
        candidates.save(candidate(10002, FileParseCandidateItemState.READY));

        var result = tx.execute(status -> reviewService.deleteItem(deleteCommand(10002), context(10, 7)));

        assertThat(result.deletedIds()).containsExactly(10002L);
        var request = requests.findSnapshotById(7L, 10L, 100L).orElseThrow();
        assertThat(request.status()).isEqualTo(terminalStatus);
        assertThat(request.terminalAt()).isEqualTo(terminalAt);
        assertThat(request.versionNo()).isEqualTo(1);
    }

    @Test
    void requestCasConflictRollsBackCandidateDeletion() {
        candidates.save(candidate(10001, FileParseCandidateItemState.ACCEPTED));
        candidates.save(candidate(10002, FileParseCandidateItemState.READY));
        var conflictingRequests = spy(requests);
        doReturn(false).when(conflictingRequests).compareAndSetStatus(7L, 10L, 100L, 1L,
                FileParseRequestStatus.ACCEPTED, NOW);
        var conflictingService = reviewService(conflictingRequests);

        assertThatThrownBy(() -> tx.execute(status -> conflictingService.deleteItem(deleteCommand(10002), context(10, 7))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("aggregation");

        assertThat(candidates.findById(7L, 10L, 100L, 10002L).orElseThrow().state()).isEqualTo(FileParseCandidateItemState.READY);
        assertThat(candidates.findById(7L, 10L, 100L, 10002L).orElseThrow().versionNo()).isZero();
        assertThat(requests.findSnapshotById(7L, 10L, 100L).orElseThrow().status()).isEqualTo(FileParseRequestStatus.PARTIALLY_READY);
    }

    @Test
    void staleDeleteRemainsBlockedAndDoesNotFinalizeRequest() {
        candidates.save(candidate(10001, FileParseCandidateItemState.ACCEPTED));
        candidates.save(candidate(10002, FileParseCandidateItemState.READY));
        var staleCommand = new DeleteFileParseCandidateItemCommand(100L, 10002L, 1,
                candidate(10002, FileParseCandidateItemState.READY).candidateDigest());

        var result = tx.execute(status -> reviewService.deleteItem(staleCommand, context(10, 7)));

        assertThat(result.deletedIds()).isEmpty();
        assertThat(result.blockedItems()).containsExactly(new DeleteFileParseCandidateItemsResult.BlockedItem(
                10002L, DeleteFileParseCandidateItemsResult.BlockedReason.VERSION_CHANGED));
        assertThat(candidates.findById(7L, 10L, 100L, 10002L).orElseThrow().state()).isEqualTo(FileParseCandidateItemState.READY);
        assertThat(requests.findSnapshotById(7L, 10L, 100L).orElseThrow().status()).isEqualTo(FileParseRequestStatus.PARTIALLY_READY);
    }

    @Test
    void concurrentDeletesSerializeOnRequestRootAndFinalizeOnceLastCandidateIsDeleted() throws Exception {
        candidates.save(candidate(10001, FileParseCandidateItemState.READY));
        candidates.save(candidate(10002, FileParseCandidateItemState.READY));
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                start.await();
                return tx.execute(status -> reviewService.deleteItem(deleteCommand(10001), context(10, 7)));
            });
            var second = executor.submit(() -> {
                start.await();
                return tx.execute(status -> reviewService.deleteItem(deleteCommand(10002), context(10, 7)));
            });
            start.countDown();
            assertThat(first.get(15, TimeUnit.SECONDS).deletedIds()).containsExactly(10001L);
            assertThat(second.get(15, TimeUnit.SECONDS).deletedIds()).containsExactly(10002L);
        }

        assertRequestTerminal(FileParseRequestStatus.CANCELLED);
        assertThat(requests.findSnapshotById(7L, 10L, 100L).orElseThrow().versionNo()).isEqualTo(2);
    }

    @Test
    void rejectingLastPendingCandidateAggregatesWithoutDecodingCorruptHistoricalPayload() {
        candidates.save(candidate(10001, FileParseCandidateItemState.ACCEPTED));
        candidates.save(candidate(10002, FileParseCandidateItemState.READY));
        jdbc.update("UPDATE file_parse_candidate_item SET candidate_payload = '{\"unavailable\":true}'::jsonb WHERE candidate_item_id = 10001");
        assertThatThrownBy(() -> candidates.findById(7L, 10L, 100L, 10001L)).hasMessageContaining("digest mismatch");

        var review = tx.execute(status -> reviewService.rejectItem(new RejectFileParseCandidateItemCommand(
                context(10, 7), 100L, 10002L, 0, candidate(10002, FileParseCandidateItemState.READY).candidateDigest(),
                "INVALID", "invalid candidate")));

        assertThat(review.decision()).isEqualTo(FileParseReviewDecision.REJECTED);
        assertRequestTerminal(FileParseRequestStatus.PARTIALLY_ACCEPTED);
    }

    @Test
    void stateCountsIncludeEveryStateAndIsolateTwoAppsTenantAndRequestWithoutReadingPayload() {
        long candidateId = 10001;
        for (var state : FileParseCandidateItemState.values()) {
            candidates.save(candidate(candidateId++, state));
        }
        candidates.save(candidate(10007, 7, 20, 200, FileParseCandidateItemState.ACCEPTED));
        candidates.save(candidate(10008, 7, 20, 200, FileParseCandidateItemState.FAILED));
        candidates.save(candidate(10009, 8, 10, 300, FileParseCandidateItemState.REJECTED));
        jdbc.execute("UPDATE file_parse_candidate_item SET candidate_payload = '{\"unavailable\":true}'::jsonb");

        assertThat(candidates.countStatesByRequestId(7L, 10L, 100L)).isEqualTo(new StateCounts(6, 3, 1, 1, 1));
        assertThat(candidates.countStatesByRequestId(7L, 20L, 200L)).isEqualTo(new StateCounts(2, 1, 1, 0, 0));
        assertThat(candidates.countStatesByRequestId(8L, 10L, 300L)).isEqualTo(new StateCounts(1, 0, 0, 1, 0));
        assertThat(candidates.countStatesByRequestId(7L, 20L, 100L)).isEqualTo(new StateCounts(0, 0, 0, 0, 0));
        assertThat(candidates.countStatesByRequestId(7L, 10L, 200L)).isEqualTo(new StateCounts(0, 0, 0, 0, 0));
        assertThat(candidates.countStatesByRequestId(8L, 10L, 100L)).isEqualTo(new StateCounts(0, 0, 0, 0, 0));
    }

    private FileParseReviewApplicationService reviewService(FileParseRequestRepository requestRepository) {
        return new FileParseReviewApplicationService(requestRepository, reviews, candidates, profiles,
                new FileParseBusinessHandlerRegistry(List.of(handler)), new FileParsePayloadJsonCodec(JSON),
                new Sha256FileParseCandidateDigest(), new AtomicLong(30000)::incrementAndGet,
                Clock.fixed(NOW, ZoneOffset.UTC), JSON);
    }

    private void assertRequestTerminal(FileParseRequestStatus expectedStatus) {
        var request = requests.findSnapshotById(7L, 10L, 100L).orElseThrow();
        assertThat(request.status()).isEqualTo(expectedStatus);
        assertThat(request.terminalAt()).isEqualTo(NOW);
    }

    private static DeleteFileParseCandidateItemCommand deleteCommand(long candidateId) {
        return new DeleteFileParseCandidateItemCommand(100L, candidateId, 0,
                candidate(candidateId, FileParseCandidateItemState.READY).candidateDigest());
    }

    private static FileParseCandidateItem candidate(long candidateId, FileParseCandidateItemState state) {
        return candidate(candidateId, 7, 10, 100, state);
    }

    private static FileParseCandidateItem candidate(long candidateId, long tenantId, long appId, long requestId,
            FileParseCandidateItemState state) {
        var payload = JSON.readTree("{\"value\":1}");
        return new FileParseCandidateItem(candidateId, tenantId, appId, requestId, 31L, null, 201L,
                "candidate-" + candidateId, "v1", payload, CanonicalJson.sha256Hex(payload), 100, 0, 0,
                state, Map.of(), 0, "SYSTEM", null, "test:build", NOW, "SYSTEM", null, "test:build", NOW, null);
    }
}
