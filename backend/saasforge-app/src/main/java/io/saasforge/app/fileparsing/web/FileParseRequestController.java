package io.saasforge.app.fileparsing.web;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.fileparsing.application.checkpoint.FileParseCheckpointApplicationService;
import io.saasforge.fileparsing.application.checkpoint.FileParseCheckpointView;
import io.saasforge.fileparsing.application.operation.FileParseOperationApplicationService;
import io.saasforge.fileparsing.application.operation.FileParseDetailStatusRevealResult;
import io.saasforge.fileparsing.application.operation.FileParseOperationResult;
import io.saasforge.fileparsing.application.operation.FileParseStageOperationResult;
import io.saasforge.fileparsing.application.query.FileParseArtifactPreviewUrlView;
import io.saasforge.fileparsing.application.query.FileParseQueryApplicationService;
import io.saasforge.fileparsing.application.query.FileParseRequestPage;
import io.saasforge.fileparsing.application.query.FileParseRequestStatusQuery;
import io.saasforge.fileparsing.application.query.FileParseRequestStatusView;
import io.saasforge.fileparsing.application.query.FileParseRequestPageQuery;
import io.saasforge.fileparsing.application.review.FileParseReviewApplicationService;
import io.saasforge.fileparsing.application.review.DeleteFileParseCandidateItemsResult;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.review.FileParseReviewDecision;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseReviewSnapshot;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

