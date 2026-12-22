package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;
import java.time.Instant;

/** Scoped technical process/fact; audit origins are explicit, with no creator/modifier fabrication. */
@TableName(value = "file_parse_flow_item", autoResultMap = true)
public class FileParseFlowItemEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("flow_run_id")
    Long flowRunId;
    @TableField("foreach_node_id")
    Long foreachNodeId;
    @TableField("item_key")
    String itemKey;
    @TableField("stable_order")
    Integer stableOrder;
    @TableField("source_kind")
    String sourceKind;
    @TableField("source_id")
    Long sourceId;
    @TableField("source_digest")
    String sourceDigest;
    @TableField("collection_digest")
    String collectionDigest;
    @TableField(value = "input_payload", typeHandler = JsonbStringTypeHandler.class)
    String inputPayload;
    @TableField("frozen_at")
    Instant frozenAt;
    @TableField("execution_ref")
    String executionRef;
}
