package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface FileParseFlowItemMapper extends BaseMapper<FileParseFlowItemEntity> {
    @org.apache.ibatis.annotations.Options(flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("select id, tenant_id, source_app_id, flow_run_id, foreach_node_id, item_key, stable_order, source_kind, source_id, source_digest, collection_digest, input_payload, frozen_at, execution_ref from file_parse_flow_item where tenant_id=#{scope.tenantId} and source_app_id=#{scope.sourceAppId} and id=#{id}")
    FileParseFlowItemEntity scoped(@Param("scope") FileParseFlowScope scope,@Param("id") Long id);
}
