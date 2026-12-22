package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface FileParseFlowDecisionMapper extends BaseMapper<FileParseFlowDecisionEntity> {
    @org.apache.ibatis.annotations.Options(flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("select id, tenant_id, source_app_id, flow_run_id, node_id, attempt_id, flow_generation, decision_type, decision_slot, selected_code, input_digest, rule_digest, evidence_digest, evidence, original_attempt_id, reuse_source_decision_id, recognition_path_digest, occurred_at, execution_ref from file_parse_flow_decision where tenant_id=#{scope.tenantId} and source_app_id=#{scope.sourceAppId} and id=#{id}")
    FileParseFlowDecisionEntity scoped(@Param("scope") FileParseFlowScope scope,@Param("id") Long id);
}
