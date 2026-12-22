package io.saasforge.fileparsing.application.review;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.core.business.BusinessAdoptionResult;
import io.saasforge.fileparsing.core.business.BusinessValidationResult;
import io.saasforge.fileparsing.core.business.FileParseBusinessAction;
import io.saasforge.fileparsing.core.business.FileParseBusinessContext;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.business.FileParseCandidateIdentity;
import io.saasforge.fileparsing.core.business.FileParseCandidateIdentities;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionFact;
import io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspaceLoader;
import io.saasforge.fileparsing.port.FileParseDocumentProfilePort;
import io.saasforge.fileparsing.port.FileParseCompletionPublisher;
import io.saasforge.fileparsing.core.business.FileParseCandidateSourceReference;
import io.saasforge.fileparsing.core.business.FileParseCandidateView;
import io.saasforge.fileparsing.core.business.FileParseReviewedCandidate;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.review.FileParseReviewDecision;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;
import io.saasforge.fileparsing.port.FileParseCandidateDigest;
import io.saasforge.fileparsing.port.FileParseCandidateDigestContext;
import io.saasforge.fileparsing.port.FileParseCandidateItemRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseReviewRepository;
import io.saasforge.fileparsing.port.FileParseReviewSnapshot;
import io.saasforge.fileparsing.port.FileParseResultRepository;
import io.saasforge.fileparsing.port.FileParseResultSnapshot;
import io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec;
import io.saasforge.security.SecurityContext;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Draft202012;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

public class FileParseReviewApplicationService {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final FileParseRequestRepository requestRepository;
    private final FileParseReviewRepository reviewRepository;
    private final FileParseCandidateItemRepository candidateItemRepository;
    private final FileParseProfileRepository profileRepository;
    private final FileParseBusinessHandlerRegistry handlerRegistry;
    private final FileParsePayloadJsonCodec payloadJson;
    private final FileParseCandidateDigest candidateDigest;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final ObjectMapper objectMapper;
    private final FileParseDocumentProfilePort documentProfiles;
    private final FileParseStageWorkspaceLoader workspaceLoader;
    private final FileParseCompletionPublisher completionPublisher;
    private final FileParseResultRepository resultRepository;
    private final io.saasforge.fileparsing.application.quality.FileParseQualityProofVerifier qualityProof;
    private final SchemaRegistry schemaRegistry = SchemaRegistry.withDialect(Draft202012.getInstance());

    public FileParseReviewApplicationService(
            FileParseRequestRepository requestRepository,
            FileParseReviewRepository reviewRepository,
            FileParseCandidateItemRepository candidateItemRepository,
            FileParseProfileRepository profileRepository,
            FileParseBusinessHandlerRegistry handlerRegistry,
            FileParsePayloadJsonCodec payloadJson,
            FileParseCandidateDigest candidateDigest,
            Supplier<Long> idSupplier,
            Clock clock,
            ObjectMapper objectMapper
    ) {
        this(requestRepository, reviewRepository, candidateItemRepository, profileRepository, handlerRegistry,
                payloadJson, candidateDigest, idSupplier, clock, objectMapper, null, null, null, null, null, true);
    }

    public FileParseReviewApplicationService(FileParseRequestRepository requestRepository,
            FileParseReviewRepository reviewRepository, FileParseCandidateItemRepository candidateItemRepository,
            FileParseProfileRepository profileRepository, FileParseBusinessHandlerRegistry handlerRegistry,
            FileParsePayloadJsonCodec payloadJson, FileParseCandidateDigest candidateDigest,
            Supplier<Long> idSupplier, Clock clock, ObjectMapper objectMapper,
            FileParseDocumentProfilePort documentProfiles, FileParseStageWorkspaceLoader workspaceLoader,
            FileParseCompletionPublisher completionPublisher, FileParseResultRepository resultRepository) {
        this(requestRepository, reviewRepository, candidateItemRepository, profileRepository, handlerRegistry,
                payloadJson, candidateDigest, idSupplier, clock, objectMapper, documentProfiles, workspaceLoader,
                completionPublisher, resultRepository, null, false);
    }

