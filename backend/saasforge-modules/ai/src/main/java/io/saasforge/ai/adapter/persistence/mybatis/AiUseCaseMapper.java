package io.saasforge.ai.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import io.saasforge.ai.core.AiUseCase;

@Mapper
public interface AiUseCaseMapper extends BaseMapper<AiUseCaseEntity> {
    @org.apache.ibatis.annotations.Select("<script>select * from ai_use_case ${ew.customSqlSegment}</script>")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<AiUseCaseEntity> selectRuntimeRows(@Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<AiUseCaseEntity> selector);

    @Delete("""
            delete from ai_prompt_installation_withdrawal w using ai_use_case u
            where w.use_case_id=u.id and u.id=#{expected.id} and u.app_id=#{expected.appId}
              and u.tenant_id=#{expected.tenantId} and u.use_case_code=#{expected.useCaseCode}
              and u.version_no=#{expected.versionNo}
            """)
    int clearWithdrawalForDeletion(@Param("expected") AiUseCase expected);
}
