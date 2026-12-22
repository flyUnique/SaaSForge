package io.saasforge.asynctask.adapter.persistence.mybatis.job;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;
import io.saasforge.asynctask.adapter.retention.AsyncJobRetentionCandidateRow;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;
import java.util.Set;

@Mapper
public interface AsyncJobMapper extends BaseMapper<AsyncJobEntity> {

    @Select("SELECT pg_advisory_xact_lock(hashtextextended(concat('async-job-admission|',#{scope},'|',#{tenantId},'|',COALESCE(CAST(#{sourceAppId,jdbcType=BIGINT} AS text),'PLATFORM'),'|',#{idempotencyKey}),0))")
    @Options(useCache=false,flushCache=Options.FlushCachePolicy.TRUE)
    String lockSubmission(@Param("scope") String scope,@Param("tenantId") Long tenantId,@Param("sourceAppId") Long sourceAppId,@Param("idempotencyKey") String idempotencyKey);


    @Select(value = """
            UPDATE async_job AS job
            SET status = 'RUNNING',
                attempts = job.attempts + 1,
                started_at = COALESCE(job.started_at, #{now}),
                version_no = job.version_no + 1,
                updated_at = #{now}
            WHERE job.job_id IN (
                SELECT job_id
                FROM async_job
                WHERE status IN ('PENDING', 'WAITING_RETRY')
                  AND next_run_at <= #{now}
                  AND (timeout_at IS NULL OR timeout_at > #{now})
                ORDER BY priority DESC, next_run_at ASC, created_at ASC
                LIMIT #{limit}
                FOR UPDATE SKIP LOCKED
            )
            RETURNING job.job_id,
                      job.tenant_id,
                      job.source_app_id,
                      job.execution_scope,
                      job.requested_by_type,
                      job.requested_by_id,
                      job.job_type,
                      job.biz_type,
                      job.biz_id,
                      job.idempotency_key,
                      job.trigger_mode,
                      job.trigger_reference,
                      job.priority,
                      job.status,
                      job.payload,
                      job.result_payload,
                      job.steps_payload,
                      job.max_attempts,
                      job.attempts,
                      job.retry_on_timeout,
                      job.retry_baseline_attempt,
                      job.queued_timeout_count,
                      job.progress_percent,
                      job.progress_description,
                      job.last_error,
                      job.next_run_at,
                      job.timeout_at,
                      job.started_at,
                      job.finished_at,
                      job.cancellation_requested_at,
                      job.trace_id,
                      job.version_no,
                      job.created_at,
                      job.updated_at
            """, affectData = true)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Results(id = "asyncJobClaimMap", value = {
            @Result(column = "job_id", property = "jobId"),
            @Result(column = "tenant_id", property = "tenantId"),
            @Result(column = "source_app_id", property = "sourceAppId"),
            @Result(column = "execution_scope", property = "executionScope"),
            @Result(column = "requested_by_type", property = "requestedByType"),
            @Result(column = "requested_by_id", property = "requestedById"),
            @Result(column = "job_type", property = "jobType"),
            @Result(column = "biz_type", property = "bizType"),
            @Result(column = "biz_id", property = "bizId"),
            @Result(column = "idempotency_key", property = "idempotencyKey"),
            @Result(column = "trigger_mode", property = "triggerMode"),
            @Result(column = "trigger_reference", property = "triggerReference"),
            @Result(column = "priority", property = "priority"),
            @Result(column = "status", property = "status"),
            @Result(column = "payload", property = "payload", typeHandler = JsonbStringTypeHandler.class),
            @Result(column = "result_payload", property = "resultPayload", typeHandler = JsonbStringTypeHandler.class),
            @Result(column = "steps_payload", property = "stepsPayload", typeHandler = JsonbStringTypeHandler.class),
            @Result(column = "max_attempts", property = "maxAttempts"),
            @Result(column = "attempts", property = "attempts"),
            @Result(column = "retry_on_timeout", property = "retryOnTimeout"),
            @Result(column = "retry_baseline_attempt", property = "retryBaselineAttempt"),
            @Result(column = "queued_timeout_count", property = "queuedTimeoutCount"),
            @Result(column = "progress_percent", property = "progressPercent"),
            @Result(column = "progress_description", property = "progressDescription"),
            @Result(column = "last_error", property = "lastError"),
            @Result(column = "next_run_at", property = "nextRunAt"),
            @Result(column = "timeout_at", property = "timeoutAt"),
            @Result(column = "started_at", property = "startedAt"),
            @Result(column = "finished_at", property = "finishedAt"),
            @Result(column = "cancellation_requested_at", property = "cancellationRequestedAt"),
            @Result(column = "trace_id", property = "traceId"),
            @Result(column = "version_no", property = "versionNo"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt")
    })
    List<AsyncJobEntity> claimRunnable(@Param("now") Instant now, @Param("limit") int limit);

    @Select(value = """
            UPDATE async_job AS job
            SET status = 'RUNNING',
                attempts = job.attempts + 1,
                started_at = COALESCE(job.started_at, #{now}),
                version_no = job.version_no + 1,
                updated_at = #{now}
            WHERE job.job_id IN (
                SELECT job_id
                FROM async_job
                WHERE job_id = #{jobId}
                  AND status IN ('PENDING', 'WAITING_RETRY')
                  AND next_run_at <= #{now}
                  AND (timeout_at IS NULL OR timeout_at > #{now})
                FOR UPDATE SKIP LOCKED
            )
            RETURNING job.job_id,
                      job.tenant_id,
                      job.source_app_id,
                      job.execution_scope,
                      job.requested_by_type,
                      job.requested_by_id,
                      job.job_type,
                      job.biz_type,
                      job.biz_id,
                      job.idempotency_key,
                      job.trigger_mode,
                      job.trigger_reference,
                      job.priority,
                      job.status,
                      job.payload,
                      job.result_payload,
                      job.steps_payload,
                      job.max_attempts,
                      job.attempts,
                      job.retry_on_timeout,
                      job.retry_baseline_attempt,
                      job.queued_timeout_count,
                      job.progress_percent,
                      job.progress_description,
                      job.last_error,
                      job.next_run_at,
                      job.timeout_at,
                      job.started_at,
                      job.finished_at,
                      job.cancellation_requested_at,
                      job.trace_id,
                      job.version_no,
                      job.created_at,
                      job.updated_at
            """, affectData = true)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @ResultMap("asyncJobClaimMap")
    AsyncJobEntity claimById(@Param("jobId") Long jobId, @Param("now") Instant now);

    @Select(value = """
            UPDATE async_job AS job
            SET status = 'TIMEOUT',
                last_error = #{errorCode},
                finished_at = #{now},
                version_no = job.version_no + 1,
                updated_at = #{now}
            WHERE job.job_id IN (
                SELECT job_id
                FROM async_job
                WHERE status = #{waitingStatus}
                  AND timeout_at IS NOT NULL
                  AND timeout_at <= #{now}
                ORDER BY timeout_at ASC, job_id ASC
                LIMIT #{limit}
                FOR UPDATE SKIP LOCKED
            )
            RETURNING job.job_id,
                      job.tenant_id,
                      job.source_app_id,
                      job.execution_scope,
                      job.requested_by_type,
                      job.requested_by_id,
                      job.job_type,
                      job.biz_type,
                      job.biz_id,
                      job.idempotency_key,
                      job.trigger_mode,
                      job.trigger_reference,
                      job.priority,
                      job.status,
                      job.payload,
                      job.result_payload,
                      job.steps_payload,
                      job.max_attempts,
                      job.attempts,
                      job.retry_on_timeout,
                      job.retry_baseline_attempt,
                      job.queued_timeout_count,
                      job.progress_percent,
                      job.progress_description,
                      job.last_error,
                      job.next_run_at,
                      job.timeout_at,
                      job.started_at,
                      job.finished_at,
                      job.cancellation_requested_at,
                      job.trace_id,
                      job.version_no,
                      job.created_at,
                      job.updated_at
            """, affectData = true)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @ResultMap("asyncJobClaimMap")
    List<AsyncJobEntity> claimWaitingTimedOut(
            @Param("waitingStatus") String waitingStatus,
            @Param("errorCode") String errorCode,
            @Param("now") Instant now,
            @Param("limit") int limit
    );

    @Select(value = """
            UPDATE async_job AS job
            SET status = CASE WHEN job.cancellation_requested_at IS NOT NULL THEN 'CANCELLED'
                              WHEN job.retry_on_timeout AND job.cancellation_requested_at IS NULL AND job.attempts::bigint - job.retry_baseline_attempt + job.queued_timeout_count < job.max_attempts THEN 'WAITING_RETRY' ELSE 'TIMEOUT' END,
                last_error = 'job execution timeout',
                finished_at = CASE WHEN job.retry_on_timeout AND job.cancellation_requested_at IS NULL AND job.attempts::bigint - job.retry_baseline_attempt + job.queued_timeout_count < job.max_attempts THEN NULL ELSE CAST(#{now} AS timestamptz) END,
                next_run_at = CASE WHEN job.retry_on_timeout AND job.cancellation_requested_at IS NULL AND job.attempts::bigint - job.retry_baseline_attempt + job.queued_timeout_count < job.max_attempts THEN #{now} ELSE job.next_run_at END,
                timeout_at = CASE WHEN job.retry_on_timeout AND job.cancellation_requested_at IS NULL AND job.attempts::bigint - job.retry_baseline_attempt + job.queued_timeout_count < job.max_attempts
                                  THEN CAST(#{now} AS timestamptz) + (job.timeout_at - job.next_run_at) ELSE job.timeout_at END,
                version_no = job.version_no + 1,
                updated_at = #{now}
            -- Materialize IDs once: a re-scanned IN/join subquery can exceed LIMIT while rows are updated.
            WHERE job.job_id = ANY(ARRAY(
                SELECT expired.job_id FROM async_job expired
                WHERE expired.status = 'RUNNING'
                  AND expired.timeout_at IS NOT NULL AND expired.timeout_at <= #{now}
                ORDER BY expired.timeout_at ASC, expired.job_id ASC
                LIMIT #{limit}
                FOR UPDATE SKIP LOCKED
            ))
            RETURNING job.job_id,
                      job.tenant_id,
                      job.source_app_id,
                      job.execution_scope,
                      job.requested_by_type,
                      job.requested_by_id,
                      job.job_type,
                      job.biz_type,
                      job.biz_id,
                      job.idempotency_key,
                      job.trigger_mode,
                      job.trigger_reference,
                      job.priority,
                      job.status,
                      job.payload,
                      job.result_payload,
                      job.steps_payload,
                      job.max_attempts,
                      job.attempts,
                      job.retry_on_timeout,
                      job.retry_baseline_attempt,
                      job.queued_timeout_count,
                      job.progress_percent,
                      job.progress_description,
                      job.last_error,
                      job.next_run_at,
                      job.timeout_at,
                      job.started_at,
                      job.finished_at,
                      job.cancellation_requested_at,
                      job.trace_id,
                      job.version_no,
                      job.created_at,
                      job.updated_at
            """, affectData = true)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @ResultMap("asyncJobClaimMap")
    List<AsyncJobEntity> claimRunningTimedOut(@Param("now") Instant now, @Param("limit") int limit);

    @Select(value = """
            UPDATE async_job AS job
            SET status = CASE WHEN job.cancellation_requested_at IS NOT NULL THEN 'CANCELLED'
                              WHEN job.retry_on_timeout AND job.cancellation_requested_at IS NULL AND job.attempts::bigint - job.retry_baseline_attempt + job.queued_timeout_count + 1 < job.max_attempts THEN 'WAITING_RETRY' ELSE 'TIMEOUT' END,
                last_error = 'job expired before execution',
                finished_at = CASE WHEN job.retry_on_timeout AND job.cancellation_requested_at IS NULL AND job.attempts::bigint - job.retry_baseline_attempt + job.queued_timeout_count + 1 < job.max_attempts THEN NULL ELSE CAST(#{now} AS timestamptz) END,
                next_run_at = CASE WHEN job.retry_on_timeout AND job.cancellation_requested_at IS NULL AND job.attempts::bigint - job.retry_baseline_attempt + job.queued_timeout_count + 1 < job.max_attempts THEN #{now} ELSE job.next_run_at END,
                timeout_at = CASE WHEN job.retry_on_timeout AND job.cancellation_requested_at IS NULL AND job.attempts::bigint - job.retry_baseline_attempt + job.queued_timeout_count + 1 < job.max_attempts
                                  THEN CAST(#{now} AS timestamptz) + (job.timeout_at - job.next_run_at) ELSE job.timeout_at END,
                queued_timeout_count = job.queued_timeout_count + CASE
                    WHEN job.retry_on_timeout AND job.cancellation_requested_at IS NULL THEN 1 ELSE 0 END,
                version_no = job.version_no + 1,
                updated_at = #{now}
            -- Materialize IDs once: a re-scanned IN/join subquery can exceed LIMIT while rows are updated.
            WHERE job.job_id = ANY(ARRAY(
                SELECT expired.job_id FROM async_job expired
                WHERE expired.status IN ('PENDING', 'WAITING_RETRY')
                  AND expired.timeout_at IS NOT NULL AND expired.timeout_at <= #{now}
                ORDER BY expired.timeout_at ASC, expired.job_id ASC
                LIMIT #{limit}
                FOR UPDATE SKIP LOCKED
            ))
            RETURNING job.job_id,
                      job.tenant_id,
                      job.source_app_id,
                      job.execution_scope,
                      job.requested_by_type,
                      job.requested_by_id,
                      job.job_type,
                      job.biz_type,
                      job.biz_id,
                      job.idempotency_key,
                      job.trigger_mode,
                      job.trigger_reference,
                      job.priority,
                      job.status,
                      job.payload,
                      job.result_payload,
                      job.steps_payload,
                      job.max_attempts,
                      job.attempts,
                      job.retry_on_timeout,
                      job.retry_baseline_attempt,
                      job.queued_timeout_count,
                      job.progress_percent,
                      job.progress_description,
                      job.last_error,
                      job.next_run_at,
                      job.timeout_at,
                      job.started_at,
                      job.finished_at,
                      job.cancellation_requested_at,
                      job.trace_id,
                      job.version_no,
                      job.created_at,
                      job.updated_at
            """, affectData = true)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @ResultMap("asyncJobClaimMap")
    List<AsyncJobEntity> claimQueuedTimedOut(@Param("now") Instant now, @Param("limit") int limit);

    @Select("""
            <script>
            SELECT job_id AS resource_id, finished_at AS eligible_at
            FROM async_job
            WHERE tenant_id = #{tenantId}
              AND execution_scope = #{executionScope}
              <choose>
                <when test="executionScope == 'APP'">AND source_app_id = #{sourceAppId}</when>
                <otherwise>AND source_app_id IS NULL</otherwise>
              </choose>
              AND status IN
              <foreach collection="statuses" item="status" open="(" separator="," close=")">
                  #{status}
              </foreach>
              AND finished_at IS NOT NULL
              AND finished_at &lt;= #{cutoff}
              <if test="currentJobId != null">
              AND job_id != #{currentJobId}
              </if>
              <if test="cursorAt != null">
              AND (finished_at, job_id) &gt; (#{cursorAt}, #{cursorId})
              </if>
            ORDER BY finished_at ASC, job_id ASC
            LIMIT #{limit}
            </script>
            """)
    @ConstructorArgs({
            @Arg(column = "resource_id", javaType = Long.class, id = true),
            @Arg(column = "eligible_at", javaType = Instant.class)
    })
    List<AsyncJobRetentionCandidateRow> findRetentionCandidates(
            @Param("tenantId") Long tenantId,
            @Param("executionScope") String executionScope,
            @Param("sourceAppId") Long sourceAppId,
            @Param("statuses") Set<String> statuses,
            @Param("cutoff") Instant cutoff,
            @Param("cursorAt") Instant cursorAt,
            @Param("cursorId") Long cursorId,
            @Param("limit") int limit,
            @Param("currentJobId") Long currentJobId
    );

    @Select("""
            <script>
            SELECT job_id,
                   tenant_id,
                   source_app_id,
                   execution_scope,
                   requested_by_type,
                   requested_by_id,
                   job_type,
                   biz_type,
                   biz_id,
                   idempotency_key,
                   trigger_mode,
                   trigger_reference,
                   priority,
                   status,
                   payload,
                   result_payload,
                   steps_payload,
                   max_attempts,
                   attempts,
                   retry_on_timeout,
                   retry_baseline_attempt,
                   queued_timeout_count,
                   progress_percent,
                   progress_description,
                   last_error,
                   next_run_at,
                   timeout_at,
                   started_at,
                   finished_at,
                   cancellation_requested_at,
                   trace_id,
                   version_no,
                   created_at,
                   updated_at
            FROM async_job
            WHERE tenant_id = #{tenantId}
              AND execution_scope = 'APP'
              AND source_app_id = #{sourceAppId}
              AND job_type IN
              <foreach collection="jobTypes" item="jobType" open="(" separator="," close=")">
                  #{jobType}
              </foreach>
              AND status IN
              <foreach collection="statuses" item="status" open="(" separator="," close=")">
                  #{status}
              </foreach>
              AND finished_at IS NOT NULL
              AND finished_at &lt;= #{cutoff}
              <if test="excludedJobId != null">
              AND job_id != #{excludedJobId}
              </if>
              <if test="cursorAt != null">
              AND (finished_at, job_id) &gt; (#{cursorAt}, #{cursorId})
              </if>
            ORDER BY finished_at ASC, job_id ASC
            LIMIT #{limit}
            </script>
            """)
    @ResultMap("asyncJobClaimMap")
    List<AsyncJobEntity> findRetentionJobs(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("jobTypes") Set<String> jobTypes,
            @Param("statuses") Set<String> statuses,
            @Param("cutoff") Instant cutoff,
            @Param("cursorAt") Instant cursorAt,
            @Param("cursorId") Long cursorId,
            @Param("limit") int limit,
            @Param("excludedJobId") Long excludedJobId
    );

    @Select("""
            <script>
            SELECT job_id FROM async_job
            WHERE tenant_id = #{tenantId}
              AND execution_scope = #{executionScope}
              <choose>
                <when test="executionScope == 'APP'">AND source_app_id = #{sourceAppId}</when>
                <otherwise>AND source_app_id IS NULL</otherwise>
              </choose>
              AND status IN
              <foreach collection="statuses" item="status" open="(" separator="," close=")">
                  #{status}
              </foreach>
              AND finished_at IS NOT NULL
              AND finished_at &lt;= #{cutoff}
              <if test="currentJobId != null">
              AND job_id != #{currentJobId}
              </if>
              AND job_id IN
              <foreach collection="resourceIds" item="resourceId" open="(" separator="," close=")">
                  #{resourceId}
              </foreach>
            ORDER BY job_id FOR UPDATE
            </script>
            """)
    List<Long> lockTerminalBefore(
            @Param("tenantId") Long tenantId,
            @Param("executionScope") String executionScope,
            @Param("sourceAppId") Long sourceAppId,
            @Param("statuses") Set<String> statuses,
            @Param("cutoff") Instant cutoff,
            @Param("resourceIds") List<Long> resourceIds,
            @Param("currentJobId") Long currentJobId
    );

    @Delete("""
            <script>
            DELETE FROM async_job
            WHERE tenant_id = #{tenantId}
              AND execution_scope = #{executionScope}
              <choose>
                <when test="executionScope == 'APP'">AND source_app_id = #{sourceAppId}</when>
                <otherwise>AND source_app_id IS NULL</otherwise>
              </choose>
              AND status IN
              <foreach collection="statuses" item="status" open="(" separator="," close=")">
                  #{status}
              </foreach>
              AND finished_at IS NOT NULL
              AND finished_at &lt;= #{cutoff}
              <if test="currentJobId != null">
              AND job_id != #{currentJobId}
              </if>
              AND job_id IN
              <foreach collection="resourceIds" item="resourceId" open="(" separator="," close=")">
                  #{resourceId}
              </foreach>
            </script>
            """)
    int deleteTerminalBefore(
            @Param("tenantId") Long tenantId,
            @Param("executionScope") String executionScope,
            @Param("sourceAppId") Long sourceAppId,
            @Param("statuses") Set<String> statuses,
            @Param("cutoff") Instant cutoff,
            @Param("resourceIds") List<Long> resourceIds,
            @Param("currentJobId") Long currentJobId
    );
}
