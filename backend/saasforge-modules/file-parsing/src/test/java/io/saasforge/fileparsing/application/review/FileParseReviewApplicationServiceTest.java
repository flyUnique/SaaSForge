package io.saasforge.fileparsing.application.review;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec;
import io.saasforge.fileparsing.adapter.crypto.Sha256FileParseCandidateDigest;
import io.saasforge.fileparsing.core.business.BusinessAdoptionResult;
import io.saasforge.fileparsing.core.business.BusinessValidationResult;
import io.saasforge.fileparsing.core.business.FileParseBusinessAction;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.business.FileParseReviewedCandidate;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionMode;
import io.saasforge.fileparsing.core.review.FileParseReviewDecision;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;
import io.saasforge.fileparsing.port.FileParseCandidateItemRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseReviewRepository;
import io.saasforge.fileparsing.port.FileParseReviewSnapshot;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileParseReviewApplicationServiceTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Instant NOW = Instant.parse("2026-08-24T00:00:00Z");
    private static final String AMOUNT_CANDIDATE_DIGEST =
            "1ec3b407ead0152e832d63bfe2d57bd89179a716bb62143f1dea4d5e1010baeb";
    private static final String REVIEWED_CANDIDATE_DIGEST =
            "d2e9dca99f514824120796982d03219d912dc870db34bf5a767c5cbd0ecd5dc7";

    @Test
    void requestOnlyConstructorRejectsRequiredQualityProofBeforeBusinessValidationOrAdoption() {
        var requests = mock(FileParseRequestRepository.class);
        var reviews = mock(FileParseReviewRepository.class);
        var items = mock(FileParseCandidateItemRepository.class);
        var profiles = profileRepository(invoiceOutputSchema());
        var original = profileVersion(invoiceOutputSchema());
        var required = new FileParseProfileVersion(original.profileVersionId(), original.profileId(), original.appId(),
                original.profileCode(), original.versionNo(), original.businessHandlerCode(), original.status(), original.inputPolicy(),
                List.of(new FileParseProfileDefinition.StageDefinition(io.saasforge.fileparsing.core.stage.FileParseStageCode.BUSINESS_MATCH,
                        "business-handler.match", "2", "local", 10, false,
                        Map.of("repair", Map.of("rounds", List.of(Map.of("code", "one", "processorCode", "ocr", "processorVersion", "1", "parameters", Map.of())))))),
                original.outputSchema(), original.qualityPolicy(), original.reviewPolicy(), original.retentionPolicy(), original.contentHash());
        when(profiles.findVersionById(1L, 201L)).thenReturn(Optional.of(required));
        when(requests.findSnapshotByIdForUpdate(7L, 1L, 301L)).thenReturn(Optional.of(request(FileParseRequestStatus.CANDIDATE_READY, 2L)));
        when(items.findByIdForUpdate(7L, 1L, 301L, 901L)).thenReturn(Optional.of(candidateItem(901L,
                FileParseCandidateItemState.READY, 4L, Map.of("invoiceNo", "INV-1", "amount", 100), AMOUNT_CANDIDATE_DIGEST, 90)));
        var handler = handler();
        assertThatThrownBy(() -> reviewService(requests, reviews, items, profiles, handler).acceptItem(new AcceptFileParseCandidateItemCommand(
                context(), 301L, 901L, 4L, AMOUNT_CANDIDATE_DIGEST, OBJECT_MAPPER.valueToTree(Map.of("invoiceNo", "INV-2", "amount", 100)))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("quality proof");
        verify(handler, never()).validate(any(), any(), any());
        verify(handler, never()).adopt(any(), any(), any());
        verify(reviews, never()).save(any());
    }

    @Test
    void requestOnlyReviewRejectsCandidateBoundToAnotherProfileBeforeWritingReview() {
        var requests = mock(FileParseRequestRepository.class);
        var reviews = mock(FileParseReviewRepository.class);
        var items = mock(FileParseCandidateItemRepository.class);
        when(requests.findSnapshotByIdForUpdate(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.CANDIDATE_READY, 2L)));
        when(items.findByIdForUpdate(7L, 1L, 301L, 901L)).thenReturn(Optional.of(candidateItem(
                901L, FileParseCandidateItemState.READY, 4L, Map.of("invoiceNo", "INV-1"),
                AMOUNT_CANDIDATE_DIGEST, 96, 202L)));
        var service = reviewService(requests, reviews, items, profileRepository(invoiceOutputSchema()), handler());
        assertThatThrownBy(() -> service.rejectItem(new RejectFileParseCandidateItemCommand(
                context(), 301L, 901L, 4L, AMOUNT_CANDIDATE_DIGEST, "INVALID", "invalid")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("profile");
        verify(reviews, never()).save(any());
    }

    @Test
    void acceptCandidateItemAtMinimumQualityValidatesSchemaAdoptsItemAndAggregatesAcceptedRequest() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseReviewRepository reviewRepository = mock(FileParseReviewRepository.class);
        FileParseCandidateItemRepository candidateItemRepository = mock(FileParseCandidateItemRepository.class);
        FileParseProfileRepository profileRepository = profileRepository(invoiceOutputSchema());
        FileParseBusinessHandler handler = handler();
        FileParseCandidateItem item = candidateItem(
                901L,
                FileParseCandidateItemState.READY,
                4L,
                Map.of("invoiceNo", "INV-001", "amount", 100),
                AMOUNT_CANDIDATE_DIGEST,
                70
        );
        JsonNode reviewedCandidate = OBJECT_MAPPER.valueToTree(Map.of("invoiceNo", "INV-002", "amount", 100));
        when(requestRepository.findSnapshotByIdForUpdate(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.PARTIALLY_READY, 2L)));
        when(profileRepository.findVersionById(1L, 201L)).thenReturn(Optional.of(profileVersion(invoiceOutputSchema())));
        when(candidateItemRepository.findByIdForUpdate(7L, 1L, 301L, 901L)).thenReturn(Optional.of(item));
        when(reviewRepository.findByCandidateItemId(7L, 1L, 301L, 901L)).thenReturn(Optional.empty());
        when(handler.validate(any(), any(), any())).thenReturn(BusinessValidationResult.valid());
        when(handler.adopt(any(), any(), any())).thenReturn(new BusinessAdoptionResult("ORDER_IMPORT", "9001", "BR-1"));
        when(candidateItemRepository.compareAndSetReviewState(
                eq(7L),
                eq(1L),
                eq(301L),
                eq(901L),
                eq(4L),
                eq(AMOUNT_CANDIDATE_DIGEST),
                eq(FileParseCandidateItemState.ACCEPTED),
                eq("SYS_USER"),
                eq(501L),
                eq(null),
                eq(NOW),
                any()
        )).thenReturn(true);
        when(candidateItemRepository.countStatesByRequestId(7L, 1L, 301L))
                .thenReturn(new FileParseCandidateItemRepository.StateCounts(1, 0, 1, 0, 0));
        when(requestRepository.compareAndSetStatus(7L, 1L, 301L, 2L, FileParseRequestStatus.ACCEPTED, NOW))
                .thenReturn(true);
        FileParseReviewApplicationService service = reviewService(
                requestRepository,
                reviewRepository,
                candidateItemRepository,
                profileRepository,
                handler
        );

        FileParseReviewSnapshot review = service.acceptItem(new AcceptFileParseCandidateItemCommand(
                context(),
                301L,
                901L,
                4L,
                AMOUNT_CANDIDATE_DIGEST,
                reviewedCandidate
        ));

        ArgumentCaptor<FileParseReviewSnapshot> reviewCaptor =
                ArgumentCaptor.forClass(FileParseReviewSnapshot.class);
        verify(reviewRepository).save(reviewCaptor.capture());
        assertThat(review).isSameAs(reviewCaptor.getValue());
        assertThat(review.candidateItemId()).isEqualTo(901L);
        assertThat(review.decision()).isEqualTo(FileParseReviewDecision.ACCEPTED);
        assertThat(review.changedFieldNames()).containsExactly("/invoiceNo");
        assertThat(review.reviewedCandidateDigest()).isEqualTo(REVIEWED_CANDIDATE_DIGEST);
        assertThat(jsonCodec().decode(review.reviewedCandidate())).isEqualTo(reviewedCandidate);
        assertThat(review.businessResultType()).isEqualTo("ORDER_IMPORT");
        verify(requestRepository).compareAndSetStatus(7L, 1L, 301L, 2L, FileParseRequestStatus.ACCEPTED, NOW);
    }

    @Test
    void acceptCandidateItemBelowMinimumQualityNeverValidatesOrAdopts() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseReviewRepository reviewRepository = mock(FileParseReviewRepository.class);
        FileParseCandidateItemRepository candidateItemRepository = mock(FileParseCandidateItemRepository.class);
        FileParseProfileRepository profileRepository = profileRepository(invoiceOutputSchema());
        FileParseBusinessHandler handler = handler();
        FileParseCandidateItem item = candidateItem(
                901L,
                FileParseCandidateItemState.READY,
                4L,
                Map.of("invoiceNo", "INV-001", "amount", 100),
                AMOUNT_CANDIDATE_DIGEST,
                69
        );
        when(requestRepository.findSnapshotByIdForUpdate(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.CANDIDATE_READY, 2L)));
        when(profileRepository.findVersionById(1L, 201L))
                .thenReturn(Optional.of(profileVersion(invoiceOutputSchema())));
        when(candidateItemRepository.findByIdForUpdate(7L, 1L, 301L, 901L)).thenReturn(Optional.of(item));
        when(reviewRepository.findByCandidateItemId(7L, 1L, 301L, 901L)).thenReturn(Optional.empty());
        FileParseReviewApplicationService service = reviewService(
                requestRepository,
                reviewRepository,
                candidateItemRepository,
                profileRepository,
                handler
        );

        assertThatThrownBy(() -> service.acceptItem(new AcceptFileParseCandidateItemCommand(
                context(), 301L, 901L, 4L, AMOUNT_CANDIDATE_DIGEST,
                OBJECT_MAPPER.valueToTree(Map.of("invoiceNo", "INV-001", "amount", 100))
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("below profile minimum quality score");
        verify(handler, never()).validate(any(), any(), any());
        verify(handler, never()).adopt(any(), any(), any());
        verify(reviewRepository, never()).save(any());
    }

    @Test
    void acceptFailedCandidateItemNeverAdopts() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseReviewRepository reviewRepository = mock(FileParseReviewRepository.class);
        FileParseCandidateItemRepository candidateItemRepository = mock(FileParseCandidateItemRepository.class);
        FileParseBusinessHandler handler = handler();
        FileParseCandidateItem item = candidateItem(
                901L,
                FileParseCandidateItemState.FAILED,
                4L,
                Map.of("invoiceNo", "INV-001", "amount", 100),
                AMOUNT_CANDIDATE_DIGEST,
                96
        );
        when(requestRepository.findSnapshotByIdForUpdate(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.PARTIALLY_READY, 2L)));
        when(candidateItemRepository.findByIdForUpdate(7L, 1L, 301L, 901L)).thenReturn(Optional.of(item));
        when(reviewRepository.findByCandidateItemId(7L, 1L, 301L, 901L)).thenReturn(Optional.empty());
        FileParseReviewApplicationService service = reviewService(
                requestRepository,
                reviewRepository,
                candidateItemRepository,
                profileRepository(invoiceOutputSchema()),
                handler
        );

        assertThatThrownBy(() -> service.acceptItem(new AcceptFileParseCandidateItemCommand(
                context(), 301L, 901L, 4L, AMOUNT_CANDIDATE_DIGEST,
                OBJECT_MAPPER.valueToTree(Map.of("invoiceNo", "INV-001", "amount", 100))
        )))
                .isInstanceOfSatisfying(ApplicationException.class, failure -> {
                    assertThat(failure.errorType()).isEqualTo(ErrorType.CONFLICT);
                    assertThat(failure.errorCode()).isEqualTo("FILE_PARSE_CANDIDATE_REVIEW_CONFLICT");
                    assertThat(failure.getMessage()).contains("刷新");
                });
        verify(handler, never()).adopt(any(), any(), any());
    }

    @Test
    void repeatedAcceptWithSameReviewedPayloadReturnsExistingReviewWithoutSecondAdoption() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseReviewRepository reviewRepository = mock(FileParseReviewRepository.class);
        FileParseCandidateItemRepository candidateItemRepository = mock(FileParseCandidateItemRepository.class);
        FileParseProfileRepository profileRepository = profileRepository(invoiceOutputSchema());
        FileParseBusinessHandler handler = handler();
        JsonNode reviewedCandidate = OBJECT_MAPPER.valueToTree(Map.of("invoiceNo", "INV-002", "amount", 100));
        FileParseCandidateItem accepted = candidateItem(
                901L,
                FileParseCandidateItemState.ACCEPTED,
                5L,
                Map.of("invoiceNo", "INV-001", "amount", 100),
                AMOUNT_CANDIDATE_DIGEST,
                96
        );
        FileParseReviewSnapshot existing = candidateItemReview(
                FileParseReviewDecision.ACCEPTED,
                REVIEWED_CANDIDATE_DIGEST
        );
        when(requestRepository.findSnapshotByIdForUpdate(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.ACCEPTED, 3L)));
        when(candidateItemRepository.findByIdForUpdate(7L, 1L, 301L, 901L)).thenReturn(Optional.of(accepted));
        when(reviewRepository.findByCandidateItemId(7L, 1L, 301L, 901L)).thenReturn(Optional.of(existing));
        FileParseReviewApplicationService service = reviewService(
                requestRepository,
                reviewRepository,
                candidateItemRepository,
                profileRepository,
                handler
        );

        FileParseReviewSnapshot replay = service.acceptItem(new AcceptFileParseCandidateItemCommand(
                context(), 301L, 901L, 4L, AMOUNT_CANDIDATE_DIGEST, reviewedCandidate
        ));

        assertThat(replay).isSameAs(existing);
        verify(handler, never()).adopt(any(), any(), any());
        verify(reviewRepository, never()).save(any());
    }

    @Test
    void rejectCandidateItemStoresReasonAndDoesNotCloseRequestWhileOtherReadyItemsRemain() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseReviewRepository reviewRepository = mock(FileParseReviewRepository.class);
        FileParseCandidateItemRepository candidateItemRepository = mock(FileParseCandidateItemRepository.class);
        FileParseProfileRepository profileRepository = profileRepository(invoiceOutputSchema());
        FileParseBusinessHandler handler = handler();
        FileParseCandidateItem item = candidateItem(
                901L,
                FileParseCandidateItemState.READY,
                4L,
                Map.of("invoiceNo", "INV-001", "amount", 100),
                AMOUNT_CANDIDATE_DIGEST
        );
        when(requestRepository.findSnapshotByIdForUpdate(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.PARTIALLY_READY, 2L)));
        when(candidateItemRepository.findByIdForUpdate(7L, 1L, 301L, 901L)).thenReturn(Optional.of(item));
        when(reviewRepository.findByCandidateItemId(7L, 1L, 301L, 901L)).thenReturn(Optional.empty());
        when(candidateItemRepository.compareAndSetReviewState(
                eq(7L),
                eq(1L),
                eq(301L),
                eq(901L),
                eq(4L),
                eq(AMOUNT_CANDIDATE_DIGEST),
                eq(FileParseCandidateItemState.REJECTED),
                eq("SYS_USER"),
                eq(501L),
                eq(null),
                eq(NOW),
                any()
        )).thenReturn(true);
        when(candidateItemRepository.countStatesByRequestId(7L, 1L, 301L))
                .thenReturn(new FileParseCandidateItemRepository.StateCounts(2, 1, 0, 1, 0));
        FileParseReviewApplicationService service = reviewService(
                requestRepository,
                reviewRepository,
                candidateItemRepository,
                profileRepository,
                handler
        );

        FileParseReviewSnapshot review = service.rejectItem(new RejectFileParseCandidateItemCommand(
                context(),
                301L,
                901L,
                4L,
                AMOUNT_CANDIDATE_DIGEST,
                "WRONG_DOCUMENT",
                "uploaded file is not an invoice"
        ));

        verify(handler, never()).adopt(any(), any(), any(FileParseReviewedCandidate.class));
        verify(requestRepository, never()).compareAndSetStatus(any(), any(), any(), anyLong(), any(), any());
        assertThat(review.candidateItemId()).isEqualTo(901L);
        assertThat(review.decision()).isEqualTo(FileParseReviewDecision.REJECTED);
        assertThat(review.reasonCode()).isEqualTo("WRONG_DOCUMENT");
        assertThat(review.reason()).isEqualTo("uploaded file is not an invoice");
    }

    @Test
    void repeatedRejectWithSameReasonReturnsExistingReviewWithoutSecondWrite() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseReviewRepository reviewRepository = mock(FileParseReviewRepository.class);
        FileParseCandidateItemRepository candidateItemRepository = mock(FileParseCandidateItemRepository.class);
        FileParseBusinessHandler handler = handler();
        FileParseCandidateItem rejected = candidateItem(
                901L,
                FileParseCandidateItemState.REJECTED,
                5L,
                Map.of("invoiceNo", "INV-001", "amount", 100),
                AMOUNT_CANDIDATE_DIGEST
        );
        FileParseReviewSnapshot existing = candidateItemRejection("WRONG_DOCUMENT", "uploaded file is not an invoice");
        when(requestRepository.findSnapshotByIdForUpdate(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.PARTIALLY_ACCEPTED, 3L)));
        when(candidateItemRepository.findByIdForUpdate(7L, 1L, 301L, 901L)).thenReturn(Optional.of(rejected));
        when(reviewRepository.findByCandidateItemId(7L, 1L, 301L, 901L)).thenReturn(Optional.of(existing));
        FileParseReviewApplicationService service = reviewService(
                requestRepository,
                reviewRepository,
                candidateItemRepository,
                profileRepository(invoiceOutputSchema()),
                handler
        );

        FileParseReviewSnapshot replay = service.rejectItem(new RejectFileParseCandidateItemCommand(
                context(), 301L, 901L, 4L, AMOUNT_CANDIDATE_DIGEST,
                "WRONG_DOCUMENT", "uploaded file is not an invoice"
        ));

        assertThat(replay).isSameAs(existing);
        verify(reviewRepository, never()).save(any());
        verify(candidateItemRepository, never()).compareAndSetReviewState(
                any(), any(), any(), any(), anyLong(), any(), any(), any(), any(), any(), any(), any()
        );
    }

    @Test
    void deleteReadyCandidateFromCancelledRequestRemovesHistoricalVisibleItem() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseReviewRepository reviewRepository = mock(FileParseReviewRepository.class);
        FileParseCandidateItemRepository candidateItemRepository = mock(FileParseCandidateItemRepository.class);
        FileParseBusinessHandler handler = handler();
        FileParseCandidateItem item = candidateItem(
                901L,
                FileParseCandidateItemState.READY,
                4L,
                Map.of("invoiceNo", "INV-001", "amount", 100),
                AMOUNT_CANDIDATE_DIGEST
        );
        when(requestRepository.findSnapshotByIdForUpdate(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.CANCELLED, 3L)));
        when(candidateItemRepository.findByIdForUpdate(7L, 1L, 301L, 901L)).thenReturn(Optional.of(item));
        when(candidateItemRepository.compareAndSetDeletedState(
                eq(7L),
                eq(1L),
                eq(301L),
                eq(901L),
                eq(4L),
                eq(AMOUNT_CANDIDATE_DIGEST),
                eq("SYS_USER"),
                eq(501L),
                eq(null),
                eq(NOW),
                any()
        )).thenReturn(true);
        FileParseReviewApplicationService service = reviewService(
                requestRepository,
                reviewRepository,
                candidateItemRepository,
                profileRepository(invoiceOutputSchema()),
                handler
        );

        DeleteFileParseCandidateItemsResult result = service.deleteItem(
                new DeleteFileParseCandidateItemCommand(301L, 901L, 4L, AMOUNT_CANDIDATE_DIGEST),
                context()
        );

        assertThat(result.deletedIds()).containsExactly(901L);
        assertThat(result.skippedIds()).isEmpty();
        assertThat(result.blockedItems()).isEmpty();
    }

    @Test
    void deleteReviewedCandidateFromCancelledRequestRemainsBlocked() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseReviewRepository reviewRepository = mock(FileParseReviewRepository.class);
        FileParseCandidateItemRepository candidateItemRepository = mock(FileParseCandidateItemRepository.class);
        FileParseBusinessHandler handler = handler();
        FileParseCandidateItem item = candidateItem(
                901L,
                FileParseCandidateItemState.ACCEPTED,
                4L,
                Map.of("invoiceNo", "INV-001", "amount", 100),
                AMOUNT_CANDIDATE_DIGEST
        );
        when(requestRepository.findSnapshotByIdForUpdate(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.CANCELLED, 3L)));
        when(candidateItemRepository.findByIdForUpdate(7L, 1L, 301L, 901L)).thenReturn(Optional.of(item));
        FileParseReviewApplicationService service = reviewService(
                requestRepository,
                reviewRepository,
                candidateItemRepository,
                profileRepository(invoiceOutputSchema()),
                handler
        );

        DeleteFileParseCandidateItemsResult result = service.deleteItem(
                new DeleteFileParseCandidateItemCommand(301L, 901L, 4L, AMOUNT_CANDIDATE_DIGEST),
                context()
        );

        assertThat(result.deletedIds()).isEmpty();
        assertThat(result.skippedIds()).isEmpty();
        assertThat(result.blockedItems()).containsExactly(new DeleteFileParseCandidateItemsResult.BlockedItem(
                901L,
                DeleteFileParseCandidateItemsResult.BlockedReason.ALREADY_REVIEWED
        ));
        verify(candidateItemRepository, never()).compareAndSetDeletedState(
                any(), any(), any(), any(), anyLong(), any(), any(), any(), any(), any(), any()
        );
    }

    @Test
    void acceptCandidateItemRejectsReviewedPayloadThatViolatesProfileOutputSchemaBeforeAdopt() {
        FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
        FileParseReviewRepository reviewRepository = mock(FileParseReviewRepository.class);
        FileParseCandidateItemRepository candidateItemRepository = mock(FileParseCandidateItemRepository.class);
        FileParseProfileRepository profileRepository = profileRepository(invoiceOutputSchema());
        FileParseBusinessHandler handler = handler();
        FileParseCandidateItem item = candidateItem(
                901L,
                FileParseCandidateItemState.READY,
                4L,
                Map.of("invoiceNo", "INV-001", "amount", 100),
                AMOUNT_CANDIDATE_DIGEST
        );
        when(requestRepository.findSnapshotByIdForUpdate(7L, 1L, 301L))
                .thenReturn(Optional.of(request(FileParseRequestStatus.CANDIDATE_READY, 2L)));
        when(profileRepository.findVersionById(1L, 201L)).thenReturn(Optional.of(profileVersion(invoiceOutputSchema())));
        when(candidateItemRepository.findByIdForUpdate(7L, 1L, 301L, 901L)).thenReturn(Optional.of(item));
        when(reviewRepository.findByCandidateItemId(7L, 1L, 301L, 901L)).thenReturn(Optional.empty());
        FileParseReviewApplicationService service = reviewService(
                requestRepository,
                reviewRepository,
                candidateItemRepository,
                profileRepository,
                handler
        );

        assertThatThrownBy(() -> service.acceptItem(new AcceptFileParseCandidateItemCommand(
                        context(),
                        301L,
                        901L,
                        4L,
                        AMOUNT_CANDIDATE_DIGEST,
                        OBJECT_MAPPER.valueToTree(Map.of("invoiceNo", "INV-002", "amount", "not-a-number"))
                )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("profile output schema");
        verify(handler, never()).validate(any(), any(), any());
        verify(handler, never()).adopt(any(), any(), any());
        verify(reviewRepository, never()).save(any());
    }

    private static FileParseReviewApplicationService reviewService(
            FileParseRequestRepository requestRepository,
            FileParseReviewRepository reviewRepository,
            FileParseBusinessHandler handler
    ) {
        return new FileParseReviewApplicationService(
                requestRepository,
                reviewRepository,
                mock(FileParseCandidateItemRepository.class),
                mock(FileParseProfileRepository.class),
                new FileParseBusinessHandlerRegistry(List.of(handler)),
                jsonCodec(),
                candidateDigest(),
                idSupplier(),
                Clock.fixed(NOW, ZoneOffset.UTC),
                OBJECT_MAPPER
        );
    }

    private static FileParseReviewApplicationService reviewService(
            FileParseRequestRepository requestRepository,
            FileParseReviewRepository reviewRepository,
            FileParseCandidateItemRepository candidateItemRepository,
            FileParseProfileRepository profileRepository,
            FileParseBusinessHandler handler
    ) {
        return new FileParseReviewApplicationService(
                requestRepository,
                reviewRepository,
                candidateItemRepository,
                profileRepository,
                new FileParseBusinessHandlerRegistry(List.of(handler)),
                jsonCodec(),
                candidateDigest(),
                idSupplier(),
                Clock.fixed(NOW, ZoneOffset.UTC),
                OBJECT_MAPPER
        );
    }

    private static Supplier<Long> idSupplier() {
        return new Supplier<>() {
            private long next = 801L;

            @Override
            public Long get() {
                return next++;
            }
        };
    }

    private static FileParseBusinessHandler handler() {
        FileParseBusinessHandler handler = mock(FileParseBusinessHandler.class);
        when(handler.handlerCode()).thenReturn("invoice-handler");
        return handler;
    }

    private static FileParseRequestSnapshot request(FileParseRequestStatus status, long versionNo) {
        return new FileParseRequestSnapshot(
                301L,
                7L,
                1L,
                101L,
                201L,
                "invoice",
                "invoice-handler",
                "F001",
                "abcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcd",
                "ORDER",
                "INV-1",
                401L,
                "idem-1",
                FileParseSubmissionMode.SINGLE_FILE,
                null,
                0, 0, 0, 0, 0, 0,
                status,
                "SYS_USER",
                501L,
                NOW,
                NOW,
                null,
                null,
                versionNo
        );
    }

    private static FileParseCandidateItem candidateItem(
            Long candidateItemId,
            FileParseCandidateItemState state,
            long versionNo,
            Map<String, Object> candidate,
            String candidateDigest
    ) {
        return candidateItem(candidateItemId, state, versionNo, candidate, candidateDigest, 96);
    }

    private static FileParseCandidateItem candidateItem(
            Long candidateItemId,
            FileParseCandidateItemState state,
            long versionNo,
            Map<String, Object> candidate,
            String candidateDigest,
            int qualityScore
    ) {
        return candidateItem(candidateItemId, state, versionNo, candidate, candidateDigest, qualityScore, 201L);
    }

    private static FileParseCandidateItem candidateItem(Long candidateItemId, FileParseCandidateItemState state,
            long versionNo, Map<String, Object> candidate, String candidateDigest, int qualityScore, Long profileVersionId) {
        return new FileParseCandidateItem(
                candidateItemId,
                7L,
                1L,
                301L,
                profileVersionId,
                null,
                601L,
                "item-" + candidateItemId,
                "v1",
                OBJECT_MAPPER.valueToTree(candidate),
                candidateDigest,
                qualityScore,
                0,
                0,
                state,
                Map.of("qualityBand", "HIGH"),
                versionNo,
                "SYSTEM",
                null,
                "stage:build-candidate",
                NOW,
                "SYSTEM",
                null,
                "stage:build-candidate",
                NOW,
                null
        );
    }

    private static FileParseReviewSnapshot candidateItemReview(
            FileParseReviewDecision decision,
            String reviewedCandidateDigest
    ) {
        return new FileParseReviewSnapshot(
                801L,
                7L,
                1L,
                301L,
                901L,
                201L,
                decision,
                501L,
                decision == FileParseReviewDecision.ACCEPTED ? "{\"value\":\"sample\"}" : null,
                reviewedCandidateDigest,
                List.of(),
                null,
                null,
                "ACCOUNTING_SOURCE_RECORD",
                "9001",
                "BR-1",
                NOW,
                null
        );
    }

    private static FileParseReviewSnapshot candidateItemRejection(String reasonCode, String reason) {
        return new FileParseReviewSnapshot(
                801L,
                7L,
                1L,
                301L,
                901L,
                201L,
                FileParseReviewDecision.REJECTED,
                501L,
                null,
                null,
                List.of(),
                reasonCode,
                reason,
                null,
                null,
                null,
                NOW,
                null
        );
    }

    private static FileParseProfileRepository profileRepository(JsonNode outputSchema) {
        FileParseProfileRepository repository = mock(FileParseProfileRepository.class);
        when(repository.findVersionById(1L, 201L)).thenReturn(Optional.of(profileVersion(outputSchema)));
        return repository;
    }

    private static FileParseProfileVersion profileVersion(JsonNode outputSchema) {
        return new FileParseProfileVersion(
                201L,
                101L,
                1L,
                "invoice",
                1,
                "invoice-handler",
                FileParseProfileVersion.Status.PUBLISHED,
                new FileParseProfileDefinition.InputPolicy(Set.of("application/pdf"), 10_000_000L, 100, 20_000_000L),
                List.of(),
                outputSchema,
                new FileParseProfileDefinition.QualityPolicy(70),
                new FileParseProfileDefinition.ReviewPolicy(true),
                new FileParseProfileDefinition.RetentionPolicy(30),
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        );
    }

    private static JsonNode invoiceOutputSchema() {
        return OBJECT_MAPPER.valueToTree(Map.of(
                "type", "object",
                "required", List.of("invoiceNo", "amount"),
                "properties", Map.of(
                        "invoiceNo", Map.of("type", "string"),
                        "amount", Map.of("type", "number")
                ),
                "additionalProperties", false
        ));
    }

    private static FileParsePayloadJsonCodec jsonCodec() {
        return new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(OBJECT_MAPPER);
    }

    private static Sha256FileParseCandidateDigest candidateDigest() {
        return new Sha256FileParseCandidateDigest();
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(7L, "tenant-7", "PLATFORM", "Tenant 7", 1L),
                new AppContext(1L, "app-one", "App One", 0L),
                Set.of(7L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of(),
                Set.of(),
                List.<SecurityDataScope>of(),
                null,
                Set.of(),
                Set.of(),
                "trace-1",
                AuthenticationMethod.BEARER,
                901L
        );
    }
}
