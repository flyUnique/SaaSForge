package io.saasforge.ai.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Set;

@Mapper
public interface AiInvocationMapper extends BaseMapper<AiInvocationEntity> {

    @Select("""
            <script>
            SELECT async_job_id
            FROM ai_invocation
            WHERE tenant_id = #{tenantId}
              AND async_job_id IN
              <foreach collection="asyncJobIds" item="asyncJobId" open="(" separator="," close=")">
                  #{asyncJobId}
              </foreach>
            ORDER BY async_job_id
            </script>
            """)
    List<Long> findReferencedAsyncJobIds(
            @Param("tenantId") Long tenantId,
            @Param("asyncJobIds") Set<Long> asyncJobIds
    );
}
