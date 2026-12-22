package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

@Mapper
public interface FileParseCheckpointMapper extends BaseMapper<FileParseCheckpointEntity> {

    @Select("""
            <script>
            SELECT DISTINCT ON (request_id) *
            FROM file_parse_checkpoint
            WHERE tenant_id = #{tenantId}
              AND source_app_id = #{sourceAppId}
              AND request_id IN
              <foreach collection="requestIds" item="requestId" open="(" separator="," close=")">
                  #{requestId}
              </foreach>
            ORDER BY request_id, created_at DESC, checkpoint_id DESC
            </script>
            """)
    List<FileParseCheckpointEntity> selectLatestByRequestIds(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("requestIds") List<Long> requestIds
    );

    @Update("""
            update file_parse_checkpoint
            set state = #{nextState},
                safe_summary = cast(#{safeSummary} as jsonb),
                resolved_by_type = #{actorType},
                resolved_by_id = #{actorId},
                resolved_by_ref = null,
                resolved_at = #{resolvedAt},
                version_no = #{nextVersionNo}
            where tenant_id = #{tenantId}
              and source_app_id = #{sourceAppId}
              and checkpoint_id = #{checkpointId}
              and version_no = #{versionNo}
              and state = 'OPEN'
            """)
    int compareAndResolveCheckpoint(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("checkpointId") Long checkpointId,
            @Param("versionNo") long versionNo,
            @Param("nextVersionNo") long nextVersionNo,
            @Param("nextState") String nextState,
            @Param("actorType") String actorType,
            @Param("actorId") Long actorId,
            @Param("resolvedAt") Instant resolvedAt,
            @Param("safeSummary") String safeSummary
    );

    @Update("""
            update file_parse_checkpoint
            set state = #{nextState},
                safe_summary = cast(#{safeSummary} as jsonb),
                resolved_by_type = 'SYSTEM',
                resolved_by_id = null,
                resolved_by_ref = #{executionRef},
                resolved_at = #{resolvedAt},
                version_no = #{nextVersionNo}
            where tenant_id = #{tenantId}
              and source_app_id = #{sourceAppId}
              and checkpoint_id = #{checkpointId}
              and version_no = #{versionNo}
              and state = 'OPEN'
            """)
    int compareAndResolveSystemCheckpoint(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("checkpointId") Long checkpointId,
            @Param("versionNo") long versionNo,
            @Param("nextVersionNo") long nextVersionNo,
            @Param("nextState") String nextState,
            @Param("executionRef") String executionRef,
            @Param("resolvedAt") Instant resolvedAt,
            @Param("safeSummary") String safeSummary
    );
}
