package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface FileParseFlowNodeMapper extends BaseMapper<FileParseFlowNodeEntity> {
    @org.apache.ibatis.annotations.Options(flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("select id, tenant_id, source_app_id, flow_run_id, node_path, instance_key, parent_node_id, item_key, item_order, kind, state, current_attempt, activation_no, current_job_id, accepted_attempt_id, reuse_decision_id, result_digest, next_run_at, error_type, error_code, execution_ref, created_at, updated_at, version_no from file_parse_flow_node where tenant_id=#{scope.tenantId} and source_app_id=#{scope.sourceAppId} and id=#{id}")
    FileParseFlowNodeEntity scoped(@Param("scope") FileParseFlowScope scope,@Param("id") Long id);
}
