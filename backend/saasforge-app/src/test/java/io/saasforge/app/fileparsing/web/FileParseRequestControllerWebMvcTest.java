package io.saasforge.app.fileparsing.web;

import tools.jackson.databind.JsonNode;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.fileparsing.application.checkpoint.ConfirmFileParseCheckpointCommand;
import io.saasforge.fileparsing.application.checkpoint.ConfirmFileParseRouteCommand;
import io.saasforge.fileparsing.application.checkpoint.FileParseCheckpointApplicationService;
import io.saasforge.fileparsing.application.checkpoint.FileParseCheckpointView;
import io.saasforge.fileparsing.application.checkpoint.RejectFileParseCheckpointCommand;
import io.saasforge.fileparsing.application.operation.FileParseOperationApplicationService;
import io.saasforge.fileparsing.application.operation.FileParseDetailStatusRevealResult;
import io.saasforge.fileparsing.application.operation.FileParseOperationResult;
import io.saasforge.fileparsing.application.operation.FileParseStageOperationResult;
import io.saasforge.fileparsing.application.query.FileParseArtifactView;
import io.saasforge.fileparsing.application.query.FileParseArtifactPreviewUrlView;
import io.saasforge.fileparsing.application.query.FileParseCandidateItemView;
import io.saasforge.fileparsing.application.query.FileParseGroupView;
import io.saasforge.fileparsing.application.query.FileParseIssueView;
import io.saasforge.fileparsing.application.query.FileParseQueryApplicationService;
import io.saasforge.fileparsing.application.query.FileParseRequestPage;
import io.saasforge.fileparsing.application.query.FileParseRequestStatusView;
import io.saasforge.fileparsing.application.query.FileParseRequestStatusQuery;
import io.saasforge.fileparsing.application.query.FileParseRequestPageQuery;
import io.saasforge.fileparsing.application.query.FileParseRequestView;
import io.saasforge.fileparsing.application.query.FileParseSensitiveCandidateItemView;
import io.saasforge.fileparsing.application.query.FileParseStageTimelineView;
import io.saasforge.fileparsing.application.query.FileParseStageTimingView;
import io.saasforge.fileparsing.application.query.FileParseTimingAnalysisView;
import io.saasforge.fileparsing.application.review.AcceptFileParseCandidateItemCommand;
import io.saasforge.fileparsing.application.review.FileParseReviewApplicationService;
import io.saasforge.fileparsing.application.review.RejectFileParseCandidateItemCommand;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.review.FileParseReviewDecision;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointState;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;
import io.saasforge.fileparsing.port.FileParseReviewSnapshot;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PermissionDecision;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = FileParseRequestController.class,
        properties = {
                "saasforge.auth.token-secret=file-parse-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class FileParseRequestControllerWebMvcTest extends AbstractWebMvcSliceTest {

    @MockitoBean
    private FileParseQueryApplicationService queryApplicationService;

    @MockitoBean
    private FileParseReviewApplicationService reviewApplicationService;

    @MockitoBean
    private FileParseOperationApplicationService operationApplicationService;

    @MockitoBean
    private FileParseCheckpointApplicationService checkpointApplicationService;

    @Test
    void readsBoundedStatusesWithTrustedScopeAndStringIds() throws Exception {
        when(queryApplicationService.statuses(any())).thenReturn(List.of(new FileParseRequestStatusView(
                8001L, FileParseRequestStatus.PROCESSING, FileParseStageCode.EXTRACT, true,
                9001L, Instant.parse("2026-09-10T00:00:00Z"), null, null, 3L, null)));
        mockMvc.perform(get("/api/v1/file-parsing/requests/statuses")
                        .param("profileCode", "invoice").param("bizId", "BOOK-1")
                        .param("requestIds", "8001", "8002")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].requestId").value("8001"))
                .andExpect(jsonPath("$.data[0].asyncJobId").value("9001"))
                .andExpect(jsonPath("$.data[0].versionNo").value("3"))
                .andExpect(jsonPath("$.data[0].currentStageCode").value("EXTRACT"))
                .andExpect(jsonPath("$.data[0].artifacts").doesNotExist())
                .andExpect(jsonPath("$.data[0].safeSummary").doesNotExist());
        ArgumentCaptor<FileParseRequestStatusQuery> captor = ArgumentCaptor.forClass(FileParseRequestStatusQuery.class);
        verify(queryApplicationService).statuses(captor.capture());
        assertThat(captor.getValue().context().appId()).isEqualTo(1L);
        assertThat(captor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(captor.getValue().requestIds()).containsExactly(8001L, 8002L);
        assertThat(captor.getValue().bizId()).isEqualTo("BOOK-1");
        assertAuthorization("file-parsing:request:read");
    }

    @Test
    void rejectsUnboundedOrInvalidStatusIds() throws Exception {
        for (String[] ids : List.of(new String[]{"0"}, new String[]{"-1"},
                java.util.stream.LongStream.rangeClosed(1, 101).mapToObj(Long::toString).toArray(String[]::new))) {
            mockMvc.perform(get("/api/v1/file-parsing/requests/statuses").param("profileCode", "invoice")
                            .param("requestIds", ids).header(HttpHeaders.AUTHORIZATION, bearer()))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(queryApplicationService);
    }

    @Test
    void listsRequestsWithTrustedContextDefaultPageAndReadPermission() throws Exception {
        when(queryApplicationService.page(any())).thenReturn(new FileParseRequestPage(List.of(requestView()), 1, 1, 20));

        mockMvc.perform(get("/api/v1/file-parsing/requests?profileCode=invoice&bizId=BOOK-1&keyword=INV")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].requestId").value("8001"))
                .andExpect(jsonPath("$.data.items[0].asyncJobId").value("9001"))
                .andExpect(jsonPath("$.data.items[0].versionNo").value("3"))
                .andExpect(jsonPath("$.data.items[0].safeSummary.invoiceNo").value("INV-1"))
                .andExpect(jsonPath("$.data.items[0].safeSummary.candidate").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].safeSummary.candidateDigest").doesNotExist())
                .andExpect(jsonPath("$.data.pageNo").value(1))
                .andExpect(jsonPath("$.data.pageSize").value(20));

        ArgumentCaptor<FileParseRequestPageQuery> queryCaptor =
                ArgumentCaptor.forClass(FileParseRequestPageQuery.class);
        verify(queryApplicationService).page(queryCaptor.capture());
        assertThat(queryCaptor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(queryCaptor.getValue().context().appId()).isEqualTo(1L);
        assertThat(queryCaptor.getValue().profileCode()).isEqualTo("invoice");
        assertThat(queryCaptor.getValue().bizId()).isEqualTo("BOOK-1");
        assertThat(queryCaptor.getValue().keyword()).isEqualTo("INV");
        assertThat(queryCaptor.getValue().pageNo()).isEqualTo(1);
        assertThat(queryCaptor.getValue().pageSize()).isEqualTo(20);
        assertAuthorization("file-parsing:request:read");
    }

    @Test
    void listsRequestsWithExplicitPrimaryInputFile() throws Exception {
        when(queryApplicationService.page(any()))
                .thenReturn(new FileParseRequestPage(List.of(secondaryAppRequestView()), 1, 1, 20));

        mockMvc.perform(get("/api/v1/file-parsing/requests?profileCode=app-b.bank-statement.v1")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].profileCode").value("app-b.bank-statement.v1"))
                .andExpect(jsonPath("$.data.items[0].inputFileCode").value("primary-input"));
    }

    @Test
    void rejectsPageSizeAboveContractLimitBeforeServiceCall() throws Exception {
        mockMvc.perform(get("/api/v1/file-parsing/requests?profileCode=invoice&pageSize=101")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        verifyNoInteractions(queryApplicationService, reviewApplicationService, operationApplicationService);
    }

    @Test
    void getsOrdinaryDetailWithoutCandidatePayload() throws Exception {
        when(queryApplicationService.get(any(), eq(8001L))).thenReturn(requestView());

        mockMvc.perform(get("/api/v1/file-parsing/requests/8001")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requestId").value("8001"))
                .andExpect(jsonPath("$.data.safeSummary.invoiceNo").value("INV-1"))
                .andExpect(jsonPath("$.data.safeSummary.candidate").doesNotExist())
                .andExpect(jsonPath("$.data.inputItemCount").value(1))
                .andExpect(jsonPath("$.data.artifactCount").value(1))
                .andExpect(jsonPath("$.data.groupCount").value(1))
                .andExpect(jsonPath("$.data.candidateItemCount").value(1))
                .andExpect(jsonPath("$.data.blockingIssueCount").value(1))
                .andExpect(jsonPath("$.data.warningIssueCount").value(0))
                .andExpect(jsonPath("$.data.artifacts[0].artifactId").value("601"))
                .andExpect(jsonPath("$.data.artifacts[0].safeSummary.url").doesNotExist())
                .andExpect(jsonPath("$.data.groups[0].groupId").value("701"))
                .andExpect(jsonPath("$.data.issues[0].issueCode").value("LOW_CONFIDENCE"))
                .andExpect(jsonPath("$.data.stageTimeline[0].receiptId").value("501"))
                .andExpect(jsonPath("$.data.stageTimeline[0].durationMs").value(50000))
                .andExpect(jsonPath("$.data.stageTimeline[0].safeMetrics.rawResponse").doesNotExist())
                .andExpect(jsonPath("$.data.timingAnalysis.parseElapsedMs").value(60000))
                .andExpect(jsonPath("$.data.timingAnalysis.lifecycleElapsedMs").value(120000))
                .andExpect(jsonPath("$.data.timingAnalysis.stages[0].stageCode").value("EXTRACT"))
                .andExpect(jsonPath("$.data.activeCheckpointId").value("8401"))
                .andExpect(jsonPath("$.data.retryEligible").value(true))
                .andExpect(jsonPath("$.data.cancelEligible").value(false));

        verify(queryApplicationService).get(any(), eq(8001L));
        assertAuthorization("file-parsing:request:read");
    }

    @Test
    void createsArtifactPreviewUrlWithTrustedContextAndReadPermission() throws Exception {
        when(queryApplicationService.createArtifactPreviewUrl(any(), eq(8001L), eq(601L)))
                .thenReturn(new FileParseArtifactPreviewUrlView(
                        8001L,
                        601L,
                        "file-page-1",
                        URI.create("http://localhost:9000/saasforge/page.png?token=preview"),
                        "page.png",
                        "image/png",
                        Instant.parse("2026-09-03T08:05:00Z")
                ));

        mockMvc.perform(post("/api/v1/file-parsing/requests/8001/artifacts/601/preview-url")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.data.requestId").value("8001"))
                .andExpect(jsonPath("$.data.artifactId").value("601"))
                .andExpect(jsonPath("$.data.fileCode").value("file-page-1"))
                .andExpect(jsonPath("$.data.url").value("http://localhost:9000/saasforge/page.png?token=preview"))
                .andExpect(jsonPath("$.data.filename").value("page.png"))
                .andExpect(jsonPath("$.data.contentType").value("image/png"))
                .andExpect(jsonPath("$.data.expiresAt").value("2026-09-03 16:05:00"));

        verify(queryApplicationService).createArtifactPreviewUrl(any(), eq(8001L), eq(601L));
        assertAuthorization("file-parsing:request:read");
    }

    @Test
    void listsCandidateItemsWithTrustedContextAndWithoutCandidatePayload() throws Exception {
        when(queryApplicationService.listCandidateItems(any(), eq(8001L)))
                .thenReturn(List.of(candidateItemView()));

        mockMvc.perform(get("/api/v1/file-parsing/requests/8001/candidate-items")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].candidateItemId").value("901"))
                .andExpect(jsonPath("$.data[0].requestId").value("8001"))
                .andExpect(jsonPath("$.data[0].state").value("READY"))
                .andExpect(jsonPath("$.data[0].candidateDigest").value("digest-item-1"))
                .andExpect(jsonPath("$.data[0].safeSummary.qualityBand").value("HIGH"))
                .andExpect(jsonPath("$.data[0].candidate").doesNotExist())
                .andExpect(jsonPath("$.data[0].candidatePayload").doesNotExist());

        verify(queryApplicationService).listCandidateItems(any(), eq(8001L));
        assertAuthorization("file-parsing:request:read");
    }

    @Test
    void getsCandidateItemDetailWithNoStoreHeaderAndSensitivePermission() throws Exception {
        when(queryApplicationService.getCandidateItem(any(), eq(8001L), eq(901L)))
                .thenReturn(candidateItemDetailView());

        mockMvc.perform(get("/api/v1/file-parsing/requests/8001/candidate-items/901")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.data.candidateItemId").value("901"))
                .andExpect(jsonPath("$.data.requestId").value("8001"))
                .andExpect(jsonPath("$.data.candidate.invoiceNo").value("INV-1"));

        verify(queryApplicationService).getCandidateItem(any(), eq(8001L), eq(901L));
        assertAuthorization("file-parsing:request:read-sensitive");
    }

    @Test
    void acceptsAndRejectsCandidateItemThroughReviewServiceOnly() throws Exception {
        when(reviewApplicationService.acceptItem(any())).thenReturn(candidateItemReview(FileParseReviewDecision.ACCEPTED));
        when(reviewApplicationService.rejectItem(any())).thenReturn(candidateItemReview(FileParseReviewDecision.REJECTED));

        mockMvc.perform(post("/api/v1/file-parsing/requests/8001/candidate-items/901/reviews/accept")
                        .header(HttpHeaders.AUTHORIZATION, bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantId": "999",
                                  "appId": "999",
                                  "candidateItemVersionNo": "4",
                                  "candidateDigest": "digest-item-1",
                                  "reviewedCandidate": {"invoiceNo": "INV-2"}
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reviewId").value("8302"))
                .andExpect(jsonPath("$.data.requestId").value("8001"))
                .andExpect(jsonPath("$.data.candidateItemId").value("901"))
                .andExpect(jsonPath("$.data.decision").value("ACCEPTED"));

        ArgumentCaptor<AcceptFileParseCandidateItemCommand> acceptCaptor =
                ArgumentCaptor.forClass(AcceptFileParseCandidateItemCommand.class);
        verify(reviewApplicationService).acceptItem(acceptCaptor.capture());
        assertThat(acceptCaptor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(acceptCaptor.getValue().context().appId()).isEqualTo(1L);
        assertThat(acceptCaptor.getValue().requestId()).isEqualTo(8001L);
        assertThat(acceptCaptor.getValue().candidateItemId()).isEqualTo(901L);
        assertThat(acceptCaptor.getValue().candidateItemVersionNo()).isEqualTo(4L);
        assertThat(acceptCaptor.getValue().candidateDigest()).isEqualTo("digest-item-1");
        assertThat(acceptCaptor.getValue().reviewedCandidate().get("invoiceNo").asText()).isEqualTo("INV-2");
        assertAuthorization("file-parsing:request:review");

        mockMvc.perform(post("/api/v1/file-parsing/requests/8001/candidate-items/901/reviews/reject")
                        .header(HttpHeaders.AUTHORIZATION, bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantId": "999",
                                  "candidateItemVersionNo": "4",
                                  "candidateDigest": "digest-item-1",
                                  "reasonCode": "WRONG_FILE",
                                  "reason": "上传文件不匹配"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.candidateItemId").value("901"))
                .andExpect(jsonPath("$.data.decision").value("REJECTED"));

        ArgumentCaptor<RejectFileParseCandidateItemCommand> rejectCaptor =
                ArgumentCaptor.forClass(RejectFileParseCandidateItemCommand.class);
        verify(reviewApplicationService).rejectItem(rejectCaptor.capture());
        assertThat(rejectCaptor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(rejectCaptor.getValue().requestId()).isEqualTo(8001L);
        assertThat(rejectCaptor.getValue().candidateItemId()).isEqualTo(901L);
        assertThat(rejectCaptor.getValue().reasonCode()).isEqualTo("WRONG_FILE");
        assertThat(rejectCaptor.getValue().reason()).isEqualTo("上传文件不匹配");
    }

    @Test
    void retriesAndCancelsWithOperationPermissions() throws Exception {
        when(operationApplicationService.retry(any(), eq(8001L))).thenReturn(new FileParseOperationResult(
                8001L,
                FileParseRequestStatus.CREATED,
                9001L,
                AsyncJobStatus.PENDING,
                false,
                true
        ));
        when(operationApplicationService.cancel(any(), eq(8001L))).thenReturn(new FileParseOperationResult(
                8001L,
                FileParseRequestStatus.CANCELLED,
                9001L,
                AsyncJobStatus.CANCELLED,
                false,
                false
        ));

        mockMvc.perform(post("/api/v1/file-parsing/requests/8001/retry")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requestId").value("8001"))
                .andExpect(jsonPath("$.data.asyncJobId").value("9001"))
                .andExpect(jsonPath("$.data.asyncJobStatus").value("PENDING"));
        assertAuthorization("file-parsing:request:retry");

        mockMvc.perform(post("/api/v1/file-parsing/requests/8001/cancel")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"))
                .andExpect(jsonPath("$.data.cancelEligible").value(false));
        assertAuthorization("file-parsing:request:cancel");
    }

    @Test
    void revealsDetailStatusWithReadPermission() throws Exception {
        when(operationApplicationService.revealDetailStatus(any(), eq(8001L)))
                .thenReturn(new FileParseDetailStatusRevealResult(
                        8001L,
                        true,
                        FileParseRequestStatus.PROCESSING,
                        9001L,
                        AsyncJobStatus.RUNNING
                ));

        mockMvc.perform(post("/api/v1/file-parsing/requests/8001/detail-status/reveal")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requestId").value("8001"))
                .andExpect(jsonPath("$.data.detailStatusRevealed").value(true))
                .andExpect(jsonPath("$.data.status").value("PROCESSING"))
                .andExpect(jsonPath("$.data.asyncJobId").value("9001"))
                .andExpect(jsonPath("$.data.asyncJobStatus").value("RUNNING"));

        verify(operationApplicationService).revealDetailStatus(any(), eq(8001L));
        assertAuthorization("file-parsing:request:read");
    }

    @Test
    void retriesFailedStageWithOperationPermission() throws Exception {
        when(operationApplicationService.retryStage(any(), eq(8001L), eq(FileParseStageCode.EXTRACT)))
                .thenReturn(new FileParseStageOperationResult(
                        8001L,
                        FileParseStageCode.EXTRACT,
                        9001L,
                        AsyncJobStatus.PENDING,
                        true
                ));

        mockMvc.perform(post("/api/v1/file-parsing/requests/8001/stages/EXTRACT/retry")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requestId").value("8001"))
                .andExpect(jsonPath("$.data.stageCode").value("EXTRACT"))
                .andExpect(jsonPath("$.data.asyncJobId").value("9001"))
                .andExpect(jsonPath("$.data.asyncJobStatus").value("PENDING"))
                .andExpect(jsonPath("$.data.accepted").value(true));

        verify(operationApplicationService).retryStage(any(), eq(8001L), eq(FileParseStageCode.EXTRACT));
        assertAuthorization("file-parsing:request:retry");
    }

    @Test
    void getsOpenCheckpointWithTrustedContextAndReadPermission() throws Exception {
        when(checkpointApplicationService.getOpen(any(), eq(8001L))).thenReturn(Optional.of(checkpointView(
                FileParseCheckpointState.OPEN
        )));

        mockMvc.perform(get("/api/v1/file-parsing/requests/8001/checkpoint")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.checkpointId").value("8401"))
                .andExpect(jsonPath("$.data.checkpointType").value("GROUP_CONFIRMATION"))
                .andExpect(jsonPath("$.data.state").value("OPEN"))
                .andExpect(jsonPath("$.data.safeSummary.groupCount").value(2));

        verify(checkpointApplicationService).getOpen(any(), eq(8001L));
        assertAuthorization("file-parsing:request:read");
    }

    @Test
    void confirmsAndRejectsCheckpointThroughTrustedContextAndReviewPermission() throws Exception {
        when(checkpointApplicationService.confirm(any())).thenReturn(checkpointView(FileParseCheckpointState.CONFIRMED));
        when(checkpointApplicationService.reject(any())).thenReturn(checkpointView(FileParseCheckpointState.REJECTED));

        mockMvc.perform(post("/api/v1/file-parsing/requests/8001/checkpoint/confirm")
                        .header(HttpHeaders.AUTHORIZATION, bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantId": "999",
                                  "appId": "999",
                                  "checkpointId": "8401",
                                  "checkpointVersionNo": "3",
                                  "confirmedGroups": [
                                    {"groupCode": "group-1", "artifactIds": ["101", "102"]}
                                  ],
                                  "confirmedArtifactOrder": ["101", "102"],
                                  "riskAcknowledgements": ["risk:low-confidence"],
                                  "comment": "confirmed"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.state").value("CONFIRMED"));

        ArgumentCaptor<ConfirmFileParseCheckpointCommand> confirmCaptor =
                ArgumentCaptor.forClass(ConfirmFileParseCheckpointCommand.class);
        verify(checkpointApplicationService).confirm(confirmCaptor.capture());
        assertThat(confirmCaptor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(confirmCaptor.getValue().context().appId()).isEqualTo(1L);
        assertThat(confirmCaptor.getValue().requestId()).isEqualTo(8001L);
        assertThat(confirmCaptor.getValue().checkpointId()).isEqualTo(8401L);
        assertThat(confirmCaptor.getValue().confirmedGroups()).singleElement().satisfies(group -> {
            assertThat(group.groupCode()).isEqualTo("group-1");
            assertThat(group.artifactIds()).containsExactly(101L, 102L);
        });
        assertAuthorization("file-parsing:request:review");

        mockMvc.perform(post("/api/v1/file-parsing/requests/8001/checkpoint/reject")
                        .header(HttpHeaders.AUTHORIZATION, bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantId": "999",
                                  "checkpointId": "8401",
                                  "checkpointVersionNo": "3",
                                  "reasonCode": "WRONG_GROUPING",
                                  "reason": "manual rejected"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.state").value("REJECTED"));

        ArgumentCaptor<RejectFileParseCheckpointCommand> rejectCaptor =
                ArgumentCaptor.forClass(RejectFileParseCheckpointCommand.class);
        verify(checkpointApplicationService).reject(rejectCaptor.capture());
        assertThat(rejectCaptor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(rejectCaptor.getValue().requestId()).isEqualTo(8001L);
        assertThat(rejectCaptor.getValue().reasonCode()).isEqualTo("WRONG_GROUPING");
        assertAuthorization("file-parsing:request:review");
    }

    @Test
    void confirmsRouteUsingAuthenticatedReviewContext() throws Exception {
        when(checkpointApplicationService.confirmRoute(any()))
                .thenReturn(checkpointView(FileParseCheckpointState.CONFIRMED));

        mockMvc.perform(post("/api/v1/file-parsing/requests/8001/checkpoint/confirm-route")
                        .header(HttpHeaders.AUTHORIZATION, bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantId": "999",
                                  "appId": "999",
                                  "checkpointId": "8401",
                                  "checkpointVersionNo": "3",
                                  "selectedRoutes": {"701":"format-2"},
                                  "reason": "Compared with the sample"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.state").value("CONFIRMED"));

        ArgumentCaptor<ConfirmFileParseRouteCommand> captor =
                ArgumentCaptor.forClass(ConfirmFileParseRouteCommand.class);
        verify(checkpointApplicationService).confirmRoute(captor.capture());
        assertThat(captor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(captor.getValue().context().appId()).isEqualTo(1L);
        assertThat(captor.getValue().requestId()).isEqualTo(8001L);
        assertThat(captor.getValue().checkpointId()).isEqualTo(8401L);
        assertThat(captor.getValue().checkpointVersionNo()).isEqualTo(3L);
        assertThat(captor.getValue().selectedRoutes()).isEqualTo(Map.of(701L, "format-2"));
        assertThat(captor.getValue().reason()).isEqualTo("Compared with the sample");
        assertAuthorization("file-parsing:request:review");
    }

    @Test
    void continuesPreparseCheckpointThroughTrustedContextAndRetryPermission() throws Exception {
        when(checkpointApplicationService.continueAfterPreprocess(any()))
                .thenReturn(checkpointView(FileParseCheckpointState.CONFIRMED));

        mockMvc.perform(post("/api/v1/file-parsing/requests/8001/preparse/continue")
                        .header(HttpHeaders.AUTHORIZATION, bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantId": "999",
                                  "appId": "999",
                                  "checkpointId": "8401",
                                  "checkpointVersionNo": "3",
                                  "confirmedGroups": [
                                    {"groupCode": "group-1", "artifactIds": ["101", "102"]}
                                  ],
                                  "confirmedArtifactOrder": ["101", "102"],
                                  "comment": "continue"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.state").value("CONFIRMED"));

        ArgumentCaptor<ConfirmFileParseCheckpointCommand> captor =
                ArgumentCaptor.forClass(ConfirmFileParseCheckpointCommand.class);
        verify(checkpointApplicationService).continueAfterPreprocess(captor.capture());
        assertThat(captor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(captor.getValue().context().appId()).isEqualTo(1L);
        assertThat(captor.getValue().requestId()).isEqualTo(8001L);
        assertThat(captor.getValue().checkpointId()).isEqualTo(8401L);
        assertThat(captor.getValue().checkpointVersionNo()).isEqualTo(3L);
        assertThat(captor.getValue().confirmedGroups()).singleElement().satisfies(group -> {
            assertThat(group.groupCode()).isEqualTo("group-1");
            assertThat(group.artifactIds()).containsExactly(101L, 102L);
        });
        assertAuthorization("file-parsing:request:retry");
    }

    @Test
    void rejectsCheckpointConfirmMissingVersionAsBadRequestBeforeServiceCall() throws Exception {
        mockMvc.perform(post("/api/v1/file-parsing/requests/8001/checkpoint/confirm")
                        .header(HttpHeaders.AUTHORIZATION, bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"checkpointId":"8401"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.message").value("checkpointVersionNo must not be null"));

        verifyNoInteractions(checkpointApplicationService);
        assertAuthorization("file-parsing:request:review");
    }

    @Test
    void rejectsCheckpointConfirmWhenPermissionIsMissing() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));

        mockMvc.perform(post("/api/v1/file-parsing/requests/8001/checkpoint/confirm")
                        .header(HttpHeaders.AUTHORIZATION, bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"checkpointId":"8401","checkpointVersionNo":"3"}
                                """))
                .andExpect(status().isForbidden());

        verifyNoInteractions(checkpointApplicationService);
    }

    @Test
    void rejectsCustomerBearerAndApiKey() throws Exception {
        mockMvc.perform(get("/api/v1/file-parsing/requests?profileCode=invoice")
                        .header(HttpHeaders.AUTHORIZATION, bearer(customerContext())))
                .andExpect(status().isForbidden());

        when(apiKeyApplicationService.authenticateApiKey(any()))
                .thenReturn(apiKeyContext());

        mockMvc.perform(get("/api/v1/file-parsing/requests?profileCode=invoice")
                        .header(HttpHeaders.AUTHORIZATION, "ApiKey file-parse-key"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/file-parsing/requests/8001/checkpoint/confirm")
                        .header(HttpHeaders.AUTHORIZATION, "ApiKey file-parse-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"checkpointId":"8401","checkpointVersionNo":"3"}
                                """))
                .andExpect(status().isForbidden());

        verifyNoInteractions(
                queryApplicationService,
                reviewApplicationService,
                operationApplicationService,
                checkpointApplicationService
        );
    }

    @Test
    void mapsStableNotFoundAndConflictErrors() throws Exception {
        doThrow(new ApplicationException(
                ErrorType.NOT_FOUND,
                "FILE_PARSE_REQUEST_NOT_FOUND",
                "file parse request not found"
        )).when(queryApplicationService).get(any(), eq(404L));
        doThrow(new ApplicationException(
                ErrorType.CONFLICT,
                "FILE_PARSE_REQUEST_NOT_RETRYABLE",
                "file parse request is not retry-eligible"
        )).when(operationApplicationService).retry(any(), eq(409L));

        mockMvc.perform(get("/api/v1/file-parsing/requests/404")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FILE_PARSE_REQUEST_NOT_FOUND"));

        mockMvc.perform(post("/api/v1/file-parsing/requests/409/retry")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FILE_PARSE_REQUEST_NOT_RETRYABLE"));
    }

    private void assertAuthorization(String permissionCode) {
        ArgumentCaptor<AuthorizationRequest> captor = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort, org.mockito.Mockito.atLeastOnce()).authorize(any(), captor.capture());
        AuthorizationRequest request = captor.getAllValues().getLast();
        assertThat(request.permissionCode()).isEqualTo(permissionCode);
        assertThat(request.resourceCode()).isEqualTo("file-parsing:request");
        assertThat(request.requiredScope()).isEqualTo(DataScopeType.ALL);
    }

    private FileParseCandidateItemView candidateItemView() {
        return new FileParseCandidateItemView(
                901L,
                8001L,
                null,
                601L,
                "item-901",
                "invoice.v1",
                FileParseCandidateItemState.READY,
                "digest-item-1",
                96,
                1,
                0,
                Map.of("qualityBand", "HIGH"),
                4L,
                Instant.parse("2026-08-23T10:01:00Z"),
                Instant.parse("2026-08-23T10:02:00Z")
        );
    }

    private FileParseSensitiveCandidateItemView candidateItemDetailView() throws Exception {
        JsonNode candidate = objectMapper.readTree("""
                {"invoiceNo":"INV-1","amount":"128.00"}
                """);
        return new FileParseSensitiveCandidateItemView(
                901L,
                8001L,
                null,
                601L,
                "item-901",
                "invoice.v1",
                FileParseCandidateItemState.READY,
                "digest-item-1",
                96,
                1,
                0,
                Map.of("qualityBand", "HIGH"),
                4L,
                candidate,
                Instant.parse("2026-08-23T10:01:00Z"),
                Instant.parse("2026-08-23T10:02:00Z")
        );
    }

    private static FileParseRequestView requestView() {
        return view(FileParseRequestStatus.CANDIDATE_READY, true, false);
    }

    private static FileParseRequestView secondaryAppRequestView() {
        return new FileParseRequestView(
                8001L,
                "app-b.bank-statement.v1",
                "SECONDARY_APP_ACCOUNTING_BOOK",
                "book-1",
                "primary-input",
                FileParseRequestStatus.PROCESSING,
                2,
                2,
                1,
                0,
                0,
                0,
                null,
                null,
                Map.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                null,
                false,
                true,
                9001L,
                Instant.parse("2026-09-04T10:00:00Z"),
                null,
                null,
                4L
        );
    }

    private static FileParseRequestView view(
            FileParseRequestStatus status,
            boolean retryEligible,
            boolean cancelEligible
    ) {
        return new FileParseRequestView(
                8001L,
                "invoice",
                "ORDER",
                "INV-1",
                "file-1",
                status,
                1,
                1,
                1,
                1,
                1,
                0,
                95,
                1,
                Map.of("invoiceNo", "INV-1", "candidate", "leak", "candidateDigest", "leak-digest"),
                List.of(artifactView()),
                List.of(groupView()),
                List.of(issueView()),
                List.of(stageTimelineView()),
                8401L,
                retryEligible,
                cancelEligible,
                false,
                9001L,
                Instant.parse("2026-08-23T10:00:00Z"),
                Instant.parse("2026-08-23T10:01:00Z"),
                status.isTerminal() ? Instant.parse("2026-08-23T10:02:00Z") : null,
                3L,
                FileParseStageCode.EXTRACT,
                timingAnalysis()
        );
    }

    private static FileParseArtifactView artifactView() {
        return new FileParseArtifactView(
                601L,
                401L,
                501L,
                "PREPROCESS_PAGE",
                "file-page-1",
                "image/png",
                2048L,
                "sha256-page-1",
                1,
                "page 1",
                1200,
                1600,
                true,
                false,
                Map.of("page", 1),
                Instant.parse("2026-08-23T10:00:10Z")
        );
    }

    private static FileParseGroupView groupView() {
        return new FileParseGroupView(
                701L,
                "group-1",
                "INVOICE",
                1,
                "CONFIRMED",
                new BigDecimal("0.92"),
                Map.of("pageCount", 1),
                Instant.parse("2026-08-23T10:00:20Z"),
                Instant.parse("2026-08-23T10:00:30Z")
        );
    }

    private static FileParseIssueView issueView() {
        return new FileParseIssueView(
                801L,
                501L,
                701L,
                null,
                601L,
                "LOW_CONFIDENCE",
                "WARNING",
                true,
                true,
                "quality score below threshold",
                Instant.parse("2026-08-23T10:00:40Z")
        );
    }

    private static FileParseStageTimelineView stageTimelineView() {
        return new FileParseStageTimelineView(
                501L,
                "EXTRACT",
                3,
                "ocr.default",
                "v1",
                1,
                1,
                "SANDBOX",
                "stage.extract",
                "FAILED",
                "LOW_CONFIDENCE",
                true,
                Instant.parse("2026-08-23T10:10:00Z"),
                Instant.parse("2026-08-23T10:00:00Z"),
                Instant.parse("2026-08-23T10:00:05Z"),
                Instant.parse("2026-08-23T10:00:50Z"),
                Map.of("durationMillis", 45),
                50_000L
        );
    }

    private static FileParseTimingAnalysisView timingAnalysis() {
        return new FileParseTimingAnalysisView(
                Instant.parse("2026-08-23T10:02:00Z"),
                60_000L,
                120_000L,
                50_000L,
                10_000L,
                "EXTRACT",
                50_000L,
                List.of(new FileParseStageTimingView("EXTRACT", 1, 50_000L, "FAILED"))
        );
    }

    private static FileParseReviewSnapshot candidateItemReview(FileParseReviewDecision decision) {
        return new FileParseReviewSnapshot(
                8302L,
                1L,
                1L,
                8001L,
                901L,
                8201L,
                decision,
                1001L,
                null,
                decision == FileParseReviewDecision.ACCEPTED ? "digest-reviewed" : null,
                List.of("/invoiceNo"),
                decision == FileParseReviewDecision.REJECTED ? "WRONG_FILE" : null,
                null,
                decision == FileParseReviewDecision.ACCEPTED ? "INVOICE" : null,
                decision == FileParseReviewDecision.ACCEPTED ? "INV-1" : null,
                decision == FileParseReviewDecision.ACCEPTED ? "INV-1" : null,
                Instant.parse("2026-08-23T10:03:00Z"),
                null
        );
    }

    private static FileParseCheckpointView checkpointView(FileParseCheckpointState state) {
        return new FileParseCheckpointView(
                8401L,
                8001L,
                9001L,
                FileParseStageCode.EXTRACT,
                3,
                1,
                FileParseCheckpointType.GROUP_CONFIRMATION,
                state,
                Map.of("groupCount", 2),
                state == FileParseCheckpointState.OPEN ? 3L : 4L,
                Instant.parse("2026-08-23T10:30:00Z"),
                Instant.parse("2026-08-23T10:00:00Z"),
                state == FileParseCheckpointState.OPEN ? null : "SYS_USER",
                state == FileParseCheckpointState.OPEN ? null : 1001L,
                null,
                state == FileParseCheckpointState.OPEN ? null : Instant.parse("2026-08-23T10:05:00Z")
        );
    }
}
