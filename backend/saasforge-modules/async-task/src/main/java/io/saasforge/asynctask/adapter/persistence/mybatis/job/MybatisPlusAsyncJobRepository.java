package io.saasforge.asynctask.adapter.persistence.mybatis.job;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.TenantIds;
import io.saasforge.asynctask.core.AsyncJobPage;
import io.saasforge.asynctask.core.AsyncJobPageQuery;
import io.saasforge.asynctask.core.AsyncJobRunnableCursor;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobSummary;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.persistence.mybatis.MybatisPlusRepositorySupport;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class MybatisPlusAsyncJobRepository implements AsyncJobRepository {

    private final AsyncJobMapper mapper;
    private final AsyncJobEntityConverter converter;
    private final MybatisAsyncJobDeletion deletion;

    public MybatisPlusAsyncJobRepository(AsyncJobMapper mapper, ObjectMapper objectMapper, MybatisAsyncJobDeletion deletion) {
        this(mapper, new AsyncJobEntityConverter(objectMapper), deletion);
    }

    public MybatisPlusAsyncJobRepository(AsyncJobMapper mapper, AsyncJobEntityConverter converter, MybatisAsyncJobDeletion deletion) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
        this.deletion = Objects.requireNonNull(deletion, "deletion must not be null");
    }

    @Override public void lockSubmission(ExecutionScope scope,Long tenantId,Long sourceAppId,String idempotencyKey) {
        Objects.requireNonNull(scope).validate(tenantId,sourceAppId);Objects.requireNonNull(idempotencyKey);
        mapper.lockSubmission(scope.name(),tenantId,sourceAppId,idempotencyKey);
    }

    @Override public Optional<AsyncJob> lockById(ExecutionScope scope,Long tenantId,Long sourceAppId,Long jobId) {
        Objects.requireNonNull(scope).validate(tenantId,sourceAppId);
        var query=Wrappers.lambdaQuery(AsyncJobEntity.class).eq(AsyncJobEntity::getJobId,Objects.requireNonNull(jobId))
                .eq(AsyncJobEntity::getExecutionScope,scope.name()).eq(AsyncJobEntity::getTenantId,tenantId)
                .eq(sourceAppId!=null,AsyncJobEntity::getSourceAppId,sourceAppId).isNull(sourceAppId==null,AsyncJobEntity::getSourceAppId).last("FOR UPDATE");
        return Optional.ofNullable(mapper.selectOne(query)).map(converter::toDomain);
    }

    @Override
    public void insert(AsyncJob job) {
        mapper.insert(converter.toEntity(job));
    }

    @Override
    public boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
        Objects.requireNonNull(job, "job must not be null");
        return mapper.update(
                converter.toEntity(job),
                Wrappers.lambdaUpdate(AsyncJobEntity.class)
                        .eq(AsyncJobEntity::getTenantId, job.tenantId())
                        .eq(AsyncJobEntity::getExecutionScope, job.executionScope().name())
                        .eq(job.sourceAppId() != null, AsyncJobEntity::getSourceAppId, job.sourceAppId())
                        .isNull(job.sourceAppId() == null, AsyncJobEntity::getSourceAppId)
                        .eq(AsyncJobEntity::getJobId, job.jobId())
                        .eq(AsyncJobEntity::getVersionNo, expectedVersionNo)
        ) == 1;
    }

    @Override
    public Optional<AsyncJob> findById(Long jobId) {
        return Optional.ofNullable(mapper.selectById(jobId))
                .map(converter::toDomain);
    }

    @Override
    public Optional<AsyncJob> findById(Long tenantId, Long jobId) {
        return Optional.ofNullable(mapper.selectOne(
                        Wrappers.lambdaQuery(AsyncJobEntity.class)
                                .eq(AsyncJobEntity::getTenantId, requireTenantId(tenantId))
                                .eq(AsyncJobEntity::getJobId, Objects.requireNonNull(jobId, "jobId must not be null"))
                ))
                .map(converter::toDomain);
    }

    @Override
    public Optional<AsyncJob> findById(Long tenantId, Long sourceAppId, Long jobId) {
        ExecutionScope.APP.validate(tenantId, sourceAppId);
        return Optional.ofNullable(mapper.selectOne(
                        Wrappers.lambdaQuery(AsyncJobEntity.class)
                                .eq(AsyncJobEntity::getTenantId, requireTenantId(tenantId))
                                .eq(AsyncJobEntity::getExecutionScope, ExecutionScope.APP.name())
                                .eq(AsyncJobEntity::getSourceAppId,
                                        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null"))
                                .eq(AsyncJobEntity::getJobId,
                                        Objects.requireNonNull(jobId, "jobId must not be null"))
                ))
                .map(converter::toDomain);
    }

    @Override
    public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long sourceAppId, Long jobId) {
        return lockAppJob(tenantId, sourceAppId, jobId, "FOR UPDATE");
    }

    @Override
    public Optional<AsyncJob> tryFindByIdForUpdate(Long tenantId, Long sourceAppId, Long jobId) {
        return lockAppJob(tenantId, sourceAppId, jobId, "FOR UPDATE SKIP LOCKED");
    }

    private Optional<AsyncJob> lockAppJob(Long tenantId, Long sourceAppId, Long jobId, String lockingClause) {
        ExecutionScope.APP.validate(tenantId, sourceAppId);
        return Optional.ofNullable(mapper.selectOne(
                        Wrappers.lambdaQuery(AsyncJobEntity.class)
                                .eq(AsyncJobEntity::getTenantId, requireTenantId(tenantId))
                                .eq(AsyncJobEntity::getExecutionScope, ExecutionScope.APP.name())
                                .eq(AsyncJobEntity::getSourceAppId,
                                        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null"))
                                .eq(AsyncJobEntity::getJobId,
                                        Objects.requireNonNull(jobId, "jobId must not be null"))
                                .last(lockingClause)
                ))
                .map(converter::toDomain);
    }

    @Override
    public Optional<AsyncJob> findPlatformById(Long jobId) {
        return Optional.ofNullable(mapper.selectOne(Wrappers.lambdaQuery(AsyncJobEntity.class)
                        .eq(AsyncJobEntity::getTenantId, TenantIds.DEFAULT_PLATFORM_TENANT_ID)
                        .eq(AsyncJobEntity::getExecutionScope, ExecutionScope.PLATFORM.name())
                        .isNull(AsyncJobEntity::getSourceAppId)
                        .eq(AsyncJobEntity::getJobId, Objects.requireNonNull(jobId, "jobId must not be null"))))
                .map(converter::toDomain);
    }

    @Override
    public List<AsyncJob> findByIds(Long tenantId, Set<Long> jobIds) {
        Set<Long> normalizedJobIds = Set.copyOf(Objects.requireNonNull(jobIds, "jobIds must not be null"));
        if (normalizedJobIds.isEmpty()) {
            return List.of();
        }
        return mapper.selectList(Wrappers.lambdaQuery(AsyncJobEntity.class)
                        .eq(AsyncJobEntity::getTenantId, requireTenantId(tenantId))
                        .in(AsyncJobEntity::getJobId, normalizedJobIds))
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
        return Optional.ofNullable(mapper.selectOne(
                        Wrappers.lambdaQuery(AsyncJobEntity.class)
                                .eq(AsyncJobEntity::getTenantId, requireTenantId(tenantId))
                                .eq(AsyncJobEntity::getJobId, Objects.requireNonNull(jobId, "jobId must not be null"))
                                .last("FOR UPDATE")
                ))
                .map(converter::toDomain);
    }

    @Override
    public Optional<AsyncJob> findByIdempotencyKey(ExecutionScope executionScope, Long tenantId, Long sourceAppId, String idempotencyKey) {
        Objects.requireNonNull(executionScope, "executionScope must not be null").validate(tenantId, sourceAppId);
        requireText(idempotencyKey, "idempotencyKey");
        return Optional.ofNullable(mapper.selectOne(
                        Wrappers.lambdaQuery(AsyncJobEntity.class)
                                .eq(AsyncJobEntity::getTenantId, requireTenantId(tenantId))
                                .eq(AsyncJobEntity::getExecutionScope, executionScope.name())
                                .eq(sourceAppId != null, AsyncJobEntity::getSourceAppId, sourceAppId)
                                .isNull(sourceAppId == null, AsyncJobEntity::getSourceAppId)
                                .eq(AsyncJobEntity::getIdempotencyKey, idempotencyKey)
                ))
                .map(converter::toDomain);
    }

    @Override
    public Optional<AsyncJob> findLatestByBusinessReference(
            Long tenantId,
            Long sourceAppId,
            String jobType,
            String bizType,
            String bizId
    ) {
        ExecutionScope.APP.validate(tenantId, sourceAppId);
        return Optional.ofNullable(mapper.selectOne(
                        Wrappers.lambdaQuery(AsyncJobEntity.class)
                                .eq(AsyncJobEntity::getTenantId, requireTenantId(tenantId))
                                .eq(AsyncJobEntity::getExecutionScope, ExecutionScope.APP.name())
                                .eq(
                                        AsyncJobEntity::getSourceAppId,
                                        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null")
                                )
                                .eq(AsyncJobEntity::getJobType, requireText(jobType, "jobType"))
                                .eq(AsyncJobEntity::getBizType, requireText(bizType, "bizType"))
                                .eq(AsyncJobEntity::getBizId, requireText(bizId, "bizId"))
                                .orderByDesc(AsyncJobEntity::getCreatedAt)
                                .orderByDesc(AsyncJobEntity::getJobId)
                                .last("LIMIT 1")
                ))
                .map(converter::toDomain);
    }

    @Override
    public List<AsyncJob> findFailedByBizIds(
            Long tenantId,
            String jobType,
            String bizType,
            Collection<String> bizIds
    ) {
        List<String> normalizedBizIds = Objects.requireNonNull(bizIds, "bizIds must not be null")
                .stream()
                .filter(MybatisPlusAsyncJobRepository::hasText)
                .distinct()
                .toList();
        if (normalizedBizIds.isEmpty()) {
            return List.of();
        }
        LambdaQueryWrapper<AsyncJobEntity> wrapper = Wrappers.lambdaQuery(AsyncJobEntity.class)
                .eq(AsyncJobEntity::getTenantId, requireTenantId(tenantId))
                .eq(AsyncJobEntity::getStatus, AsyncJobStatus.FAILED.name())
                .eq(AsyncJobEntity::getJobType, requireText(jobType, "jobType"))
                .eq(AsyncJobEntity::getBizType, requireText(bizType, "bizType"))
                .in(AsyncJobEntity::getBizId, normalizedBizIds)
                .orderByDesc(AsyncJobEntity::getUpdatedAt)
                .orderByDesc(AsyncJobEntity::getJobId);
        return mapper.selectList(wrapper)
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public Optional<AsyncJob> findNextRunnable(Instant now) {
        return findRunnable(now, 1).stream().findFirst();
    }

    @Override
    public Optional<AsyncJob> findNextRunnable(Long tenantId, Instant now) {
        return findRunnable(tenantId, now, 1).stream().findFirst();
    }

    @Override
    public List<AsyncJob> findRunnable(Instant now, int limit) {
        return findRunnable(null, now, limit);
    }

    @Override
    public List<AsyncJob> findRunnableAfter(Instant now, AsyncJobRunnableCursor cursor, int limit) {
        if (limit < 1) {
            return List.of();
        }
        LambdaQueryWrapper<AsyncJobEntity> query = Wrappers.lambdaQuery(AsyncJobEntity.class);
        appendRunnableConditions(query, now);
        if (cursor != null) {
            query.and(after -> after
                    .lt(AsyncJobEntity::getPriority, cursor.priority())
                    .or(samePriority -> samePriority
                            .eq(AsyncJobEntity::getPriority, cursor.priority())
                            .gt(AsyncJobEntity::getNextRunAt, cursor.nextRunAt()))
                    .or(sameSchedule -> sameSchedule
                            .eq(AsyncJobEntity::getPriority, cursor.priority())
                            .eq(AsyncJobEntity::getNextRunAt, cursor.nextRunAt())
                            .gt(AsyncJobEntity::getCreatedAt, cursor.createdAt()))
                    .or(sameCreation -> sameCreation
                            .eq(AsyncJobEntity::getPriority, cursor.priority())
                            .eq(AsyncJobEntity::getNextRunAt, cursor.nextRunAt())
                            .eq(AsyncJobEntity::getCreatedAt, cursor.createdAt())
                            .gt(AsyncJobEntity::getJobId, cursor.jobId())));
        }
        appendRunnableOrder(query);
        return mapper.selectPage(new Page<>(1, limit, false), query)
                .getRecords()
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public List<AsyncJob> findRunnable(Long tenantId, Instant now, int limit) {
        if (limit < 1) {
            return List.of();
        }
        LambdaQueryWrapper<AsyncJobEntity> query = Wrappers.lambdaQuery(AsyncJobEntity.class);
        if (tenantId != null) {
            query.eq(AsyncJobEntity::getTenantId, requireTenantId(tenantId));
        }
        appendRunnableConditions(query, now);
        appendRunnableOrder(query);

        return mapper.selectPage(new Page<>(1, limit, false), query)
                .getRecords()
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public List<AsyncJob> claimRunnable(Instant now, int limit) {
        if (limit < 1) {
            return List.of();
        }
        return mapper.claimRunnable(Objects.requireNonNull(now, "now must not be null"), limit)
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public Optional<AsyncJob> claimById(Long jobId, Instant now) {
        AsyncJobEntity entity = mapper.claimById(
                Objects.requireNonNull(jobId, "jobId must not be null"),
                Objects.requireNonNull(now, "now must not be null")
        );
        return Optional.ofNullable(entity).map(converter::toDomain);
    }

    @Override
    public List<AsyncJob> claimWaitingTimedOut(
            AsyncJobStatus waitingStatus,
            String errorCode,
            Instant now,
            int limit
    ) {
        if (limit < 1) {
            return List.of();
        }
        return mapper.claimWaitingTimedOut(
                        Objects.requireNonNull(waitingStatus, "waitingStatus must not be null").name(),
                        Objects.requireNonNull(errorCode, "errorCode must not be null"),
                        Objects.requireNonNull(now, "now must not be null"),
                        limit
                )
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public List<AsyncJob> claimRunningTimedOut(Instant now, int limit) {
        if (limit < 1) {
            return List.of();
        }
        return mapper.claimRunningTimedOut(Objects.requireNonNull(now, "now must not be null"), limit)
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public List<AsyncJob> claimQueuedTimedOut(Instant now, int limit) {
        if (limit < 1) {
            return List.of();
        }
        return mapper.claimQueuedTimedOut(Objects.requireNonNull(now, "now must not be null"), limit)
                .stream().map(converter::toDomain).toList();
    }

    @Override
    public AsyncJobPage page(AsyncJobPageQuery query) {
        Objects.requireNonNull(query, "query must not be null");
        LambdaQueryWrapper<AsyncJobEntity> wrapper = pageWrapper(query);
        if (hasText(query.jobType())) {
            wrapper.eq(AsyncJobEntity::getJobType, query.jobType());
        }
        return selectPage(query, wrapper);
    }

    @Override
    public AsyncJobPage pageVisible(AsyncJobPageQuery query) {
        return selectPage(query, visibleQuery(query));
    }

    private LambdaQueryWrapper<AsyncJobEntity> visibleQuery(AsyncJobPageQuery query) {
        Objects.requireNonNull(query, "query must not be null");
        ExecutionScope.APP.validate(query.tenantId(), query.sourceAppId());
        return pageWrapper(query, true).eq(hasText(query.jobType()), AsyncJobEntity::getJobType, query.jobType());
    }

    @Override
    public AsyncJobSummary.Page pageVisibleSummaries(AsyncJobPageQuery query) {
        var projection = visibleQuery(query).select(
                AsyncJobEntity::getTenantId, AsyncJobEntity::getExecutionScope, AsyncJobEntity::getSourceAppId,
                AsyncJobEntity::getJobId, AsyncJobEntity::getJobType, AsyncJobEntity::getBizType, AsyncJobEntity::getBizId,
                AsyncJobEntity::getIdempotencyKey, AsyncJobEntity::getStatus, AsyncJobEntity::getMaxAttempts,
                AsyncJobEntity::getAttempts, AsyncJobEntity::getProgressPercent, AsyncJobEntity::getProgressDescription,
                AsyncJobEntity::getLastError, AsyncJobEntity::getNextRunAt, AsyncJobEntity::getCancellationRequestedAt,
                AsyncJobEntity::getCreatedAt, AsyncJobEntity::getUpdatedAt, AsyncJobEntity::getVersionNo);
        var page = mapper.selectPage(new Page<>(query.pageNo(), query.pageSize()), projection);
        return new AsyncJobSummary.Page(page.getRecords().stream().map(row -> new AsyncJobSummary(
                row.getTenantId(), ExecutionScope.valueOf(row.getExecutionScope()), row.getSourceAppId(), row.getJobId(),
                row.getJobType(), row.getBizType(), row.getBizId(), row.getIdempotencyKey(),
                AsyncJobStatus.valueOf(row.getStatus()), row.getMaxAttempts(), row.getAttempts(), row.getProgressPercent(),
                row.getProgressDescription(), row.getLastError(), row.getNextRunAt(), row.getCancellationRequestedAt(),
                row.getCreatedAt(), row.getUpdatedAt(), row.getVersionNo())).toList(), page.getTotal());
    }

    @Override
    public AsyncJobPage pageByJobTypes(AsyncJobPageQuery query, Set<String> jobTypes) {
        Objects.requireNonNull(query, "query must not be null");
        List<String> normalizedJobTypes = Objects.requireNonNull(jobTypes, "jobTypes must not be null")
                .stream()
                .filter(MybatisPlusAsyncJobRepository::hasText)
                .toList();
        if (normalizedJobTypes.isEmpty()) {
            return new AsyncJobPage(List.of(), 0, query.pageNo(), query.pageSize());
        }
        LambdaQueryWrapper<AsyncJobEntity> wrapper = pageWrapper(query)
                .in(AsyncJobEntity::getJobType, normalizedJobTypes);
        return selectPage(query, wrapper);
    }

    @Override
    public List<AsyncJob> findRetentionCandidates(
            Long tenantId,
            Long sourceAppId,
            Set<String> jobTypes,
            Set<AsyncJobStatus> statuses,
            Instant cutoff,
            Instant cursorAt,
            Long cursorId,
            int limit,
            Long excludedJobId
    ) {
        if (limit < 1) {
            return List.of();
        }
        Set<String> normalizedJobTypes = Set.copyOf(Objects.requireNonNull(jobTypes, "jobTypes must not be null"));
        Set<String> normalizedStatuses = Objects.requireNonNull(statuses, "statuses must not be null").stream()
                .map(AsyncJobStatus::name)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        if (normalizedJobTypes.isEmpty() || normalizedStatuses.isEmpty()) {
            return List.of();
        }
        ExecutionScope.APP.validate(tenantId, sourceAppId);
        return mapper.findRetentionJobs(
                        requireTenantId(tenantId),
                        sourceAppId,
                        normalizedJobTypes,
                        normalizedStatuses,
                        Objects.requireNonNull(cutoff, "cutoff must not be null"),
                        cursorAt,
                        cursorId,
                        limit,
                        excludedJobId
                ).stream()
                .map(converter::toDomain)
                .toList();
    }

    private LambdaQueryWrapper<AsyncJobEntity> pageWrapper(AsyncJobPageQuery query) {
        return pageWrapper(query, false);
    }

    private LambdaQueryWrapper<AsyncJobEntity> pageWrapper(AsyncJobPageQuery query, boolean includePlatform) {
        LambdaQueryWrapper<AsyncJobEntity> wrapper = Wrappers.lambdaQuery(AsyncJobEntity.class)
                .eq(AsyncJobEntity::getTenantId, requireTenantId(query.tenantId()));
        if (query.sourceAppId() != null) {
            ExecutionScope.APP.validate(query.tenantId(), query.sourceAppId());
            wrapper.and(scope -> {
                scope.nested(app -> app.eq(AsyncJobEntity::getExecutionScope, ExecutionScope.APP.name())
                        .eq(AsyncJobEntity::getSourceAppId, query.sourceAppId()));
                if (includePlatform && TenantIds.DEFAULT_PLATFORM_TENANT_ID.equals(query.tenantId())) {
                    scope.or(platform -> platform.eq(AsyncJobEntity::getExecutionScope, ExecutionScope.PLATFORM.name())
                            .isNull(AsyncJobEntity::getSourceAppId));
                }
            });
        }
        if (!query.excludedJobTypes().isEmpty()) {
            wrapper.notIn(AsyncJobEntity::getJobType, query.excludedJobTypes());
        }
        if (hasText(query.bizType())) {
            wrapper.eq(AsyncJobEntity::getBizType, query.bizType());
        }
        if (hasText(query.bizId())) {
            wrapper.eq(AsyncJobEntity::getBizId, query.bizId());
        }
        if (query.status() != null) {
            wrapper.eq(AsyncJobEntity::getStatus, query.status().name());
        }
        if (query.requestedByType() != null) {
            wrapper.eq(AsyncJobEntity::getRequestedByType, query.requestedByType().name());
        }
        if (query.requestedById() != null) {
            wrapper.eq(AsyncJobEntity::getRequestedById, query.requestedById());
        }
        if (query.createdFrom() != null) {
            wrapper.ge(AsyncJobEntity::getCreatedAt, query.createdFrom());
        }
        if (query.createdTo() != null) {
            wrapper.le(AsyncJobEntity::getCreatedAt, query.createdTo());
        }
        wrapper.orderByDesc(AsyncJobEntity::getCreatedAt)
                .orderByDesc(AsyncJobEntity::getJobId);
        return wrapper;
    }

    private AsyncJobPage selectPage(AsyncJobPageQuery query, LambdaQueryWrapper<AsyncJobEntity> wrapper) {
        Page<AsyncJobEntity> selected = mapper.selectPage(
                new Page<>(query.pageNo(), query.pageSize()),
                wrapper
        );
        return new AsyncJobPage(
                selected.getRecords().stream().map(converter::toDomain).toList(),
                selected.getTotal(),
                query.pageNo(),
                query.pageSize()
        );
    }

    @Override
    public List<AsyncJob> findRunningTimedOut(Instant now, int limit) {
        if (limit < 1) {
            return List.of();
        }
        return mapper.selectPage(new Page<>(1, limit, false), Wrappers.lambdaQuery(AsyncJobEntity.class)
                        .eq(AsyncJobEntity::getStatus, AsyncJobStatus.RUNNING.name())
                        .isNotNull(AsyncJobEntity::getTimeoutAt)
                        .le(AsyncJobEntity::getTimeoutAt, Objects.requireNonNull(now, "now must not be null"))
                        .orderByAsc(AsyncJobEntity::getTimeoutAt)
                        .orderByAsc(AsyncJobEntity::getJobId))
                .getRecords()
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public boolean deleteIfVersionMatches(Long tenantId, Long sourceAppId, Long jobId, long expectedVersionNo) {
        return deletion.deleteIfVersionMatches(ExecutionScope.APP, tenantId, sourceAppId, jobId, expectedVersionNo);
    }

    @Override
    public boolean deletePlatformIfVersionMatches(Long jobId, long expectedVersionNo) {
        return deletion.deleteIfVersionMatches(ExecutionScope.PLATFORM, TenantIds.DEFAULT_PLATFORM_TENANT_ID,
                null, jobId, expectedVersionNo);
    }

    @Override
    public List<AsyncJob> findWaitingInputTimedOut(Instant now, int limit) {
        return findWaitingTimedOut(AsyncJobStatus.WAITING_INPUT, now, limit);
    }

    @Override
    public List<AsyncJob> findWaitingCallbackTimedOut(Instant now, int limit) {
        return findWaitingTimedOut(AsyncJobStatus.WAITING_CALLBACK, now, limit);
    }

    private List<AsyncJob> findWaitingTimedOut(AsyncJobStatus status, Instant now, int limit) {
        if (limit < 1) {
            return List.of();
        }
        return mapper.selectPage(new Page<>(1, limit, false), Wrappers.lambdaQuery(AsyncJobEntity.class)
                        .eq(AsyncJobEntity::getStatus, status.name())
                        .isNotNull(AsyncJobEntity::getTimeoutAt)
                        .le(AsyncJobEntity::getTimeoutAt, Objects.requireNonNull(now, "now must not be null"))
                        .orderByAsc(AsyncJobEntity::getTimeoutAt))
                .getRecords()
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    private void appendRunnableConditions(LambdaQueryWrapper<AsyncJobEntity> query, Instant now) {
        query
                .in(
                        AsyncJobEntity::getStatus,
                        AsyncJobStatus.PENDING.name(),
                        AsyncJobStatus.WAITING_RETRY.name()
                )
                .le(AsyncJobEntity::getNextRunAt, Objects.requireNonNull(now, "now must not be null"))
                .and(deadline -> deadline
                        .isNull(AsyncJobEntity::getTimeoutAt)
                        .or()
                        .gt(AsyncJobEntity::getTimeoutAt, now)
                );
    }

    private void appendRunnableOrder(LambdaQueryWrapper<AsyncJobEntity> query) {
        query
                .orderByDesc(AsyncJobEntity::getPriority)
                .orderByAsc(AsyncJobEntity::getNextRunAt)
                .orderByAsc(AsyncJobEntity::getCreatedAt)
                .orderByAsc(AsyncJobEntity::getJobId);
    }

    private static Long requireTenantId(Long tenantId) {
        return Objects.requireNonNull(tenantId, "tenantId must not be null");
    }

    private static String requireText(String value, String fieldName) {
        if (!hasText(value)) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
