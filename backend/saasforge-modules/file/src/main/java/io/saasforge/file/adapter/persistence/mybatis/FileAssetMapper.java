package io.saasforge.file.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface FileAssetMapper extends BaseMapper<FileAssetEntity> {
    @org.apache.ibatis.annotations.Select("select count(*) from file_asset where tenant_id=#{tenantId} and id=#{fileId} and object_deletion_source_app_id=#{sourceAppId} and status='DELETED' and object_deleted_at is not null and object_deletion_job_id is not null")
    int objectDeletionCompleted(@org.apache.ibatis.annotations.Param("tenantId") Long tenantId,
            @org.apache.ibatis.annotations.Param("sourceAppId") Long sourceAppId, @org.apache.ibatis.annotations.Param("fileId") Long fileId);

    @org.apache.ibatis.annotations.Update("""
            update file_asset a set object_deletion_source_app_id=#{sourceAppId}
            where a.tenant_id=#{tenantId} and a.id=#{fileId} and a.status='DELETED' and a.deleted_at is not null
              and (a.object_deletion_source_app_id is null or a.object_deletion_source_app_id=#{sourceAppId})
              and exists(select 1 from file_binding b where b.tenant_id=a.tenant_id and b.file_id=a.id and b.source_app_id=#{sourceAppId})
            """)
    int requestObjectDeletion(@org.apache.ibatis.annotations.Param("tenantId") Long tenantId,
            @org.apache.ibatis.annotations.Param("sourceAppId") Long sourceAppId,
            @org.apache.ibatis.annotations.Param("fileId") Long fileId);

    @org.apache.ibatis.annotations.Select("""
            <script>
            select a.* from file_asset a
            where a.tenant_id=#{tenantId} and a.upload_maximum_bytes is not null
              and a.status in ('PENDING_UPLOAD','BLOCKED') and a.deleted_at is null
              and a.upload_expires_at &lt;= #{cutoff}
              and exists (select 1 from file_binding b where b.tenant_id=a.tenant_id and b.file_id=a.id
                and b.source_app_id=#{sourceAppId} and b.unbound_at is null)
            <if test="cursorExpiresAt != null and cursorId != null">
              and (a.upload_expires_at &gt; #{cursorExpiresAt} or (a.upload_expires_at=#{cursorExpiresAt} and a.id &gt; #{cursorId}))
            </if>
            order by a.upload_expires_at,a.id limit #{limit}
            </script>
            """)
    java.util.List<FileAssetEntity> findIncompleteUploads(
            @org.apache.ibatis.annotations.Param("tenantId") Long tenantId,
            @org.apache.ibatis.annotations.Param("sourceAppId") Long sourceAppId,
            @org.apache.ibatis.annotations.Param("cutoff") java.time.Instant cutoff,
            @org.apache.ibatis.annotations.Param("cursorExpiresAt") java.time.Instant cursorExpiresAt,
            @org.apache.ibatis.annotations.Param("cursorId") Long cursorId,
            @org.apache.ibatis.annotations.Param("limit") int limit);

}
