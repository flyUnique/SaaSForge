package io.saasforge.fileparsing.adapter.persistence.mybatis;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.JsonNode;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.request.FileParseRequest;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionMode;
import io.saasforge.fileparsing.core.review.FileParseReviewDecision;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpoint;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointState;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseResultSnapshot;
import io.saasforge.fileparsing.port.FileParseReviewSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParsingEntityConverterTest {

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();
    private final FileParsingEntityConverter converter = new FileParsingEntityConverter(objectMapper);

    @Test
    void retiredRetentionFieldsAreRejectedEvenWithAPermissiveCallerMapper() {
        var permissive = new tools.jackson.databind.json.JsonMapper().rebuild()
                .disable(tools.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        var strictRetention = new FileParsingEntityConverter(permissive);
        var definition = definition();
        var version = FileParseProfileVersion.published(definition.appId(), definition.profileCode(),
                definition.versionNo(), definition.businessHandlerCode(), definition, "a".repeat(64))
                .withProfileId(101L).withProfileVersionId(201L);
        var row = strictRetention.toEntity(version);
        String retired = "{\"intermediateDays\":7,\"candidatePayloadDaysAfterTerminal\":30}";
        row.retentionPolicy = retired;
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> strictRetention.toProfileVersion(row))
                .isInstanceOf(tools.jackson.core.JacksonException.class).hasMessageContaining("candidatePayloadDaysAfterTerminal");
        assertThat(row.retentionPolicy).isEqualTo(retired);
    }

    @Test
    void refusesStoredVersionWithoutResolvedProfileCode() {
        FileParseProfileVersionEntity entity = new FileParseProfileVersionEntity();
        entity.id = 201L;
        entity.profileId = 101L;
        entity.appId = 11L;
        entity.versionNo = 1;
        entity.status = "PUBLISHED";
        assertThatThrownBy(() -> converter.toProfileVersion(entity))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("profileCode");
    }

    @Test
    void refusesMissingPersistedRequestVersion() {
        FileParseRequestEntity entity = new FileParseRequestEntity();
        entity.id = 301L;
        entity.status = "CREATED";
        assertThatThrownBy(() -> converter.toRequest(entity))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("versionNo");
    }

    @Test
    void convertsProfileVersionJsonSnapshotsAndRequestState() {
        FileParseProfile profile = new FileParseProfile(
                101L,
                1L,
                "invoice",
                "Invoice",
                "invoice-handler",
                201L,
                FileParseProfile.Status.ACTIVE
        );
        FileParseProfileDefinition definition = definition();
        FileParseProfileVersion version = new FileParseProfileVersion(
                201L,
                101L,
                1L,
                "invoice",
                3,
                "invoice-handler",
                FileParseProfileVersion.Status.PUBLISHED,
                definition.inputPolicy(),
                definition.stages(),
                definition.outputSchema(),
                definition.qualityPolicy(),
                definition.reviewPolicy(),
                definition.retentionPolicy(),
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        );
        FileParseRequest request = FileParseRequest.rehydrate(301L, FileParseRequestStatus.CANDIDATE_READY, 4L);

        FileParseProfileEntity profileEntity = converter.toEntity(profile);
        FileParseProfileVersionEntity versionEntity = converter.toEntity(version);
        FileParseRequestEntity requestEntity = converter.toEntity(request);

        assertThat(converter.toProfile(profileEntity)).isEqualTo(profile);
        assertThat(converter.toProfileVersion(versionEntity)).isEqualTo(version);
        assertThat(converter.toRequest(requestEntity).status()).isEqualTo(FileParseRequestStatus.CANDIDATE_READY);
        assertThat(versionEntity.retentionPolicy).doesNotContain("candidatePayloadDaysAfterTerminal");
        versionEntity.publishedAt = Instant.parse("2026-10-01T00:00:00Z");
        versionEntity.publishedDisplayName = definition.displayName();
        assertThat(converter.toPublishedProfileSnapshot(versionEntity).path("retentionPolicy")
                .path("intermediateDays").intValue()).isEqualTo(7);
        assertThat(versionEntity.getStageConfig()).contains("INPUT_VALIDATE");
        assertThat(versionEntity.getOutputSchema()).contains("\"type\":\"object\"");
    }

    @Test
    void preservesActiveCheckpointWhenConvertingWaitingConfirmationRequest() {
        FileParseRequest request = FileParseRequest.rehydrate(
                301L,
                FileParseRequestStatus.WAITING_CONFIRMATION,
                801L,
                4L
        );

        FileParseRequestEntity entity = converter.toEntity(request);

        assertThat(entity.activeCheckpointId).isEqualTo(801L);
        assertThat(converter.toRequest(entity).activeCheckpointId()).isEqualTo(801L);
    }

    @Test
    void convertsPersistenceSnapshotsWithScopeAndPayloadBoundaries() {
        Instant now = Instant.parse("2026-08-24T00:00:00Z");
        FileParseRequestSnapshot request = new FileParseRequestSnapshot(
                301L,
                7L,
                1L,
                101L,
                201L,
                "invoice",
                "invoice-handler",
                "F001",
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                "ORDER",
                "9001",
                401L,
                "idem-1",
                FileParseSubmissionMode.SINGLE_FILE,
                null,
                0, 0, 0, 0, 0, 0,
                FileParseRequestStatus.CREATED,
                "SYS_USER",
                501L,
                now,
                null,
                null,
                null,
                0L
        );
        FileParseStageReceiptSnapshot receipt = new FileParseStageReceiptSnapshot(
                601L,
                7L,
                1L,
                301L,
                401L,
                FileParseStageCode.EXTRACT,
                3,
                "ai.extract",
                "1",
                1,
                1,
                "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210",
                FileParseExecutionTarget.MANAGED_FUNCTION,
                "invoke-1",
                FileParseStageReceiptStatus.DISPATCH_PENDING,
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                null,
                Map.of("file", "F001"),
                Map.of(),
                Map.of("pageCount", 2),
                null,
                true,
                now.plusSeconds(300),
                now,
                null,
                null,
                0L
        , 0L, null, null, null, Map.of(), null);
        FileParseResultSnapshot result = new FileParseResultSnapshot(
                701L,
                7L,
                1L,
                301L,
                201L,
                "v1",
                "abcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcd",
                95,
                12,
                1,
                0,
                Map.of("quality", "high"),
                now
        );
        FileParseReviewSnapshot review = new FileParseReviewSnapshot(
                801L,
                7L,
                1L,
                301L,
                901L,
                201L,
                FileParseReviewDecision.ACCEPTED,
                501L,
                "{\"value\":\"sample\"}",
                "abcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcd",
                List.of("invoiceNo"),
                "OK",
                null,
                "ORDER_IMPORT",
                "9001",
                "BR-1",
                now,
                null
        );

        FileParseRequestEntity requestEntity = converter.toRequestEntity(request);
        FileParseStageReceiptEntity receiptEntity = converter.toStageReceiptEntity(receipt);
        FileParseResultEntity resultEntity = converter.toResultEntity(result);
        FileParseReviewEntity reviewEntity = converter.toReviewEntity(review);

        assertThat(requestEntity.tenantId).isEqualTo(7L);
        assertThat(requestEntity.sourceAppId).isEqualTo(1L);
        assertThat(requestEntity.inputFileCode).isEqualTo("F001");
        assertThat(converter.toRequestSnapshot(requestEntity)).isEqualTo(request);
        assertThat(receiptEntity.safeMetrics).contains("pageCount");
        assertThat(converter.toStageReceiptSnapshot(receiptEntity)).isEqualTo(receipt);
        assertThat(resultEntity.candidateDigest).isEqualTo(result.candidateDigest());
        assertThat(resultEntity.safeSummary).contains("quality");
        assertThat(converter.toResultSnapshot(resultEntity)).isEqualTo(result);
        assertThat(reviewEntity.changedFieldNames).contains("invoiceNo");
        assertThat(reviewEntity.candidateItemId).isEqualTo(901L);
        assertThat(converter.toReviewSnapshot(reviewEntity)).isEqualTo(review);
    }

    @Test
    void convertsCandidateItemReviewSnapshotRoundTrip() {
        Instant now = Instant.parse("2026-09-01T00:00:00Z");
        FileParseReviewSnapshot review = new FileParseReviewSnapshot(
                802L,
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
                "WRONG_FILE",
                "review reason",
                null,
                null,
                null,
                now,
                null
        );

        FileParseReviewEntity entity = converter.toReviewEntity(review);

        assertThat(entity.candidateItemId).isEqualTo(901L);
        assertThat(converter.toReviewSnapshot(entity)).isEqualTo(review);
    }

    @Test
    void preservesWorkspaceRuntimeColumnsOnRequestSnapshotRoundTrip() {
        Instant now = Instant.parse("2026-09-01T00:00:00Z");
        FileParseRequestSnapshot snapshot = new FileParseRequestSnapshot(
                301L, 7L, 1L, 101L, 201L, "profile", "handler", "F001",
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                "ORDER", "9001", 401L, "idem-1", FileParseSubmissionMode.MULTI_FILE,
                FileParseStageCode.EXTRACT, 3, 5, 2, 4, 1, 2,
                FileParseRequestStatus.PROCESSING, "SYS_USER", 501L, now, null, null, null, 6L
        );

        FileParseRequestEntity entity = converter.toRequestEntity(snapshot);

        assertThat(entity.submissionMode).isEqualTo("MULTI_FILE");
        assertThat(entity.currentStageCode).isEqualTo("EXTRACT");
        assertThat(entity.inputItemCount).isEqualTo(3);
        assertThat(entity.artifactCount).isEqualTo(5);
        assertThat(entity.groupCount).isEqualTo(2);
        assertThat(entity.candidateItemCount).isEqualTo(4);
        assertThat(entity.blockingIssueCount).isEqualTo(1);
        assertThat(entity.warningIssueCount).isEqualTo(2);
        assertThat(converter.toRequestSnapshot(entity)).isEqualTo(snapshot);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void refusesRequestSnapshotWithoutExplicitPrimaryInput(String inputFileCode) {
        FileParseRequestEntity entity = converter.toRequestEntity(requestSnapshotWithWorkspaceState());
        entity.inputFileCode = inputFileCode;

        assertThatThrownBy(() -> converter.toRequestSnapshot(entity))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("inputFileCode");
    }

    @Test
    void restoresCurrentStageOnDomainRequestRoundTrip() {
        FileParseRequestEntity entity = new FileParseRequestEntity();
        entity.id = 301L;
        entity.status = FileParseRequestStatus.WAITING_CONFIRMATION.name();
        entity.currentStageCode = FileParseStageCode.PREPROCESS.name();
        entity.activeCheckpointId = 801L;
        entity.versionNo = 4L;

        FileParseRequest request = converter.toRequest(entity);

        assertThat(request.currentStageCode()).isEqualTo(FileParseStageCode.PREPROCESS);
        assertThat(request.activeCheckpointId()).isEqualTo(801L);
        assertThat(converter.toEntity(request).currentStageCode).isEqualTo("PREPROCESS");
    }

    @Test
    void preservesArrayAndScalarOpaqueWorkspacePayloads() throws Exception {
        Instant now = Instant.parse("2026-09-01T00:00:00Z");
        JsonNode candidatePayload = objectMapper.createArrayNode()
                .add(objectMapper.createObjectNode().put("amount", 12))
                .add(true);
        JsonNode checkpointPayload = objectMapper.getNodeFactory().textNode("confirm-grouping");
        FileParseCandidateItem candidate = new FileParseCandidateItem(
                801L, 7L, 1L, 301L, 201L, null, null, "candidate-1", "v1", candidatePayload,
                "abcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcd",
                95, 0, 0, FileParseCandidateItemState.READY, Map.of("safe", true),
                0L, "SYSTEM", null, "job:401", now, "SYSTEM", null, "job:401", now, null
        );
        FileParseCheckpoint checkpoint = new FileParseCheckpoint(
                901L, 7L, 1L, 301L, 401L, FileParseStageCode.EXTRACT, 3, 1,
                FileParseCheckpointType.MANUAL_CONTINUE, FileParseCheckpointState.OPEN, checkpointPayload,
                Map.of("safe", true), 0L, null, "SYSTEM", null, "job:401", now,
                null, null, null, null
        );

        assertThat(converter.toCandidateItem(converter.toCandidateItemEntity(candidate), candidatePayload).candidatePayload())
                .isEqualTo(candidatePayload);
        assertThat(converter.toCheckpoint(converter.toCheckpointEntity(checkpoint)).checkpointPayload())
                .isEqualTo(checkpointPayload);
    }

    @Test
    void rejectsMissingRequiredRequestWorkspaceColumns() {
        FileParseRequestEntity missingSubmissionMode = converter.toRequestEntity(requestSnapshotWithWorkspaceState());
        missingSubmissionMode.submissionMode = null;

        assertThatThrownBy(() -> converter.toRequestSnapshot(missingSubmissionMode))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("submissionMode");

        List<Consumer<FileParseRequestEntity>> missingCounters = List.of(
                entity -> entity.inputItemCount = null,
                entity -> entity.artifactCount = null,
                entity -> entity.groupCount = null,
                entity -> entity.candidateItemCount = null,
                entity -> entity.blockingIssueCount = null,
                entity -> entity.warningIssueCount = null
        );
        for (Consumer<FileParseRequestEntity> removeCounter : missingCounters) {
            FileParseRequestEntity entity = converter.toRequestEntity(requestSnapshotWithWorkspaceState());
            removeCounter.accept(entity);
            assertThatThrownBy(() -> converter.toRequestSnapshot(entity))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("must not be null");
        }
    }

    private FileParseRequestSnapshot requestSnapshotWithWorkspaceState() {
        Instant now = Instant.parse("2026-09-01T00:00:00Z");
        return new FileParseRequestSnapshot(
                301L, 7L, 1L, 101L, 201L, "profile", "handler", "F001",
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                "ORDER", "9001", 401L, "idem-1", FileParseSubmissionMode.SINGLE_FILE,
                null, 1, 0, 0, 0, 0, 0, FileParseRequestStatus.CREATED,
                "SYS_USER", 501L, now, null, null, null, 0L
        );
    }

    private FileParseProfileDefinition definition() {
        return new FileParseProfileDefinition(
                1L,
                "invoice",
                "Invoice",
                3,
                "invoice-handler",
                new FileParseProfileDefinition.InputPolicy(Set.of("image/png"), 1024, 1, 1000),
                List.of(new FileParseProfileDefinition.StageDefinition(
                        FileParseStageCode.INPUT_VALIDATE,
                        "builtin.input-validate",
                        "1",
                        "local-only-v1",
                        100,
                        false,
                        Map.of()
                )),
                objectMapper.createObjectNode().put("type", "object"),
                new FileParseProfileDefinition.QualityPolicy(80),
                new FileParseProfileDefinition.ReviewPolicy(true),
                new FileParseProfileDefinition.RetentionPolicy(7)
        );
    }
}
