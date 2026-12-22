package io.saasforge.metadatachange.adapter.persistence.mybatis;

import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.core.MetadataIdentity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import java.util.List;

public interface MetadataRevisionMapper {
    @Select(REFERENCE_COLUMNS + "where metadata_scope='APP' and app_id=#{appId} and tenant_id is null and resource_type=#{type} and resource_key=#{key} and version_no=#{version}")
    MetadataRevisionEntity findAppVersion(@Param("appId") Long appId, @Param("type") String type, @Param("key") String key, @Param("version") long version);
    @Select(REFERENCE_COLUMNS + "where metadata_scope='TENANT' and app_id=#{appId} and tenant_id=#{tenantId} and resource_type=#{type} and resource_key=#{key} and version_no=#{version}")
    MetadataRevisionEntity findTenantVersion(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("type") String type, @Param("key") String key, @Param("version") long version);
    @Select(REFERENCE_COLUMNS + "where metadata_scope='GLOBAL' and app_id is null and tenant_id is null and resource_type=#{type} and resource_key=#{key} and version_no=#{version}")
    MetadataRevisionEntity findGlobalVersion(@Param("type") String type, @Param("key") String key, @Param("version") long version);
    String PREFIX = "select id, metadata_scope, app_id, tenant_id, resource_type, resource_key, version_no, predecessor_id, operation, schema_version, ";
    String SUFFIX = "digest, restored_from_revision_id, changed_by, entry_app_id, entry_tenant_id, changed_at from metadata_resource_revision ";
    String COLUMNS = PREFIX + "snapshot_json, " + SUFFIX;
    String REFERENCE_COLUMNS = PREFIX + "cast(null as text) as snapshot_json, " + SUFFIX;
    @Select({"<script>", COLUMNS + "where metadata_scope=#{identity.scope} and app_id is not distinct from #{identity.appId} "
            + "and tenant_id is not distinct from #{identity.tenantId} and resource_type=#{identity.resourceType} and resource_key=#{identity.resourceKey} and id in",
            "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>", "</script>"})
    List<MetadataRevisionEntity> findExactBodies(@Param("identity") MetadataIdentity identity, @Param("ids") List<Long> ids);
    @Select(REFERENCE_COLUMNS + "where metadata_scope='APP' and app_id=#{appId} and tenant_id is null and resource_type=#{type} and resource_key=#{key} and id=#{id}")
    MetadataRevisionEntity findAppReference(@Param("appId") Long appId, @Param("type") String type, @Param("key") String key, @Param("id") Long id);
    @Select(REFERENCE_COLUMNS + "where metadata_scope='TENANT' and app_id=#{appId} and tenant_id=#{tenantId} and resource_type=#{type} and resource_key=#{key} and id=#{id}")
    MetadataRevisionEntity findTenantReference(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("type") String type, @Param("key") String key, @Param("id") Long id);
    @Select(REFERENCE_COLUMNS + "where metadata_scope='GLOBAL' and app_id is null and tenant_id is null and resource_type=#{type} and resource_key=#{key} and id=#{id}")
    MetadataRevisionEntity findGlobalReference(@Param("type") String type, @Param("key") String key, @Param("id") Long id);
    @Select(REFERENCE_COLUMNS + "where metadata_scope='APP' and app_id=#{appId} and tenant_id is null and resource_type=#{type} and resource_key=#{key} order by version_no desc limit #{limit} offset #{offset}")
    List<MetadataRevisionEntity> listAppReferences(@Param("appId") Long appId, @Param("type") String type, @Param("key") String key, @Param("offset") int offset, @Param("limit") int limit);
    @Select(REFERENCE_COLUMNS + "where metadata_scope='TENANT' and app_id=#{appId} and tenant_id=#{tenantId} and resource_type=#{type} and resource_key=#{key} order by version_no desc limit #{limit} offset #{offset}")
    List<MetadataRevisionEntity> listTenantReferences(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("type") String type, @Param("key") String key, @Param("offset") int offset, @Param("limit") int limit);
    @Select(REFERENCE_COLUMNS + "where metadata_scope='GLOBAL' and app_id is null and tenant_id is null and resource_type=#{type} and resource_key=#{key} order by version_no desc limit #{limit} offset #{offset}")
    List<MetadataRevisionEntity> listGlobalReferences(@Param("type") String type, @Param("key") String key, @Param("offset") int offset, @Param("limit") int limit);
    @Insert("""
            insert into metadata_resource_revision(id, head_id, metadata_scope, app_id, tenant_id, resource_type, resource_key, version_no,
                predecessor_id, operation, schema_version, snapshot_json, digest, restored_from_revision_id,
                changed_by_type, changed_by, entry_app_id, entry_tenant_id, changed_at)
            values(#{r.id}, #{headId}, #{r.identity.scope}, #{r.identity.appId}, #{r.identity.tenantId}, #{r.identity.resourceType}, #{r.identity.resourceKey},
                #{r.versionNo}, #{r.predecessorId}, #{r.operation}, #{r.snapshot.schemaVersion}, #{r.snapshot.canonicalJson},
                #{r.snapshot.digest}, #{r.restoredFromRevisionId}, 'SYS_USER', #{r.changedBy}, #{r.entryAppId}, #{r.entryTenantId}, #{r.changedAt})
            """)
    void insert(@Param("headId") Long headId, @Param("r") MetadataRevision revision);
    @Select(COLUMNS + "where metadata_scope='APP' and app_id=#{appId} and tenant_id is null and resource_type=#{type} and resource_key=#{key} and id=#{id}")
    MetadataRevisionEntity findApp(@Param("appId") Long appId, @Param("type") String type, @Param("key") String key, @Param("id") Long id);
    @Select("select count(*) from metadata_resource_revision where metadata_scope='APP' and app_id=#{appId} and tenant_id is null and resource_type=#{type} and resource_key=#{key}")
    long countApp(@Param("appId") Long appId, @Param("type") String type, @Param("key") String key);
    @Select(COLUMNS + "where metadata_scope='TENANT' and app_id=#{appId} and tenant_id=#{tenantId} and resource_type=#{type} and resource_key=#{key} and id=#{id}")
    MetadataRevisionEntity findTenant(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("type") String type, @Param("key") String key, @Param("id") Long id);
    @Select("select count(*) from metadata_resource_revision where metadata_scope='TENANT' and app_id=#{appId} and tenant_id=#{tenantId} and resource_type=#{type} and resource_key=#{key}")
    long countTenant(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("type") String type, @Param("key") String key);
    @Select(COLUMNS + "where metadata_scope='GLOBAL' and app_id is null and tenant_id is null and resource_type=#{type} and resource_key=#{key} and id=#{id}")
    MetadataRevisionEntity findGlobal(@Param("type") String type, @Param("key") String key, @Param("id") Long id);
    @Select("select count(*) from metadata_resource_revision where metadata_scope='GLOBAL' and app_id is null and tenant_id is null and resource_type=#{type} and resource_key=#{key}")
    long countGlobal(@Param("type") String type, @Param("key") String key);
}
