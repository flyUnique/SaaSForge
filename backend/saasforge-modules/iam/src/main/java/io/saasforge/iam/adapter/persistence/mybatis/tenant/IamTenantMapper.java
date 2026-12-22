package io.saasforge.iam.adapter.persistence.mybatis.tenant;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.iam.port.IamTenantCandidate;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface IamTenantMapper extends BaseMapper<IamTenantEntity> {

    @Select("""
            select t.*
            from sys_user_tenant ut
            join sys_tenant t on t.id = ut.tenant_id and t.status = 'ACTIVE'
            join sys_tenant_app ta on ta.tenant_id = t.id and ta.app_id = #{appId} and ta.status = 'ACTIVE'
            join sys_app a on a.id = ta.app_id and a.status = 'ACTIVE'
            where ut.user_id = #{userId} and ut.status = 'ACTIVE'
            order by t.id
            """)
    List<IamTenantEntity> selectActiveForUserApp(@Param("userId") Long userId, @Param("appId") Long appId);

    String CANDIDATE_FILTER = """
            from sys_tenant t
            join sys_tenant_app ta on ta.tenant_id = t.id
            where ta.app_id = #{appId}
            <if test="keyword != null">
                and (position(lower(#{keyword}) in lower(t.tenant_code)) &gt; 0
                    or position(lower(#{keyword}) in lower(t.tenant_name)) &gt; 0)
            </if>
            <if test="ids != null and !ids.isEmpty()">
                and t.id in
                <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </if>
            """;

    @Select("<script>select count(*) " + CANDIDATE_FILTER + "</script>")
    long countCandidates(@Param("appId") Long appId, @Param("keyword") String keyword, @Param("ids") List<Long> ids);

    @Select("""
            <script>
            select t.id as tenant_id, t.tenant_code, t.tenant_name,
                (t.status = 'ACTIVE' and ta.status = 'ACTIVE') as available
            """ + CANDIDATE_FILTER + """
            order by t.tenant_code asc, t.id asc
            limit #{limit} offset #{offset}
            </script>
            """)
    List<IamTenantCandidate> findCandidates(
            @Param("appId") Long appId,
            @Param("keyword") String keyword,
            @Param("ids") List<Long> ids,
            @Param("offset") long offset,
            @Param("limit") int limit
    );

    @Select("""
            select t.id
            from sys_tenant t
            join sys_tenant_app ta on ta.tenant_id = t.id
            where ta.app_id = #{appId}
                and t.status = 'ACTIVE'
                and ta.status = 'ACTIVE'
            order by t.id asc
            """)
    List<Long> findActiveTenantIdsByAppId(@Param("appId") Long appId);

    @Select("""
            <script>
            select id
            from sys_tenant
            <where>
                <if test="afterTenantId != null">
                    id &gt; #{afterTenantId}
                </if>
            </where>
            order by id asc
            limit #{limit}
            </script>
            """)
    List<Long> findRetentionTenantIds(
            @Param("afterTenantId") Long afterTenantId,
            @Param("limit") int limit
    );
}
