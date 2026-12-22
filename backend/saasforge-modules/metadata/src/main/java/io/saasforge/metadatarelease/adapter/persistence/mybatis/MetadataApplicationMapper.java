package io.saasforge.metadatarelease.adapter.persistence.mybatis;

import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;

import java.time.Instant;
import java.util.List;

public interface MetadataApplicationMapper {
    @Select("select 1 from pg_advisory_xact_lock(hashtextextended('metadata-application:' || #{appId}::text || ':' || #{tenantId}::text || ':' || #{key}, 0))")
    Integer lockRequest(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("key") String key);

    @Select("select 1 from pg_advisory_xact_lock(hashtextextended('metadata-application-resource:v2:' || #{identity}, 0))")
    Integer lockResource(@Param("identity") String identity);

    @Select("select id from metadata_release_installation where app_id=#{appId} and operation_tenant_id=#{tenantId} and id=#{id} for update")
    Long lockInstallation(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("id") Long id);

    @Insert("""
            insert into metadata_release_application_preview
                (schema_version, operation_tenant_id, id, app_id, installation_id, operation, reverts_application_id, requested_by_type,
                 requested_by_id, requested_at, expires_at, digest, installation_digest, snapshot_json)
            values (2, #{operationTenantId}, #{id}, #{appId}, #{installationId}, #{operation}, #{revertsId}, 'SYS_USER',
                    #{actorId}, #{requestedAt}, #{expiresAt}, #{digest}, #{installationDigest}, cast(#{snapshot} as jsonb))
            """)
    int insertPreview(@Param("appId") Long appId, @Param("id") Long id, @Param("installationId") Long installationId,
                      @Param("operationTenantId") Long operationTenantId, @Param("operation") String operation, @Param("revertsId") Long revertsId, @Param("actorId") Long actorId,
                      @Param("requestedAt") Instant requestedAt, @Param("expiresAt") Instant expiresAt,
                      @Param("digest") String digest, @Param("installationDigest") String installationDigest,
                      @Param("snapshot") String snapshot);

    @Select("""
            select p.schema_version,p.snapshot_json::text as snapshot from metadata_release_application_preview p
            join metadata_release_installation i on i.app_id=p.app_id and i.id=p.installation_id
            where p.app_id=#{appId} and p.id=#{id} and i.operation_tenant_id=#{tenantId}
                and (p.schema_version=1 or p.operation_tenant_id=#{tenantId})
            """)
    @ConstructorArgs({@Arg(column="schema_version",javaType=int.class),@Arg(column="snapshot",javaType=String.class)})
    PreviewRow preview(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("id") Long id);

    @Insert("""
            insert into metadata_release_application
                (schema_version, operation_tenant_id, id, app_id, installation_id, preview_id, operation, reverts_application_id, request_digest,
                 idempotency_key, reason, applied_by_type, applied_by_id, applied_at, result_json)
            values (2, #{operationTenantId}, #{id}, #{appId}, #{installationId}, #{previewId}, #{operation}, #{revertsId}, #{digest},
                    #{key}, #{reason}, 'SYS_USER', #{actorId}, #{appliedAt}, cast(#{result} as jsonb))
            """)
    int insertReceipt(@Param("appId") Long appId, @Param("id") Long id, @Param("installationId") Long installationId,
                      @Param("previewId") Long previewId, @Param("operationTenantId") Long operationTenantId, @Param("operation") String operation,
                      @Param("revertsId") Long revertsId, @Param("digest") String digest, @Param("key") String key,
                      @Param("reason") String reason, @Param("actorId") Long actorId,
                      @Param("appliedAt") Instant appliedAt, @Param("result") String result);

    @Insert("""
            insert into metadata_release_application_item
                (app_id, application_id, item_no, resource_type, resource_code, resource_id, installed_version_id,
                 local_version_id, action, owner_scope, owner_app_id, owner_tenant_id,
                 source_ref_json, before_head_json, after_head_json, native_revision_json,
                 content_digest, dependencies_digest, binding_digest, snapshot_json, schema_version)
            values (#{appId}, #{applicationId}, #{itemNo}, #{type}, #{code}, #{resourceId}, #{installedVersion},
                    #{localVersion}, #{action}, #{ownerScope}, #{ownerAppId}, #{ownerTenantId},
                    cast(#{source} as jsonb), cast(#{beforeHead} as jsonb), cast(#{afterHead} as jsonb), cast(#{nativeRevision} as jsonb),
                    #{contentDigest}, #{dependenciesDigest}, #{bindingDigest}, cast(#{snapshot} as jsonb), 2)
            """)
    int insertItem(@Param("appId") Long appId, @Param("applicationId") Long applicationId, @Param("itemNo") int itemNo,
                   @Param("type") String type, @Param("code") String code, @Param("resourceId") Long resourceId,
                   @Param("installedVersion") Long installedVersion, @Param("localVersion") Long localVersion,
                   @Param("action") String action, @Param("ownerScope") String ownerScope,
                   @Param("ownerAppId") Long ownerAppId, @Param("ownerTenantId") Long ownerTenantId,
                   @Param("source") String source, @Param("beforeHead") String beforeHead, @Param("afterHead") String afterHead,
                   @Param("nativeRevision") String nativeRevision, @Param("contentDigest") String contentDigest,
                   @Param("dependenciesDigest") String dependenciesDigest, @Param("bindingDigest") String bindingDigest,
                   @Param("snapshot") String snapshot);

