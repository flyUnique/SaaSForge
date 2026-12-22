package io.saasforge.fileparsing.application.pipeline;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.core.request.FileParseRequest;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionMode;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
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
import io.saasforge.fileparsing.port.FileParseArtifactRelationRepository;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseCandidateItemRepository;
import io.saasforge.fileparsing.port.FileParseCheckpointRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseInputItemRepository;
import io.saasforge.fileparsing.port.FileParseIssueRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseStageWorkspaceTest {

    private static final Instant NOW = Instant.parse("2026-09-01T00:00:00Z");
    private static final String DIGEST = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    private final InMemoryRequestRepository requests = new InMemoryRequestRepository();
    private final InMemoryInputItemRepository inputItems = new InMemoryInputItemRepository();
    private final InMemoryArtifactRepository artifacts = new InMemoryArtifactRepository();
    private final InMemoryArtifactRelationRepository relations = new InMemoryArtifactRelationRepository();
    private final InMemoryGroupRepository groups = new InMemoryGroupRepository();
    private final InMemoryCandidateItemRepository candidates = new InMemoryCandidateItemRepository();
    private final InMemoryIssueRepository issues = new InMemoryIssueRepository();
    private final InMemoryCheckpointRepository checkpoints = new InMemoryCheckpointRepository();

    @Test
    void workspaceLoaderReturnsInputsArtifactsGroupsCandidatesIssuesAndCheckpointForRequestScopeOnly() {
        requests.save(requestSnapshot(1L, 100L, 10L));
        inputItems.save(inputItem(1001L, 1L, 100L, 10L));
        inputItems.save(inputItem(1002L, 2L, 100L, 10L));
        artifacts.save(artifact(2001L, 1001L, 1L, 100L, 10L));
        artifacts.save(artifact(2002L, 1001L, 1L, 200L, 10L));
        groups.save(group(3001L, 1L, 100L, 10L));
        groups.save(group(3002L, 1L, 200L, 10L));
        groups.replaceGroupItems(1L, 100L, 10L, 3001L, List.of(groupItem(3101L, 1L, 100L, 10L, 3001L, 2001L)));
        groups.replaceGroupItems(1L, 200L, 10L, 3002L, List.of(groupItem(3102L, 1L, 200L, 10L, 3002L, 2002L)));
        candidates.save(candidate(4001L, 1L, 100L, 10L, 3001L));
        candidates.save(candidate(4002L, 1L, 200L, 10L, 3002L));
        issues.save(issue(5001L, 1L, 100L, 10L, 2001L));
        issues.save(issue(5002L, 1L, 200L, 10L, 2002L));
        checkpoints.save(openCheckpoint(6001L, 1L, 200L, 10L));
        FileParseStageWorkspaceLoader loader = new FileParseStageWorkspaceLoader(
                requests,
                inputItems,
                artifacts,
                groups,
                candidates,
                issues,
                checkpoints
        );

        FileParseStageWorkspace workspace = loader.load(tenantAppRequest(1L, 100L, 10L));

        assertThat(workspace.request().requestId()).isEqualTo(10L);
        assertThat(workspace.inputItems()).extracting(FileParseInputItem::tenantId).containsOnly(1L);
        assertThat(workspace.artifacts()).extracting(FileParseArtifact::sourceAppId).containsOnly(100L);
        assertThat(workspace.groups()).extracting(FileParseGroup::sourceAppId).containsOnly(100L);
        assertThat(workspace.groupItems()).extracting(FileParseGroupItem::sourceAppId).containsOnly(100L);
        assertThat(workspace.groupItems()).extracting(FileParseGroupItem::artifactId).containsExactly(2001L);
        assertThat(workspace.candidateItems()).extracting(FileParseCandidateItem::sourceAppId).containsOnly(100L);
        assertThat(workspace.issues()).extracting(FileParseIssue::sourceAppId).containsOnly(100L);
        assertThat(workspace.openCheckpoint()).isEmpty();
    }

    @Test
    void workspaceWriterPersistsArtifactsRelationsGroupsCandidatesIssuesAndCheckpointWithinRequestScope() {
        FileParseStageWorkspaceWriter writer = new FileParseStageWorkspaceWriter(
                artifacts,
                relations,
                inputItems,
                groups,
                candidates,
                issues,
                checkpoints,
                new SequentialIdSupplier(9001L),
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        FileParseArtifact artifact = writer.addArtifact(new AddFileParseArtifactCommand(
                1L,
                100L,
                10L,
                1001L,
                null,
                FileParseArtifactRole.PREPROCESS_PAGE,
                "file-page-1",
                "image/png",
                512L,
                DIGEST,
                0,
                "1",
                1024,
                768,
                true,
                false,
                Map.of("pageIndex", 0),
                "SYSTEM",
                null,
                "stage:receipt-1"
        ));
        FileParseArtifactRelation relation = writer.addRelation(new AddFileParseArtifactRelationCommand(
                1L,
                100L,
                10L,
                2001L,
                artifact.artifactId(),
                FileParseArtifactRelationType.PDF_RENDERED_PAGE,
                0,
                "SYSTEM",
                null,
                "stage:receipt-1"
        ));
        FileParseGroup group = writer.upsertGroup(new UpsertFileParseGroupCommand(
                1L,
                100L,
                10L,
                "group-1",
                "document",
                0,
                FileParseGroupState.DRAFT,
                BigDecimal.ONE,
                Map.of("pageCount", 1),
                "SYSTEM",
                null,
                "stage:receipt-1"
        ));
        writer.replaceGroupItems(new ReplaceFileParseGroupItemsCommand(
                1L,
                100L,
                10L,
                group.groupId(),
                List.of(new ReplaceFileParseGroupItemsCommand.Item(
                        artifact.artifactId(),
                        0,
                        FileParseGroupItemRole.PAGE
                )),
                "SYSTEM",
                null,
                "stage:receipt-1"
        ));
        FileParseCandidateItem candidate = writer.addCandidateItem(new AddFileParseCandidateItemCommand(
                1L,
                100L,
                10L,
                201L,
                null,
                group.groupId(),
                "candidate-1",
                "v1",
                new tools.jackson.databind.json.JsonMapper().createObjectNode().put("kind", "sample"),
                DIGEST,
                100,
                0,
                0,
                FileParseCandidateItemState.DRAFT,
                Map.of("fieldCount", 1),
                "SYSTEM",
                null,
                "stage:receipt-1"
        ));
        FileParseIssue issue = writer.addIssue(new AddFileParseIssueCommand(
                1L,
                100L,
                10L,
                null,
                group.groupId(),
                candidate.candidateItemId(),
                artifact.artifactId(),
                "FILE_PARSE_TEST_WARNING",
                FileParseIssueSeverity.WARNING,
                false,
                "safe warning",
                null,
                "SYSTEM",
                null,
                "stage:receipt-1"
        ));
        FileParseCheckpoint checkpoint = writer.openCheckpoint(new OpenFileParseCheckpointCommand(
                1L,
                100L,
                10L,
                7001L,
                FileParseStageCode.PREPROCESS,
                1,
                1,
                FileParseCheckpointType.MANUAL_CONTINUE,
                new tools.jackson.databind.json.JsonMapper().createObjectNode().put("action", "continue"),
                Map.of("reason", "manual"),
                NOW.plusSeconds(300),
                "SYSTEM",
                null,
                "stage:receipt-1"
        ));

        assertThat(artifacts.saved).containsExactly(artifact);
        assertThat(relations.saved).containsExactly(relation);
        assertThat(groups.saved).containsExactly(group);
        assertThat(groups.replacedItems).singleElement()
                .satisfies(item -> assertThat(item.artifactId()).isEqualTo(artifact.artifactId()));
        assertThat(candidates.saved).containsExactly(candidate);
        assertThat(issues.saved).containsExactly(issue);
        assertThat(checkpoints.findOpen(1L, 100L, 10L)).contains(checkpoint);
    }

    @Test
    void reopensAnOrphanedRouteCheckpointForTheCurrentAttemptWithoutExtendingDeadline() {
        FileParseStageWorkspaceWriter writer = new FileParseStageWorkspaceWriter(
                artifacts, relations, inputItems, groups, candidates, issues, checkpoints,
                new SequentialIdSupplier(9001L), Clock.fixed(NOW, ZoneOffset.UTC));

        FileParseCheckpoint original = writer.openCheckpoint(routeWait(1, "format-1", NOW.plusSeconds(300)));
        assertThat(writer.openCheckpoint(routeWait(1, "format-1", NOW.plusSeconds(300))))
                .isEqualTo(original);

        FileParseCheckpoint current = writer.openCheckpoint(routeWait(2, "format-1", NOW.plusSeconds(330)));
        assertThat(current.checkpointId()).isNotEqualTo(original.checkpointId());
        assertThat(current.stageAttempt()).isEqualTo(2);
        assertThat(current.deadlineAt()).isEqualTo(original.deadlineAt());
        assertThat(checkpoints.findOpen(1L, 100L, 10L)).contains(current);
        assertThat(checkpoints.saved).filteredOn(row -> row.checkpointId().equals(original.checkpointId()))
                .singleElement().satisfies(row -> {
                    assertThat(row.state()).isEqualTo(FileParseCheckpointState.CANCELLED);
                    assertThat(row.resolvedByType()).isEqualTo("SYSTEM");
                    assertThat(row.resolvedByRef()).isEqualTo("stage:route:2");
                });
    }

    @Test
    void rejectsAnOrphanedRouteCheckpointWhenFrozenChoicesDrift() {
        FileParseStageWorkspaceWriter writer = new FileParseStageWorkspaceWriter(
                artifacts, relations, inputItems, groups, candidates, issues, checkpoints,
                new SequentialIdSupplier(9001L), Clock.fixed(NOW, ZoneOffset.UTC));
        FileParseCheckpoint original = writer.openCheckpoint(routeWait(1, "format-1", NOW.plusSeconds(300)));

        assertThatThrownBy(() -> writer.openCheckpoint(routeWait(2, "format-2", NOW.plusSeconds(330))))
                .isInstanceOf(IllegalStateException.class).hasMessage("FILE_PARSE_ROUTE_CONFIRMATION_DRIFT");
        assertThat(checkpoints.findOpen(1L, 100L, 10L)).contains(original);
    }

    private static OpenFileParseCheckpointCommand routeWait(int attempt, String route, Instant deadline) {
        return new OpenFileParseCheckpointCommand(
                1L, 100L, 10L, 7001L, FileParseStageCode.ROUTE, 4, attempt,
                FileParseCheckpointType.ROUTE_CONFIRMATION,
                new tools.jackson.databind.json.JsonMapper().createObjectNode(),
                Map.of("choices", Map.of("3001", List.of(route)), "releaseDigest", DIGEST,
                        "evidenceDigests", Map.of("3001", DIGEST)), deadline, "SYSTEM", null, "stage:route:" + attempt);
    }

    @Test
    void workspaceWriterUpsertsExistingGroupByScopedGroupCode() {
        FileParseStageWorkspaceWriter writer = new FileParseStageWorkspaceWriter(
                artifacts,
                relations,
                inputItems,
                groups,
                candidates,
                issues,
                checkpoints,
                new SequentialIdSupplier(9001L),
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
        FileParseGroup created = writer.upsertGroup(new UpsertFileParseGroupCommand(
                1L,
                100L,
                10L,
                "group-1",
                "document",
                0,
                FileParseGroupState.DRAFT,
                new BigDecimal("0.50"),
                Map.of("pageCount", 1),
                "SYSTEM",
                null,
                "stage:first"
        ));

        FileParseGroup updated = writer.upsertGroup(new UpsertFileParseGroupCommand(
                1L,
                100L,
                10L,
                "group-1",
                "bank-statement",
                2,
                FileParseGroupState.CONFIRMED,
                new BigDecimal("0.95"),
                Map.of("pageCount", 2),
                "SYSTEM",
                null,
                "stage:second"
        ));

        assertThat(groups.saved).singleElement()
                .satisfies(group -> {
                    assertThat(group.groupId()).isEqualTo(created.groupId());
                    assertThat(group.groupId()).isEqualTo(updated.groupId());
                    assertThat(group.groupCode()).isEqualTo("group-1");
                    assertThat(group.groupType()).isEqualTo("bank-statement");
                    assertThat(group.groupOrder()).isEqualTo(2);
                    assertThat(group.state()).isEqualTo(FileParseGroupState.CONFIRMED);
                    assertThat(group.confidence()).isEqualByComparingTo(new BigDecimal("0.95"));
                    assertThat(group.safeSummary()).containsEntry("pageCount", 2);
                    assertThat(group.versionNo()).isEqualTo(1L);
                    assertThat(group.createdByRef()).isEqualTo("stage:first");
                    assertThat(group.updatedByRef()).isEqualTo("stage:second");
                });
    }

    @Test
    void replaceGroupItemsExposesTransactionalBoundaryToSpring() throws NoSuchMethodException {
        Method method = FileParseStageWorkspaceWriter.class.getMethod(
                "replaceGroupItems",
                ReplaceFileParseGroupItemsCommand.class
        );

        assertThat(Modifier.isFinal(FileParseStageWorkspaceWriter.class.getModifiers())).isFalse();
        assertThat(new AnnotationTransactionAttributeSource()
                .getTransactionAttribute(method, FileParseStageWorkspaceWriter.class))
                .isNotNull();
    }

    private static FileParseStageWorkspaceLoader.RequestScope tenantAppRequest(
            Long tenantId,
            Long sourceAppId,
            Long requestId
    ) {
        return new FileParseStageWorkspaceLoader.RequestScope(tenantId, sourceAppId, requestId);
    }

    private static FileParseRequestSnapshot requestSnapshot(Long tenantId, Long sourceAppId, Long requestId) {
        return new FileParseRequestSnapshot(
                requestId,
                tenantId,
                sourceAppId,
                101L,
                201L,
                "generic-document",
                "generic-handler",
                "F001",
                DIGEST,
                "GENERIC_REF",
                "9001",
                7001L,
                "idem-1",
                FileParseSubmissionMode.MULTI_FILE,
                null,
                1,
                1,
                1,
                1,
                0,
                1,
                FileParseRequestStatus.CREATED,
                "SYS_USER",
                501L,
                NOW,
                null,
                null,
                null,
                0L
        );
    }

    private static FileParseInputItem inputItem(Long inputItemId, Long tenantId, Long sourceAppId, Long requestId) {
        return new FileParseInputItem(
                inputItemId,
                tenantId,
                sourceAppId,
                requestId,
                null,
                FileParseInputSourceKind.BOUND_FILE,
                "F001",
                "client-file-1",
                "statement.pdf",
                "application/pdf",
                100L,
                DIGEST,
                null,
                0,
                FileParseInputItemState.PENDING,
                Map.of(),
                "SYS_USER",
                501L,
                NOW
        );
    }

    private static FileParseArtifact artifact(
            Long artifactId,
            Long inputItemId,
            Long tenantId,
            Long sourceAppId,
            Long requestId
    ) {
        return new FileParseArtifact(
                artifactId,
                tenantId,
                sourceAppId,
                requestId,
                inputItemId,
                null,
                FileParseArtifactRole.INPUT,
                "F001",
                "application/pdf",
                100L,
                DIGEST,
                null,
                null,
                null,
                null,
                true,
                false,
                Map.of(),
                "SYSTEM",
                null,
                "job:7001",
                NOW
        );
    }

    private static FileParseGroup group(Long groupId, Long tenantId, Long sourceAppId, Long requestId) {
        return new FileParseGroup(
                groupId,
                tenantId,
                sourceAppId,
                requestId,
                "group-" + groupId,
                "document",
                0,
                FileParseGroupState.DRAFT,
                BigDecimal.ONE,
                Map.of(),
                0L,
                "SYSTEM",
                null,
                "job:7001",
                NOW,
                "SYSTEM",
                null,
                "job:7001",
                NOW
        );
    }

    private static FileParseGroupItem groupItem(
            Long groupItemId,
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Long groupId,
            Long artifactId
    ) {
        return new FileParseGroupItem(
                groupItemId,
                tenantId,
                sourceAppId,
                requestId,
                groupId,
                artifactId,
                0,
                FileParseGroupItemRole.PAGE,
                "SYSTEM",
                null,
                "job:7001",
                NOW
        );
    }

    private static FileParseCandidateItem candidate(
            Long candidateItemId,
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Long groupId
    ) {
        return new FileParseCandidateItem(
                candidateItemId,
                tenantId,
                sourceAppId,
                requestId,
                201L,
                null,
                groupId,
                "candidate-" + candidateItemId,
                "v1",
                new tools.jackson.databind.json.JsonMapper().createObjectNode(),
                DIGEST,
                100,
                0,
                0,
                FileParseCandidateItemState.DRAFT,
                Map.of(),
                0L,
                "SYSTEM",
                null,
                "job:7001",
                NOW,
                "SYSTEM",
                null,
                "job:7001",
                NOW,
                null
        );
    }

    private static FileParseIssue issue(Long issueId, Long tenantId, Long sourceAppId, Long requestId, Long artifactId) {
        return new FileParseIssue(
                issueId,
                tenantId,
                sourceAppId,
                requestId,
                null,
                null,
                null,
                artifactId,
                "FILE_PARSE_TEST_WARNING",
                FileParseIssueSeverity.WARNING,
                false,
                false,
                "safe warning",
                null,
                "SYSTEM",
                null,
                "job:7001",
                NOW
        );
    }

    private static FileParseCheckpoint openCheckpoint(Long checkpointId, Long tenantId, Long sourceAppId, Long requestId) {
        return new FileParseCheckpoint(
                checkpointId,
                tenantId,
                sourceAppId,
                requestId,
                7001L,
                FileParseStageCode.PREPROCESS,
                1,
                1,
                FileParseCheckpointType.MANUAL_CONTINUE,
                FileParseCheckpointState.OPEN,
                new tools.jackson.databind.json.JsonMapper().createObjectNode(),
                Map.of(),
                0L,
                null,
                "SYSTEM",
                null,
                "job:7001",
                NOW,
                null,
                null,
                null,
                null
        );
    }

    private static final class InMemoryRequestRepository implements FileParseRequestRepository {

        private final List<FileParseRequestSnapshot> saved = new ArrayList<>();

        @Override
        public void save(FileParseRequestSnapshot request) {
            saved.add(request);
        }

        @Override
        public Optional<FileParseRequest> findById(Long tenantId, Long sourceAppId, Long requestId) {
            return Optional.empty();
        }

        @Override
        public Optional<FileParseRequest> findByIdForUpdate(Long tenantId, Long sourceAppId, Long requestId) {
            return Optional.empty();
        }

        @Override
        public Optional<FileParseRequestSnapshot> findSnapshotById(Long tenantId, Long sourceAppId, Long requestId) {
            return saved.stream()
                    .filter(request -> request.tenantId().equals(tenantId))
                    .filter(request -> request.sourceAppId().equals(sourceAppId))
                    .filter(request -> request.requestId().equals(requestId))
                    .findFirst();
        }

        @Override
        public Optional<FileParseRequest> findByIdempotencyKey(
                Long tenantId,
                Long sourceAppId,
                String profileCode,
                String idempotencyKey
        ) {
            return Optional.empty();
        }

        @Override
        public Optional<FileParseRequestSnapshot> findSnapshotByIdempotencyKey(
                Long tenantId,
                Long sourceAppId,
                String profileCode,
                String idempotencyKey
        ) {
            return Optional.empty();
        }

        @Override
        public boolean compareAndSetStatus(
                Long tenantId,
                Long sourceAppId,
                Long requestId,
                long expectedVersionNo,
                FileParseRequestStatus nextStatus,
                Instant now
        ) {
            return false;
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseRequestSnapshot> findStatusSnapshots(
            Long tenantId, Long sourceAppId, String profileCode, String bizId,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope, java.util.List<Long> requestIds
    ) {
            throw new AssertionError("Unused repository capability: findStatusSnapshots");
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.port.FileParseRequestSnapshot> findSnapshotByIdForUpdate(Long tenantId, Long sourceAppId, Long requestId) {
            throw new AssertionError("Unused repository capability: findSnapshotByIdForUpdate");
        }

        @Override
        public boolean markDetailStatusRevealed(Long tenantId, Long sourceAppId, Long requestId) {
            throw new AssertionError("Unused repository capability: markDetailStatusRevealed");
        }

        @Override
        public boolean resetForRetry(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            long expectedVersionNo,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: resetForRetry");
        }

        @Override
        public boolean compareAndSetStatus(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            long expectedVersionNo,
            io.saasforge.fileparsing.core.request.FileParseRequestStatus nextStatus,
            Long activeCheckpointId,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: compareAndSetStatus");
        }

        @Override
        public boolean compareAndSetState(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            long expectedVersionNo,
            io.saasforge.fileparsing.core.request.FileParseRequestStatus nextStatus,
            io.saasforge.fileparsing.core.stage.FileParseStageCode currentStageCode,
            Long activeCheckpointId,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: compareAndSetState");
        }

        @Override
        public boolean compareAndSetState(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            long expectedVersionNo,
            io.saasforge.fileparsing.core.request.FileParseRequestStatus nextStatus,
            io.saasforge.fileparsing.core.stage.FileParseStageCode currentStageCode,
            Long activeCheckpointId,
            int artifactCount,
            int groupCount,
            int candidateItemCount,
            int blockingIssueCount,
            int warningIssueCount,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: compareAndSetState");
        }

        @Override
        public long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope
    ) {
            throw new AssertionError("Unused repository capability: countByScope");
        }

        @Override
        public long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope
    ) {
            throw new AssertionError("Unused repository capability: countByScope");
        }

        @Override
        public long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            java.util.List<io.saasforge.fileparsing.core.request.FileParseRequestStatus> statuses
    ) {
            throw new AssertionError("Unused repository capability: countByScope");
        }

        @Override
        public long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            java.util.List<io.saasforge.fileparsing.core.request.FileParseRequestStatus> statuses
    ) {
            throw new AssertionError("Unused repository capability: countByScope");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            int offset,
            int limit
    ) {
            throw new AssertionError("Unused repository capability: pageByScope");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            int offset,
            int limit
    ) {
            throw new AssertionError("Unused repository capability: pageByScope");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            java.util.List<io.saasforge.fileparsing.core.request.FileParseRequestStatus> statuses,
            int offset,
            int limit
    ) {
            throw new AssertionError("Unused repository capability: pageByScope");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            java.util.List<io.saasforge.fileparsing.core.request.FileParseRequestStatus> statuses,
            int offset,
            int limit
    ) {
            throw new AssertionError("Unused repository capability: pageByScope");
        }
}

    private static final class InMemoryInputItemRepository implements FileParseInputItemRepository {

        private final List<FileParseInputItem> saved = new ArrayList<>();

        @Override
        public void save(FileParseInputItem item) {
            saved.add(item);
        }

        @Override
        public List<FileParseInputItem> findByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
            return saved.stream()
                    .filter(item -> item.tenantId().equals(tenantId))
                    .filter(item -> item.sourceAppId().equals(sourceAppId))
                    .filter(item -> item.requestId().equals(requestId))
                    .sorted(Comparator.comparingInt(FileParseInputItem::itemOrder))
                    .toList();
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.core.workspace.FileParseInputItem> findByRequestIds(Long tenantId, Long sourceAppId, java.util.List<Long> requestIds) {
            throw new AssertionError("Unused repository capability: findByRequestIds");
        }
}

    private static final class InMemoryArtifactRepository implements FileParseArtifactRepository {

        private final List<FileParseArtifact> saved = new ArrayList<>();

        @Override
        public void save(FileParseArtifact artifact) {
            saved.add(artifact);
        }

        @Override
        public List<FileParseArtifact> findByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
            return saved.stream()
                    .filter(artifact -> artifact.tenantId().equals(tenantId))
                    .filter(artifact -> artifact.sourceAppId().equals(sourceAppId))
                    .filter(artifact -> artifact.requestId().equals(requestId))
                    .toList();
        }

        @Override
        public List<FileParseArtifact> findByRole(
                Long tenantId,
                Long sourceAppId,
                Long requestId,
                FileParseArtifactRole role
        ) {
            return findByRequestId(tenantId, sourceAppId, requestId).stream()
                    .filter(artifact -> artifact.artifactRole() == role)
                    .toList();
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.core.workspace.FileParseArtifact> findByRequestIds(Long tenantId, Long sourceAppId, java.util.List<Long> requestIds) {
            throw new AssertionError("Unused repository capability: findByRequestIds");
        }
}

    private static final class InMemoryArtifactRelationRepository implements FileParseArtifactRelationRepository {

        private final List<FileParseArtifactRelation> saved = new ArrayList<>();

        @Override
        public void save(FileParseArtifactRelation relation) {
            saved.add(relation);
        }
    }

    private static final class InMemoryGroupRepository implements FileParseGroupRepository {

        @Override
        public List<FileParseGroup> findByRequestIds(Long tenantId, Long sourceAppId, List<Long> requestIds) {
            return requestIds.stream().flatMap(id -> findByRequestId(tenantId, sourceAppId, id).stream()).toList();
        }

        private final List<FileParseGroup> saved = new ArrayList<>();
        private final List<FileParseGroupItem> replacedItems = new ArrayList<>();

        @Override
        public void save(FileParseGroup group) {
            saved.add(group);
        }

        @Override
        public List<FileParseGroup> findByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
            return saved.stream()
                    .filter(group -> group.tenantId().equals(tenantId))
                    .filter(group -> group.sourceAppId().equals(sourceAppId))
                    .filter(group -> group.requestId().equals(requestId))
                    .toList();
        }

        @Override
        public Optional<FileParseGroup> findByGroupCode(
                Long tenantId,
                Long sourceAppId,
                Long requestId,
                String groupCode
        ) {
            return saved.stream()
                    .filter(group -> group.tenantId().equals(tenantId))
                    .filter(group -> group.sourceAppId().equals(sourceAppId))
                    .filter(group -> group.requestId().equals(requestId))
                    .filter(group -> group.groupCode().equals(groupCode))
                    .findFirst();
        }

        @Override
        public boolean compareAndUpdate(FileParseGroup group, long expectedVersionNo) {
            for (int index = 0; index < saved.size(); index++) {
                FileParseGroup existing = saved.get(index);
                if (existing.groupId().equals(group.groupId())
                        && existing.tenantId().equals(group.tenantId())
                        && existing.sourceAppId().equals(group.sourceAppId())
                        && existing.requestId().equals(group.requestId())
                        && existing.groupCode().equals(group.groupCode())
                        && existing.versionNo() == expectedVersionNo) {
                    saved.set(index, group);
                    return true;
                }
            }
            return false;
        }

        @Override
        public List<FileParseGroupItem> findItemsByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
            return replacedItems.stream()
                    .filter(item -> item.tenantId().equals(tenantId))
                    .filter(item -> item.sourceAppId().equals(sourceAppId))
                    .filter(item -> item.requestId().equals(requestId))
                    .sorted(Comparator.comparingLong(FileParseGroupItem::groupId)
                            .thenComparingInt(FileParseGroupItem::itemOrder)
                            .thenComparingLong(FileParseGroupItem::groupItemId))
                    .toList();
        }

        @Override
        public void replaceGroupItems(
                Long tenantId,
                Long sourceAppId,
                Long requestId,
                Long groupId,
                List<FileParseGroupItem> items
        ) {
            replacedItems.removeIf(item -> item.tenantId().equals(tenantId)
                    && item.sourceAppId().equals(sourceAppId)
                    && item.requestId().equals(requestId)
                    && item.groupId().equals(groupId));
            replacedItems.addAll(items);
        }
    }

    private static final class InMemoryCandidateItemRepository implements FileParseCandidateItemRepository {

        @Override
        public List<FileParseCandidateItemRepository.ReadBinding> findByRequestIds(Long tenantId, Long sourceAppId, List<Long> requestIds) {
            return requestIds.stream().flatMap(id -> findByRequestId(tenantId, sourceAppId, id).stream())
                    .map(FileParseCandidateItemRepository.ReadBinding::from).toList();
        }

        private final List<FileParseCandidateItem> saved = new ArrayList<>();

        @Override
        public StateCounts countStatesByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
            throw new AssertionError("Unused repository capability: countStatesByRequestId");
        }

        @Override
        public void save(FileParseCandidateItem item) {
            saved.add(item);
        }

        @Override
        public List<FileParseCandidateItem> findByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
            return saved.stream()
                    .filter(item -> item.tenantId().equals(tenantId))
                    .filter(item -> item.sourceAppId().equals(sourceAppId))
                    .filter(item -> item.requestId().equals(requestId))
                    .toList();
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.core.workspace.FileParseCandidateItem> findById(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Long candidateItemId
    ) {
            throw new AssertionError("Unused repository capability: findById");
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.core.workspace.FileParseCandidateItem> findByIdForUpdate(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Long candidateItemId
    ) {
            throw new AssertionError("Unused repository capability: findByIdForUpdate");
        }

        @Override
        public boolean compareAndSetReviewState(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Long candidateItemId,
            long expectedVersionNo,
            String expectedCandidateDigest,
            io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState nextState,
            String updatedByType,
            Long updatedById,
            String updatedByRef,
            java.time.Instant updatedAt,
            java.util.Map<String, Object> safeSummary
    ) {
            throw new AssertionError("Unused repository capability: compareAndSetReviewState");
        }

        @Override
        public boolean compareAndSetDeletedState(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Long candidateItemId,
            long expectedVersionNo,
            String expectedCandidateDigest,
            String updatedByType,
            Long updatedById,
            String updatedByRef,
            java.time.Instant updatedAt,
            java.util.Map<String, Object> safeSummary
    ) {
            throw new AssertionError("Unused repository capability: compareAndSetDeletedState");
        }
}

    private static final class InMemoryIssueRepository implements FileParseIssueRepository {

        private final List<FileParseIssue> saved = new ArrayList<>();

        @Override
        public void save(FileParseIssue issue) {
            saved.add(issue);
        }

        @Override
        public List<FileParseIssue> findByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
            return saved.stream()
                    .filter(issue -> issue.tenantId().equals(tenantId))
                    .filter(issue -> issue.sourceAppId().equals(sourceAppId))
                    .filter(issue -> issue.requestId().equals(requestId))
                    .toList();
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.core.workspace.FileParseIssue> findLatestByRequestIds(Long tenantId, Long sourceAppId, java.util.List<Long> requestIds) {
            throw new AssertionError("Unused repository capability: findLatestByRequestIds");
        }
}

    private static final class InMemoryCheckpointRepository implements FileParseCheckpointRepository {

        private final List<FileParseCheckpoint> saved = new ArrayList<>();

        @Override
        public void save(FileParseCheckpoint checkpoint) {
            saved.add(checkpoint);
        }

        @Override
        public Optional<FileParseCheckpoint> findOpen(Long tenantId, Long sourceAppId, Long requestId) {
            return saved.stream()
                    .filter(checkpoint -> checkpoint.tenantId().equals(tenantId))
                    .filter(checkpoint -> checkpoint.sourceAppId().equals(sourceAppId))
                    .filter(checkpoint -> checkpoint.requestId().equals(requestId))
                    .filter(checkpoint -> checkpoint.state() == FileParseCheckpointState.OPEN)
                    .findFirst();
        }

        @Override
        public boolean compareAndResolveCheckpoint(
                Long tenantId,
                Long sourceAppId,
                Long checkpointId,
                long versionNo,
                FileParseCheckpointState nextState,
                String actorType,
                Long actorId,
                Instant resolvedAt,
                Map<String, Object> safeSummary
        ) {
            return false;
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.core.workspace.FileParseCheckpoint> findLatestByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
            throw new AssertionError("Unused repository capability: findLatestByRequestId");
        }

        @Override
        public Optional<FileParseCheckpoint> findLatestByType(
                Long tenantId, Long sourceAppId, Long requestId, FileParseCheckpointType checkpointType
        ) {
            throw new AssertionError("Unused repository capability: findLatestByType");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.core.workspace.FileParseCheckpoint> findLatestByRequestIds(
            Long tenantId,
            Long sourceAppId,
            java.util.List<Long> requestIds
    ) {
            throw new AssertionError("Unused repository capability: findLatestByRequestIds");
        }

        @Override
        public boolean compareAndResolveSystemCheckpoint(
            Long tenantId,
            Long sourceAppId,
            Long checkpointId,
            long versionNo,
            io.saasforge.fileparsing.core.workspace.FileParseCheckpointState nextState,
            String executionRef,
            java.time.Instant resolvedAt,
            java.util.Map<String, Object> safeSummary
    ) {
            for (int i = 0; i < saved.size(); i++) {
                FileParseCheckpoint row = saved.get(i);
                if (row.tenantId().equals(tenantId) && row.sourceAppId().equals(sourceAppId)
                        && row.checkpointId().equals(checkpointId) && row.versionNo() == versionNo
                        && row.state() == FileParseCheckpointState.OPEN) {
                    saved.set(i, new FileParseCheckpoint(row.checkpointId(), row.tenantId(), row.sourceAppId(),
                            row.requestId(), row.asyncJobId(), row.stageCode(), row.stageOrder(), row.stageAttempt(),
                            row.checkpointType(), nextState, row.checkpointPayload(), safeSummary, versionNo + 1,
                            row.deadlineAt(), row.createdByType(), row.createdById(), row.createdByRef(), row.createdAt(),
                            "SYSTEM", null, executionRef, resolvedAt));
                    return true;
                }
            }
            return false;
        }
}

    private static final class SequentialIdSupplier implements Supplier<Long> {

        private long nextId;

        private SequentialIdSupplier(long nextId) {
            this.nextId = nextId;
        }

        @Override
        public Long get() {
            return nextId++;
        }
    }
}
