package io.saasforge.iam.adapter.persistence.mybatis.directory;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface DirectorySyncRunMapper extends BaseMapper<DirectorySyncRunEntity> {
    @Update("""
            UPDATE iam_user_directory_sync_run SET job_id=#{row.jobId},
                execution_reference=#{row.executionReference},
                status=#{row.status},
                attempt=#{row.attempt},
                source_total=#{row.sourceTotal},
                scan_complete=#{row.scanComplete},
                processed_count=#{row.processedCount},
                created_count=#{row.createdCount},
                updated_count=#{row.updatedCount},
                unchanged_count=#{row.unchangedCount},
                departed_count=#{row.departedCount},
                conflict_count=#{row.conflictCount},
                failed_count=#{row.failedCount},
                started_at=#{row.startedAt},
                completed_at=#{row.completedAt},
                lease_expires_at=#{row.leaseExpiresAt},
                fence_no=#{row.fenceNo},
                last_error_code=#{row.lastErrorCode},
                version_no=#{row.versionNo}
            WHERE id=#{row.id} AND source_app_id=#{row.sourceAppId} AND tenant_id=#{row.tenantId}
                AND source_code=#{row.sourceCode} AND enterprise_namespace=#{row.enterpriseNamespace} AND version_no=#{expected}
            """)
    int updateVersion(@Param("row") DirectorySyncRunEntity row, @Param("expected") long expected);
    @Select("SELECT * FROM iam_user_directory_sync_run WHERE source_app_id=#{appId} AND tenant_id=#{tenantId} AND id=#{id} FOR UPDATE")
    DirectorySyncRunEntity lockScoped(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("id") Long id);
    @Select("SELECT pg_advisory_xact_lock(#{lockKey})::text")
    String lockSource(@Param("lockKey") long lockKey);
    @Select("SELECT * FROM iam_user_directory_sync_run WHERE source_code=#{code} AND enterprise_namespace=#{namespace} AND status='RUNNING' FOR UPDATE")
    DirectorySyncRunEntity findRunning(@Param("code") String code, @Param("namespace") String namespace);
}
