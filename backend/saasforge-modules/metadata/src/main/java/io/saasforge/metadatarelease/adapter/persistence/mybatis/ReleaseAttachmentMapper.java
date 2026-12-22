package io.saasforge.metadatarelease.adapter.persistence.mybatis;

import io.saasforge.metadatarelease.core.model.AttachmentTransfer;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

@Mapper
public interface ReleaseAttachmentMapper {
    String COLUMNS = """
            id, app_id, installation_id, artifact_digest, logical_key, purpose, owner_scope,
            owner_app_id, owner_tenant_id, storage_tenant_id, descriptor_json::text as descriptor_json,
            state, version_no, lease_expires_at, native_file_id, native_file_code, requested_by_id, execution_reference, inherited_from_transfer_id
            """;

    @Select("""
            <script>
            select i.id, i.operation_tenant_id, i.requested_by_id, i.state, i.bundle_id, b.schema_version, i.supersedes_installation_id
            from metadata_release_installation i join metadata_release_bundle b on b.app_id=i.app_id and b.id=i.bundle_id
            where i.app_id=#{appId} and i.id=#{installationId}
            <if test="lock">for update of i</if>
            </script>
            """)
    @ConstructorArgs({
            @Arg(column="id", javaType=Long.class), @Arg(column="operation_tenant_id", javaType=Long.class),
            @Arg(column="requested_by_id", javaType=Long.class), @Arg(column="state", javaType=String.class),
            @Arg(column="bundle_id", javaType=Long.class), @Arg(column="schema_version", javaType=int.class),
            @Arg(column="supersedes_installation_id", javaType=Long.class)
    })
    ReceptionRow reception(@Param("appId") Long appId, @Param("installationId") Long installationId, @Param("lock") boolean lock);

    @Select("<script>select " + COLUMNS + " from metadata_release_attachment where app_id=#{appId} and id=#{id} <if test='lock'>for update</if></script>")
    @Results(id="attachmentTransfer")
    @ConstructorArgs({
            @Arg(column = "id", javaType = Long.class),
            @Arg(column = "app_id", javaType = Long.class),
            @Arg(column = "installation_id", javaType = Long.class),
            @Arg(column = "artifact_digest", javaType = String.class),
            @Arg(column = "logical_key", javaType = String.class),
            @Arg(column = "purpose", javaType = String.class),
            @Arg(column = "owner_scope", javaType = String.class),
            @Arg(column = "owner_app_id", javaType = Long.class),
            @Arg(column = "owner_tenant_id", javaType = Long.class),
            @Arg(column = "storage_tenant_id", javaType = Long.class),
            @Arg(column = "descriptor_json", javaType = String.class),
            @Arg(column = "state", javaType = String.class),
            @Arg(column = "version_no", javaType = long.class),
            @Arg(column = "lease_expires_at", javaType = Instant.class),
            @Arg(column = "native_file_id", javaType = Long.class),
            @Arg(column = "native_file_code", javaType = String.class),
            @Arg(column = "requested_by_id", javaType = Long.class),
            @Arg(column = "execution_reference", javaType = String.class),
            @Arg(column = "inherited_from_transfer_id", javaType = Long.class)
    })
    TransferRow findById(@Param("appId") Long appId, @Param("id") Long id, @Param("lock") boolean lock);

    @Select("<script>select " + COLUMNS + """
            from metadata_release_attachment where app_id=#{key.appId} and installation_id=#{key.installationId}
            and artifact_digest=#{key.artifactDigest} and logical_key=#{key.logicalKey} and purpose=#{key.purpose}
            and owner_scope=#{key.owner.scope}
            and owner_app_id is not distinct from cast(#{key.owner.appId} as bigint)
            and owner_tenant_id is not distinct from cast(#{key.owner.tenantId} as bigint)
            <if test='lock'>for update</if></script>
            """)
    @ResultMap("attachmentTransfer")
    TransferRow find(@Param("key") AttachmentTransfer.Key key, @Param("lock") boolean lock);

    @Select("select " + COLUMNS + " from metadata_release_attachment where app_id=#{appId} and installation_id=#{installationId} order by id")
    @ResultMap("attachmentTransfer")
    List<TransferRow> list(@Param("appId") Long appId, @Param("installationId") Long installationId);

    @Select("select exists(select 1 from metadata_installation_material_file where app_id=#{appId} and transfer_id=#{id})")
    boolean isReferenced(@Param("appId") Long appId, @Param("id") Long id);

