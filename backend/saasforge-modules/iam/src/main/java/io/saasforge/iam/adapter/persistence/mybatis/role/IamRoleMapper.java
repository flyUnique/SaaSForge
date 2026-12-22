package io.saasforge.iam.adapter.persistence.mybatis.role;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.iam.adapter.persistence.mybatis.permission.IamPermissionMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.ResultType;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.session.ResultHandler;

import java.util.ArrayList;
import java.util.List;

@Mapper
public interface IamRoleMapper extends BaseMapper<IamRoleEntity> {

    enum AccessKind { ROLE, PERMISSION, SCOPE }

    record AccessFact(AccessKind kind, String code, String scopeType, String bindingId) {}

    default List<AccessFact> selectAccessFacts(Long tenantId, Long userId, Long appId) {
        // A ResultHandler bypasses the session cache without evicting unrelated reads at every execution fence.
        List<AccessFact> facts = new ArrayList<>();
        readAccessFacts(tenantId, userId, appId, context -> facts.add(context.getResultObject()));
        return facts;
    }

    // Each role contributes itself and two independent sets. Do not multiply permission rows by scope rows.
    // Check the most local definition even when it is disabled, and only for codes actually granted.
    @Options(useCache = false)
    @ResultType(AccessFact.class)
    @Select("""
            select distinct on (fact.kind, fact.item_id) fact.kind, fact.code, fact.scope_type, fact.binding_id
            from sys_user_role ur
            join sys_role r on r.id = ur.role_id and r.tenant_id = ur.tenant_id and r.status = 'ACTIVE'
            cross join lateral (
                select 'ROLE' as kind, r.id as item_id, r.role_code as code,
                       null::varchar as scope_type, null::varchar as binding_id
                union all
                select 'PERMISSION', p.id, p.permission_code, null, null
                from sys_role_permission rp
                join sys_permission p on p.id = rp.permission_id and p.status = 'ACTIVE'
                where rp.tenant_id = #{tenantId} and rp.role_id = r.id and
            """ + IamPermissionMapper.VISIBLE_PERMISSION + """
                  and coalesce(
                      (select t.status from sys_permission t
                       where t.metadata_scope = 'TENANT' and t.app_id = #{appId}
                         and t.tenant_id = #{tenantId} and t.permission_code = p.permission_code),
                      (select a.status from sys_permission a
                       where a.metadata_scope = 'APP' and a.app_id = #{appId}
                         and a.tenant_id is null and a.permission_code = p.permission_code),
                      p.status) = 'ACTIVE'
                union all
                select 'SCOPE', d.id, d.resource_code, d.scope_type, d.binding_id
                from sys_role_data_scope rd
                join sys_data_scope d on d.id = rd.data_scope_id and d.tenant_id = rd.tenant_id
                where rd.tenant_id = #{tenantId} and rd.role_id = r.id
            ) fact
            where ur.tenant_id = #{tenantId} and ur.user_id = #{userId}
            order by fact.kind, fact.item_id
            """)
    void readAccessFacts(@Param("tenantId") Long tenantId, @Param("userId") Long userId,
            @Param("appId") Long appId, ResultHandler<AccessFact> handler);

    @Select("""
            SELECT *
            FROM sys_role
            WHERE tenant_id = #{tenantId}
              AND id = #{roleId}
            FOR UPDATE
            """)
    IamRoleEntity selectByTenantAndIdForUpdate(
            @Param("tenantId") Long tenantId,
            @Param("roleId") Long roleId
    );
}
