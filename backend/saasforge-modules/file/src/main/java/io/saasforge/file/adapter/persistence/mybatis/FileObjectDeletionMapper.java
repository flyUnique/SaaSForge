package io.saasforge.file.adapter.persistence.mybatis;

import io.saasforge.file.port.FileObjectDeletionRepository.Pending;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface FileObjectDeletionMapper {
    String PENDING = """
            a.tenant_id=#{tenantId} and a.object_deletion_source_app_id=#{sourceAppId} and a.status='DELETED' and a.deleted_at is not null and a.object_deleted_at is null
            and not exists(select 1 from file_binding live where live.tenant_id=a.tenant_id and live.file_id=a.id and live.unbound_at is null)
            and exists(select 1 from file_binding b where b.tenant_id=a.tenant_id and b.file_id=a.id
                and b.source_app_id=#{sourceAppId} and b.unbound_at is not null)
            """;
    @Select("<script>select a.id as file_id,a.deleted_at from file_asset a where " + PENDING + """
            and a.deleted_at &lt;= #{cutoff}
            <if test="afterTime != null and afterId != null">
            and (a.deleted_at &gt; #{afterTime} or (a.deleted_at=#{afterTime} and a.id &gt; #{afterId}))
            </if> order by a.deleted_at,a.id limit #{limit}</script>
            """)
    List<Pending> findPending(@Param("tenantId") Long tenantId,@Param("sourceAppId") Long sourceAppId,
            @Param("cutoff") Instant cutoff,@Param("afterTime") Instant afterTime,@Param("afterId") Long afterId,@Param("limit") int limit);
    @Select("select count(*) from file_asset a where a.id=#{fileId} and " + PENDING)
    int pending(@Param("tenantId") Long tenantId,@Param("sourceAppId") Long sourceAppId,@Param("fileId") Long fileId);
    @Update("update file_asset a set object_deleted_at=#{now}, object_deletion_job_id=#{jobId} where a.id=#{fileId} and " + PENDING)
    int completed(@Param("tenantId") Long tenantId,@Param("sourceAppId") Long sourceAppId,@Param("fileId") Long fileId,
            @Param("jobId") Long jobId,@Param("now") Instant now);
}
