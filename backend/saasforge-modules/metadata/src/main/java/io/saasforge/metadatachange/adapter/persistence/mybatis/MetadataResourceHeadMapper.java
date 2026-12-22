package io.saasforge.metadatachange.adapter.persistence.mybatis;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

public interface MetadataResourceHeadMapper {
    String COLUMNS = "select id, metadata_scope, app_id, tenant_id, resource_type, resource_key, version_no, current_revision_id from metadata_resource_head ";
    @Insert("insert into metadata_resource_head(id, metadata_scope, app_id, tenant_id, resource_type, resource_key, version_no) values(#{id}, 'APP', #{appId}, null, #{type}, #{key}, 0) on conflict do nothing")
    void ensureApp(@Param("id") Long id, @Param("appId") Long appId, @Param("type") String type, @Param("key") String key);
    @Insert("insert into metadata_resource_head(id, metadata_scope, app_id, tenant_id, resource_type, resource_key, version_no) values(#{id}, 'TENANT', #{appId}, #{tenantId}, #{type}, #{key}, 0) on conflict do nothing")
    void ensureTenant(@Param("id") Long id, @Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("type") String type, @Param("key") String key);
    @Insert("insert into metadata_resource_head(id, metadata_scope, app_id, tenant_id, resource_type, resource_key, version_no) values(#{id}, 'GLOBAL', null, null, #{type}, #{key}, 0) on conflict do nothing")
    void ensureGlobal(@Param("id") Long id, @Param("type") String type, @Param("key") String key);
    @Select(COLUMNS + "where metadata_scope='APP' and app_id=#{appId} and tenant_id is null and resource_type=#{type} and resource_key=#{key} for update")
    MetadataResourceHeadEntity lockApp(@Param("appId") Long appId, @Param("type") String type, @Param("key") String key);
    @Select(COLUMNS + "where metadata_scope='TENANT' and app_id=#{appId} and tenant_id=#{tenantId} and resource_type=#{type} and resource_key=#{key} for update")
    MetadataResourceHeadEntity lockTenant(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("type") String type, @Param("key") String key);
    @Select(COLUMNS + "where metadata_scope='GLOBAL' and app_id is null and tenant_id is null and resource_type=#{type} and resource_key=#{key} for update")
    MetadataResourceHeadEntity lockGlobal(@Param("type") String type, @Param("key") String key);
    @Select("select version_no from metadata_resource_head where metadata_scope='APP' and app_id=#{appId} and tenant_id is null and resource_type=#{type} and resource_key=#{key}")
    Long currentAppVersion(@Param("appId") Long appId, @Param("type") String type, @Param("key") String key);
    @Select("select version_no from metadata_resource_head where metadata_scope='TENANT' and app_id=#{appId} and tenant_id=#{tenantId} and resource_type=#{type} and resource_key=#{key}")
    Long currentTenantVersion(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("type") String type, @Param("key") String key);
    @Select("select version_no from metadata_resource_head where metadata_scope='GLOBAL' and app_id is null and tenant_id is null and resource_type=#{type} and resource_key=#{key}")
    Long currentGlobalVersion(@Param("type") String type, @Param("key") String key);
    @Update("update metadata_resource_head set version_no=#{version}, current_revision_id=#{revisionId} where id=#{id}")
    int advance(@Param("id") Long id, @Param("version") long version, @Param("revisionId") Long revisionId);
}
