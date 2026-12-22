package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadScope;
import io.saasforge.fileparsing.core.request.FileParseRequest;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisFileParseRequestRepository implements FileParseRequestRepository {

    private final FileParseRequestMapper mapper;
    private final FileParsingEntityConverter converter;

    public MybatisFileParseRequestRepository(FileParseRequestMapper mapper, FileParsingEntityConverter converter) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public List<FileParseRequestSnapshot> findStatusSnapshots(
            Long tenantId, Long sourceAppId, String profileCode, String bizId,
            FileParseBusinessReadScope scope, List<Long> requestIds
    ) {
        if (requestIds.isEmpty()) return List.of();
        return mapper.selectList(scopeQuery(tenantId, sourceAppId, profileCode, null, bizId, scope, List.of())
                        .in("id", requestIds))
                .stream().map(converter::toRequestSnapshot).toList();
    }

    @Override
    public void save(FileParseRequestSnapshot request) {
        mapper.insert(converter.toRequestEntity(request));
    }

    @Override
    public Optional<FileParseRequest> findById(Long tenantId, Long sourceAppId, Long requestId) {
        return findOne(scopedById(tenantId, sourceAppId, requestId));
    }

    @Override
    public Optional<FileParseRequest> findByIdForUpdate(Long tenantId, Long sourceAppId, Long requestId) {
        return findOne(scopedById(tenantId, sourceAppId, requestId).last("FOR UPDATE"));
    }

    @Override
    public Optional<FileParseRequestSnapshot> findSnapshotById(Long tenantId, Long sourceAppId, Long requestId) {
        return findEntityById(tenantId, sourceAppId, requestId)
                .map(converter::toRequestSnapshot);
    }

    @Override
    public Optional<FileParseRequestSnapshot> findSnapshotByIdForUpdate(Long tenantId, Long sourceAppId, Long requestId) {
        return Optional.ofNullable(mapper.selectOne(scopedById(tenantId, sourceAppId, requestId).last("FOR UPDATE")))
                .map(converter::toRequestSnapshot);
    }

    @Override
    public Optional<FileParseRequestSnapshot> tryFindSnapshotByIdForUpdate(Long tenantId, Long sourceAppId, Long requestId) {
        return Optional.ofNullable(mapper.selectOne(scopedById(tenantId, sourceAppId, requestId).last("FOR UPDATE SKIP LOCKED")))
                .map(converter::toRequestSnapshot);
    }

    @Override
    public boolean markDetailStatusRevealed(Long tenantId, Long sourceAppId, Long requestId) {
        return mapper.markDetailStatusRevealedIfUnlocked(
                requireId(tenantId, "tenantId"),
                requireId(sourceAppId, "sourceAppId"),
                requireId(requestId, "requestId")
        ) == 1;
    }

    @Override
    public boolean resetForRetry(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            long expectedVersionNo,
            Instant now
    ) {
        Objects.requireNonNull(now, "now must not be null");
        return mapper.update(null, new UpdateWrapper<FileParseRequestEntity>()
                .set("version_no", expectedVersionNo + 1)
                .set("status", FileParseRequestStatus.CREATED.name())
                .set("current_stage_code", null)
                .set("active_checkpoint_id", null)
                .set("candidate_ready_at", null)
                .set("terminal_at", null)
                .eq("tenant_id", requireId(tenantId, "tenantId"))
                .eq("source_app_id", requireId(sourceAppId, "sourceAppId"))
                .eq("id", requireId(requestId, "requestId"))
                .eq("version_no", expectedVersionNo)) == 1;
    }

    @Override
    public Optional<FileParseRequest> findByIdempotencyKey(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String idempotencyKey
    ) {
        return findEntityByIdempotencyKey(tenantId, sourceAppId, profileCode, idempotencyKey)
                .map(converter::toRequest);
    }

    @Override
    public Optional<FileParseRequestSnapshot> findSnapshotByIdempotencyKey(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String idempotencyKey
    ) {
        return findEntityByIdempotencyKey(tenantId, sourceAppId, profileCode, idempotencyKey)
                .map(converter::toRequestSnapshot);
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
        return compareAndSetStatus(
                tenantId,
                sourceAppId,
                requestId,
                expectedVersionNo,
                nextStatus,
                null,
                now
        );
    }

    @Override
    public boolean compareAndSetStatus(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            long expectedVersionNo,
            FileParseRequestStatus nextStatus,
            Long activeCheckpointId,
            Instant now
    ) {
        Objects.requireNonNull(nextStatus, "nextStatus must not be null");
        Objects.requireNonNull(now, "now must not be null");
        requireActiveCheckpoint(nextStatus, activeCheckpointId);
        return compareAndSetState(
                tenantId,
                sourceAppId,
                requestId,
                expectedVersionNo,
                nextStatus,
                null,
                activeCheckpointId,
                now
        );
    }

    @Override
    public boolean compareAndSetState(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            long expectedVersionNo,
            FileParseRequestStatus nextStatus,
            FileParseStageCode currentStageCode,
            Long activeCheckpointId,
            Instant now
    ) {
        Objects.requireNonNull(nextStatus, "nextStatus must not be null");
        Objects.requireNonNull(now, "now must not be null");
        requireActiveCheckpoint(nextStatus, activeCheckpointId);
        return mapper.update(null, new UpdateWrapper<FileParseRequestEntity>()
                .set("version_no", expectedVersionNo + 1)
                .set("status", nextStatus.name())
                .set("current_stage_code", currentStageCode == null ? null : currentStageCode.name())
                .set("active_checkpoint_id", activeCheckpointId)
                .set(nextStatus == FileParseRequestStatus.CANDIDATE_READY
                        || nextStatus == FileParseRequestStatus.PARTIALLY_READY, "candidate_ready_at", now)
                .set(nextStatus.isTerminal(), "terminal_at", now)
                .eq("tenant_id", requireId(tenantId, "tenantId"))
                .eq("source_app_id", requireId(sourceAppId, "sourceAppId"))
                .eq("id", requireId(requestId, "requestId"))
                .eq("version_no", expectedVersionNo)) == 1;
    }

    @Override
    public boolean compareAndSetState(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            long expectedVersionNo,
            FileParseRequestStatus nextStatus,
            FileParseStageCode currentStageCode,
            Long activeCheckpointId,
            int artifactCount,
            int groupCount,
            int candidateItemCount,
            int blockingIssueCount,
            int warningIssueCount,
            Instant now
    ) {
        Objects.requireNonNull(nextStatus, "nextStatus must not be null");
        Objects.requireNonNull(now, "now must not be null");
        requireActiveCheckpoint(nextStatus, activeCheckpointId);
        return mapper.update(null, new UpdateWrapper<FileParseRequestEntity>()
                .set("version_no", expectedVersionNo + 1)
                .set("status", nextStatus.name())
                .set("current_stage_code", currentStageCode == null ? null : currentStageCode.name())
                .set("active_checkpoint_id", activeCheckpointId)
                .set("artifact_count", requireNonNegative(artifactCount, "artifactCount"))
                .set("group_count", requireNonNegative(groupCount, "groupCount"))
                .set("candidate_item_count", requireNonNegative(candidateItemCount, "candidateItemCount"))
                .set("blocking_issue_count", requireNonNegative(blockingIssueCount, "blockingIssueCount"))
                .set("warning_issue_count", requireNonNegative(warningIssueCount, "warningIssueCount"))
                .set(nextStatus == FileParseRequestStatus.CANDIDATE_READY
                        || nextStatus == FileParseRequestStatus.PARTIALLY_READY, "candidate_ready_at", now)
                .set(nextStatus.isTerminal(), "terminal_at", now)
                .eq("tenant_id", requireId(tenantId, "tenantId"))
                .eq("source_app_id", requireId(sourceAppId, "sourceAppId"))
                .eq("id", requireId(requestId, "requestId"))
                .eq("version_no", expectedVersionNo)) == 1;
    }

    @Override
    public long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            FileParseBusinessReadScope scope
    ) {
        return countByScope(tenantId, sourceAppId, profileCode, keyword, null, scope, List.of());
    }

    @Override
    public long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            FileParseBusinessReadScope scope,
            List<FileParseRequestStatus> statuses
    ) {
        return countByScope(tenantId, sourceAppId, profileCode, keyword, null, scope, statuses);
    }

    @Override
    public long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            FileParseBusinessReadScope scope
    ) {
        return countByScope(tenantId, sourceAppId, profileCode, keyword, bizId, scope, List.of());
    }

    @Override
    public long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            FileParseBusinessReadScope scope,
            List<FileParseRequestStatus> statuses
    ) {
        return mapper.selectCount(scopeQuery(tenantId, sourceAppId, profileCode, keyword, bizId, scope, statuses));
    }

    @Override
    public List<FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            FileParseBusinessReadScope scope,
            int offset,
            int limit
    ) {
        return pageByScope(tenantId, sourceAppId, profileCode, keyword, null, scope, List.of(), offset, limit);
    }

    @Override
    public List<FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            FileParseBusinessReadScope scope,
            List<FileParseRequestStatus> statuses,
            int offset,
            int limit
    ) {
        return pageByScope(tenantId, sourceAppId, profileCode, keyword, null, scope, statuses, offset, limit);
    }

    @Override
    public List<FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            FileParseBusinessReadScope scope,
            int offset,
            int limit
    ) {
        return pageByScope(tenantId, sourceAppId, profileCode, keyword, bizId, scope, List.of(), offset, limit);
    }

    @Override
    public List<FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            FileParseBusinessReadScope scope,
            List<FileParseRequestStatus> statuses,
            int offset,
            int limit
    ) {
        if (offset < 0) {
            throw new IllegalArgumentException("offset must not be negative");
        }
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("limit must be between 1 and 100");
        }
        return mapper.selectList(scopeQuery(tenantId, sourceAppId, profileCode, keyword, bizId, scope, statuses)
                        .orderByDesc("created_at")
                        .orderByDesc("id")
                        .last("LIMIT " + limit + " OFFSET " + offset))
                .stream()
                .map(converter::toRequestSnapshot)
                .toList();
    }

    private Optional<FileParseRequest> findOne(Wrapper<FileParseRequestEntity> query) {
        return Optional.ofNullable(mapper.selectOne(query)).map(converter::toRequest);
    }

    private Optional<FileParseRequestEntity> findEntityById(Long tenantId, Long sourceAppId, Long requestId) {
        return Optional.ofNullable(mapper.selectOne(scopedById(tenantId, sourceAppId, requestId)));
    }

    private Optional<FileParseRequestEntity> findEntityByIdempotencyKey(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String idempotencyKey
    ) {
        return Optional.ofNullable(mapper.selectOne(new QueryWrapper<FileParseRequestEntity>()
                .eq("tenant_id", requireId(tenantId, "tenantId"))
                .eq("source_app_id", requireId(sourceAppId, "sourceAppId"))
                .eq("profile_code", requireText(profileCode, "profileCode"))
                .eq("idempotency_key", requireText(idempotencyKey, "idempotencyKey"))));
    }

    private static QueryWrapper<FileParseRequestEntity> scopedById(
            Long tenantId,
            Long sourceAppId,
            Long requestId
    ) {
        return Wrappers.query(new FileParseRequestEntity())
                .eq("tenant_id", requireId(tenantId, "tenantId"))
                .eq("source_app_id", requireId(sourceAppId, "sourceAppId"))
                .eq("id", requireId(requestId, "requestId"));
    }

    private static QueryWrapper<FileParseRequestEntity> scopeQuery(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            FileParseBusinessReadScope scope
    ) {
        return scopeQuery(tenantId, sourceAppId, profileCode, keyword, null, scope, List.of());
    }

    private static QueryWrapper<FileParseRequestEntity> scopeQuery(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            FileParseBusinessReadScope scope,
            List<FileParseRequestStatus> statuses
    ) {
        return scopeQuery(tenantId, sourceAppId, profileCode, keyword, null, scope, statuses);
    }

    private static QueryWrapper<FileParseRequestEntity> scopeQuery(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            FileParseBusinessReadScope scope,
            List<FileParseRequestStatus> statuses
    ) {
        Objects.requireNonNull(scope, "scope must not be null");
        QueryWrapper<FileParseRequestEntity> query = Wrappers.query(new FileParseRequestEntity())
                .eq("tenant_id", requireId(tenantId, "tenantId"))
                .eq("source_app_id", requireId(sourceAppId, "sourceAppId"))
                .eq("profile_code", requireText(profileCode, "profileCode"));
        if (statuses != null && !statuses.isEmpty()) {
            query.in("status", statuses.stream().map(FileParseRequestStatus::name).toList());
        }
        String normalizedBizId = bizId == null || bizId.isBlank() ? null : bizId.trim();
        if (normalizedBizId != null) {
            query.eq("biz_id", normalizedBizId);
        }
        if (!scope.global()) {
            if (scope.allowedBizIds().isEmpty()) {
                query.apply("1 = 0");
            } else {
                query.in("biz_id", scope.allowedBizIds());
            }
        }
        String normalizedKeyword = keyword == null || keyword.isBlank() ? null : keyword.trim();
        if (normalizedKeyword != null) {
            Long requestId = requestIdKeyword(normalizedKeyword);
            query.and(wrapper -> {
                wrapper.like("biz_id", normalizedKeyword).or().like("input_file_code", normalizedKeyword);
                if (requestId != null) wrapper.or().eq("id", requestId);
            });
        }
        return query;
    }

    private static Long requestIdKeyword(String keyword) {
        if (!keyword.matches("[0-9]+")) return null;
        try {
            long requestId = Long.parseLong(keyword);
            return requestId > 0 ? requestId : null;
        } catch (NumberFormatException notRequestId) {
            return null;
        }
    }

    private static Long requireId(Long value, String fieldName) {
        return Objects.requireNonNull(value, fieldName + " must not be null");
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }

    private static int requireNonNegative(int value, String fieldName) {
        if (value < 0) {
            throw new IllegalArgumentException(fieldName + " must not be negative");
        }
        return value;
    }

    private static void requireActiveCheckpoint(FileParseRequestStatus status, Long activeCheckpointId) {
        if (status == FileParseRequestStatus.WAITING_CONFIRMATION) {
            if (activeCheckpointId == null || activeCheckpointId < 1) {
                throw new IllegalArgumentException("activeCheckpointId must be positive while waiting confirmation");
            }
        } else if (activeCheckpointId != null) {
            throw new IllegalArgumentException("activeCheckpointId must be null outside waiting confirmation");
        }
    }
}
