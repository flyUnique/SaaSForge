package io.saasforge.iam.adapter.persistence.mybatis.access;

import io.saasforge.iam.adapter.persistence.mybatis.role.IamRoleEntity;
import io.saasforge.iam.adapter.persistence.mybatis.user.IamUserEntity;
import io.saasforge.iam.application.IamRoleUserView;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface IamRoleUserQueryMapper {

    @Select("""
            <script>
            SELECT user_account.id AS user_id,
                   user_account.username,
                   user_account.display_name,
                   user_account.user_type,
                   user_account.status,
                   (
                       SELECT org_unit.org_name
                       FROM sys_org_member org_member
                       JOIN sys_org_unit org_unit
                           ON org_unit.id = org_member.org_id
                           AND org_unit.tenant_id = org_member.tenant_id
                       WHERE org_member.tenant_id = #{tenantId}
                         AND org_member.user_id = user_account.id
                         AND org_member.status = 'ACTIVE'
                       ORDER BY org_member.primary_member DESC,
                                org_unit.sort_no,
                                org_unit.org_code,
                                org_member.id
                       LIMIT 1
                   ) AS primary_organization_name
            FROM sys_user user_account
            JOIN sys_user_tenant user_tenant
                ON user_tenant.user_id = user_account.id
            <if test="assignedOnly">
            JOIN sys_user_role role_grant
                ON role_grant.user_id = user_account.id
                AND role_grant.tenant_id = user_tenant.tenant_id
                AND role_grant.role_id = #{roleId}
            </if>
            WHERE user_tenant.tenant_id = #{tenantId}
              AND user_tenant.status = 'ACTIVE'
              AND user_account.user_type = #{userType}
              AND user_account.status = 'ACTIVE'
            <if test="!assignedOnly">
              AND NOT EXISTS (
                  SELECT 1
                  FROM sys_user_role existing_grant
                  WHERE existing_grant.tenant_id = user_tenant.tenant_id
                    AND existing_grant.user_id = user_account.id
                    AND existing_grant.role_id = #{roleId}
              )
            </if>
            <if test="keyword != null">
              AND (LOWER(user_account.username) LIKE CONCAT('%', LOWER(#{keyword}), '%')
                   OR LOWER(user_account.display_name) LIKE CONCAT('%', LOWER(#{keyword}), '%'))
            </if>
            ORDER BY user_account.username, user_account.id
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<IamRoleUserView> selectRoleUsers(
            @Param("tenantId") Long tenantId,
            @Param("roleId") Long roleId,
            @Param("userType") String userType,
            @Param("assignedOnly") boolean assignedOnly,
            @Param("keyword") String keyword,
            @Param("limit") int limit,
            @Param("offset") long offset
    );

    @Select("""
            <script>
            SELECT COUNT(DISTINCT user_account.id)
            FROM sys_user user_account
            JOIN sys_user_tenant user_tenant
                ON user_tenant.user_id = user_account.id
            <if test="assignedOnly">
            JOIN sys_user_role role_grant
                ON role_grant.user_id = user_account.id
                AND role_grant.tenant_id = user_tenant.tenant_id
                AND role_grant.role_id = #{roleId}
            </if>
            WHERE user_tenant.tenant_id = #{tenantId}
              AND user_tenant.status = 'ACTIVE'
              AND user_account.user_type = #{userType}
              AND user_account.status = 'ACTIVE'
            <if test="!assignedOnly">
              AND NOT EXISTS (
                  SELECT 1
                  FROM sys_user_role existing_grant
                  WHERE existing_grant.tenant_id = user_tenant.tenant_id
                    AND existing_grant.user_id = user_account.id
                    AND existing_grant.role_id = #{roleId}
              )
            </if>
            <if test="keyword != null">
              AND (LOWER(user_account.username) LIKE CONCAT('%', LOWER(#{keyword}), '%')
                   OR LOWER(user_account.display_name) LIKE CONCAT('%', LOWER(#{keyword}), '%'))
            </if>
            </script>
            """)
    long countRoleUsers(
            @Param("tenantId") Long tenantId,
            @Param("roleId") Long roleId,
            @Param("userType") String userType,
            @Param("assignedOnly") boolean assignedOnly,
            @Param("keyword") String keyword
    );

    @Select("""
            SELECT user_account.*
            FROM sys_user user_account
            JOIN sys_user_tenant user_tenant
                ON user_tenant.user_id = user_account.id
            WHERE user_tenant.tenant_id = #{tenantId}
              AND user_tenant.status = 'ACTIVE'
              AND user_account.status = 'ACTIVE'
              AND user_account.id = #{userId}
            """)
    IamUserEntity selectUserById(@Param("tenantId") Long tenantId, @Param("userId") Long userId);

    @Select("""
            SELECT role.*
            FROM sys_role role
            JOIN sys_user_role role_grant
                ON role_grant.role_id = role.id
                AND role_grant.tenant_id = role.tenant_id
            JOIN sys_user_tenant user_tenant
                ON user_tenant.user_id = role_grant.user_id
                AND user_tenant.tenant_id = role_grant.tenant_id
            WHERE role.tenant_id = #{tenantId}
              AND role_grant.user_id = #{userId}
              AND user_tenant.status = 'ACTIVE'
              AND role.status = 'ACTIVE'
            ORDER BY role.role_code, role.id
            """)
    List<IamRoleEntity> selectRolesByUserId(@Param("tenantId") Long tenantId, @Param("userId") Long userId);

    @Select("""
            SELECT COUNT(DISTINCT user_account.id)
            FROM sys_user user_account
            JOIN sys_user_tenant user_tenant
                ON user_tenant.user_id = user_account.id
                AND user_tenant.tenant_id = #{tenantId}
                AND user_tenant.status = 'ACTIVE'
            JOIN sys_user_role role_grant
                ON role_grant.user_id = user_account.id
                AND role_grant.tenant_id = user_tenant.tenant_id
            JOIN sys_role role
                ON role.id = role_grant.role_id
                AND role.tenant_id = role_grant.tenant_id
            WHERE user_account.status = 'ACTIVE'
              AND role.status = 'ACTIVE'
              AND role.role_code = #{roleCode}
            """)
    long countActiveUsersByRoleCode(@Param("tenantId") Long tenantId, @Param("roleCode") String roleCode);
}
