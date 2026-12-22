package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface FileParseFlowRunMapper extends BaseMapper<FileParseFlowRunEntity> {
    @org.apache.ibatis.annotations.Options(flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("select id, tenant_id, source_app_id, owner_kind, owner_id, production_request_id, projection_group_id, unit_id, original_root_unit_id, debug_run_id, run_case_id, owning_stage_code, tool_stage_code, purpose, repair_round_code, repair_source_digest, debug_side, debug_root_code, debug_side_plan_digest, flow_slot, definition_kind, profile_version_id, debug_snapshot_ref, debug_snapshot_digest, plan_digest, input_digest, plan_snapshot, input_payload, state, generation, owner_generation, parent_job_id, active_receipt_id, execution_window_no, deadline, expression_evaluation_count, dynamic_node_count, persisted_bytes, result_digest, safe_error_code, wait_reason, requested_by_type, requested_by_id, requested_by_ref, execution_ref, created_at, updated_at, version_no from file_parse_flow_run where tenant_id=#{scope.tenantId} and source_app_id=#{scope.sourceAppId} and id=#{id}")
    FileParseFlowRunEntity scoped(@Param("scope") FileParseFlowScope scope,@Param("id") Long id);
}