@RestController
@RequestMapping("/api/v1/file-parsing/requests")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class FileParseRequestController {

    private static final String RESOURCE_CODE = "file-parsing:request";

    private final ObjectProvider<FileParseQueryApplicationService> queryApplicationService;
    private final ObjectProvider<FileParseReviewApplicationService> reviewApplicationService;
    private final ObjectProvider<FileParseOperationApplicationService> operationApplicationService;
    private final ObjectProvider<FileParseCheckpointApplicationService> checkpointApplicationService;

    public FileParseRequestController(
            ObjectProvider<FileParseQueryApplicationService> queryApplicationService,
            ObjectProvider<FileParseReviewApplicationService> reviewApplicationService,
            ObjectProvider<FileParseOperationApplicationService> operationApplicationService,
            ObjectProvider<FileParseCheckpointApplicationService> checkpointApplicationService
    ) {
        this.queryApplicationService = Objects.requireNonNull(
                queryApplicationService,
                "queryApplicationService must not be null"
        );
        this.reviewApplicationService = Objects.requireNonNull(
                reviewApplicationService,
                "reviewApplicationService must not be null"
        );
        this.operationApplicationService = Objects.requireNonNull(
                operationApplicationService,
                "operationApplicationService must not be null"
        );
        this.checkpointApplicationService = Objects.requireNonNull(
                checkpointApplicationService,
                "checkpointApplicationService must not be null"
        );
    }

    @GetMapping
    @RequirePermission(
            permissionCode = "file-parsing:request:read",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<PageResult<FileParseRequestResponse>> page(
            @RequestParam String profileCode,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String bizId,
            @RequestParam(required = false) List<FileParseRequestStatus> statuses,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        FileParseRequestPage page = queryApplicationService.getObject().page(new FileParseRequestPageQuery(
                context,
                profileCode,
                keyword,
                bizId,
                statuses,
                pageRequest.pageNo(),
                pageRequest.pageSize()
        ));
        return WebResponse.success(PageResult.of(
                page.items().stream().map(FileParseRequestResponse::from).toList(),
                page.total(),
                pageRequest
        ));
    }

    @GetMapping("/statuses")
    @RequirePermission(permissionCode = "file-parsing:request:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<List<FileParseRequestStatusView>> statuses(
            @RequestParam String profileCode,
            @RequestParam(required = false) String bizId,
            @RequestParam List<Long> requestIds
    ) {
        return WebResponse.success(queryApplicationService.getObject().statuses(new FileParseRequestStatusQuery(
                SecurityContextHolder.requireContext(), profileCode, bizId, requestIds)));
    }

    @GetMapping("/{requestId}")
    @RequirePermission(
            permissionCode = "file-parsing:request:read",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<FileParseRequestResponse> get(@PathVariable Long requestId) {
        return WebResponse.success(FileParseRequestResponse.from(
                queryApplicationService.getObject().get(SecurityContextHolder.requireContext(), requestId)
        ));
    }

    @PostMapping("/{requestId}/artifacts/{artifactId}/preview-url")
    @RequirePermission(
            permissionCode = "file-parsing:request:read",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public ResponseEntity<WebResponse<FileParseArtifactPreviewUrlResponse>> createArtifactPreviewUrl(
            @PathVariable Long requestId,
            @PathVariable Long artifactId
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(WebResponse.success(FileParseArtifactPreviewUrlResponse.from(
                        queryApplicationService.getObject().createArtifactPreviewUrl(
                                SecurityContextHolder.requireContext(),
                                requestId,
                                artifactId
                        )
                )));
    }

    @GetMapping("/{requestId}/artifacts/{artifactId}/content")
    @RequirePermission(permissionCode = "file-parsing:request:read-sensitive", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public ResponseEntity<byte[]> artifactContent(@PathVariable Long requestId, @PathVariable Long artifactId) {
        var content = queryApplicationService.getObject().readArtifactContent(
                SecurityContextHolder.requireContext(), requestId, artifactId);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(content.safeFilename(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(content.contentType()))
                .body(content.bytes());
    }

    @GetMapping("/{requestId}/candidate-items")
    @RequirePermission(
            permissionCode = "file-parsing:request:read",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<List<FileParseCandidateItemResponse>> listCandidateItems(
            @PathVariable Long requestId
    ) {
        return WebResponse.success(queryApplicationService.getObject()
                .listCandidateItems(SecurityContextHolder.requireContext(), requestId)
                .stream()
                .map(FileParseCandidateItemResponse::from)
                .toList());
    }

    @GetMapping("/{requestId}/candidate-items/{candidateItemId}")
    @RequirePermission(
            permissionCode = "file-parsing:request:read-sensitive",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public ResponseEntity<WebResponse<FileParseCandidateItemDetailResponse>> getCandidateItem(
            @PathVariable Long requestId,
            @PathVariable Long candidateItemId
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(WebResponse.success(FileParseCandidateItemDetailResponse.from(
                        queryApplicationService.getObject().getCandidateItem(
                                SecurityContextHolder.requireContext(),
                                requestId,
                                candidateItemId
                        )
                )));
    }

    @PostMapping("/{requestId}/candidate-items/{candidateItemId}/reviews/accept")
    @RequirePermission(
            permissionCode = "file-parsing:request:review",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<FileParseReviewDecisionResponse> acceptCandidateItem(
            @PathVariable Long requestId,
            @PathVariable Long candidateItemId,
            @RequestBody AcceptFileParseCandidateItemReviewRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        FileParseReviewSnapshot review = reviewApplicationService.getObject().acceptItem(request.toCommand(
                context,
                requestId,
                candidateItemId
        ));
        return WebResponse.success(FileParseReviewDecisionResponse.from(review));
    }

    @PostMapping("/{requestId}/candidate-items/{candidateItemId}/reviews/reject")
    @RequirePermission(
            permissionCode = "file-parsing:request:review",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<FileParseReviewDecisionResponse> rejectCandidateItem(
            @PathVariable Long requestId,
            @PathVariable Long candidateItemId,
            @RequestBody RejectFileParseCandidateItemReviewRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        FileParseReviewSnapshot review = reviewApplicationService.getObject().rejectItem(request.toCommand(
                context,
                requestId,
                candidateItemId
        ));
        return WebResponse.success(FileParseReviewDecisionResponse.from(review));
    }

    @DeleteMapping("/{requestId}/candidate-items/{candidateItemId}")
    @RequirePermission(
            permissionCode = "file-parsing:request:delete-candidate-item",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DeleteFileParseCandidateItemsResult> deleteCandidateItem(
            @PathVariable Long requestId,
            @PathVariable Long candidateItemId,
            @RequestBody DeleteFileParseCandidateItemRequest request
    ) {
        return WebResponse.success(reviewApplicationService.getObject().deleteItem(
                request.toCommand(requestId, candidateItemId),
                SecurityContextHolder.requireContext()
        ));
    }

    @PostMapping("/{requestId}/candidate-items/bulk-delete")
    @RequirePermission(
            permissionCode = "file-parsing:request:delete-candidate-item",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DeleteFileParseCandidateItemsResult> bulkDeleteCandidateItems(
            @PathVariable Long requestId,
            @RequestBody BulkDeleteFileParseCandidateItemsRequest request
    ) {
        return WebResponse.success(reviewApplicationService.getObject().deleteItems(
                SecurityContextHolder.requireContext(),
                requestId,
                request.toCommands(requestId)
        ));
    }

    @PostMapping("/{requestId}/retry")
    @RequirePermission(
            permissionCode = "file-parsing:request:retry",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<FileParseOperationResult> retry(@PathVariable Long requestId) {
        return WebResponse.success(operationApplicationService.getObject().retry(
                SecurityContextHolder.requireContext(),
                requestId
        ));
    }

    @PostMapping("/{requestId}/detail-status/reveal")
    @RequirePermission(
            permissionCode = "file-parsing:request:read",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<FileParseDetailStatusRevealResult> revealDetailStatus(@PathVariable Long requestId) {
        return WebResponse.success(operationApplicationService.getObject().revealDetailStatus(
                SecurityContextHolder.requireContext(),
                requestId
        ));
    }

    @PostMapping("/{requestId}/stages/{stageCode}/retry")
    @RequirePermission(
            permissionCode = "file-parsing:request:retry",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<FileParseStageOperationResult> retryStage(
            @PathVariable Long requestId,
            @PathVariable FileParseStageCode stageCode
    ) {
        return WebResponse.success(operationApplicationService.getObject().retryStage(
                SecurityContextHolder.requireContext(),
                requestId,
                stageCode
        ));
    }

    @PostMapping("/{requestId}/cancel")
    @RequirePermission(
            permissionCode = "file-parsing:request:cancel",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<FileParseOperationResult> cancel(@PathVariable Long requestId) {
        return WebResponse.success(operationApplicationService.getObject().cancel(
                SecurityContextHolder.requireContext(),
                requestId
        ));
    }

    @GetMapping("/{requestId}/checkpoint")
    @RequirePermission(
            permissionCode = "file-parsing:request:read",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<FileParseCheckpointView> getCheckpoint(@PathVariable Long requestId) {
        return WebResponse.success(checkpointApplicationService.getObject()
                .getOpen(SecurityContextHolder.requireContext(), requestId)
                .orElse(null));
    }

    @PostMapping("/{requestId}/checkpoint/confirm")
    @RequirePermission(
            permissionCode = "file-parsing:request:review",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<FileParseCheckpointView> confirmCheckpoint(
            @PathVariable Long requestId,
            @RequestBody ConfirmFileParseCheckpointRequest request
    ) {
        return WebResponse.success(checkpointApplicationService.getObject().confirm(request.toCommand(
                SecurityContextHolder.requireContext(),
                requestId
        )));
    }

    @PostMapping("/{requestId}/preparse/continue")
    @RequirePermission(
            permissionCode = "file-parsing:request:retry",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<FileParseCheckpointView> continueAfterPreparse(
            @PathVariable Long requestId,
            @RequestBody ConfirmFileParseCheckpointRequest request
    ) {
        return WebResponse.success(checkpointApplicationService.getObject().continueAfterPreprocess(request.toCommand(
                SecurityContextHolder.requireContext(),
                requestId
        )));
    }

    @PostMapping("/{requestId}/checkpoint/confirm-route")
    @RequirePermission(
            permissionCode = "file-parsing:request:review",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<FileParseCheckpointView> confirmRoute(
            @PathVariable Long requestId,
            @RequestBody ConfirmFileParseRouteRequest request
    ) {
        return WebResponse.success(checkpointApplicationService.getObject().confirmRoute(request.toCommand(
                SecurityContextHolder.requireContext(), requestId)));
    }

    @PostMapping("/{requestId}/checkpoint/reject")
    @RequirePermission(
            permissionCode = "file-parsing:request:review",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<FileParseCheckpointView> rejectCheckpoint(
            @PathVariable Long requestId,
            @RequestBody RejectFileParseCheckpointRequest request
    ) {
        return WebResponse.success(checkpointApplicationService.getObject().reject(request.toCommand(
                SecurityContextHolder.requireContext(),
                requestId
        )));
    }

    public record FileParseReviewDecisionResponse(
            Long reviewId,
            Long requestId,
            Long candidateItemId,
            FileParseReviewDecision decision,
            Long reviewerId,
            String businessResultType,
            String businessResultId,
            String businessResultCode,
            Instant reviewedAt
    ) {

        static FileParseReviewDecisionResponse from(FileParseReviewSnapshot review) {
            Objects.requireNonNull(review, "review must not be null");
            return new FileParseReviewDecisionResponse(
                    review.reviewId(),
                    review.requestId(),
                    review.candidateItemId(),
                    review.decision(),
                    review.reviewerId(),
                    review.businessResultType(),
                    review.businessResultId(),
                    review.businessResultCode(),
                    review.reviewedAt()
            );
        }
    }

    public record FileParseArtifactPreviewUrlResponse(
            Long requestId,
            Long artifactId,
            String fileCode,
            String url,
            String filename,
            String contentType,
            Instant expiresAt
    ) {

        static FileParseArtifactPreviewUrlResponse from(FileParseArtifactPreviewUrlView view) {
            Objects.requireNonNull(view, "view must not be null");
            return new FileParseArtifactPreviewUrlResponse(
                    view.requestId(),
                    view.artifactId(),
                    view.fileCode(),
                    view.url().toString(),
                    view.filename(),
                    view.contentType(),
                    view.expiresAt()
            );
        }
    }
}
