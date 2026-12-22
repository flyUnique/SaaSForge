package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface AgentMcpConnectionMapper extends BaseMapper<AgentMcpConnectionEntity> {

    @Select("""
            select c.id as connection_id, s.id as snapshot_id,
                case when #{memberType} = 'RESOURCE' then m.value->>'uri'
                     when #{memberType} = 'RESOURCE_TEMPLATE' then m.value->>'uriTemplate'
                     else m.value->>'name' end as member_code
            from agent_mcp_connection c
            join lateral (select d.* from agent_mcp_capability_snapshot d
                where d.app_id=c.app_id and d.tenant_id=c.tenant_id and d.connection_id=c.id
                order by d.snapshot_no desc limit 1) s on s.connection_version_no=c.version_no and s.discovery_status='SUCCEEDED'
            cross join lateral jsonb_array_elements(case #{memberType}
                when 'TOOL' then s.tools_payload when 'RESOURCE' then s.resources_payload
                when 'RESOURCE_TEMPLATE' then s.resource_templates_payload when 'PROMPT' then s.prompts_payload
                else '[]'::jsonb end) m(value)
            where c.app_id=#{appId} and c.tenant_id=#{tenantId} and c.status='ACTIVE'
                and (#{search} = '' or position(#{search} in c.connection_code)>0 or position(#{search} in
                    case when #{memberType} = 'RESOURCE' then m.value->>'uri'
                         when #{memberType} = 'RESOURCE_TEMPLATE' then m.value->>'uriTemplate' else m.value->>'name' end)>0)
            order by c.id, member_code
            limit #{limit} offset #{offset}
            """)
    List<io.saasforge.agent.port.metadata.AgentMcpBindingCandidateRepository.Candidate> selectBindingCandidates(
            @Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("memberType") String memberType,
            @Param("offset") int offset, @Param("limit") int limit, @Param("search") String search);

    @Select("""
            select c.id,
                   c.app_id,
                   c.tenant_id,
                   c.connection_code,
                   c.connection_name,
                   c.description,
                   c.transport,
                   c.endpoint_uri,
                   c.security_revision,
                   c.egress_policy::text as egress_policy,
                   c.status,
                   c.created_by_type,
                   c.created_by_id,
                   c.updated_by_type,
                   c.updated_by_id,
                   c.created_at,
                   c.updated_at,
                   c.version_no
            from agent_mcp_connection c
            where c.app_id = #{appId}
              and c.tenant_id = #{tenantId}
              and c.id = #{id}
            """)
    @Results(id = "agentMcpConnectionMap", value = {
            @Result(column = "id", property = "id"),
            @Result(column = "app_id", property = "appId"),
            @Result(column = "tenant_id", property = "tenantId"),
            @Result(column = "connection_code", property = "connectionCode"),
            @Result(column = "connection_name", property = "connectionName"),
            @Result(column = "description", property = "description"),
            @Result(column = "transport", property = "transport"),
            @Result(column = "endpoint_uri", property = "endpointUri"),
            @Result(column = "security_revision", property = "securityRevision"),
            @Result(column = "egress_policy", property = "egressPolicy", typeHandler = JsonbStringTypeHandler.class),
            @Result(column = "status", property = "status"),
            @Result(column = "created_by_type", property = "createdByType"),
            @Result(column = "created_by_id", property = "createdById"),
            @Result(column = "updated_by_type", property = "updatedByType"),
            @Result(column = "updated_by_id", property = "updatedById"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt"),
            @Result(column = "version_no", property = "versionNo")
    })
    AgentMcpConnectionEntity selectByIdScoped(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("id") Long id
    );

    @Select("""
            select c.id,
                   c.app_id,
                   c.tenant_id,
                   c.connection_code,
                   c.connection_name,
                   c.description,
                   c.transport,
                   c.endpoint_uri,
                   c.security_revision,
                   c.egress_policy::text as egress_policy,
                   c.status,
                   c.created_by_type,
                   c.created_by_id,
                   c.updated_by_type,
                   c.updated_by_id,
                   c.created_at,
                   c.updated_at,
                   c.version_no
            from agent_mcp_connection c
            where c.app_id = #{appId}
              and c.tenant_id = #{tenantId}
              and c.connection_code = #{code}
            order by c.id asc
            limit 1
            """)
    @ResultMap("agentMcpConnectionMap")
    AgentMcpConnectionEntity selectByCodeScoped(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("code") String code
    );

    @Select("""
            select c.id,
                   c.app_id,
                   c.tenant_id,
                   c.connection_code,
                   c.connection_name,
                   c.description,
                   c.transport,
                   c.endpoint_uri,
                   c.security_revision,
                   c.egress_policy::text as egress_policy,
                   c.status,
                   c.created_by_type,
                   c.created_by_id,
                   c.updated_by_type,
                   c.updated_by_id,
                   c.created_at,
                   c.updated_at,
                   c.version_no
            from agent_mcp_connection c
            where c.app_id = #{appId}
              and c.tenant_id = #{tenantId}
              and c.id > #{afterIdExclusive}
            order by c.id asc
            limit #{limit}
            """)
    @ResultMap("agentMcpConnectionMap")
    List<AgentMcpConnectionEntity> selectPageScoped(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("afterIdExclusive") long afterIdExclusive,
            @Param("limit") int limit
    );

    @Select("""
            select id, app_id, tenant_id, connection_code, connection_name, description, transport, endpoint_uri,
                   security_revision, egress_policy, status, created_by_type, created_by_id, updated_by_type,
                   updated_by_id, created_at, updated_at, version_no
            from agent_mcp_connection where app_id = #{appId} and tenant_id = #{tenantId} and id = #{id} for update
            """)
    @ResultMap("agentMcpConnectionMap")
    AgentMcpConnectionEntity lockByIdScoped(@Param("appId") Long appId, @Param("tenantId") Long tenantId,
                                            @Param("id") Long id);

    @Update("""
            update agent_mcp_connection
            set connection_name = #{entity.connectionName},
                description = #{entity.description,jdbcType=VARCHAR},
                transport = #{entity.transport},
                endpoint_uri = #{entity.endpointUri},
                security_revision = #{entity.securityRevision},
                egress_policy = #{entity.egressPolicy,jdbcType=OTHER,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                status = #{entity.status},
                updated_by_type = #{entity.updatedByType},
                updated_by_id = #{entity.updatedById},
                updated_at = #{entity.updatedAt},
                version_no = version_no + 1
            where id = #{entity.id}
              and app_id = #{entity.appId}
              and tenant_id = #{entity.tenantId}
              and version_no = #{expectedVersionNo}
            """)
    int updateIfVersionMatches(
            @Param("entity") AgentMcpConnectionEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo
    );
}
