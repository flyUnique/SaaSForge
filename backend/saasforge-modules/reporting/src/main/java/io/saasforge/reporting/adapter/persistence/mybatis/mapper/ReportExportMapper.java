package io.saasforge.reporting.adapter.persistence.mybatis.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportExportEntity;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;

public interface ReportExportMapper extends BaseMapper<ReportExportEntity> {
    @Select("select * from report_export where source_app_id = #{sourceAppId} and tenant_id = #{tenantId} and id = #{id}")
    ReportExportEntity findById(@Param("sourceAppId") Long sourceAppId,
                                @Param("tenantId") Long tenantId,
                                @Param("id") Long id);

    @Select("select * from report_export where source_app_id = #{sourceAppId} and tenant_id = #{tenantId} and id = #{id} for update")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    ReportExportEntity findByIdForUpdate(@Param("sourceAppId") Long sourceAppId, @Param("tenantId") Long tenantId, @Param("id") Long id);

    @Select("select * from report_export where source_app_id = #{sourceAppId} and tenant_id = #{tenantId} and snapshot_id = #{snapshotId} and requested_by = #{requestedBy} and idempotency_key = #{idempotencyKey}")
    ReportExportEntity findByIdempotencyKey(@Param("sourceAppId") Long sourceAppId,
                                            @Param("tenantId") Long tenantId,
                                            @Param("snapshotId") Long snapshotId,
                                            @Param("requestedBy") Long requestedBy,
                                            @Param("idempotencyKey") String idempotencyKey);

    @Select("select count(*) from report_export where source_app_id = #{sourceAppId} and tenant_id = #{tenantId} and status in ('QUEUED', 'RUNNING')")
    long countActive(@Param("sourceAppId") Long sourceAppId, @Param("tenantId") Long tenantId);

    @Select("select count(*) from report_export where source_app_id = #{sourceAppId} and tenant_id = #{tenantId} and created_at >= #{since}")
    long countSubmittedSince(@Param("sourceAppId") Long sourceAppId, @Param("tenantId") Long tenantId,
                             @Param("since") Instant since);
}
