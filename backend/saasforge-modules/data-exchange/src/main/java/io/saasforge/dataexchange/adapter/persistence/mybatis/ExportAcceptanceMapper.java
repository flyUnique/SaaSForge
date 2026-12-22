package io.saasforge.dataexchange.adapter.persistence.mybatis;

import io.saasforge.dataexchange.application.export.ExportAcceptance;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;

public interface ExportAcceptanceMapper {
    @Insert("""
            insert into exchange_export_acceptance(tenant_id,source_app_id,job_id,template_version_id,accepted_by,accepted_at)
            values(#{tenantId},#{sourceAppId},#{jobId},#{templateVersionId},#{acceptedBy},#{acceptedAt})
            """)
    int insert(ExportAcceptance acceptance);

    @Select("""
            <script>
            select tenant_id,source_app_id,job_id,template_version_id,accepted_by,accepted_at
            from exchange_export_acceptance where tenant_id=#{tenantId} and source_app_id=#{sourceAppId}
              and job_id in <foreach collection="jobIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    @ConstructorArgs({
            @Arg(column = "tenant_id", javaType = Long.class),
            @Arg(column = "source_app_id", javaType = Long.class),
            @Arg(column = "job_id", javaType = Long.class),
            @Arg(column = "template_version_id", javaType = Long.class),
            @Arg(column = "accepted_by", javaType = Long.class),
            @Arg(column = "accepted_at", javaType = Instant.class)
    })
    List<ExportAcceptance> findByJobIds(@Param("tenantId") Long tenantId, @Param("sourceAppId") Long sourceAppId,
            @Param("jobIds") List<Long> jobIds);

    @Delete("""
            delete from exchange_export_acceptance where tenant_id=#{tenantId} and source_app_id=#{sourceAppId} and job_id=#{jobId}
            """)
    int delete(@Param("tenantId") Long tenantId, @Param("sourceAppId") Long sourceAppId, @Param("jobId") Long jobId);
}
