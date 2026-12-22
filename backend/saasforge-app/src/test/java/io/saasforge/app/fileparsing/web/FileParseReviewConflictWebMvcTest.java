package io.saasforge.app.fileparsing.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.fileparsing.adapter.crypto.Sha256FileParseCandidateDigest;
import io.saasforge.fileparsing.application.checkpoint.FileParseCheckpointApplicationService;
import io.saasforge.fileparsing.application.operation.FileParseOperationApplicationService;
import io.saasforge.fileparsing.application.query.FileParseQueryApplicationService;
import io.saasforge.fileparsing.application.review.FileParseReviewApplicationService;
import io.saasforge.fileparsing.core.business.BusinessAdoptionResult;
import io.saasforge.fileparsing.core.business.BusinessValidationResult;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionMode;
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
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Real review application logic behind the authenticated controller; only persistence and business effects are doubles. */
@WebMvcTest(controllers = FileParseRequestController.class, properties = {
        "saasforge.auth.token-secret=review-conflict-fixture-secret-with-enough-length", "saasforge.auth.token-ttl=30m"
})
class FileParseReviewConflictWebMvcTest extends AbstractWebMvcSliceTest {
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Instant NOW = Instant.parse("2026-08-24T00:00:00Z");
    private static final String AMOUNT_CANDIDATE_DIGEST = "1ec3b407ead0152e832d63bfe2d57bd89179a716bb62143f1dea4d5e1010baeb";
    private static final String CODE = "FILE_PARSE_CANDIDATE_REVIEW_CONFLICT";
    @MockitoBean FileParseQueryApplicationService queries;
    @MockitoBean FileParseOperationApplicationService operations;
    @MockitoBean FileParseCheckpointApplicationService checkpoints;
    @MockitoBean FileParseReviewApplicationService controllerReviews;
    private Fixture fixture;

    @BeforeEach void bindRealReviewLogic() {
        fixture = new Fixture();
        when(controllerReviews.acceptItem(any())).thenAnswer(call -> fixture.service.acceptItem(call.getArgument(0)));
        when(controllerReviews.rejectItem(any())).thenAnswer(call -> fixture.service.rejectItem(call.getArgument(0)));
    }

    @Test void identicalOldAcceptCommandRemainsHttp200WithoutSecondAdoption() throws Exception {
        assertOk(accept("INV-002", 4, AMOUNT_CANDIDATE_DIGEST, context()));
        assertOk(accept("INV-002", 4, AMOUNT_CANDIDATE_DIGEST, context()));
        assertEffects(1, 1);
    }

    @Test void aDifferentReviewedBodyAfterAcceptanceReturnsActionableConflictWithoutSecondAdoption() throws Exception {
        assertOk(accept("INV-002", 4, AMOUNT_CANDIDATE_DIGEST, context()));
        var result = accept("INV-003", 4, AMOUNT_CANDIDATE_DIGEST, context());
        assertEffects(1, 1);
        assertConflict(result);
    }

    @Test void acceptThenRejectFromAnotherTabReturnsConflictWithoutASecondReview() throws Exception {
        assertOk(accept("INV-002", 4, AMOUNT_CANDIDATE_DIGEST, context()));
        var result = reject("WRONG_DOCUMENT", "synthetic reason");
        assertEffects(1, 1);
        assertConflict(result);
    }

    @Test void rejectThenAcceptFromAnotherTabReturnsConflictWithoutAdoption() throws Exception {
        assertOk(reject("WRONG_DOCUMENT", "synthetic reason"));
        var result = accept("INV-002", 4, AMOUNT_CANDIDATE_DIGEST, context());
        assertEffects(0, 1);
        assertConflict(result);
    }

    @Test void identicalOldRejectRemainsHttp200ButChangedReasonReturnsConflict() throws Exception {
        assertOk(reject("WRONG_DOCUMENT", "synthetic reason"));
        assertOk(reject("WRONG_DOCUMENT", "synthetic reason"));
        var result = reject("WRONG_DOCUMENT", "different synthetic reason");
        assertEffects(0, 1);
        assertConflict(result);
    }