    @Insert("""
            insert into metadata_release_attachment(id,app_id,installation_id,operation_tenant_id,bundle_id,artifact_id,artifact_digest,source_metadata_scope,
                logical_key,purpose,owner_scope,owner_app_id,owner_tenant_id,storage_tenant_id,descriptor_json,state,version_no,
                requested_by_type,requested_by_id,executor_type,executor_id,execution_reference,inherited_from_transfer_id,created_at,updated_at)
            select #{row.id},i.app_id,i.id,i.operation_tenant_id,i.bundle_id,a.id,#{row.key.artifactDigest},a.metadata_scope,
                #{row.key.logicalKey},#{row.key.purpose},#{row.key.owner.scope},#{row.key.owner.appId},#{row.key.owner.tenantId},
                #{row.storageTenantId},cast(#{descriptor} as jsonb),'RESERVED',0,'SYS_USER',#{row.requestedById},'SYSTEM',null,
                #{row.executionReference},#{row.inheritedFromTransferId},#{now},#{now}
            from metadata_release_installation i join metadata_release_artifact a on a.app_id=i.app_id and a.bundle_id=i.bundle_id
            where i.app_id=#{row.key.appId} and i.id=#{row.key.installationId} and a.portable_digest=#{row.key.artifactDigest}
                and exists(select 1 from jsonb_array_elements(a.attachments_json) d where d=cast(#{descriptor} as jsonb))
            on conflict on constraint uk_metadata_attachment_owner do nothing
            """)
    int insert(@Param("row") AttachmentTransfer row, @Param("descriptor") String descriptor, @Param("now") Instant now);

    @Update("""
            update metadata_release_attachment set native_file_id=#{fileId},native_file_code=#{fileCode},version_no=version_no+1,updated_at=#{now}
            where app_id=#{row.key.appId} and id=#{row.id} and version_no=#{row.revision} and state='RESERVED' and native_file_id is null
            """)
    int attachFile(@Param("row") AttachmentTransfer row, @Param("fileId") Long fileId, @Param("fileCode") String fileCode, @Param("now") Instant now);

    @Update("""
            update metadata_release_attachment set state='TRANSFERRING',lease_expires_at=#{expires},error_code=null,version_no=version_no+1,updated_at=#{now}
            where app_id=#{row.key.appId} and id=#{row.id} and version_no=#{row.revision} and native_file_id is not null
                and (state in ('RESERVED','FAILED') or (state='TRANSFERRING' and lease_expires_at <= #{now}))
            """)
    int claim(@Param("row") AttachmentTransfer row, @Param("expires") Instant expires, @Param("now") Instant now);

    @Update("""
            update metadata_release_attachment set state='AVAILABLE',lease_expires_at=null,completed_at=#{now},updated_at=#{now},version_no=version_no+1
            where app_id=#{row.key.appId} and id=#{row.id} and version_no=#{row.revision} and state='TRANSFERRING'
            """)
    int complete(@Param("row") AttachmentTransfer row, @Param("now") Instant now);

    @Update("""
            update metadata_release_attachment set state='FAILED',lease_expires_at=null,error_code=#{error},updated_at=#{now},version_no=version_no+1
            where app_id=#{row.key.appId} and id=#{row.id} and version_no=#{row.revision} and state='TRANSFERRING'
            """)
    int fail(@Param("row") AttachmentTransfer row, @Param("error") String error, @Param("now") Instant now);

    @Update("""
            update metadata_release_attachment set state='DISCARDED',lease_expires_at=null,discarded_at=#{now},updated_at=#{now},version_no=version_no+1
            where app_id=#{row.key.appId} and id=#{row.id} and version_no=#{row.revision} and state in ('RESERVED','FAILED','AVAILABLE')
            """)
    int discard(@Param("row") AttachmentTransfer row, @Param("now") Instant now);

    record ReceptionRow(Long id, Long operationTenantId, Long receivedById, String state, Long bundleId, int schemaVersion, Long supersedesInstallationId) { }
    record TransferRow(Long id,Long appId,Long installationId,String artifactDigest,String logicalKey,String purpose,String ownerScope,
            Long ownerAppId,Long ownerTenantId,Long storageTenantId,String descriptorJson,String state,long versionNo,Instant leaseExpiresAt,
            Long fileId,String fileCode,Long requestedById,String executionReference,Long inheritedFromTransferId) { }
}
