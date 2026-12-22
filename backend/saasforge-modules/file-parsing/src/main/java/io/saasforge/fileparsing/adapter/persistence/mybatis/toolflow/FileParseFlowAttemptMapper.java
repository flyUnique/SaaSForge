package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface FileParseFlowAttemptMapper extends BaseMapper<FileParseFlowAttemptEntity> {
    @org.apache.ibatis.annotations.Options(flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("select id, tenant_id, source_app_id, flow_run_id, node_id, attempt_no, owner_kind, owner_id, owner_generation, flow_generation, parent_job_id, job_id, job_attempt, stage_receipt_id, root_supervision_generation, root_supervision_attempt, execution_window_no, lease_token, lease_until, deadline, input_digest, tool_digest, outcome, native_ref_kind, native_ref_id, native_use, native_slot, target_binding_digest, output_payload, output_ref, output_digest, error_type, error_code, reused_from_attempt_id, executed_by_type, executed_by_id, execution_ref, started_at, completed_at from file_parse_flow_attempt where tenant_id=#{scope.tenantId} and source_app_id=#{scope.sourceAppId} and id=#{id}")
    FileParseFlowAttemptEntity scoped(@Param("scope") FileParseFlowScope scope,@Param("id") Long id);
}