    @Test void staleCandidateVersionReturnsConflictBeforeBusinessAdoption() throws Exception {
        var result = accept("INV-002", 3, AMOUNT_CANDIDATE_DIGEST, context());
        assertEffects(0, 0);
        assertConflict(result);
    }

    @Test void changedCandidateDigestReturnsConflictBeforeBusinessAdoption() throws Exception {
        var result = accept("INV-002", 4, "f".repeat(64), context());
        assertEffects(0, 0);
        assertConflict(result);
    }

    @ParameterizedTest
    @CsvSource({"PROCESSING,READY", "CANDIDATE_READY,FAILED"})
    void nonReviewableUserStateReturnsConflictBeforeBusinessAdoption(FileParseRequestStatus requestState,
            FileParseCandidateItemState itemState) throws Exception {
        fixture.request.set(request(requestState, 2));
        fixture.item.set(candidateItem(901L, itemState, 4, Map.of("invoiceNo", "INV-001", "amount", 100), AMOUNT_CANDIDATE_DIGEST));
        var result = accept("INV-002", 4, AMOUNT_CANDIDATE_DIGEST, context());
        assertEffects(0, 0);
        assertConflict(result);
    }

    @ParameterizedTest
    @CsvSource({"2,7", "1,8"})
    void anExistingReviewNeverGrantsAnotherAppOrTenantAccess(long appId, long tenantId) throws Exception {
        assertOk(accept("INV-002", 4, AMOUNT_CANDIDATE_DIGEST, context()));
        var other = new SecurityContext(new TenantContext(tenantId, "fixture-tenant", "PLATFORM", "Fixture", 1L),
                new AppContext(appId, "fixture-app", "Fixture", 0L), Set.of(tenantId),
                context().actor(), Set.of(), Set.of(), List.of(), null, Set.of(), Set.of(), "fixture-other", AuthenticationMethod.BEARER, 902L);
        var result = accept("INV-002", 4, AMOUNT_CANDIDATE_DIGEST, other);
        assertEffects(1, 1);
        assertThat(result.getResponse().getStatus()).isEqualTo(400);
        assertThat(objectMapper.readTree(result.getResponse().getContentAsString()).path("code").asString()).isEqualTo("BAD_REQUEST");
    }

    @Test void deniedReviewPermissionCannotReachBusinessAdoption() throws Exception {
        when(authorizationPort.authorize(any(), any())).thenReturn(PermissionDecision.denied("DENIED", "Denied"));
        var result = accept("INV-002", 4, AMOUNT_CANDIDATE_DIGEST, context());
        assertEffects(0, 0);
        assertThat(result.getResponse().getStatus()).isEqualTo(403);
    }

    @Test void corruptCandidateScopeRemainsAnInternalFailureRatherThanUserConflict() throws Exception {
        var corrupt = mock(FileParseCandidateItem.class);
        when(corrupt.tenantId()).thenReturn(7L); when(corrupt.sourceAppId()).thenReturn(2L); when(corrupt.requestId()).thenReturn(301L);
        fixture.item.set(corrupt);
        var result = accept("INV-002", 4, AMOUNT_CANDIDATE_DIGEST, context());
        assertEffects(0, 0);
        assertThat(result.getResponse().getStatus()).isEqualTo(500);
        assertThat(objectMapper.readTree(result.getResponse().getContentAsString()).path("code").asString()).isEqualTo("INTERNAL_ERROR");
    }

