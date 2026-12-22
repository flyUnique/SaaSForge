package io.saasforge.iam.adapter.persistence.mybatis.access;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;

@Mapper
public interface IamRolePermissionMapper extends BaseMapper<IamRolePermissionEntity> {

    @Insert("""
            INSERT INTO sys_role_permission (id, tenant_id, role_id, permission_id, created_at)
            VALUES (#{id}, #{tenantId}, #{roleId}, #{permissionId}, #{createdAt})
            ON CONFLICT (tenant_id, role_id, permission_id) DO NOTHING
            """)
    int insertIgnoringConflict(
            @Param("id") Long id,
            @Param("tenantId") Long tenantId,
            @Param("roleId") Long roleId,
            @Param("permissionId") Long permissionId,
            @Param("createdAt") Instant createdAt
    );
}