    public FileParseReviewApplicationService(FileParseRequestRepository requestRepository,
            FileParseReviewRepository reviewRepository, FileParseCandidateItemRepository candidateItemRepository,
            FileParseProfileRepository profileRepository, FileParseBusinessHandlerRegistry handlerRegistry,
            FileParsePayloadJsonCodec payloadJson, FileParseCandidateDigest candidateDigest,
            Supplier<Long> idSupplier, Clock clock, ObjectMapper objectMapper,
            FileParseDocumentProfilePort documentProfiles, FileParseStageWorkspaceLoader workspaceLoader,
            FileParseCompletionPublisher completionPublisher, FileParseResultRepository resultRepository,
            io.saasforge.fileparsing.application.quality.FileParseQualityProofVerifier qualityProof) {
        this(requestRepository, reviewRepository, candidateItemRepository, profileRepository, handlerRegistry,
                payloadJson, candidateDigest, idSupplier, clock, objectMapper, documentProfiles, workspaceLoader,
                completionPublisher, resultRepository, qualityProof, false);
    }

    private FileParseReviewApplicationService(FileParseRequestRepository requestRepository,
            FileParseReviewRepository reviewRepository, FileParseCandidateItemRepository candidateItemRepository,
            FileParseProfileRepository profileRepository, FileParseBusinessHandlerRegistry handlerRegistry,
            FileParsePayloadJsonCodec payloadJson, FileParseCandidateDigest candidateDigest,
            Supplier<Long> idSupplier, Clock clock, ObjectMapper objectMapper,
            FileParseDocumentProfilePort documentProfiles, FileParseStageWorkspaceLoader workspaceLoader,
            FileParseCompletionPublisher completionPublisher, FileParseResultRepository resultRepository,
            io.saasforge.fileparsing.application.quality.FileParseQualityProofVerifier qualityProof, boolean requestOnly) {
        if (!requestOnly) {
            Objects.requireNonNull(documentProfiles, "documentProfiles must not be null");
            Objects.requireNonNull(workspaceLoader, "workspaceLoader must not be null");
            Objects.requireNonNull(completionPublisher, "completionPublisher must not be null");
            Objects.requireNonNull(resultRepository, "resultRepository must not be null");
        }
        this.qualityProof = qualityProof;
        this.documentProfiles = documentProfiles;
        this.workspaceLoader = workspaceLoader;
        this.completionPublisher = completionPublisher;
        this.resultRepository = resultRepository;
        this.requestRepository = Objects.requireNonNull(requestRepository, "requestRepository must not be null");
        this.reviewRepository = Objects.requireNonNull(reviewRepository, "reviewRepository must not be null");
        this.candidateItemRepository = Objects.requireNonNull(
                candidateItemRepository,
                "candidateItemRepository must not be null"
        );
        this.profileRepository = Objects.requireNonNull(profileRepository, "profileRepository must not be null");
        this.handlerRegistry = Objects.requireNonNull(handlerRegistry, "handlerRegistry must not be null");
        this.payloadJson = Objects.requireNonNull(payloadJson, "payloadJson must not be null");
        this.candidateDigest = Objects.requireNonNull(candidateDigest, "candidateDigest must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Transactional
    public FileParseReviewSnapshot acceptItem(AcceptFileParseCandidateItemCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        SecurityContext context = requireContext(command.context());
        ItemReviewTarget target = loadItemTarget(
                context,
                command.requestId(),
                command.candidateItemId()
        );
        FileParseReviewSnapshot replay = acceptedReplay(target, command);
        if (replay != null) {
            return replay;
        }
        requireReviewable(
                target,
                command.candidateItemVersionNo(),
                command.candidateDigest()
        );
        FileParseResultSnapshot aggregateResult = completionPublisher == null
                ? null : requireAggregateResult(target.request());
        FileParseProfileVersion profileVersion = target.profileVersion();
        if (profileVersion == null) {
            profileVersion = profileRepository.findVersionById(context.appId(), target.item().profileVersionId())
                    .orElseThrow(() -> new IllegalStateException("file parse profile version is unavailable"));
            validateProfileVersion(target.request(), profileVersion);
        }
        var proofScope = new FileParseExecutionScope(target.request().tenantId(), target.request().sourceAppId(), target.request().requestId());
        if (qualityProof != null) qualityProof.verifyForAdoption(proofScope, target.request(), target.item().groupId(), profileVersion);
        else {
            var rootProfile = target.request().profileVersionId().equals(profileVersion.profileVersionId()) ? profileVersion
                    : profileRepository.findVersionById(target.request().sourceAppId(), target.request().profileVersionId()).orElse(null);
            if (io.saasforge.fileparsing.core.quality.PostQualityConfiguration.required(profileVersion)
                    || io.saasforge.fileparsing.application.quality.FileParseStrategyProofVerifier.required(profileVersion, objectMapper)
                    || rootProfile != null && io.saasforge.fileparsing.core.quality.PostQualityConfiguration.required(rootProfile)) {
                throw new IllegalStateException("file parse quality proof verifier is required before adoption");
            }
        }
        if (qualityScore(target.item()) < profileVersion.qualityPolicy().minQualityScore()) {
            throw new IllegalStateException("file parse candidate quality score is below profile minimum quality score");
        }
        if (target.item().blockingIssueCount() > 0) {
            throw new IllegalStateException("file parse candidate has blocking validation issues");
        }
        JsonNode originalCandidate = target.item().candidatePayload();
        JsonNode reviewedCandidate = command.reviewedCandidate().deepCopy();
        validateAgainstProfileOutputSchema(profileVersion, reviewedCandidate);
        List<String> changedPaths = changedPaths(originalCandidate, reviewedCandidate);
        Map<String, Object> reviewedMap = objectMapper.convertValue(reviewedCandidate, MAP_TYPE);
        FileParseCandidateIdentity identity = candidateIdentity(target.request(), target.item());
        BusinessValidationResult validation = target.handler().validate(
                businessContext(context),
                businessReference(target.request()),
                new FileParseCandidateView(identity, reviewedMap, List.of(), qualityScore(target.item()))
        );
        if (!validation.validationPassed()) {
            throw new IllegalStateException("reviewed file parse candidate failed business validation");
        }
        BusinessAdoptionResult adoption = target.handler().adopt(
                businessContext(context),
                businessReference(target.request()),
                new FileParseReviewedCandidate(identity, reviewedMap, changedPaths)
        );
        String reviewedDigest = candidateDigest.digest(
                candidateDigestContext(target.request(), target.item()),
                reviewedCandidate
        );
        Instant now = clock.instant();
        FileParseReviewSnapshot review = new FileParseReviewSnapshot(
                idSupplier.get(),
                target.request().tenantId(),
                target.request().sourceAppId(),
                target.request().requestId(),
                target.item().candidateItemId(),
                target.item().profileVersionId(),
                FileParseReviewDecision.ACCEPTED,
                context.actor().actorId(),
                payloadJson.encode(reviewedCandidate),
                reviewedDigest,
                changedPaths,
                null,
                null,
                adoption.resultType(),
                adoption.resultId(),
                adoption.resultCode(),
                now,
                null
        );
        reviewRepository.save(review);
        boolean updated = candidateItemRepository.compareAndSetReviewState(
                target.request().tenantId(),
                target.request().sourceAppId(),
                target.request().requestId(),
                target.item().candidateItemId(),
                target.item().versionNo(),
                target.item().candidateDigest(),
                FileParseCandidateItemState.ACCEPTED,
                context.actor().actorType().name(),
                context.actor().actorId(),
                null,
                now,
                reviewedItemSummary(target.item(), FileParseReviewDecision.ACCEPTED, context, now, reviewedDigest, adoption)
        );
        if (!updated) {
            throw new IllegalStateException("file parse candidate item changed before review completion");
        }
        aggregateRequestAfterItemReview(target.request());
        if (completionPublisher != null) {
            completionPublisher.publish(new FileParseCompletionFact(
                    new FileParseExecutionScope(target.request().tenantId(), target.request().sourceAppId(),
                            target.request().requestId()), FileParseCompletionFact.Kind.ADOPTED,
                    aggregateResult.resultId(), target.item().candidateItemId(), review.reviewId(), reviewedDigest,
                    FileParseCandidateItemState.ACCEPTED.name(), now, "review:" + review.reviewId(), context.traceId()));
        }
        return review;
    }

    private FileParseResultSnapshot requireAggregateResult(FileParseRequestSnapshot request) {
        FileParseResultSnapshot result = resultRepository.findByRequestId(
                        request.tenantId(), request.sourceAppId(), request.requestId())
                .orElseThrow(() -> new IllegalStateException("file parse aggregate result is unavailable"));
        if (result.resultId() < 1 || !request.tenantId().equals(result.tenantId())
                || !request.sourceAppId().equals(result.sourceAppId())
                || !request.requestId().equals(result.requestId())
                || !request.profileVersionId().equals(result.profileVersionId())) {
            throw new IllegalStateException("file parse aggregate result does not match request root binding");
        }
        return result;
    }

    @Transactional
    public FileParseReviewSnapshot rejectItem(RejectFileParseCandidateItemCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        SecurityContext context = requireContext(command.context());
        ItemReviewTarget target = loadItemTarget(
                context,
                command.requestId(),
                command.candidateItemId()
        );
        FileParseReviewSnapshot replay = rejectedReplay(target, command);
        if (replay != null) {
            return replay;
        }
        requireReviewable(
                target,
                command.candidateItemVersionNo(),
                command.candidateDigest()
        );
        Instant now = clock.instant();
        FileParseReviewSnapshot review = new FileParseReviewSnapshot(
                idSupplier.get(),
                target.request().tenantId(),
                target.request().sourceAppId(),
                target.request().requestId(),
                target.item().candidateItemId(),
                target.item().profileVersionId(),
                FileParseReviewDecision.REJECTED,
                context.actor().actorId(),
                null,
                null,
                List.of(),
                command.reasonCode(),
                command.reason(),
                null,
                null,
                null,
                now,
                null
        );
        reviewRepository.save(review);
        boolean updated = candidateItemRepository.compareAndSetReviewState(
                target.request().tenantId(),
                target.request().sourceAppId(),
                target.request().requestId(),
                target.item().candidateItemId(),
                target.item().versionNo(),
                target.item().candidateDigest(),
                FileParseCandidateItemState.REJECTED,
                context.actor().actorType().name(),
                context.actor().actorId(),
                null,
                now,
                rejectedItemSummary(target.item(), context, now, command.reasonCode())
        );
        if (!updated) {
            throw new IllegalStateException("file parse candidate item changed before review completion");
        }
        aggregateRequestAfterItemReview(target.request());
        return review;
    }

    @Transactional
    public DeleteFileParseCandidateItemsResult deleteItem(
            DeleteFileParseCandidateItemCommand command,
            SecurityContext context
    ) {
        Objects.requireNonNull(command, "command must not be null");
        return deleteItems(requireContext(context), command.requestId(), List.of(command));
    }

    @Transactional
    public DeleteFileParseCandidateItemsResult deleteItems(
            SecurityContext context,
            Long requestId,
            List<DeleteFileParseCandidateItemCommand> commands
    ) {
        SecurityContext trustedContext = requireContext(context);
        FileParseRequestSnapshot request = requestRepository.findSnapshotByIdForUpdate(
                        trustedContext.tenantId(), trustedContext.appId(), requestId
                )
                .orElseThrow(() -> new IllegalArgumentException("file parse request not found"));
        FileParseBusinessHandler handler = handlerRegistry.require(request.businessHandlerCode());
        handler.requireAccess(businessContext(trustedContext), businessReference(request), FileParseBusinessAction.REVIEW);
        List<Long> deleted = new ArrayList<>();
        List<Long> skipped = new ArrayList<>();
        List<DeleteFileParseCandidateItemsResult.BlockedItem> blocked = new ArrayList<>();
        for (DeleteFileParseCandidateItemCommand command : Objects.requireNonNull(commands, "commands must not be null")) {
            if (!request.requestId().equals(command.requestId())) {
                throw new IllegalArgumentException("delete item command requestId does not match batch requestId");
            }
            FileParseCandidateItem item = candidateItemRepository.findByIdForUpdate(
                    trustedContext.tenantId(), trustedContext.appId(), request.requestId(), command.candidateItemId()
            ).orElse(null);
            if (item != null) {
                FileParseProfileVersion profile = resolveItemProfile(trustedContext, request, item);
                if (profile != null && !profile.businessHandlerCode().equals(request.businessHandlerCode())) {
                    handlerRegistry.require(profile.businessHandlerCode()).requireAccess(
                            businessContext(trustedContext), businessReference(request), FileParseBusinessAction.REVIEW);
                }
            }
            if (item == null) {
                blocked.add(new DeleteFileParseCandidateItemsResult.BlockedItem(
                        command.candidateItemId(), DeleteFileParseCandidateItemsResult.BlockedReason.NOT_FOUND));
            } else if (item.state() == FileParseCandidateItemState.DELETED) {
                skipped.add(item.candidateItemId());
            } else if (!isRequestOpenForItemDeletion(request.status())) {
                blocked.add(new DeleteFileParseCandidateItemsResult.BlockedItem(
                        item.candidateItemId(), DeleteFileParseCandidateItemsResult.BlockedReason.REQUEST_NOT_OPEN));
            } else if (item.state() != FileParseCandidateItemState.DRAFT
                    && item.state() != FileParseCandidateItemState.READY
                    && item.state() != FileParseCandidateItemState.FAILED) {
                blocked.add(new DeleteFileParseCandidateItemsResult.BlockedItem(
                        item.candidateItemId(), DeleteFileParseCandidateItemsResult.BlockedReason.ALREADY_REVIEWED));
            } else if (item.versionNo() != command.candidateItemVersionNo()) {
                blocked.add(new DeleteFileParseCandidateItemsResult.BlockedItem(
                        item.candidateItemId(), DeleteFileParseCandidateItemsResult.BlockedReason.VERSION_CHANGED));
            } else if (!item.candidateDigest().equals(command.candidateDigest())) {
                blocked.add(new DeleteFileParseCandidateItemsResult.BlockedItem(
                        item.candidateItemId(), DeleteFileParseCandidateItemsResult.BlockedReason.DIGEST_CHANGED));
            } else if (candidateItemRepository.compareAndSetDeletedState(
                    request.tenantId(), request.sourceAppId(), request.requestId(), item.candidateItemId(),
                    item.versionNo(), item.candidateDigest(), trustedContext.actor().actorType().name(),
                    trustedContext.actor().actorId(), null, clock.instant(), deletedItemSummary(item, trustedContext, clock.instant())
            )) {
                deleted.add(item.candidateItemId());
            } else {
                blocked.add(new DeleteFileParseCandidateItemsResult.BlockedItem(
                        item.candidateItemId(), DeleteFileParseCandidateItemsResult.BlockedReason.UPDATE_CONFLICT));
            }
        }
        if (!deleted.isEmpty() || !skipped.isEmpty()) {
            aggregateRequestAfterItemReview(request);
        }
        return new DeleteFileParseCandidateItemsResult(deleted, skipped, blocked);
    }

    private static boolean isRequestOpenForItemDeletion(FileParseRequestStatus status) {
        return status == FileParseRequestStatus.CANDIDATE_READY
                || status == FileParseRequestStatus.PARTIALLY_READY
                || status == FileParseRequestStatus.FAILED
                || status == FileParseRequestStatus.PARTIALLY_ACCEPTED
                || status == FileParseRequestStatus.CANCELLED;
    }

    private static Map<String, Object> deletedItemSummary(
            FileParseCandidateItem item,
            SecurityContext context,
            Instant deletedAt
    ) {
        Map<String, Object> values = new LinkedHashMap<>(item.safeSummary());
        values.put("deletion", Map.of(
                "actorType", context.actor().actorType().name(),
                "actorId", String.valueOf(context.actor().actorId()),
                "deletedAt", deletedAt.toString()
        ));
        return Map.copyOf(values);
    }

    private ItemReviewTarget loadItemTarget(
            SecurityContext context,
            Long requestId,
            Long candidateItemId
    ) {
        FileParseRequestSnapshot request = requestRepository.findSnapshotByIdForUpdate(
                        context.tenantId(),
                        context.appId(),
                        requestId
                )
                .orElseThrow(() -> new IllegalArgumentException("file parse request not found"));
        FileParseBusinessHandler handler = handlerRegistry.require(request.businessHandlerCode());
        handler.requireAccess(businessContext(context), businessReference(request), FileParseBusinessAction.REVIEW);
        FileParseCandidateItem item = candidateItemRepository.findByIdForUpdate(
                        context.tenantId(),
                        context.appId(),
                        request.requestId(),
                        candidateItemId
                )
                .orElseThrow(() -> new IllegalArgumentException("file parse candidate item not found"));
        FileParseProfileVersion profileVersion = resolveItemProfile(context, request, item);
        if (profileVersion != null && !profileVersion.businessHandlerCode().equals(request.businessHandlerCode())) {
            handler = handlerRegistry.require(profileVersion.businessHandlerCode());
            handler.requireAccess(businessContext(context), businessReference(request), FileParseBusinessAction.REVIEW);
        }
        FileParseReviewSnapshot existingReview = reviewRepository.findByCandidateItemId(
                context.tenantId(),
                context.appId(),
                request.requestId(),
                item.candidateItemId()
        ).orElse(null);
        if (existingReview != null && (!request.requestId().equals(existingReview.requestId())
                || !request.tenantId().equals(existingReview.tenantId())
                || !request.sourceAppId().equals(existingReview.sourceAppId())
                || !item.profileVersionId().equals(existingReview.profileVersionId())
                || !item.candidateItemId().equals(existingReview.candidateItemId()))) {
            throw new IllegalStateException("file parse review does not match candidate binding");
        }
        return new ItemReviewTarget(request, item, handler, existingReview, profileVersion);
    }

    private FileParseProfileVersion resolveItemProfile(SecurityContext context, FileParseRequestSnapshot request,
            FileParseCandidateItem item) {
        if (!context.appId().equals(request.sourceAppId()) || !context.tenantId().equals(request.tenantId())
                || !request.requestId().equals(item.requestId()) || !request.tenantId().equals(item.tenantId())
                || !request.sourceAppId().equals(item.sourceAppId())) {
            throw new IllegalStateException("file parse candidate scope does not match request");
        }
        if (documentProfiles == null) {
            if (!request.profileVersionId().equals(item.profileVersionId())) {
                throw new IllegalStateException("file parse candidate profile does not match request-only review");
            }
            return null;
        }
        FileParseProfileVersion profile = documentProfiles.resolve(new FileParseExecutionScope(
                request.tenantId(), request.sourceAppId(), request.requestId()), item.groupId(), request.profileVersionId());
        if (profile == null || !request.sourceAppId().equals(profile.appId())
                || !item.profileVersionId().equals(profile.profileVersionId())
                || profile.status() != FileParseProfileVersion.Status.PUBLISHED) {
            throw new IllegalStateException("file parse candidate profile does not match frozen App binding");
        }
        return profile;
    }

    private static void requireReviewable(
            ItemReviewTarget target,
            long candidateItemVersionNo,
            String expectedCandidateDigest
    ) {
        if (target.request().status() != FileParseRequestStatus.CANDIDATE_READY
                && target.request().status() != FileParseRequestStatus.PARTIALLY_READY) {
            throw reviewConflict("解析任务状态已变化，请刷新任务后重新审核。");
        }
        if (target.item().state() != FileParseCandidateItemState.READY) {
            throw reviewConflict("候选项已不是待审核状态，请刷新候选列表查看最新结果。");
        }
        if (target.item().versionNo() != candidateItemVersionNo) {
            throw reviewConflict("候选项版本已变化，请刷新候选详情后重新审核。");
        }
        if (!target.item().candidateDigest().equals(expectedCandidateDigest)) {
            throw reviewConflict("候选项内容已变化，请刷新候选详情后重新审核。");
        }
        if (target.existingReview() != null) {
            throw reviewConflict("候选项已被审核，请刷新候选详情查看最新结果。");
        }
    }

    private FileParseReviewSnapshot acceptedReplay(
            ItemReviewTarget target,
            AcceptFileParseCandidateItemCommand command
    ) {
        FileParseReviewSnapshot existingReview = target.existingReview();
        if (existingReview == null) {
            return null;
        }
        String reviewedDigest = candidateDigest.digest(
                candidateDigestContext(target.request(), target.item()),
                command.reviewedCandidate()
        );
        if (existingReview.decision() == FileParseReviewDecision.ACCEPTED
                && target.item().state() == FileParseCandidateItemState.ACCEPTED
                && target.item().versionNo() == command.candidateItemVersionNo() + 1
                && target.item().candidateDigest().equals(command.candidateDigest())
                && reviewedDigest.equals(existingReview.reviewedCandidateDigest())) {
            return existingReview;
        }
        throw reviewConflict("候选项已被审核，本次提交与已有审核不一致。请刷新候选详情查看最新结果。");
    }

    private FileParseReviewSnapshot rejectedReplay(
            ItemReviewTarget target,
            RejectFileParseCandidateItemCommand command
    ) {
        FileParseReviewSnapshot existingReview = target.existingReview();
        if (existingReview == null) {
            return null;
        }
        boolean sameTransition = existingReview.decision() == FileParseReviewDecision.REJECTED
                && target.item().state() == FileParseCandidateItemState.REJECTED
                && target.item().versionNo() == command.candidateItemVersionNo() + 1
                && target.item().candidateDigest().equals(command.candidateDigest())
                && Objects.equals(existingReview.reasonCode(), command.reasonCode());
        if (sameTransition && sameRejectedReason(existingReview, command.reason())) {
            return existingReview;
        }
        throw reviewConflict("候选项已被审核，本次提交与已有审核不一致。请刷新候选详情查看最新结果。");
    }

    private static ApplicationException reviewConflict(String message) {
        return new ApplicationException(ErrorType.CONFLICT, "FILE_PARSE_CANDIDATE_REVIEW_CONFLICT", message);
    }

    private boolean sameRejectedReason(
            FileParseReviewSnapshot review,
            String expectedReason
    ) {
        if (review.reason() == null) {
            return false;
        }
        return Objects.equals(review.reason(), expectedReason);
    }

    private void aggregateRequestAfterItemReview(FileParseRequestSnapshot request) {
        if (request.status().isTerminal()) {
            return;
        }
        FileParseCandidateItemRepository.StateCounts counts = candidateItemRepository.countStatesByRequestId(
                request.tenantId(),
                request.sourceAppId(),
                request.requestId()
        );
        if (counts.totalCount() == 0 || counts.pendingCount() > 0) {
            return;
        }
        FileParseRequestStatus nextStatus;
        if (counts.effectiveCount() == 0) {
            nextStatus = FileParseRequestStatus.CANCELLED;
        } else if (counts.acceptedCount() == counts.effectiveCount()) {
            nextStatus = FileParseRequestStatus.ACCEPTED;
        } else if (counts.acceptedCount() == 0) {
            nextStatus = FileParseRequestStatus.REJECTED;
        } else {
            nextStatus = FileParseRequestStatus.PARTIALLY_ACCEPTED;
        }
        boolean updated = requestRepository.compareAndSetStatus(
                request.tenantId(),
                request.sourceAppId(),
                request.requestId(),
                request.versionNo(),
                nextStatus,
                clock.instant()
        );
        if (!updated) {
            throw new IllegalStateException("file parse request changed before item review aggregation");
        }
    }

    private void validateProfileVersion(FileParseRequestSnapshot request, FileParseProfileVersion profileVersion) {
        if (!request.sourceAppId().equals(profileVersion.appId())
                || !request.profileVersionId().equals(profileVersion.profileVersionId())
                || !request.profileCode().equals(profileVersion.profileCode())
                || !request.businessHandlerCode().equals(profileVersion.businessHandlerCode())
                || profileVersion.status() != FileParseProfileVersion.Status.PUBLISHED) {
            throw new IllegalStateException("file parse profile version does not match request");
        }
    }

    private void validateAgainstProfileOutputSchema(FileParseProfileVersion profileVersion, JsonNode reviewedCandidate) {
        JsonNode outputSchema = profileVersion.outputSchema();
        if (outputSchema == null || !outputSchema.isObject()) {
            throw new IllegalStateException("profile output schema is unavailable");
        }
        try {
            Schema compiled = schemaRegistry.getSchema(outputSchema);
            if (!compiled.validate(reviewedCandidate).isEmpty()) {
                throw new IllegalStateException("reviewed file parse candidate violates profile output schema");
            }
        } catch (IllegalStateException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new IllegalStateException("profile output schema is invalid", ex);
        }
    }

    private static Map<String, Object> reviewedItemSummary(
            FileParseCandidateItem item,
            FileParseReviewDecision decision,
            SecurityContext context,
            Instant reviewedAt,
            String reviewedDigest,
            BusinessAdoptionResult adoption
    ) {
        Map<String, Object> values = new LinkedHashMap<>(item.safeSummary());
        Map<String, Object> review = new LinkedHashMap<>();
        review.put("decision", decision.name());
        review.put("reviewerType", context.actor().actorType().name());
        review.put("reviewerId", String.valueOf(context.actor().actorId()));
        review.put("reviewedAt", reviewedAt.toString());
        review.put("reviewedCandidateDigest", reviewedDigest);
        review.put("businessResultType", adoption.resultType());
        review.put("businessResultId", adoption.resultId());
        if (adoption.resultCode() != null) {
            review.put("businessResultCode", adoption.resultCode());
        }
        values.put("review", Map.copyOf(review));
        return Map.copyOf(values);
    }

    private FileParseCandidateIdentity candidateIdentity(
            FileParseRequestSnapshot request,
            FileParseCandidateItem item
    ) {
        if (workspaceLoader != null) {
            var workspace = workspaceLoader.load(new FileParseStageWorkspaceLoader.RequestScope(
                    request.tenantId(), request.sourceAppId(), request.requestId()));
            if (!workspace.request().requestId().equals(request.requestId())
                    || !workspace.request().tenantId().equals(request.tenantId())
                    || !workspace.request().sourceAppId().equals(request.sourceAppId())) {
                throw new IllegalStateException("file parse review workspace scope does not match request");
            }
            if (item.groupId() != null && workspace.groups().stream()
                    .noneMatch(group -> group.groupId().equals(item.groupId()))) {
                throw new IllegalStateException("file parse candidate source group is unavailable");
            }
            return FileParseCandidateIdentities.from(workspace, item.groupId(), item.profileVersionId(), item.candidateItemId());
        }
        return new FileParseCandidateIdentity(
                request.tenantId(),
                request.sourceAppId(),
                request.requestId(),
                item.candidateItemId(),
                item.groupId(),
                item.profileVersionId(),
                request.bizType(),
                request.bizId(),
                request.inputFileCode(),
                List.<FileParseCandidateSourceReference>of(),
                List.<FileParseCandidateSourceReference>of()
        );
    }

    private static Map<String, Object> rejectedItemSummary(
            FileParseCandidateItem item,
            SecurityContext context,
            Instant reviewedAt,
            String reasonCode
    ) {
        Map<String, Object> values = new LinkedHashMap<>(item.safeSummary());
        Map<String, Object> review = new LinkedHashMap<>();
        review.put("decision", FileParseReviewDecision.REJECTED.name());
        review.put("reviewerType", context.actor().actorType().name());
        review.put("reviewerId", String.valueOf(context.actor().actorId()));
        review.put("reviewedAt", reviewedAt.toString());
        review.put("reasonCode", reasonCode);
        values.put("review", Map.copyOf(review));
        return Map.copyOf(values);
    }

    private static int qualityScore(FileParseCandidateItem item) {
        return item.qualityScore() == null ? 0 : item.qualityScore();
    }

    private static List<String> changedPaths(JsonNode before, JsonNode after) {
        List<String> paths = new ArrayList<>();
        collectChangedPaths("", before, after, paths);
        return List.copyOf(paths);
    }

    private static void collectChangedPaths(String path, JsonNode before, JsonNode after, List<String> paths) {
        if (Objects.equals(before, after)) {
            return;
        }
        if (before != null && after != null && before.isObject() && after.isObject()) {
            Iterator<String> fieldNames = after.propertyNames().iterator();
            while (fieldNames.hasNext()) {
                String fieldName = fieldNames.next();
                collectChangedPaths(path + "/" + fieldName, before.get(fieldName), after.get(fieldName), paths);
            }
            before.propertyNames().iterator().forEachRemaining(fieldName -> {
                if (!after.has(fieldName)) {
                    paths.add(path + "/" + fieldName);
                }
            });
            return;
        }
        paths.add(path.isBlank() ? "/" : path);
    }

    private static FileParseBusinessReference businessReference(FileParseRequestSnapshot request) {
        return new FileParseBusinessReference(request.bizType(), request.bizId());
    }

    private static FileParseBusinessContext businessContext(SecurityContext context) {
        return new FileParseBusinessContext(
                context.appId(),
                context.tenantId(),
                context.actor().actorId(),
                context.sessionId().toString(),
                context.traceId()
        );
    }



    private static FileParseCandidateDigestContext candidateDigestContext(
            FileParseRequestSnapshot request,
            FileParseCandidateItem item
    ) {
        return new FileParseCandidateDigestContext(
                request.tenantId(),
                request.sourceAppId(),
                request.requestId(),
                item.profileVersionId(),
                item.schemaVersion()
        );
    }

    private static SecurityContext requireContext(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.sessionId() == null) {
            throw new IllegalArgumentException("sessionId must not be null");
        }
        return context;
    }

    private record ItemReviewTarget(
            FileParseRequestSnapshot request,
            FileParseCandidateItem item,
            FileParseBusinessHandler handler,
            FileParseReviewSnapshot existingReview,
            FileParseProfileVersion profileVersion
    ) {
    }
}