    private MvcResult accept(String invoice, long version, String digest, SecurityContext actor) throws Exception {
        return mockMvc.perform(post("/api/v1/file-parsing/requests/301/candidate-items/901/reviews/accept")
                .header(HttpHeaders.AUTHORIZATION, bearer(actor)).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("candidateItemVersionNo", Long.toString(version),
                        "candidateDigest", digest, "reviewedCandidate", Map.of("invoiceNo", invoice, "amount", 100))))).andReturn();
    }
    private MvcResult reject(String code, String reason) throws Exception {
        return mockMvc.perform(post("/api/v1/file-parsing/requests/301/candidate-items/901/reviews/reject")
                .header(HttpHeaders.AUTHORIZATION, bearer(context())).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("candidateItemVersionNo", "4", "candidateDigest", AMOUNT_CANDIDATE_DIGEST,
                        "reasonCode", code, "reason", reason)))).andReturn();
    }
    private void assertOk(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(objectMapper.readTree(result.getResponse().getContentAsString()).path("data").path("reviewId").asString()).isEqualTo("801");
    }
    private void assertConflict(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        var error = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(error.path("code").asString()).isEqualTo(CODE);
        assertThat(error.path("message").asString()).contains("刷新");
    }
    private void assertEffects(int adoptions, int writes) {
        verify(fixture.handler, times(adoptions)).adopt(any(), any(), any());
        verify(fixture.reviews, times(writes)).save(any());
    }

    private static final class Fixture {
        final FileParseRequestRepository requests = mock(FileParseRequestRepository.class);
        final FileParseCandidateItemRepository items = mock(FileParseCandidateItemRepository.class);
        final FileParseReviewRepository reviews = mock(FileParseReviewRepository.class);
        final FileParseBusinessHandler handler = handler();
        final AtomicReference<FileParseRequestSnapshot> request = new AtomicReference<>(request(FileParseRequestStatus.CANDIDATE_READY, 2));
        final AtomicReference<FileParseCandidateItem> item = new AtomicReference<>(candidateItem(901L, FileParseCandidateItemState.READY, 4,
                Map.of("invoiceNo", "INV-001", "amount", 100), AMOUNT_CANDIDATE_DIGEST));
        final AtomicReference<FileParseReviewSnapshot> review = new AtomicReference<>();
        final FileParseReviewApplicationService service;
        Fixture() {
            when(requests.findSnapshotByIdForUpdate(7L, 1L, 301L)).thenAnswer(call -> Optional.of(request.get()));
            when(items.findByIdForUpdate(7L, 1L, 301L, 901L)).thenAnswer(call -> Optional.of(item.get()));
            when(reviews.findByCandidateItemId(7L, 1L, 301L, 901L)).thenAnswer(call -> Optional.ofNullable(review.get()));
            doAnswer(call -> { review.set(call.getArgument(0)); return null; }).when(reviews).save(any());
            when(handler.validate(any(), any(), any())).thenReturn(BusinessValidationResult.valid());
            when(handler.adopt(any(), any(), any())).thenReturn(new BusinessAdoptionResult("SYNTHETIC", "9001", "BR-1"));
            when(items.compareAndSetReviewState(eq(7L), eq(1L), eq(301L), eq(901L), eq(4L), eq(AMOUNT_CANDIDATE_DIGEST),
                    any(), eq("SYS_USER"), eq(501L), eq(null), eq(NOW), any())).thenAnswer(call -> {
                        item.set(candidateItem(901L, call.getArgument(6), 5, Map.of("invoiceNo", "INV-001", "amount", 100), AMOUNT_CANDIDATE_DIGEST)); return true;
                    });
            when(items.countStatesByRequestId(7L, 1L, 301L)).thenAnswer(call -> new FileParseCandidateItemRepository.StateCounts(1, 0,
                    item.get().state() == FileParseCandidateItemState.ACCEPTED ? 1 : 0,
                    item.get().state() == FileParseCandidateItemState.REJECTED ? 1 : 0, 0));
            when(requests.compareAndSetStatus(eq(7L), eq(1L), eq(301L), anyLong(), any(), eq(NOW))).thenAnswer(call -> {
                request.set(request(call.getArgument(4), request.get().versionNo() + 1)); return true;
            });
            var ids = new AtomicLong(801);
            service = new FileParseReviewApplicationService(requests, reviews, items, profileRepository(invoiceOutputSchema()),
                    new FileParseBusinessHandlerRegistry(List.of(handler)), jsonCodec(), candidateDigest(), ids::getAndIncrement,
                    Clock.fixed(NOW, ZoneOffset.UTC), OBJECT_MAPPER);
        }
    }

    // Fixture builders below retain the repository's existing review contract and trusted identities.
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
