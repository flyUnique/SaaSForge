package io.saasforge.iam.adapter.persistence.mybatis.organization;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface IamOrganizationQueryMapper {

    @Select("""
            <script>
            WITH scoped_employee_ids AS (
                SELECT DISTINCT user_account.id
                FROM sys_user user_account
                JOIN sys_user_tenant user_tenant
                    ON user_tenant.user_id = user_account.id
                LEFT JOIN sys_org_member scoped_member
                    ON scoped_member.user_id = user_account.id
                    AND scoped_member.tenant_id = user_tenant.tenant_id
                    AND scoped_member.status = 'ACTIVE'
                LEFT JOIN sys_org_unit scoped_org
                    ON scoped_org.id = scoped_member.org_id
                    AND scoped_org.tenant_id = scoped_member.tenant_id
                <if test="roleId != null">
                JOIN sys_user_role role_grant
                    ON role_grant.user_id = user_account.id
                    AND role_grant.tenant_id = user_tenant.tenant_id
                    AND role_grant.role_id = #{roleId}
                </if>
                <if test="orgId != null">
                JOIN sys_org_unit root_org
                    ON root_org.id = #{orgId}
                    AND root_org.tenant_id = #{tenantId}
                </if>
                WHERE user_tenant.tenant_id = #{tenantId}
                  AND user_tenant.status = 'ACTIVE'
                  AND user_account.user_type = 'INTERNAL'
                  AND user_account.status = 'ACTIVE'
                <if test="orgId != null">
                  AND (scoped_org.path = root_org.path OR scoped_org.path LIKE CONCAT(root_org.path, '/%'))
                </if>
                ORDER BY user_account.id
                LIMIT #{limit} OFFSET #{offset}
            )
            SELECT user_account.id AS user_id,
                   user_account.username,
                   user_account.mobile,
                   user_account.email,
                   user_account.display_name,
                   user_account.status AS user_status,
                   org_member.org_id,
                   org_unit.org_name,
                   org_member.position_id,
                   position.position_name,
                   org_member.primary_member,
                   org_member.leader
            FROM scoped_employee_ids scoped_employee
            JOIN sys_user user_account ON user_account.id = scoped_employee.id
            LEFT JOIN sys_org_member org_member
                ON org_member.user_id = scoped_employee.id
                AND org_member.tenant_id = #{tenantId}
                AND org_member.status = 'ACTIVE'
            LEFT JOIN sys_org_unit org_unit
                ON org_unit.id = org_member.org_id
                AND org_unit.tenant_id = org_member.tenant_id
            LEFT JOIN sys_position position
                ON position.id = org_member.position_id
                AND position.tenant_id = org_member.tenant_id
            ORDER BY user_account.id, org_member.primary_member DESC, org_unit.sort_no, org_unit.org_code, org_member.id
            </script>
            """)
    List<IamEmployeeOrganizationRow> selectEmployeeRows(
            @Param("tenantId") Long tenantId,
            @Param("orgId") Long orgId,
            @Param("roleId") Long roleId,
            @Param("limit") int limit,
            @Param("offset") long offset
    );

    @Select("""
            SELECT user_account.id AS user_id,
                   user_account.username,
                   user_account.mobile,
                   user_account.email,
                   user_account.display_name,
                   user_account.status AS user_status,
                   org_member.org_id,
                   org_unit.org_name,
                   org_member.position_id,
                   position.position_name,
                   org_member.primary_member,
                   org_member.leader
            FROM sys_user user_account
            JOIN sys_user_tenant user_tenant
                ON user_tenant.user_id = user_account.id
                AND user_tenant.tenant_id = #{tenantId}
                AND user_tenant.status = 'ACTIVE'
            LEFT JOIN sys_org_member org_member
                ON org_member.user_id = user_account.id
                AND org_member.tenant_id = user_tenant.tenant_id
                AND org_member.status = 'ACTIVE'
            LEFT JOIN sys_org_unit org_unit
                ON org_unit.id = org_member.org_id
                AND org_unit.tenant_id = org_member.tenant_id
            LEFT JOIN sys_position position
                ON position.id = org_member.position_id
                AND position.tenant_id = org_member.tenant_id
            WHERE user_account.id = #{userId}
              AND user_account.user_type = 'INTERNAL'
              AND user_account.status = 'ACTIVE'
            ORDER BY org_member.primary_member DESC, org_unit.sort_no, org_unit.org_code, org_member.id
            """)
    List<IamEmployeeOrganizationRow> selectEmployeeRowsByUserId(
            @Param("tenantId") Long tenantId,
            @Param("userId") Long userId
    );

    @Select("""
            <script>
            SELECT COUNT(DISTINCT user_account.id)
            FROM sys_user user_account
            JOIN sys_user_tenant user_tenant
                ON user_tenant.user_id = user_account.id
                LEFT JOIN sys_org_member scoped_member
                    ON scoped_member.user_id = user_account.id
                    AND scoped_member.tenant_id = user_tenant.tenant_id
                    AND scoped_member.status = 'ACTIVE'
            LEFT JOIN sys_org_unit scoped_org
                ON scoped_org.id = scoped_member.org_id
                AND scoped_org.tenant_id = scoped_member.tenant_id
            <if test="roleId != null">
            JOIN sys_user_role role_grant
                ON role_grant.user_id = user_account.id
                AND role_grant.tenant_id = user_tenant.tenant_id
                AND role_grant.role_id = #{roleId}
            </if>
            <if test="orgId != null">
            JOIN sys_org_unit root_org
                ON root_org.id = #{orgId}
                AND root_org.tenant_id = #{tenantId}
            </if>
            WHERE user_tenant.tenant_id = #{tenantId}
              AND user_tenant.status = 'ACTIVE'
              AND user_account.user_type = 'INTERNAL'
              AND user_account.status = 'ACTIVE'
            <if test="orgId != null">
              AND (scoped_org.path = root_org.path OR scoped_org.path LIKE CONCAT(root_org.path, '/%'))
            </if>
            </script>
            """)
    long countDistinctEmployees(
            @Param("tenantId") Long tenantId,
            @Param("orgId") Long orgId,
            @Param("roleId") Long roleId
    );
}