    String RECEIPT_COLUMNS = "a.result_json::text as result,a.idempotency_key,a.applied_by_id,a.preview_id,a.reason,a.schema_version,a.id,a.installation_id,a.operation,a.reverts_application_id,a.request_digest,a.applied_at";
    String SCOPED_RECEIPTS = " from metadata_release_application a join metadata_release_installation i"
            + " on i.app_id=a.app_id and i.id=a.installation_id where a.app_id=#{appId} and i.operation_tenant_id=#{tenantId}"
            + " and (a.schema_version=1 or a.operation_tenant_id=#{tenantId})";
    @Select("select " + RECEIPT_COLUMNS + SCOPED_RECEIPTS + " and a.id=#{id}")
    @Results(id="applicationReceipt")
    @ConstructorArgs({@Arg(column="result",javaType=String.class),
            @Arg(column="idempotency_key",javaType=String.class),
            @Arg(column="applied_by_id",javaType=Long.class),
            @Arg(column="preview_id",javaType=Long.class),
            @Arg(column="reason",javaType=String.class),
            @Arg(column="schema_version",javaType=int.class),
            @Arg(column="id",javaType=Long.class),
            @Arg(column="installation_id",javaType=Long.class),
            @Arg(column="operation",javaType=String.class),
            @Arg(column="reverts_application_id",javaType=Long.class),
            @Arg(column="request_digest",javaType=String.class),
            @Arg(column="applied_at",javaType=Instant.class)})
    ReceiptRow receipt(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("id") Long id);

    @Select("select " + RECEIPT_COLUMNS + SCOPED_RECEIPTS + " and a.idempotency_key=#{key}")
    @ResultMap("applicationReceipt")
    ReceiptRow byKey(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("key") String key);

    @Select("""
            select exists (
                select 1 from metadata_release_application original
                join metadata_release_installation oi on oi.app_id=original.app_id and oi.id=original.installation_id
                join metadata_release_application_item own on own.app_id=original.app_id and own.application_id=original.id
                join metadata_release_application_item other on other.schema_version=2
                    and other.resource_type=own.resource_type and other.resource_code=own.resource_code
                    and other.owner_scope=own.owner_scope and other.owner_app_id is not distinct from own.owner_app_id
                    and other.owner_tenant_id is not distinct from own.owner_tenant_id
                join metadata_release_application newer on newer.app_id=other.app_id and newer.id=other.application_id
                where original.app_id=#{appId} and original.id=#{id} and oi.operation_tenant_id=#{tenantId}
                    and original.operation_tenant_id=#{tenantId} and original.schema_version=2
                    and (newer.applied_at,newer.id) > (original.applied_at,original.id)
            )
            """)
    boolean hasLaterApplication(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("id") Long id);

    @Select("select exists(select 1" + SCOPED_RECEIPTS + " and a.reverts_application_id=#{id})")
    boolean hasRevert(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("id") Long id);

    @Select("<script>select " + RECEIPT_COLUMNS + SCOPED_RECEIPTS + " and a.installation_id=#{installationId}"
            + " <if test='key != null'>and a.idempotency_key=#{key}</if> order by a.applied_at desc,a.id desc limit #{limit} offset #{offset}</script>")
    @ResultMap("applicationReceipt")
    List<ReceiptRow> history(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("installationId") Long installationId,
            @Param("offset") long offset, @Param("limit") int limit, @Param("key") String key);

    @Select("<script>select count(*)" + SCOPED_RECEIPTS + " and a.installation_id=#{installationId}"
            + " <if test='key != null'>and a.idempotency_key=#{key}</if></script>")
    long count(@Param("appId") Long appId, @Param("tenantId") Long tenantId,
            @Param("installationId") Long installationId, @Param("key") String key);

    record PreviewRow(int schemaVersion,String snapshot) { }
    record ReceiptRow(String result,String idempotencyKey,Long actorId,Long previewId,String reason,int schemaVersion,
            Long id,Long installationId,String operation,Long revertsApplicationId,String requestDigest,Instant appliedAt) { }
}
