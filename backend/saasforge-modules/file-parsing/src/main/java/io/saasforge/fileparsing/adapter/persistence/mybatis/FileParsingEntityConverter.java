package io.saasforge.fileparsing.adapter.persistence.mybatis;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.request.FileParseRequest;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionMode;
import io.saasforge.fileparsing.core.review.FileParseReviewDecision;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelation;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpoint;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointState;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItemRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import io.saasforge.fileparsing.core.workspace.FileParseInputItemState;
import io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind;
import io.saasforge.fileparsing.core.workspace.FileParseIssue;
import io.saasforge.fileparsing.core.workspace.FileParseIssueSeverity;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseResultSnapshot;
import io.saasforge.fileparsing.port.FileParseReviewSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class FileParsingEntityConverter {

    private static final TypeReference<List<FileParseProfileDefinition.StageDefinition>> STAGE_DEFINITION_LIST =
            new TypeReference<>() {
            };
    private static final TypeReference<Map<String, Object>> STRING_OBJECT_MAP = new TypeReference<>() {
    };
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };

    private final ObjectMapper objectMapper;

    public FileParsingEntityConverter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper == null ? new tools.jackson.databind.json.JsonMapper() : objectMapper.rebuild().build();
    }

    public FileParseProfileEntity toEntity(FileParseProfile profile) {
        Objects.requireNonNull(profile, "profile must not be null");
        FileParseProfileEntity entity = new FileParseProfileEntity();
        entity.id = profile.profileId();
        entity.appId = profile.appId();
        entity.profileCode = profile.profileCode();
        entity.displayName = profile.displayName();
        entity.businessHandlerCode = profile.businessHandlerCode();
        entity.currentVersionId = profile.currentVersionId();
        entity.status = profile.status().name();
        entity.rowVersionNo = 0L;
        return entity;
    }

    public FileParseProfile toProfile(FileParseProfileEntity entity) {
        Objects.requireNonNull(entity, "profile entity must not be null");
        return new FileParseProfile(
                entity.id,
                entity.appId,
                entity.profileCode,
                entity.displayName,
                entity.businessHandlerCode,
                entity.currentVersionId,
                FileParseProfile.Status.valueOf(entity.status)
        );
    }

    public FileParseProfileVersionEntity toEntity(FileParseProfileVersion version) {
        Objects.requireNonNull(version, "profile version must not be null");
        FileParseProfileVersionEntity entity = new FileParseProfileVersionEntity();
        entity.id = version.profileVersionId();
        entity.appId = version.appId();
        entity.profileId = version.profileId();
        entity.profileCode = version.profileCode();
        entity.versionNo = version.versionNo();
        entity.businessHandlerCode = version.businessHandlerCode();
        entity.status = version.status().name();
        entity.inputPolicy = writeJson(version.inputPolicy());
        entity.stageConfig = writeJson(version.stageConfig());
        entity.outputSchema = writeJson(version.outputSchema());
        entity.qualityPolicy = writeJson(version.qualityPolicy());
        entity.reviewPolicy = writeJson(version.reviewPolicy());
        entity.retentionPolicy = writeJson(version.retentionPolicy());
        entity.contentHash = version.contentHash();
        entity.rowVersionNo = 0L;
        return entity;
    }

    public FileParseProfileVersion toProfileVersion(FileParseProfileVersionEntity entity) {
        Objects.requireNonNull(entity, "profile version entity must not be null");
        if (entity.profileCode == null || entity.profileCode.isBlank()) {
            throw new IllegalArgumentException("profileCode must be resolved before reading a version");
        }
        return new FileParseProfileVersion(
                entity.id,
                entity.profileId,
                entity.appId,
                entity.profileCode,
                entity.versionNo,
                entity.businessHandlerCode,
                FileParseProfileVersion.Status.valueOf(entity.status),
                readJson(entity.inputPolicy, FileParseProfileDefinition.InputPolicy.class),
                readJson(entity.stageConfig, STAGE_DEFINITION_LIST),
                readJsonNode(entity.outputSchema),
                readJson(entity.qualityPolicy, FileParseProfileDefinition.QualityPolicy.class),
                readJson(entity.reviewPolicy, FileParseProfileDefinition.ReviewPolicy.class),
                readRetentionPolicy(entity.retentionPolicy),
                entity.contentHash
        );
    }

    public JsonNode toPublishedProfileSnapshot(FileParseProfileVersionEntity row) {
        Objects.requireNonNull(row, "profile version entity must not be null");
        if (row.publishedAt == null || row.publishedDisplayName == null) {
            return null;
        }
        var version = toProfileVersion(row);
        return new FileParseProfileDefinition(version.appId(),
                version.profileCode(), row.publishedDisplayName, version.versionNo(), version.businessHandlerCode(),
                version.inputPolicy(), version.stageConfig(), version.outputSchema(), version.qualityPolicy(),
                version.reviewPolicy(), version.retentionPolicy()).toSnapshotJson(objectMapper);
    }

    private FileParseProfileDefinition.RetentionPolicy readRetentionPolicy(String value) {
        return objectMapper.readerFor(FileParseProfileDefinition.RetentionPolicy.class)
                .with(tools.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .readValue(value);
    }

    public FileParseRequestEntity toEntity(FileParseRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        FileParseRequestEntity entity = new FileParseRequestEntity();
        entity.id = request.requestId();
        entity.status = request.status().name();
        entity.currentStageCode = request.currentStageCode() == null ? null : request.currentStageCode().name();
        entity.activeCheckpointId = request.activeCheckpointId();
        entity.versionNo = request.versionNo();
        return entity;
    }

    public FileParseRequest toRequest(FileParseRequestEntity entity) {
        Objects.requireNonNull(entity, "request entity must not be null");
        return FileParseRequest.rehydrate(
                entity.id,
                FileParseRequestStatus.valueOf(entity.status),
                entity.currentStageCode == null ? null : FileParseStageCode.valueOf(entity.currentStageCode),
                entity.activeCheckpointId,
                Objects.requireNonNull(entity.versionNo, "versionNo must not be null")
        );
    }

    public FileParseRequestEntity toRequestEntity(FileParseRequestSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "request snapshot must not be null");
        FileParseRequestEntity entity = new FileParseRequestEntity();
        entity.id = snapshot.requestId();
        entity.tenantId = snapshot.tenantId();
        entity.sourceAppId = snapshot.sourceAppId();
        entity.profileId = snapshot.profileId();
        entity.profileVersionId = snapshot.profileVersionId();
        entity.profileCode = snapshot.profileCode();
        entity.businessHandlerCode = snapshot.businessHandlerCode();
        entity.inputFileCode = snapshot.inputFileCode();
        entity.inputDigest = snapshot.inputDigest();
        entity.bizType = snapshot.bizType();
        entity.bizId = snapshot.bizId();
        entity.asyncJobId = snapshot.asyncJobId();
        entity.idempotencyKey = snapshot.idempotencyKey();
        entity.submissionMode = snapshot.submissionMode().name();
        entity.currentStageCode = snapshot.currentStageCode() == null ? null : snapshot.currentStageCode().name();
        entity.inputItemCount = snapshot.inputItemCount();
        entity.artifactCount = snapshot.artifactCount();
        entity.groupCount = snapshot.groupCount();
        entity.candidateItemCount = snapshot.candidateItemCount();
        entity.blockingIssueCount = snapshot.blockingIssueCount();
        entity.warningIssueCount = snapshot.warningIssueCount();
        entity.status = snapshot.status().name();
        entity.requestedByType = snapshot.requestedByType();
        entity.requestedById = snapshot.requestedById();
        entity.createdAt = snapshot.createdAt();
        entity.candidateReadyAt = snapshot.candidateReadyAt();
        entity.terminalAt = snapshot.terminalAt();
        entity.activeCheckpointId = snapshot.activeCheckpointId();
        entity.detailStatusRevealed = snapshot.detailStatusRevealed();
        entity.versionNo = snapshot.versionNo();
        return entity;
    }

    public FileParseRequestSnapshot toRequestSnapshot(FileParseRequestEntity entity) {
        Objects.requireNonNull(entity, "request entity must not be null");
        return new FileParseRequestSnapshot(
                entity.id,
                entity.tenantId,
                entity.sourceAppId,
                entity.profileId,
                entity.profileVersionId,
                entity.profileCode,
                entity.businessHandlerCode,
                entity.inputFileCode,
                entity.inputDigest,
                entity.bizType,
                entity.bizId,
                entity.asyncJobId,
                entity.idempotencyKey,
                FileParseSubmissionMode.valueOf(requirePersistedText(entity.submissionMode, "submissionMode")),
                entity.currentStageCode == null ? null : FileParseStageCode.valueOf(entity.currentStageCode),
                requirePersistedCount(entity.inputItemCount, "inputItemCount"),
                requirePersistedCount(entity.artifactCount, "artifactCount"),
                requirePersistedCount(entity.groupCount, "groupCount"),
                requirePersistedCount(entity.candidateItemCount, "candidateItemCount"),
                requirePersistedCount(entity.blockingIssueCount, "blockingIssueCount"),
                requirePersistedCount(entity.warningIssueCount, "warningIssueCount"),
                FileParseRequestStatus.valueOf(entity.status),
                entity.requestedByType,
                entity.requestedById,
                entity.createdAt,
                entity.candidateReadyAt,
                entity.terminalAt,
                entity.activeCheckpointId,
                Boolean.TRUE.equals(entity.detailStatusRevealed),
                Objects.requireNonNull(entity.versionNo, "versionNo must not be null")
        );
    }

    private static String requirePersistedText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }

    private static int requirePersistedCount(Integer value, String fieldName) {
        if (value == null) {
            throw new IllegalArgumentException(fieldName + " must not be null");
        }
        return value;
    }

    public FileParseStageReceiptEntity toStageReceiptEntity(FileParseStageReceiptSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "stage receipt snapshot must not be null");
        FileParseStageReceiptEntity entity = new FileParseStageReceiptEntity();
        entity.id = snapshot.receiptId();
        entity.tenantId = snapshot.tenantId();
        entity.sourceAppId = snapshot.sourceAppId();
        entity.requestId = snapshot.requestId();
        entity.asyncJobId = snapshot.asyncJobId();
        entity.stageCode = snapshot.stageCode().name();
        entity.stageOrder = snapshot.stageOrder();
        entity.processorCode = snapshot.processorCode();
        entity.processorVersion = snapshot.processorVersion();
        entity.stageAttempt = snapshot.stageAttempt();
        entity.jobAttempt = snapshot.jobAttempt();
        entity.stageIdempotencyKey = snapshot.stageIdempotencyKey();
        entity.executionTarget = snapshot.executionTarget().name();
        entity.invocationCode = snapshot.invocationCode();
        entity.status = snapshot.status().name();
        entity.inputDigest = snapshot.inputDigest();
        entity.outputDigest = snapshot.outputDigest();
        entity.requestGeneration = snapshot.requestGeneration();
        entity.outputPayload = snapshot.outputPayload();
        entity.outputPayloadDigest = snapshot.outputPayloadDigest();
        entity.outputSchemaVersion = snapshot.outputSchemaVersion();
        entity.outputSafeContext = writeJson(snapshot.outputSafeContext());
        entity.outputRedactedAt = snapshot.outputRedactedAt();
        entity.inputArtifactRefs = writeJson(snapshot.inputArtifactRefs());
        entity.outputArtifactRefs = writeJson(snapshot.outputArtifactRefs());
        entity.safeMetrics = writeJson(snapshot.safeMetrics());
        entity.errorCode = snapshot.errorCode();
        entity.retryable = snapshot.retryable();
        entity.callbackDeadline = snapshot.callbackDeadline();
        entity.createdAt = snapshot.createdAt();
        entity.dispatchedAt = snapshot.dispatchedAt();
        entity.completedAt = snapshot.completedAt();
        entity.versionNo = snapshot.versionNo();
        return entity;
    }

    public FileParseStageReceiptSnapshot toStageReceiptSnapshot(FileParseStageReceiptEntity entity) {
        Objects.requireNonNull(entity, "stage receipt entity must not be null");
        return new FileParseStageReceiptSnapshot(
                entity.id,
                entity.tenantId,
                entity.sourceAppId,
                entity.requestId,
                entity.asyncJobId,
                FileParseStageCode.valueOf(entity.stageCode),
                Objects.requireNonNull(entity.stageOrder, "stageOrder must not be null"),
                entity.processorCode,
                entity.processorVersion,
                Objects.requireNonNull(entity.stageAttempt, "stageAttempt must not be null"),
                Objects.requireNonNull(entity.jobAttempt, "jobAttempt must not be null"),
                entity.stageIdempotencyKey,
                FileParseExecutionTarget.valueOf(entity.executionTarget),
                entity.invocationCode,
                FileParseStageReceiptStatus.valueOf(entity.status),
                entity.inputDigest,
                entity.outputDigest,
                readJson(entity.inputArtifactRefs, STRING_OBJECT_MAP),
                readJson(entity.outputArtifactRefs, STRING_OBJECT_MAP),
                readJson(entity.safeMetrics, STRING_OBJECT_MAP),
                entity.errorCode,
                Boolean.TRUE.equals(entity.retryable),
                entity.callbackDeadline,
                entity.createdAt,
                entity.dispatchedAt,
                entity.completedAt,
                Objects.requireNonNull(entity.versionNo, "versionNo must not be null"),
                Objects.requireNonNull(entity.requestGeneration, "requestGeneration must not be null"),
                entity.outputPayload,
                entity.outputPayloadDigest,
                entity.outputSchemaVersion,
                readJson(entity.outputSafeContext, STRING_OBJECT_MAP),
                entity.outputRedactedAt
        );
    }

    public FileParseResultEntity toResultEntity(FileParseResultSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "result snapshot must not be null");
        FileParseResultEntity entity = new FileParseResultEntity();
        entity.id = snapshot.resultId();
        entity.tenantId = snapshot.tenantId();
        entity.sourceAppId = snapshot.sourceAppId();
        entity.requestId = snapshot.requestId();
        entity.profileVersionId = snapshot.profileVersionId();
        entity.schemaVersion = snapshot.schemaVersion();
        entity.candidateDigest = snapshot.candidateDigest();
        entity.qualityScore = snapshot.qualityScore();
        entity.candidateCount = snapshot.candidateCount();
        entity.issueCount = snapshot.issueCount();
        entity.blockingIssueCount = snapshot.blockingIssueCount();
        entity.safeSummary = writeJson(snapshot.safeSummary());
        entity.createdAt = snapshot.createdAt();
        return entity;
    }

    public FileParseResultSnapshot toResultSnapshot(FileParseResultEntity entity) {
        Objects.requireNonNull(entity, "result entity must not be null");
        return new FileParseResultSnapshot(
                entity.id,
                entity.tenantId,
                entity.sourceAppId,
                entity.requestId,
                entity.profileVersionId,
                entity.schemaVersion,
                entity.candidateDigest,
                entity.qualityScore,
                Objects.requireNonNull(entity.candidateCount, "candidateCount must not be null"),
                Objects.requireNonNull(entity.issueCount, "issueCount must not be null"),
                Objects.requireNonNull(entity.blockingIssueCount, "blockingIssueCount must not be null"),
                readJson(entity.safeSummary, STRING_OBJECT_MAP),
                entity.createdAt
        );
    }

    public FileParseReviewEntity toReviewEntity(FileParseReviewSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "review snapshot must not be null");
        FileParseReviewEntity entity = new FileParseReviewEntity();
        entity.id = snapshot.reviewId();
        entity.tenantId = snapshot.tenantId();
        entity.sourceAppId = snapshot.sourceAppId();
        entity.requestId = snapshot.requestId();
        entity.candidateItemId = snapshot.candidateItemId();
        entity.profileVersionId = snapshot.profileVersionId();
        entity.decision = snapshot.decision().name();
        entity.reviewerId = snapshot.reviewerId();
        entity.reviewedCandidate = snapshot.reviewedCandidate();
        entity.reviewedCandidateDigest = snapshot.reviewedCandidateDigest();
        entity.changedFieldNames = writeJson(snapshot.changedFieldNames());
        entity.reasonCode = snapshot.reasonCode();
        entity.reason = snapshot.reason();
        entity.businessResultType = snapshot.businessResultType();
        entity.businessResultId = snapshot.businessResultId();
        entity.businessResultCode = snapshot.businessResultCode();
        entity.reviewedAt = snapshot.reviewedAt();
        entity.redactedAt = snapshot.redactedAt();
        return entity;
    }

    public FileParseReviewSnapshot toReviewSnapshot(FileParseReviewEntity entity) {
        Objects.requireNonNull(entity, "review entity must not be null");
        return new FileParseReviewSnapshot(
                entity.id,
                entity.tenantId,
                entity.sourceAppId,
                entity.requestId,
                entity.candidateItemId,
                entity.profileVersionId,
                FileParseReviewDecision.valueOf(entity.decision),
                entity.reviewerId,
                entity.reviewedCandidate,
                entity.reviewedCandidateDigest,
                readJson(entity.changedFieldNames, STRING_LIST),
                entity.reasonCode,
                entity.reason,
                entity.businessResultType,
                entity.businessResultId,
                entity.businessResultCode,
                entity.reviewedAt,
                entity.redactedAt
        );
    }

    public FileParseInputItemEntity toInputItemEntity(FileParseInputItem item) {
        Objects.requireNonNull(item, "input item must not be null");
        FileParseInputItemEntity entity = new FileParseInputItemEntity();
        entity.inputItemId = item.inputItemId(); entity.tenantId = item.tenantId(); entity.sourceAppId = item.sourceAppId();
        entity.requestId = item.requestId(); entity.parentInputItemId = item.parentInputItemId(); entity.sourceKind = item.sourceKind().name();
        entity.fileCode = item.fileCode(); entity.clientFileId = item.clientFileId(); entity.originalFilenameSafe = item.originalFilenameSafe();
        entity.contentType = item.contentType(); entity.sizeBytes = item.sizeBytes(); entity.checksumSha256 = item.checksumSha256();
        entity.memberPathSafe = item.memberPathSafe(); entity.itemOrder = item.itemOrder(); entity.state = item.state().name();
        entity.safeSummary = writeJson(item.safeSummary()); entity.createdByType = item.createdByType(); entity.createdById = item.createdById(); entity.createdAt = item.createdAt();
        return entity;
    }

    public FileParseInputItem toInputItem(FileParseInputItemEntity entity) {
        Objects.requireNonNull(entity, "input item entity must not be null");
        return new FileParseInputItem(entity.inputItemId, entity.tenantId, entity.sourceAppId, entity.requestId,
                entity.parentInputItemId, FileParseInputSourceKind.valueOf(entity.sourceKind), entity.fileCode, entity.clientFileId,
                entity.originalFilenameSafe, entity.contentType, entity.sizeBytes, entity.checksumSha256, entity.memberPathSafe,
                entity.itemOrder, FileParseInputItemState.valueOf(entity.state), readJson(entity.safeSummary, STRING_OBJECT_MAP),
                entity.createdByType, entity.createdById, entity.createdAt);
    }

    public FileParseArtifactEntity toArtifactEntity(FileParseArtifact artifact) {
        Objects.requireNonNull(artifact, "artifact must not be null");
        FileParseArtifactEntity entity = new FileParseArtifactEntity();
        entity.artifactId = artifact.artifactId(); entity.tenantId = artifact.tenantId(); entity.sourceAppId = artifact.sourceAppId(); entity.requestId = artifact.requestId();
        entity.inputItemId = artifact.inputItemId(); entity.stageReceiptId = artifact.stageReceiptId(); entity.artifactRole = artifact.artifactRole().name();
        entity.fileCode = artifact.fileCode(); entity.contentType = artifact.contentType(); entity.sizeBytes = artifact.sizeBytes(); entity.checksumSha256 = artifact.checksumSha256();
        entity.pageIndex = artifact.pageIndex(); entity.pageLabel = artifact.pageLabel(); entity.width = artifact.width(); entity.height = artifact.height();
        entity.groupable = artifact.groupable(); entity.restricted = artifact.restricted(); entity.safeSummary = writeJson(artifact.safeSummary());
        entity.producedByType = artifact.producedByType(); entity.producedById = artifact.producedById(); entity.producedByRef = artifact.producedByRef(); entity.createdAt = artifact.createdAt();
        return entity;
    }

    public FileParseArtifact toArtifact(FileParseArtifactEntity entity) {
        Objects.requireNonNull(entity, "artifact entity must not be null");
        return new FileParseArtifact(entity.artifactId, entity.tenantId, entity.sourceAppId, entity.requestId, entity.inputItemId,
                entity.stageReceiptId, FileParseArtifactRole.valueOf(entity.artifactRole), entity.fileCode, entity.contentType,
                entity.sizeBytes, entity.checksumSha256, entity.pageIndex, entity.pageLabel, entity.width, entity.height,
                Boolean.TRUE.equals(entity.groupable), Boolean.TRUE.equals(entity.restricted), readJson(entity.safeSummary, STRING_OBJECT_MAP),
                entity.producedByType, entity.producedById, entity.producedByRef, entity.createdAt);
    }

    public FileParseArtifactRelationEntity toArtifactRelationEntity(FileParseArtifactRelation relation) {
        Objects.requireNonNull(relation, "artifact relation must not be null");
        FileParseArtifactRelationEntity entity = new FileParseArtifactRelationEntity();
        entity.relationId = relation.relationId(); entity.tenantId = relation.tenantId(); entity.sourceAppId = relation.sourceAppId(); entity.requestId = relation.requestId();
        entity.parentArtifactId = relation.parentArtifactId(); entity.childArtifactId = relation.childArtifactId(); entity.relationType = relation.relationType().name(); entity.relationOrder = relation.relationOrder();
        entity.createdByType = relation.createdByType(); entity.createdById = relation.createdById(); entity.createdByRef = relation.createdByRef(); entity.createdAt = relation.createdAt();
        return entity;
    }

    public FileParseGroupEntity toGroupEntity(FileParseGroup group) {
        Objects.requireNonNull(group, "group must not be null");
        FileParseGroupEntity entity = new FileParseGroupEntity();
        entity.groupId = group.groupId(); entity.tenantId = group.tenantId(); entity.sourceAppId = group.sourceAppId(); entity.requestId = group.requestId(); entity.groupCode = group.groupCode(); entity.groupType = group.groupType(); entity.groupOrder = group.groupOrder(); entity.state = group.state().name(); entity.confidence = group.confidence(); entity.safeSummary = writeJson(group.safeSummary()); entity.versionNo = group.versionNo(); entity.createdByType = group.createdByType(); entity.createdById = group.createdById(); entity.createdByRef = group.createdByRef(); entity.createdAt = group.createdAt(); entity.updatedByType = group.updatedByType(); entity.updatedById = group.updatedById(); entity.updatedByRef = group.updatedByRef(); entity.updatedAt = group.updatedAt();
        return entity;
    }

    public FileParseGroup toGroup(FileParseGroupEntity entity) {
        Objects.requireNonNull(entity, "group entity must not be null");
        return new FileParseGroup(entity.groupId, entity.tenantId, entity.sourceAppId, entity.requestId, entity.groupCode, entity.groupType, entity.groupOrder, FileParseGroupState.valueOf(entity.state), entity.confidence, readJson(entity.safeSummary, STRING_OBJECT_MAP), entity.versionNo, entity.createdByType, entity.createdById, entity.createdByRef, entity.createdAt, entity.updatedByType, entity.updatedById, entity.updatedByRef, entity.updatedAt);
    }

    public FileParseGroupItemEntity toGroupItemEntity(FileParseGroupItem item) {
        Objects.requireNonNull(item, "group item must not be null");
        FileParseGroupItemEntity entity = new FileParseGroupItemEntity();
        entity.groupItemId = item.groupItemId(); entity.tenantId = item.tenantId(); entity.sourceAppId = item.sourceAppId(); entity.requestId = item.requestId(); entity.groupId = item.groupId(); entity.artifactId = item.artifactId(); entity.itemOrder = item.itemOrder(); entity.roleInGroup = item.roleInGroup().name(); entity.boundByType = item.boundByType(); entity.boundById = item.boundById(); entity.boundByRef = item.boundByRef(); entity.boundAt = item.boundAt();
        return entity;
    }

    public FileParseGroupItem toGroupItem(FileParseGroupItemEntity entity) {
        Objects.requireNonNull(entity, "group item entity must not be null");
        return new FileParseGroupItem(
                entity.groupItemId,
                entity.tenantId,
                entity.sourceAppId,
                entity.requestId,
                entity.groupId,
                entity.artifactId,
                entity.itemOrder,
                FileParseGroupItemRole.valueOf(entity.roleInGroup),
                entity.boundByType,
                entity.boundById,
                entity.boundByRef,
                entity.boundAt
        );
    }

    public FileParseCandidateItemEntity toCandidateItemEntity(FileParseCandidateItem item) {
        Objects.requireNonNull(item, "candidate item must not be null");
        FileParseCandidateItemEntity entity = new FileParseCandidateItemEntity();
        entity.candidateItemId = item.candidateItemId(); entity.tenantId = item.tenantId(); entity.sourceAppId = item.sourceAppId(); entity.requestId = item.requestId(); entity.profileVersionId = item.profileVersionId(); entity.resultId = item.resultId(); entity.groupId = item.groupId(); entity.itemCode = item.itemCode(); entity.schemaVersion = item.schemaVersion(); entity.candidateDigest = item.candidateDigest(); entity.qualityScore = item.qualityScore(); entity.issueCount = item.issueCount(); entity.blockingIssueCount = item.blockingIssueCount(); entity.state = item.state().name(); entity.safeSummary = writeJson(item.safeSummary()); entity.versionNo = item.versionNo(); entity.createdByType = item.createdByType(); entity.createdById = item.createdById(); entity.createdByRef = item.createdByRef(); entity.createdAt = item.createdAt(); entity.updatedByType = item.updatedByType(); entity.updatedById = item.updatedById(); entity.updatedByRef = item.updatedByRef(); entity.updatedAt = item.updatedAt(); entity.redactedAt = item.redactedAt();
        return entity;
    }

    String toSafeSummaryJson(Map<String, Object> safeSummary) {
        return writeJson(safeSummary == null ? Map.of() : safeSummary);
    }

    public FileParseCandidateItem toCandidateItem(FileParseCandidateItemEntity entity, JsonNode candidatePayload) {
        Objects.requireNonNull(entity, "candidate item entity must not be null");
        Objects.requireNonNull(candidatePayload, "candidate payload must not be null");
        return new FileParseCandidateItem(entity.candidateItemId, entity.tenantId, entity.sourceAppId, entity.requestId,
                entity.profileVersionId, entity.resultId, entity.groupId, entity.itemCode, entity.schemaVersion,
                candidatePayload, entity.candidateDigest, entity.qualityScore,
                entity.issueCount, entity.blockingIssueCount, FileParseCandidateItemState.valueOf(entity.state),
                readJson(entity.safeSummary, STRING_OBJECT_MAP), entity.versionNo, entity.createdByType, entity.createdById,
                entity.createdByRef, entity.createdAt, entity.updatedByType, entity.updatedById, entity.updatedByRef,
                entity.updatedAt, entity.redactedAt);
    }

    public FileParseIssueEntity toIssueEntity(FileParseIssue issue) {
        Objects.requireNonNull(issue, "issue must not be null");
        FileParseIssueEntity entity = new FileParseIssueEntity();
        entity.issueId = issue.issueId(); entity.tenantId = issue.tenantId(); entity.sourceAppId = issue.sourceAppId(); entity.requestId = issue.requestId(); entity.stageReceiptId = issue.stageReceiptId(); entity.groupId = issue.groupId(); entity.candidateItemId = issue.candidateItemId(); entity.artifactId = issue.artifactId(); entity.issueCode = issue.issueCode(); entity.severity = issue.severity().name(); entity.blocking = issue.blocking(); entity.retryable = issue.retryable(); entity.safeMessage = issue.safeMessage(); entity.privateDetailRef = issue.privateDetailRef(); entity.raisedByType = issue.raisedByType(); entity.raisedById = issue.raisedById(); entity.raisedByRef = issue.raisedByRef(); entity.raisedAt = issue.raisedAt();
        return entity;
    }

    public FileParseIssue toIssue(FileParseIssueEntity entity) {
        Objects.requireNonNull(entity, "issue entity must not be null");
        return new FileParseIssue(entity.issueId, entity.tenantId, entity.sourceAppId, entity.requestId, entity.stageReceiptId,
                entity.groupId, entity.candidateItemId, entity.artifactId, entity.issueCode,
                FileParseIssueSeverity.valueOf(entity.severity), Boolean.TRUE.equals(entity.blocking),
                Boolean.TRUE.equals(entity.retryable), entity.safeMessage, entity.privateDetailRef, entity.raisedByType,
                entity.raisedById, entity.raisedByRef, entity.raisedAt);
    }

    public FileParseCheckpointEntity toCheckpointEntity(FileParseCheckpoint checkpoint) {
        Objects.requireNonNull(checkpoint, "checkpoint must not be null");
        FileParseCheckpointEntity entity = new FileParseCheckpointEntity();
        entity.checkpointId = checkpoint.checkpointId(); entity.tenantId = checkpoint.tenantId(); entity.sourceAppId = checkpoint.sourceAppId(); entity.requestId = checkpoint.requestId(); entity.asyncJobId = checkpoint.asyncJobId(); entity.stageCode = checkpoint.stageCode().name(); entity.stageOrder = checkpoint.stageOrder(); entity.stageAttempt = checkpoint.stageAttempt(); entity.checkpointType = checkpoint.checkpointType().name(); entity.state = checkpoint.state().name(); entity.checkpointPayload = writeJson(checkpoint.checkpointPayload()); entity.safeSummary = writeJson(checkpoint.safeSummary()); entity.versionNo = checkpoint.versionNo(); entity.deadlineAt = checkpoint.deadlineAt(); entity.createdByType = checkpoint.createdByType(); entity.createdById = checkpoint.createdById(); entity.createdByRef = checkpoint.createdByRef(); entity.createdAt = checkpoint.createdAt(); entity.resolvedByType = checkpoint.resolvedByType(); entity.resolvedById = checkpoint.resolvedById(); entity.resolvedByRef = checkpoint.resolvedByRef(); entity.resolvedAt = checkpoint.resolvedAt();
        return entity;
    }

    public FileParseCheckpoint toCheckpoint(FileParseCheckpointEntity entity) {
        Objects.requireNonNull(entity, "checkpoint entity must not be null");
        return new FileParseCheckpoint(entity.checkpointId, entity.tenantId, entity.sourceAppId, entity.requestId,
                entity.asyncJobId, FileParseStageCode.valueOf(entity.stageCode), entity.stageOrder, entity.stageAttempt,
                FileParseCheckpointType.valueOf(entity.checkpointType), FileParseCheckpointState.valueOf(entity.state),
                readJsonNode(entity.checkpointPayload), readJson(entity.safeSummary, STRING_OBJECT_MAP),
                entity.versionNo, entity.deadlineAt, entity.createdByType, entity.createdById, entity.createdByRef,
                entity.createdAt, entity.resolvedByType, entity.resolvedById, entity.resolvedByRef, entity.resolvedAt);
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("file parse JSON value cannot be serialized", ex);
        }
    }

    String writeJsonValue(Object value) {
        return writeJson(value);
    }

    private <T> T readJson(String value, Class<T> targetType) {
        try {
            return objectMapper.readValue(value, targetType);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("file parse JSON value cannot be deserialized", ex);
        }
    }

    Map<String, Object> readJsonMap(String value) {
        return readJson(value, STRING_OBJECT_MAP);
    }

    private <T> T readJson(String value, TypeReference<T> targetType) {
        try {
            return objectMapper.readValue(value, targetType);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("file parse JSON value cannot be deserialized", ex);
        }
    }

    private JsonNode readJsonNode(String value) {
        try {
            return objectMapper.readTree(value);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("file parse JSON value cannot be deserialized", ex);
        }
    }
}
