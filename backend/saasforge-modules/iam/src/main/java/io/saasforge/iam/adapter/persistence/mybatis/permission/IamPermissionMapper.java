package io.saasforge.iam.adapter.persistence.mybatis.permission;

import java.util.List;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface IamPermissionMapper extends BaseMapper<IamPermissionEntity> {

    String VISIBLE_PERMISSION = """
            (p.metadata_scope = 'GLOBAL' and p.app_id is null and p.tenant_id is null
                or p.metadata_scope = 'APP' and p.app_id = #{appId} and p.tenant_id is null
                or p.metadata_scope = 'TENANT' and p.app_id = #{appId} and p.tenant_id = #{tenantId})
            """;

    // Choose the owner before filtering. A disabled override must not revive its GLOBAL definition.
    String EFFECTIVE_PERMISSIONS = """
            select distinct on (p.permission_code) p.permission_code, p.permission_type, p.status,
                   p.api_key_enabled, p.api_key_risk_level
            from sys_permission p where
            """ + VISIBLE_PERMISSION + """
            order by p.permission_code, case p.metadata_scope when 'TENANT' then 1 when 'APP' then 2 else 3 end
            """;

    @Select("""
            select permission_code from (
            """ + EFFECTIVE_PERMISSIONS + """
            ) current_permission
            where status = 'ACTIVE' and permission_type = 'API' and api_key_enabled and api_key_risk_level <> 'FORBIDDEN'
            order by permission_code
            """)
    List<String> selectApiKeyEnabledCodes(@Param("tenantId") Long tenantId, @Param("appId") Long appId);

    @Insert("""
            insert into sys_permission(id,tenant_id,app_id,metadata_scope,permission_code,permission_name,permission_type,
                resource_code,action_code,status,api_key_enabled,api_key_risk_level,description,created_at,updated_at,
                created_by_type,created_by_id,created_execution_reference,
                updated_by_type,updated_by_id,updated_execution_reference,version_no)
            values(#{id},#{tenantId,jdbcType=BIGINT},#{appId,jdbcType=BIGINT},#{metadataScope},#{permissionCode},#{permissionName},#{permissionType},
                #{resourceCode},#{actionCode},#{status},#{apiKeyEnabled},#{apiKeyRiskLevel},#{description,jdbcType=VARCHAR},#{createdAt},#{updatedAt},
                #{createdByType},#{createdById,jdbcType=BIGINT},#{createdExecutionReference,jdbcType=VARCHAR},
                #{updatedByType},#{updatedById,jdbcType=BIGINT},#{updatedExecutionReference,jdbcType=VARCHAR},#{versionNo})
            """)
    int insertAudited(IamPermissionEntity entity);

    @Update("""
            update sys_permission set permission_code=#{row.permissionCode},permission_name=#{row.permissionName},
                permission_type=#{row.permissionType},resource_code=#{row.resourceCode},action_code=#{row.actionCode},status=#{row.status},
                api_key_enabled=#{row.apiKeyEnabled},api_key_risk_level=#{row.apiKeyRiskLevel},description=#{row.description,jdbcType=VARCHAR},
                updated_at=#{row.updatedAt},updated_by_type=#{row.updatedByType},updated_by_id=#{row.updatedById,jdbcType=BIGINT},
                updated_execution_reference=#{row.updatedExecutionReference,jdbcType=VARCHAR},
                version_no=#{row.versionNo}
            where id=#{row.id} and metadata_scope=#{row.metadataScope}
                and app_id is not distinct from #{row.appId,jdbcType=BIGINT}
                and tenant_id is not distinct from #{row.tenantId,jdbcType=BIGINT} and version_no=#{expectedVersionNo}
            """)
    int updateAudited(@Param("row") IamPermissionEntity entity, @Param("expectedVersionNo") long expectedVersionNo);

    @Select("""
            select * from sys_permission where metadata_scope=#{scope} and app_id is not distinct from #{appId,jdbcType=BIGINT}
                and tenant_id is not distinct from #{tenantId,jdbcType=BIGINT} and permission_code=#{code}
            """)
    IamPermissionEntity selectExactBindingDefinition(@Param("scope") String scope, @Param("appId") Long appId,
            @Param("tenantId") Long tenantId, @Param("code") String code);

    @Select("""
            select * from sys_permission
            where status='ACTIVE' and (metadata_scope='GLOBAL' and app_id is null and tenant_id is null
                or metadata_scope='APP' and app_id=#{appId} and tenant_id is null
                or metadata_scope='TENANT' and app_id=#{appId} and tenant_id=#{tenantId})
                and (#{search}='' or position(#{search} in permission_code)>0 or position(#{search} in permission_name)>0)
            order by permission_code, metadata_scope, id limit #{limit} offset #{offset}
            """)
    List<IamPermissionEntity> selectBindingCandidates(@Param("appId") Long appId, @Param("tenantId") Long tenantId,
            @Param("offset") int offset, @Param("limit") int limit, @Param("search") String search);

    @Select("""
            SELECT COALESCE((
                SELECT status = 'ACTIVE'
                FROM sys_permission
                WHERE permission_code = #{permissionCode}
                  AND tenant_id IS NULL
                  AND (
                      (metadata_scope = 'GLOBAL' AND app_id IS NULL)
                      OR (metadata_scope = 'APP' AND app_id = #{appId})
                  )
                ORDER BY CASE metadata_scope WHEN 'APP' THEN 1 ELSE 2 END
                LIMIT 1
            ), false)
            """)
    boolean existsActiveForApp(
            @Param("appId") Long appId,
            @Param("permissionCode") String permissionCode
    );
}
