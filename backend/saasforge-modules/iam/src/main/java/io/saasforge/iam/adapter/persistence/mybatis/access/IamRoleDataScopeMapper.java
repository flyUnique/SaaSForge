package io.saasforge.iam.adapter.persistence.mybatis.access;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.iam.core.access.IamScopeChangeSource;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface IamRoleDataScopeMapper extends BaseMapper<IamRoleDataScopeEntity> {

    @Insert("""
            INSERT INTO sys_role_data_scope_action
                (id, tenant_id, source_app_id, role_id, data_scope_id, grant_id, action_type,
                 origin, actor_type, actor_id, initialization_execution_id, trace_id, acted_at)
            VALUES (#{id}, #{source.tenantId}, #{source.sourceAppId}, #{grant.roleId},
                    #{grant.dataScopeId}, #{grant.id}, #{action}, #{source.origin}, #{source.actorType},
                    #{source.actorId}, #{source.initializationExecutionId}, #{source.traceId}, #{source.actedAt})
            """)
    int appendAction(@Param("id") Long id, @Param("grant") IamRoleDataScopeEntity grant,
            @Param("action") IamScopeChangeSource.Action action, @Param("source") IamScopeChangeSource source);
}
