package io.saasforge.scheduledtask.adapter.persistence.mybatis.trigger;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.scheduledtask.adapter.retention.ScheduledTaskRetentionCandidateRow;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;
import java.util.Set;

@Mapper
public interface ScheduledTaskTriggerRecordMapper extends BaseMapper<ScheduledTaskTriggerRecordEntity> {

    @Select("""
            <script>
            SELECT id AS resource_id, finished_at AS eligible_at
            FROM scheduled_task_trigger_record
            WHERE tenant_id = #{tenantId}
              AND status IN
              <foreach collection="statuses" item="status" open="(" separator="," close=")">
                  #{status}
              </foreach>
              AND finished_at IS NOT NULL
              AND finished_at &lt;= #{cutoff}
              <if test="currentJobId != null">
              AND (async_job_id IS NULL OR async_job_id != #{currentJobId})
              </if>
              <if test="cursorAt != null">
              AND (finished_at, id) &gt; (#{cursorAt}, #{cursorId})
              </if>
            ORDER BY finished_at ASC, id ASC
            LIMIT #{limit}
            </script>
            """)
    @ConstructorArgs({
            @Arg(column = "resource_id", javaType = Long.class, id = true),
            @Arg(column = "eligible_at", javaType = Instant.class)
    })
    List<ScheduledTaskRetentionCandidateRow> findRetentionCandidates(
            @Param("tenantId") Long tenantId,
            @Param("statuses") Set<String> statuses,
            @Param("cutoff") Instant cutoff,
            @Param("cursorAt") Instant cursorAt,
            @Param("cursorId") Long cursorId,
            @Param("limit") int limit,
            @Param("currentJobId") Long currentJobId
    );

    @Delete("""
            <script>
            DELETE FROM scheduled_task_trigger_record
            WHERE tenant_id = #{tenantId}
              AND status IN
              <foreach collection="statuses" item="status" open="(" separator="," close=")">
                  #{status}
              </foreach>
              AND finished_at IS NOT NULL
              AND finished_at &lt;= #{cutoff}
              <if test="currentJobId != null">
              AND (async_job_id IS NULL OR async_job_id != #{currentJobId})
              </if>
              AND id IN
              <foreach collection="resourceIds" item="resourceId" open="(" separator="," close=")">
                  #{resourceId}
              </foreach>
            </script>
            """)
    int deleteTerminalBefore(
            @Param("tenantId") Long tenantId,
            @Param("statuses") Set<String> statuses,
            @Param("cutoff") Instant cutoff,
            @Param("resourceIds") List<Long> resourceIds,
            @Param("currentJobId") Long currentJobId
    );

    @Select("""
            <script>
            SELECT DISTINCT async_job_id
            FROM scheduled_task_trigger_record
            WHERE tenant_id = #{tenantId}
              AND async_job_id IN
              <foreach collection="jobIds" item="jobId" open="(" separator="," close=")">
                  #{jobId}
              </foreach>
            </script>
            """)
    List<Long> findReferencedAsyncJobIds(
            @Param("tenantId") Long tenantId,
            @Param("jobIds") Set<Long> jobIds
    );
}
