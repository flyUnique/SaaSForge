package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface FileParseFlowDependencyMapper extends BaseMapper<FileParseFlowDependencyEntity> {
    @org.apache.ibatis.annotations.Options(flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("select id, tenant_id, source_app_id, flow_run_id, attempt_id, reference_kind, reference_id, reference_role, content_digest, bound_at, execution_ref from file_parse_flow_dependency where tenant_id=#{scope.tenantId} and source_app_id=#{scope.sourceAppId} and id=#{id}")
    FileParseFlowDependencyEntity scoped(@Param("scope") FileParseFlowScope scope,@Param("id") Long id);
}
