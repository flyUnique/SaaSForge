package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadScope;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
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
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpoint;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointState;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import io.saasforge.fileparsing.core.workspace.FileParseInputItemState;
import io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItemRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.port.FileParseDispatchScope;
import io.saasforge.fileparsing.port.FileParseStageOutput;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseResultSnapshot;
import io.saasforge.fileparsing.port.FileParseReviewSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import org.apache.ibatis.annotations.Update;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileParsingRepositoryTest {

    private final FileParsingEntityConverter converter = new FileParsingEntityConverter(new tools.jackson.databind.json.JsonMapper());

    @Test
    void profileRepositoryUpdatesExistingProfileWhenPublishingNewVersion() {
        FileParseProfileMapper profileMapper = mock(FileParseProfileMapper.class);
        FileParseProfileVersionMapper versionMapper = mock(FileParseProfileVersionMapper.class);
        MybatisFileParseProfileRepository repository =
                new MybatisFileParseProfileRepository(profileMapper, versionMapper, converter);
        FileParseProfile profile = new FileParseProfile(
                101L,
                1L,
                "invoice",
                "Invoice",
                "invoice-handler",
                201L,
                FileParseProfile.Status.ACTIVE
        );
        FileParseProfileVersion version = profileVersion(3);
        when(profileMapper.selectRuntimeRow(any())).thenReturn(converter.toEntity(profile));
        when(profileMapper.update(isNull(), any())).thenReturn(1);

        FileParseProfileVersion stored = repository.savePublishedSnapshot(profile, version, io.saasforge.fileparsing.port.FileParseProfilePublication.system(profile.appId(), "test-profile-register"), java.time.Instant.parse("2026-10-01T00:00:00Z"));

        assertThat(stored.profileId()).isEqualTo(101L);
        assertThat(stored.profileVersionId()).isNotNull();
        verify(profileMapper, never()).insert(any(FileParseProfileEntity.class));
        ArgumentCaptor<Wrapper<FileParseProfileEntity>> profileUpdateCaptor = wrapperCaptor();
        verify(profileMapper).update(isNull(), profileUpdateCaptor.capture());
        assertThat(profileUpdateCaptor.getValue().getSqlSet()).contains("current_version_id", "status", "display_name");
        assertThat(profileUpdateCaptor.getValue().getSqlSegment()).contains("id", "app_id", "profile_code", "row_version_no");
        ArgumentCaptor<FileParseProfileVersionEntity> versionCaptor = ArgumentCaptor.forClass(FileParseProfileVersionEntity.class);
        verify(versionMapper).insert(versionCaptor.capture());
        FileParseProfileVersionEntity row = versionCaptor.getValue();
        assertThat(row.createdAt).isEqualTo(Instant.parse("2026-10-01T00:00:00Z"));
        assertThat(row.updatedAt).isEqualTo(row.createdAt);
        assertThat(row.publishedAt).isEqualTo(row.createdAt);
        assertThat(row.createdByType).isEqualTo("SYSTEM");
        assertThat(row.createdById).isNull();
        assertThat(row.createdByRef).isEqualTo("test-profile-register");
        assertThat(row.updatedByRef).isEqualTo(row.createdByRef);
        assertThat(row.publishedByRef).isEqualTo(row.createdByRef);
    }

    @Test
    void profileRepositoryFindsCurrentPublishedVersion() {
        FileParseProfileMapper profileMapper = mock(FileParseProfileMapper.class);
        FileParseProfileVersionMapper versionMapper = mock(FileParseProfileVersionMapper.class);
        MybatisFileParseProfileRepository repository =
                new MybatisFileParseProfileRepository(profileMapper, versionMapper, converter);
        FileParseProfile profile = new FileParseProfile(
                101L,
                1L,
                "invoice",
                "Invoice",
                "invoice-handler",
                202L,
                FileParseProfile.Status.ACTIVE
        );
        FileParseProfileVersion version = profileVersion(3)
                .withProfileId(101L)
                .withProfileVersionId(202L);
        when(profileMapper.selectRuntimeRow(any())).thenReturn(converter.toEntity(profile));
        when(versionMapper.selectRuntimeRow(any())).thenReturn(converter.toEntity(version));

        Optional<FileParseProfileVersion> found = repository.findCurrentPublishedVersion(1L, "invoice");

        assertThat(found).hasValueSatisfying(current -> {
            assertThat(current.profileVersionId()).isEqualTo(202L);
            assertThat(current.profileId()).isEqualTo(101L);
            assertThat(current.profileCode()).isEqualTo("invoice");
            assertThat(current.versionNo()).isEqualTo(3);
            assertThat(current.status()).isEqualTo(FileParseProfileVersion.Status.PUBLISHED);
        });
        ArgumentCaptor<Wrapper<FileParseProfileEntity>> profileQueryCaptor = wrapperCaptor();
        verify(profileMapper).selectRuntimeRow(profileQueryCaptor.capture());
        assertThat(profileQueryCaptor.getValue().getSqlSegment())
                .contains("app_id", "profile_code", "status");
        ArgumentCaptor<Wrapper<FileParseProfileVersionEntity>> versionQueryCaptor = wrapperCaptor();
        verify(versionMapper).selectRuntimeRow(versionQueryCaptor.capture());
        assertThat(versionQueryCaptor.getValue().getSqlSegment())
                .contains("app_id", "profile_id", "id", "status");
    }

    @Test
    void profileRepositoryFindsVersionByIdWithinAppAndRestoresProfileCode() {
        FileParseProfileMapper profileMapper = mock(FileParseProfileMapper.class);
        FileParseProfileVersionMapper versionMapper = mock(FileParseProfileVersionMapper.class);
        MybatisFileParseProfileRepository repository =
                new MybatisFileParseProfileRepository(profileMapper, versionMapper, converter);
        FileParseProfile profile = new FileParseProfile(
                101L,
                1L,
                "invoice",
                "Invoice",
                "invoice-handler",
                202L,
                FileParseProfile.Status.ACTIVE
        );
        FileParseProfileVersion version = profileVersion(3)
                .withProfileId(101L)
                .withProfileVersionId(202L);
        when(versionMapper.selectRuntimeRow(any())).thenReturn(converter.toEntity(version));
        when(profileMapper.selectRuntimeRow(any())).thenReturn(converter.toEntity(profile));

        Optional<FileParseProfileVersion> found = repository.findVersionById(1L, 202L);

        assertThat(found).hasValueSatisfying(current -> {
            assertThat(current.profileVersionId()).isEqualTo(202L);
            assertThat(current.profileId()).isEqualTo(101L);
            assertThat(current.profileCode()).isEqualTo("invoice");
        });
        ArgumentCaptor<Wrapper<FileParseProfileVersionEntity>> versionQueryCaptor = wrapperCaptor();
        verify(versionMapper).selectRuntimeRow(versionQueryCaptor.capture());
        assertThat(versionQueryCaptor.getValue().getSqlSegment()).contains("app_id", "id");
        ArgumentCaptor<Wrapper<FileParseProfileEntity>> profileQueryCaptor = wrapperCaptor();
        verify(profileMapper).selectRuntimeRow(profileQueryCaptor.capture());
        assertThat(profileQueryCaptor.getValue().getSqlSegment()).contains("app_id", "id");
    }

    @Test
    void requestRepositoryScopesQueriesByTenantAndSourceAppAndUsesOptimisticCas() {
        FileParseRequestMapper mapper = mock(FileParseRequestMapper.class);
        MybatisFileParseRequestRepository repository = new MybatisFileParseRequestRepository(
                mapper,
                converter
        );
        when(mapper.update(isNull(), any())).thenReturn(1);

        repository.findById(7L, 1L, 301L);
        boolean updated = repository.compareAndSetStatus(
                7L,
                1L,
                301L,
                4L,
                FileParseRequestStatus.ACCEPTED,
                Instant.parse("2026-08-24T00:00:00Z")
        );

        assertThat(updated).isTrue();
        ArgumentCaptor<Wrapper<FileParseRequestEntity>> queryCaptor = wrapperCaptor();
        verify(mapper).selectOne(queryCaptor.capture());
        assertThat(queryCaptor.getValue().getSqlSegment())
                .contains("tenant_id", "source_app_id", "id");
        ArgumentCaptor<Wrapper<FileParseRequestEntity>> updateCaptor = wrapperCaptor();
        verify(mapper).update(isNull(), updateCaptor.capture());
        assertThat(updateCaptor.getValue().getSqlSet())
                .contains("status", "version_no", "terminal_at");
        assertThat(updateCaptor.getValue().getSqlSegment())
                .contains("tenant_id", "source_app_id", "id", "version_no");
    }

    @Test
    void requestRepositoryRequiresCheckpointOnlyForWaitingConfirmationCas() {
        FileParseRequestMapper mapper = mock(FileParseRequestMapper.class);
        MybatisFileParseRequestRepository repository = new MybatisFileParseRequestRepository(mapper, converter);

        assertThatThrownBy(() -> repository.compareAndSetStatus(
                7L, 1L, 301L, 4L, FileParseRequestStatus.WAITING_CONFIRMATION, null, Instant.now()
        )).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("activeCheckpointId");
        assertThatThrownBy(() -> repository.compareAndSetStatus(
                7L, 1L, 301L, 4L, FileParseRequestStatus.PROCESSING, 801L, Instant.now()
        )).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("activeCheckpointId");

        when(mapper.update(isNull(), any())).thenReturn(1);
        assertThat(repository.compareAndSetStatus(
                7L, 1L, 301L, 4L, FileParseRequestStatus.WAITING_CONFIRMATION, 801L, Instant.now()
        )).isTrue();
        ArgumentCaptor<Wrapper<FileParseRequestEntity>> updateCaptor = wrapperCaptor();
        verify(mapper).update(isNull(), updateCaptor.capture());
        assertThat(updateCaptor.getValue().getSqlSet()).contains("active_checkpoint_id");
    }

    @Test
    void requestRepositoryCasPersistsCurrentStageAndCheckpointTogether() {
        FileParseRequestMapper mapper = mock(FileParseRequestMapper.class);
        MybatisFileParseRequestRepository repository = new MybatisFileParseRequestRepository(mapper, converter);
        when(mapper.update(isNull(), any())).thenReturn(1);

        assertThat(repository.compareAndSetState(
                7L,
                1L,
                301L,
                4L,
                FileParseRequestStatus.PROCESSING,
                FileParseStageCode.EXTRACT,
                null,
                Instant.parse("2026-08-24T00:00:00Z")
        )).isTrue();

        ArgumentCaptor<Wrapper<FileParseRequestEntity>> updateCaptor = wrapperCaptor();
        verify(mapper).update(isNull(), updateCaptor.capture());
        assertThat(updateCaptor.getValue().getSqlSet())
                .contains("current_stage_code", "active_checkpoint_id", "version_no", "status");
        assertThat(updateCaptor.getValue().getSqlSegment())
                .contains("tenant_id", "source_app_id", "id", "version_no");
    }

    @Test
    void requestRepositoryMarksCandidateReadyAtForPartiallyReadyCas() {
        FileParseRequestMapper mapper = mock(FileParseRequestMapper.class);
        MybatisFileParseRequestRepository repository = new MybatisFileParseRequestRepository(mapper, converter);
        when(mapper.update(isNull(), any())).thenReturn(1);

        assertThat(repository.compareAndSetState(
                7L, 1L, 301L, 4L, FileParseRequestStatus.PARTIALLY_READY,
                FileParseStageCode.BUILD_CANDIDATE, null, Instant.parse("2026-08-24T00:00:00Z")
        )).isTrue();

        ArgumentCaptor<Wrapper<FileParseRequestEntity>> updateCaptor = wrapperCaptor();
        verify(mapper).update(isNull(), updateCaptor.capture());
        assertThat(updateCaptor.getValue().getSqlSet()).contains("candidate_ready_at");
    }

    @Test
    void requestRepositoryResetForRetryClearsTerminalState() {
        FileParseRequestMapper mapper = mock(FileParseRequestMapper.class);
        MybatisFileParseRequestRepository repository = new MybatisFileParseRequestRepository(mapper, converter);
        when(mapper.update(isNull(), any())).thenReturn(1);

        assertThat(repository.resetForRetry(7L, 1L, 301L, 4L, Instant.parse("2026-08-24T00:00:00Z")))
                .isTrue();

        ArgumentCaptor<Wrapper<FileParseRequestEntity>> updateCaptor = wrapperCaptor();
        verify(mapper).update(isNull(), updateCaptor.capture());
        assertThat(updateCaptor.getValue().getSqlSet())
                .contains("status", "version_no", "current_stage_code", "active_checkpoint_id")
                .contains("candidate_ready_at", "terminal_at");
        assertThat(updateCaptor.getValue().getSqlSegment())
                .contains("tenant_id", "source_app_id", "id", "version_no");
    }

    @Test
    void requestRepositoryMarksDetailStatusWithSkipLockedUpdate() {
        FileParseRequestMapper mapper = mock(FileParseRequestMapper.class);
        MybatisFileParseRequestRepository repository = new MybatisFileParseRequestRepository(mapper, converter);
        when(mapper.markDetailStatusRevealedIfUnlocked(7L, 1L, 301L)).thenReturn(1);

        assertThat(repository.markDetailStatusRevealed(7L, 1L, 301L)).isTrue();

        verify(mapper).markDetailStatusRevealedIfUnlocked(7L, 1L, 301L);
        verify(mapper, never()).update(isNull(), any());
    }

    @Test
    void requestMapperDetailStatusRevealSqlDoesNotWaitOnLockedRequestRows() throws NoSuchMethodException {
        Method method = FileParseRequestMapper.class.getMethod(
                "markDetailStatusRevealedIfUnlocked",
                Long.class,
                Long.class,
                Long.class
        );

        String sql = String.join("\n", method.getAnnotation(Update.class).value()).toLowerCase();
        assertThat(sql)
                .contains("detail_status_revealed = true")
                .contains("for update skip locked")
                .contains("tenant_id = #{tenantid}")
                .contains("source_app_id = #{sourceappid}")
                .contains("id = #{requestid}");
    }

    @Test
    void requestRepositoryAppliesBusinessScopeBeforeCountAndPage() {
        FileParseRequestMapper mapper = mock(FileParseRequestMapper.class);
        MybatisFileParseRequestRepository repository = new MybatisFileParseRequestRepository(mapper, converter);
        FileParseRequestSnapshot request = requestSnapshot();
        when(mapper.selectCount(any())).thenReturn(1L);
        when(mapper.selectList(any())).thenReturn(List.of(converter.toRequestEntity(request)));

        long total = repository.countByScope(
                7L,
                1L,
                "invoice",
                "INV",
                FileParseBusinessReadScope.only(Set.of("9001"))
        );
        List<FileParseRequestSnapshot> page = repository.pageByScope(
                7L,
                1L,
                "invoice",
                "INV",
                FileParseBusinessReadScope.only(Set.of("9001")),
                0,
                20
        );

        assertThat(total).isEqualTo(1);
        assertThat(page).containsExactly(request);
        ArgumentCaptor<Wrapper<FileParseRequestEntity>> countCaptor = wrapperCaptor();
        verify(mapper).selectCount(countCaptor.capture());
        assertThat(countCaptor.getValue().getSqlSegment())
                .contains("tenant_id", "source_app_id", "profile_code", "biz_id", "input_file_code");
        ArgumentCaptor<Wrapper<FileParseRequestEntity>> pageCaptor = wrapperCaptor();
        verify(mapper).selectList(pageCaptor.capture());
        assertThat(pageCaptor.getValue().getSqlSegment())
                .contains("tenant_id", "source_app_id", "profile_code", "biz_id");
        assertThat(pageCaptor.getValue().getSqlSegment()).contains("LIMIT 20 OFFSET 0");
    }

    @Test
    void requestRepositoryAppliesExactBizIdFilterWhenListingRequests() {
        FileParseRequestMapper mapper = mock(FileParseRequestMapper.class);
        MybatisFileParseRequestRepository repository = new MybatisFileParseRequestRepository(mapper, converter);
        FileParseRequestSnapshot request = requestSnapshot();
        List<FileParseRequestStatus> statuses = List.of(FileParseRequestStatus.CANDIDATE_READY);
        when(mapper.selectCount(any())).thenReturn(1L);
        when(mapper.selectList(any())).thenReturn(List.of(converter.toRequestEntity(request)));

        long total = repository.countByScope(
                7L,
                1L,
                "app-b.bank-statement.v1",
                null,
                "BOOK-1",
                FileParseBusinessReadScope.all(),
                statuses
        );
        List<FileParseRequestSnapshot> page = repository.pageByScope(
                7L,
                1L,
                "app-b.bank-statement.v1",
                null,
                "BOOK-1",
                FileParseBusinessReadScope.all(),
                statuses,
                0,
                20
        );

        assertThat(total).isEqualTo(1);
        assertThat(page).containsExactly(request);
        ArgumentCaptor<Wrapper<FileParseRequestEntity>> countCaptor = wrapperCaptor();
        verify(mapper).selectCount(countCaptor.capture());
        assertThat(countCaptor.getValue().getSqlSegment())
                .contains("tenant_id", "source_app_id", "profile_code", "status", "biz_id")
                .doesNotContain("input_file_code");
        ArgumentCaptor<Wrapper<FileParseRequestEntity>> pageCaptor = wrapperCaptor();
        verify(mapper).selectList(pageCaptor.capture());
        assertThat(pageCaptor.getValue().getSqlSegment())
                .contains("tenant_id", "source_app_id", "profile_code", "status", "biz_id")
                .doesNotContain("input_file_code")
                .contains("LIMIT 20 OFFSET 0");
    }

    @Test
    void requestRepositorySavesFullCreationSnapshot() {
        FileParseRequestMapper mapper = mock(FileParseRequestMapper.class);
        MybatisFileParseRequestRepository repository = new MybatisFileParseRequestRepository(mapper, converter);
        FileParseRequestSnapshot request = requestSnapshot();

        repository.save(request);

        ArgumentCaptor<FileParseRequestEntity> entityCaptor = ArgumentCaptor.forClass(FileParseRequestEntity.class);
        verify(mapper).insert(entityCaptor.capture());
        assertThat(entityCaptor.getValue().tenantId).isEqualTo(7L);
        assertThat(entityCaptor.getValue().sourceAppId).isEqualTo(1L);
        assertThat(entityCaptor.getValue().profileVersionId).isEqualTo(201L);
        assertThat(entityCaptor.getValue().inputFileCode).isEqualTo("F001");
        assertThat(entityCaptor.getValue().asyncJobId).isEqualTo(401L);
        assertThat(entityCaptor.getValue().status).isEqualTo("CREATED");
    }

    @Test
    void requestRepositoryFindsFullSnapshotByIdempotencyKey() {
        FileParseRequestMapper mapper = mock(FileParseRequestMapper.class);
        MybatisFileParseRequestRepository repository = new MybatisFileParseRequestRepository(mapper, converter);
        FileParseRequestSnapshot request = requestSnapshot();
        when(mapper.selectOne(any())).thenReturn(converter.toRequestEntity(request));

        Optional<FileParseRequestSnapshot> found = repository.findSnapshotByIdempotencyKey(
                7L,
                1L,
                "invoice",
                "idem-1"
        );

        assertThat(found).contains(request);
        ArgumentCaptor<Wrapper<FileParseRequestEntity>> queryCaptor = wrapperCaptor();
        verify(mapper).selectOne(queryCaptor.capture());
        assertThat(queryCaptor.getValue().getSqlSegment())
                .contains("tenant_id", "source_app_id", "profile_code", "idempotency_key");
    }

    @Test
    void stageReceiptRepositoryPersistsAndClaimsFullSnapshots() {
        FileParseStageReceiptMapper mapper = mock(FileParseStageReceiptMapper.class);
        MybatisFileParseStageReceiptRepository repository = new MybatisFileParseStageReceiptRepository(mapper, converter);
        FileParseStageReceiptSnapshot receipt = receiptSnapshot();
        when(mapper.claimDispatchPending(7L, 1L, 10))
                .thenReturn(List.of(converter.toStageReceiptEntity(receipt)));

        repository.save(receipt);
        List<FileParseStageReceiptSnapshot> claimed = repository.claimDispatchPending(7L, 1L, 10);
        when(mapper.selectLatestByRequestId(7L, 1L, 301L)).thenReturn(converter.toStageReceiptEntity(receipt));
        Optional<FileParseStageReceiptSnapshot> latest = repository.findLatestByRequestId(7L, 1L, 301L);

        ArgumentCaptor<FileParseStageReceiptEntity> entityCaptor =
                ArgumentCaptor.forClass(FileParseStageReceiptEntity.class);
        verify(mapper).insert(entityCaptor.capture());
        assertThat(entityCaptor.getValue().executionTarget).isEqualTo("MANAGED_FUNCTION");
        assertThat(entityCaptor.getValue().safeMetrics).contains("pageCount");
        assertThat(claimed).containsExactly(receipt);
        assertThat(latest).contains(receipt);
        verify(mapper).selectLatestByRequestId(7L, 1L, 301L);
    }

    @Test
    void stageReceiptRepositoryFindsDispatchPendingScopes() {
        FileParseStageReceiptMapper mapper = mock(FileParseStageReceiptMapper.class);
        MybatisFileParseStageReceiptRepository repository = new MybatisFileParseStageReceiptRepository(mapper, converter);
        List<FileParseDispatchScope> scopes = List.of(
                new FileParseDispatchScope(7L, 1L),
                new FileParseDispatchScope(8L, 2L)
        );
        when(mapper.findDispatchPendingScopes(10)).thenReturn(scopes);

        List<FileParseDispatchScope> found = repository.findDispatchPendingScopes(10);

        assertThat(found).containsExactlyElementsOf(scopes);
        verify(mapper).findDispatchPendingScopes(10);
        assertThatThrownBy(() -> repository.findDispatchPendingScopes(0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("limit must be positive");
    }

    @Test
    void stageReceiptRepositoryCompletesPreparedThroughJsonbAwareMapperSql() {
        FileParseStageReceiptMapper mapper = mock(FileParseStageReceiptMapper.class);
        MybatisFileParseStageReceiptRepository repository = new MybatisFileParseStageReceiptRepository(mapper, converter);
        Instant completedAt = Instant.parse("2026-09-01T00:10:00Z");
        when(mapper.completePrepared(
                eq(7L),
                eq(1L),
                eq(601L),
                eq(0L),
                eq(FileParseStageReceiptStatus.SUCCEEDED.name()),
                eq("digest-1"),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                eq(null),
                eq(false),
                eq(completedAt)
        )).thenReturn(1);

        boolean completed = repository.completePrepared(
                7L,
                1L,
                601L,
                0L,
                FileParseStageReceiptStatus.SUCCEEDED,
                "digest-1",
                Map.of("file", "F001"),
                Map.of("pageCount", 2),
                null,
                false,
                completedAt
        );

        assertThat(completed).isTrue();
        ArgumentCaptor<String> outputArtifactRefsCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> safeMetricsCaptor = ArgumentCaptor.forClass(String.class);
        verify(mapper).completePrepared(
                eq(7L),
                eq(1L),
                eq(601L),
                eq(0L),
                eq(FileParseStageReceiptStatus.SUCCEEDED.name()),
                eq("digest-1"),
                outputArtifactRefsCaptor.capture(),
                safeMetricsCaptor.capture(),
                eq(null),
                eq(false),
                eq(completedAt)
        );
        assertThat(outputArtifactRefsCaptor.getValue()).contains("\"file\":\"F001\"");
        assertThat(safeMetricsCaptor.getValue()).contains("\"pageCount\":2");
    }

    @Test
    void stageReceiptRepositoryResolvesHumanConfirmationAsStageBoundary() {
        FileParseStageReceiptMapper mapper = mock(FileParseStageReceiptMapper.class);
        MybatisFileParseStageReceiptRepository repository = new MybatisFileParseStageReceiptRepository(mapper, converter);
        Instant completedAt = Instant.parse("2026-09-01T00:10:00Z");
        when(mapper.resolveWaitingConfirmation(
                7L,
                1L,
                301L,
                401L,
                FileParseStageCode.PREPROCESS.name(),
                2,
                3,
                FileParseStageReceiptStatus.SUCCEEDED.name(),
                completedAt
        )).thenReturn(1);

        boolean resolved = repository.resolveWaitingConfirmation(
                7L,
                1L,
                301L,
                401L,
                FileParseStageCode.PREPROCESS,
                2,
                3,
                FileParseStageReceiptStatus.SUCCEEDED,
                completedAt
        );

        assertThat(resolved).isTrue();
        verify(mapper).resolveWaitingConfirmation(
                7L,
                1L,
                301L,
                401L,
                FileParseStageCode.PREPROCESS.name(),
                2,
                3,
                FileParseStageReceiptStatus.SUCCEEDED.name(),
                completedAt
        );
        assertThatThrownBy(() -> repository.resolveWaitingConfirmation(
                7L,
                1L,
                301L,
                401L,
                FileParseStageCode.PREPROCESS,
                2,
                3,
                FileParseStageReceiptStatus.FAILED,
                completedAt
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("succeeded or cancelled");
    }

    @Test
    void stageReceiptRepositoryPersistsJsonOutputWithGenerationFence() {
        FileParseStageReceiptMapper mapper = mock(FileParseStageReceiptMapper.class);
        MybatisFileParseStageReceiptRepository repository = new MybatisFileParseStageReceiptRepository(mapper, converter);
        String digest = "a".repeat(64);
        FileParseStageOutput output = new FileParseStageOutput(
                "{\"value\":\"sample\"}",
                digest,
                "file-parse-stage-output/v1",
                Map.of("profileVersionId", "201"),
                4L,
                2
        );
        when(mapper.saveStageOutput(
                eq(7L), eq(1L), eq(601L), eq(3L), eq(4L), eq(2),
                eq("{\"value\":\"sample\"}"), eq(digest),
                eq("file-parse-stage-output/v1"), org.mockito.ArgumentMatchers.anyString()
        )).thenReturn(1);

        repository.saveStageOutput(7L, 1L, 601L, 3L, output);

        ArgumentCaptor<String> safeContextCaptor = ArgumentCaptor.forClass(String.class);
        verify(mapper).saveStageOutput(
                eq(7L), eq(1L), eq(601L), eq(3L), eq(4L), eq(2),
                eq("{\"value\":\"sample\"}"), eq(digest),
                eq("file-parse-stage-output/v1"), safeContextCaptor.capture()
        );
        assertThat(safeContextCaptor.getValue()).contains("\"profileVersionId\":\"201\"");
    }

    @Test
    void resultRepositoryPersistsAndScopesReads() {
        FileParseResultMapper resultMapper = mock(FileParseResultMapper.class);
        MybatisFileParseResultRepository resultRepository =
                new MybatisFileParseResultRepository(resultMapper, converter);
        FileParseResultSnapshot result = resultSnapshot();
        when(resultMapper.selectOne(any())).thenReturn(converter.toResultEntity(result));

        resultRepository.save(result);
        Optional<FileParseResultSnapshot> foundResult = resultRepository.findByRequestId(7L, 1L, 301L);

        verify(resultMapper).insert(any(FileParseResultEntity.class));
        assertThat(foundResult).contains(result);
        ArgumentCaptor<Wrapper<FileParseResultEntity>> resultQueryCaptor = wrapperCaptor();
        verify(resultMapper).selectOne(resultQueryCaptor.capture());
        assertThat(resultQueryCaptor.getValue().getSqlSegment()).contains("tenant_id", "source_app_id", "request_id");
    }

    @Test
    void reviewRepositoryFindsCandidateItemReviewWithinScope() {
        FileParseReviewMapper reviewMapper = mock(FileParseReviewMapper.class);
        MybatisFileParseReviewRepository reviewRepository =
                new MybatisFileParseReviewRepository(reviewMapper, converter);
        FileParseReviewSnapshot review = candidateItemReviewSnapshot();
        when(reviewMapper.selectOne(any())).thenReturn(converter.toReviewEntity(review));

        Optional<FileParseReviewSnapshot> foundReview = reviewRepository.findByCandidateItemId(7L, 1L, 301L, 901L);

        assertThat(foundReview).contains(review);
        ArgumentCaptor<Wrapper<FileParseReviewEntity>> reviewQueryCaptor = wrapperCaptor();
        verify(reviewMapper).selectOne(reviewQueryCaptor.capture());
        assertThat(reviewQueryCaptor.getValue().getSqlSegment())
                .contains("tenant_id", "source_app_id", "request_id", "candidate_item_id");
    }

    @Test
    void candidateItemRepositoryUsesScopedDigestAndVersionForReviewStateCas() {
        FileParseCandidateItemMapper mapper = mock(FileParseCandidateItemMapper.class);
        MybatisFileParseCandidateItemRepository repository =
                new MybatisFileParseCandidateItemRepository(
                        mapper,
                        converter,
                        new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(new tools.jackson.databind.json.JsonMapper())
                );
        when(mapper.update(isNull(), any())).thenReturn(1);

        boolean updated = repository.compareAndSetReviewState(
                7L,
                1L,
                301L,
                901L,
                4L,
                "abcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcd",
                FileParseCandidateItemState.ACCEPTED,
                "SYS_USER",
                501L,
                null,
                Instant.parse("2026-08-24T00:00:00Z"),
                Map.of("review", Map.of("decision", "ACCEPTED"))
        );

        assertThat(updated).isTrue();
        ArgumentCaptor<Wrapper<FileParseCandidateItemEntity>> updateCaptor = wrapperCaptor();
        verify(mapper).update(isNull(), updateCaptor.capture());
        assertThat(updateCaptor.getValue().getSqlSet()).contains(
                "state",
                "safe_summary",
                "cast(",
                "as jsonb",
                "version_no",
                "updated_by_type",
                "updated_by_id",
                "updated_by_ref",
                "updated_at"
        );
        assertThat(updateCaptor.getValue().getSqlSegment()).contains(
                "tenant_id",
                "source_app_id",
                "request_id",
                "candidate_item_id",
                "version_no",
                "candidate_digest",
                "state"
        );
    }

    @Test
    void candidateItemRepositoryAllowsDeletingDraftReadyAndFailedItems() {
        FileParseCandidateItemMapper mapper = mock(FileParseCandidateItemMapper.class);
        MybatisFileParseCandidateItemRepository repository =
                new MybatisFileParseCandidateItemRepository(
                        mapper,
                        converter,
                        new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(new tools.jackson.databind.json.JsonMapper())
                );
        when(mapper.update(isNull(), any())).thenReturn(1);

        boolean updated = repository.compareAndSetDeletedState(
                7L,
                1L,
                301L,
                901L,
                4L,
                "abcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcd",
                "SYS_USER",
                501L,
                null,
                Instant.parse("2026-08-24T00:00:00Z"),
                Map.of("deletion", Map.of("actorId", "501"))
        );

        assertThat(updated).isTrue();
        ArgumentCaptor<Wrapper<FileParseCandidateItemEntity>> updateCaptor = wrapperCaptor();
        verify(mapper).update(isNull(), updateCaptor.capture());
        @SuppressWarnings("unchecked")
        var update = (com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<FileParseCandidateItemEntity>)
                updateCaptor.getValue();
        assertThat(update.getSqlSegment()).contains("state");
        assertThat(update.getParamNameValuePairs().values())
                .contains(FileParseCandidateItemState.DRAFT.name())
                .contains(FileParseCandidateItemState.READY.name())
                .contains(FileParseCandidateItemState.FAILED.name());
    }

    @Test
    void candidateItemRepositoryPersistsDirectJsonAndValidatesDigestOnRead() throws Exception {
        ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();
        FileParseCandidateItemMapper mapper = mock(FileParseCandidateItemMapper.class);
        MybatisFileParseCandidateItemRepository repository = new MybatisFileParseCandidateItemRepository(
                mapper,
                converter,
                new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(objectMapper)
        );
        var payload = objectMapper.createObjectNode().put("accountNo", "12345678");
        FileParseCandidateItem item = new FileParseCandidateItem(
                901L, 7L, 1L, 301L, 201L, null, 801L, "statement-1", "v1", payload,
                CanonicalJson.sha256Hex(payload), 92, 0, 0, FileParseCandidateItemState.READY,
                Map.of("accountTail", "5678"), 0L, "SYSTEM", null, "job:401",
                Instant.parse("2026-08-24T00:00:00Z"), "SYSTEM", null, "job:401",
                Instant.parse("2026-08-24T00:00:00Z"), null
        );
        ArgumentCaptor<FileParseCandidateItemEntity> entityCaptor =
                ArgumentCaptor.forClass(FileParseCandidateItemEntity.class);

        repository.save(item);

        verify(mapper).insert(entityCaptor.capture());
        FileParseCandidateItemEntity stored = entityCaptor.getValue();
        assertThat(stored.profileVersionId).isEqualTo(201L);
        assertThat(objectMapper.readTree(stored.candidatePayload)).isEqualTo(payload);

        when(mapper.selectOne(any())).thenReturn(stored);
        assertThat(repository.findById(7L, 1L, 301L, 901L)).contains(item);
        stored.candidatePayload = "{\"accountNo\":\"changed\"}";
        assertThatThrownBy(() -> repository.findById(7L, 1L, 301L, 901L))
                .isInstanceOf(IllegalStateException.class).hasMessage("file parse candidate payload digest mismatch");
    }

    @Test
    void stageReceiptMapperExposesSkipLockedClaimSql() throws Exception {
        String mapperSource = java.nio.file.Files.readString(java.nio.file.Path.of(
                "src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/FileParseStageReceiptMapper.java"
        ));

        assertThat(mapperSource.toLowerCase())
                .contains("for update skip locked")
                .contains("output_artifact_refs = cast(#{outputartifactrefsjson} as jsonb)")
                .contains("safe_metrics = cast(#{safemetricsjson} as jsonb)")
                .contains("output_payload = cast(#{payload} as jsonb)")
                .contains("request_generation = #{requestgeneration}")
                .contains("from file_parse_request request");
    }

    @Test
    void workspaceRepositoriesNeverCrossTenantOrSourceApp() {
        FileParseInputItemMapper inputItemMapper = mock(FileParseInputItemMapper.class);
        MybatisFileParseInputItemRepository inputItems =
                new MybatisFileParseInputItemRepository(inputItemMapper, converter);
        FileParseInputItem item = inputItem(1000L, 100L, 10L);
        when(inputItemMapper.selectList(any())).thenReturn(List.of(converter.toInputItemEntity(item)));

        inputItems.save(item);
        List<FileParseInputItem> found = inputItems.findByRequestId(100L, 10L, 1L);

        assertThat(found).extracting(FileParseInputItem::inputItemId).containsExactly(1000L);
        ArgumentCaptor<Wrapper<FileParseInputItemEntity>> queryCaptor = wrapperCaptor();
        verify(inputItemMapper).selectList(queryCaptor.capture());
        assertThat(queryCaptor.getValue().getSqlSegment())
                .contains("tenant_id", "source_app_id", "request_id");
        assertThatThrownBy(() -> inputItems.findByRequestId(null, 100L, 10L))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void artifactRelationRepositoryRejectsArtifactsOutsideRelationRequest() {
        FileParseArtifactMapper artifactMapper = mock(FileParseArtifactMapper.class);
        FileParseArtifactRelationMapper relationMapper = mock(FileParseArtifactRelationMapper.class);
        MybatisFileParseArtifactRelationRepository artifactRelations =
                new MybatisFileParseArtifactRelationRepository(relationMapper, artifactMapper, converter);
        when(artifactMapper.selectOne(any()))
                .thenReturn(converter.toArtifactEntity(artifact(2001L, 100L, 10L, 1L)))
                .thenReturn(converter.toArtifactEntity(artifact(2002L, 100L, 10L, 2L)));

        assertThatThrownBy(() -> artifactRelations.save(crossRequestRelation()))
                .isInstanceOf(IllegalArgumentException.class);
        verify(relationMapper, never()).insert(any(FileParseArtifactRelationEntity.class));
    }

    @Test
    void checkpointRepositoryFindsOpenCheckpointWithinScope() {
        FileParseCheckpointMapper checkpointMapper = mock(FileParseCheckpointMapper.class);
        MybatisFileParseCheckpointRepository checkpoints =
                new MybatisFileParseCheckpointRepository(checkpointMapper, converter);
        FileParseCheckpoint openCheckpoint = openCheckpoint();
        when(checkpointMapper.selectOne(any())).thenReturn(converter.toCheckpointEntity(openCheckpoint));

        assertThat(checkpoints.findOpen(100L, 10L, 1L)).contains(openCheckpoint);
        ArgumentCaptor<Wrapper<FileParseCheckpointEntity>> queryCaptor = wrapperCaptor();
        verify(checkpointMapper).selectOne(queryCaptor.capture());
        assertThat(queryCaptor.getValue().getSqlSegment())
                .contains("tenant_id", "source_app_id", "request_id", "state");
    }

    @Test
    void groupRepositoryFindsGroupByScopedGroupCode() {
        FileParseGroupMapper groupMapper = mock(FileParseGroupMapper.class);
        FileParseGroupItemMapper groupItemMapper = mock(FileParseGroupItemMapper.class);
        FileParseArtifactMapper artifactMapper = mock(FileParseArtifactMapper.class);
        MybatisFileParseGroupRepository groups = new MybatisFileParseGroupRepository(
                groupMapper, groupItemMapper, artifactMapper, converter
        );
        FileParseGroup group = group(3001L, 100L, 10L, 1L);
        when(groupMapper.selectOne(any())).thenReturn(converter.toGroupEntity(group));

        Optional<FileParseGroup> found = groups.findByGroupCode(100L, 10L, 1L, "group-1");

        assertThat(found).contains(group);
        ArgumentCaptor<Wrapper<FileParseGroupEntity>> queryCaptor = wrapperCaptor();
        verify(groupMapper).selectOne(queryCaptor.capture());
        assertThat(queryCaptor.getValue().getSqlSegment())
                .contains("tenant_id", "source_app_id", "request_id", "group_code");
    }

    @Test
    void groupRepositoryCompareAndUpdateUsesScopedOptimisticUpdate() {
        FileParseGroupMapper groupMapper = mock(FileParseGroupMapper.class);
        FileParseGroupItemMapper groupItemMapper = mock(FileParseGroupItemMapper.class);
        FileParseArtifactMapper artifactMapper = mock(FileParseArtifactMapper.class);
        MybatisFileParseGroupRepository groups = new MybatisFileParseGroupRepository(
                groupMapper, groupItemMapper, artifactMapper, converter
        );
        FileParseGroup updated = new FileParseGroup(
                3001L,
                100L,
                10L,
                1L,
                "group-1",
                "bank-statement",
                2,
                io.saasforge.fileparsing.core.workspace.FileParseGroupState.CONFIRMED,
                new BigDecimal("0.95"),
                Map.of("pageCount", 2),
                1L,
                "SYSTEM",
                null,
                "job:401",
                Instant.parse("2026-09-01T00:00:00Z"),
                "SYSTEM",
                null,
                "stage:receipt-2",
                Instant.parse("2026-09-01T00:05:00Z")
        );
        when(groupMapper.compareAndUpdate(any(FileParseGroupEntity.class), eq(0L))).thenReturn(1);

        boolean updatedOne = groups.compareAndUpdate(updated, 0L);

        assertThat(updatedOne).isTrue();
        ArgumentCaptor<FileParseGroupEntity> entityCaptor = ArgumentCaptor.forClass(FileParseGroupEntity.class);
        verify(groupMapper).compareAndUpdate(entityCaptor.capture(), eq(0L));
        FileParseGroupEntity entity = entityCaptor.getValue();
        assertThat(entity.tenantId).isEqualTo(100L);
        assertThat(entity.sourceAppId).isEqualTo(10L);
        assertThat(entity.requestId).isEqualTo(1L);
        assertThat(entity.groupId).isEqualTo(3001L);
        assertThat(entity.groupCode).isEqualTo("group-1");
        assertThat(entity.safeSummary).isEqualTo("{\"pageCount\":2}");
        assertThat(entity.versionNo).isEqualTo(1L);
    }

    @Test
    void groupMapperCompareAndUpdateSqlPreservesJsonbAndScopedOptimisticContract() throws NoSuchMethodException {
        Method method = FileParseGroupMapper.class.getMethod(
                "compareAndUpdate",
                FileParseGroupEntity.class,
                long.class
        );

        String sql = String.join("\n", method.getAnnotation(Update.class).value());
        assertThat(sql).contains(
                "safe_summary = cast(#{entity.safeSummary} as jsonb)",
                "tenant_id = #{entity.tenantId}",
                "source_app_id = #{entity.sourceAppId}",
                "request_id = #{entity.requestId}",
                "group_id = #{entity.groupId}",
                "group_code = #{entity.groupCode}",
                "version_no = #{expectedVersionNo}"
        );
    }

    @Test
    void groupRepositoryRejectsGroupOutsideReplacementRequest() {
        FileParseGroupMapper groupMapper = mock(FileParseGroupMapper.class);
        FileParseGroupItemMapper groupItemMapper = mock(FileParseGroupItemMapper.class);
        FileParseArtifactMapper artifactMapper = mock(FileParseArtifactMapper.class);
        MybatisFileParseGroupRepository groups = new MybatisFileParseGroupRepository(
                groupMapper, groupItemMapper, artifactMapper, converter
        );
        when(groupMapper.selectOne(any())).thenReturn(converter.toGroupEntity(group(3001L, 100L, 10L, 2L)));

        assertThatThrownBy(() -> groups.replaceGroupItems(100L, 10L, 1L, 3001L, List.of(groupItem(2001L))))
                .isInstanceOf(IllegalArgumentException.class);
        verify(groupItemMapper, never()).delete(any());
        verify(groupItemMapper, never()).insert(any(FileParseGroupItemEntity.class));
    }

    @Test
    void groupRepositoryRejectsArtifactOutsideReplacementRequest() {
        FileParseGroupMapper groupMapper = mock(FileParseGroupMapper.class);
        FileParseGroupItemMapper groupItemMapper = mock(FileParseGroupItemMapper.class);
        FileParseArtifactMapper artifactMapper = mock(FileParseArtifactMapper.class);
        MybatisFileParseGroupRepository groups = new MybatisFileParseGroupRepository(
                groupMapper, groupItemMapper, artifactMapper, converter
        );
        when(groupMapper.selectOne(any())).thenReturn(converter.toGroupEntity(group(3001L, 100L, 10L, 1L)));
        when(artifactMapper.selectOne(any())).thenReturn(converter.toArtifactEntity(artifact(2001L, 100L, 10L, 2L)));

        assertThatThrownBy(() -> groups.replaceGroupItems(100L, 10L, 1L, 3001L, List.of(groupItem(2001L))))
                .isInstanceOf(IllegalArgumentException.class);
        verify(groupItemMapper, never()).delete(any());
        verify(groupItemMapper, never()).insert(any(FileParseGroupItemEntity.class));
    }

    @Test
    void groupRepositoryReplacementBoundaryCanBeTransactionProxied() throws NoSuchMethodException {
        Method method = MybatisFileParseGroupRepository.class.getMethod(
                "replaceGroupItems",
                Long.class,
                Long.class,
                Long.class,
                Long.class,
                List.class
        );

        assertThat(Modifier.isFinal(MybatisFileParseGroupRepository.class.getModifiers())).isFalse();
        assertThat(new AnnotationTransactionAttributeSource()
                .getTransactionAttribute(method, MybatisFileParseGroupRepository.class))
                .isNotNull();
    }

    private FileParseRequestSnapshot requestSnapshot() {
        return new FileParseRequestSnapshot(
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
                Instant.parse("2026-08-24T00:00:00Z"),
                null,
                null,
                null,
                0L
        );
    }

    private FileParseInputItem inputItem(Long inputItemId, Long tenantId, Long sourceAppId) {
        return new FileParseInputItem(
                inputItemId, tenantId, sourceAppId, 1L, null, FileParseInputSourceKind.BOUND_FILE,
                "F001", null, "statement.pdf", "application/pdf", 100L,
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                null, 0, FileParseInputItemState.PENDING, Map.of(), "SYS_USER", 501L,
                Instant.parse("2026-09-01T00:00:00Z")
        );
    }

    private FileParseArtifact artifact(Long artifactId, Long tenantId, Long sourceAppId, Long requestId) {
        return new FileParseArtifact(
                artifactId, tenantId, sourceAppId, requestId, null, null, FileParseArtifactRole.INPUT,
                "F001", "application/pdf", 100L,
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                null, null, null, null, true, false, Map.of(), "SYSTEM", null, "job:401",
                Instant.parse("2026-09-01T00:00:00Z")
        );
    }

    private FileParseArtifactRelation crossRequestRelation() {
        return new FileParseArtifactRelation(
                3001L, 100L, 10L, 1L, 2001L, 2002L, FileParseArtifactRelationType.EVIDENCE_OF,
                0, "SYSTEM", null, "job:401", Instant.parse("2026-09-01T00:00:00Z")
        );
    }

    private FileParseCheckpoint openCheckpoint() {
        return new FileParseCheckpoint(
                4001L, 100L, 10L, 1L, 401L, FileParseStageCode.EXTRACT, 3, 1,
                FileParseCheckpointType.MANUAL_CONTINUE, FileParseCheckpointState.OPEN,
                new tools.jackson.databind.json.JsonMapper().createObjectNode(), Map.of(),
                0L, null, "SYSTEM", null, "job:401", Instant.parse("2026-09-01T00:00:00Z"),
                null, null, null, null
        );
    }

    private FileParseGroup group(Long groupId, Long tenantId, Long sourceAppId, Long requestId) {
        return new FileParseGroup(
                groupId, tenantId, sourceAppId, requestId, "group-1", "document", 0,
                io.saasforge.fileparsing.core.workspace.FileParseGroupState.DRAFT, BigDecimal.ONE, Map.of(), 0L,
                "SYSTEM", null, "job:401", Instant.parse("2026-09-01T00:00:00Z"),
                "SYSTEM", null, "job:401", Instant.parse("2026-09-01T00:00:00Z")
        );
    }

    private FileParseGroupItem groupItem(Long artifactId) {
        return new FileParseGroupItem(
                5001L, 100L, 10L, 1L, 3001L, artifactId, 0, FileParseGroupItemRole.PAGE,
                "SYSTEM", null, "job:401", Instant.parse("2026-09-01T00:00:00Z")
        );
    }

    private FileParseProfileVersion profileVersion(int versionNo) {
        FileParseProfileDefinition definition = new FileParseProfileDefinition(
                1L,
                "invoice",
                "Invoice",
                versionNo,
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
                new tools.jackson.databind.json.JsonMapper().createObjectNode().put("type", "object"),
                new FileParseProfileDefinition.QualityPolicy(80),
                new FileParseProfileDefinition.ReviewPolicy(true),
                new FileParseProfileDefinition.RetentionPolicy(7)
        );
        return FileParseProfileVersion.published(
                definition.appId(),
                definition.profileCode(),
                definition.versionNo(),
                definition.businessHandlerCode(),
                definition,
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        );
    }

    private FileParseStageReceiptSnapshot receiptSnapshot() {
        return new FileParseStageReceiptSnapshot(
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
                Instant.parse("2026-08-24T00:05:00Z"),
                Instant.parse("2026-08-24T00:00:00Z"),
                null,
                null,
                0L
        , 0L, null, null, null, Map.of(), null);
    }

    private FileParseResultSnapshot resultSnapshot() {
        return new FileParseResultSnapshot(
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
                Instant.parse("2026-08-24T00:00:00Z")
        );
    }

    private FileParseReviewSnapshot candidateItemReviewSnapshot() {
        return new FileParseReviewSnapshot(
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
                Instant.parse("2026-08-24T00:00:00Z"),
                null
        );
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static <T> ArgumentCaptor<Wrapper<T>> wrapperCaptor() {
        return ArgumentCaptor.forClass((Class) Wrapper.class);
    }
}
