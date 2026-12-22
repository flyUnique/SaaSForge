package io.saasforge.iam.adapter.persistence.mybatis.access;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;

@Mapper
public interface IamUserRoleMapper extends BaseMapper<IamUserRoleEntity> {

    @Insert("""
            INSERT INTO sys_user_role (id, tenant_id, user_id, role_id, created_at)
            VALUES (#{id}, #{tenantId}, #{userId}, #{roleId}, #{createdAt})
            ON CONFLICT (tenant_id, user_id, role_id) DO NOTHING
            """)
    int insertIgnoringConflict(
            @Param("id") Long id,
            @Param("tenantId") Long tenantId,
            @Param("userId") Long userId,
            @Param("roleId") Long roleId,
            @Param("createdAt") Instant createdAt
    );
}
