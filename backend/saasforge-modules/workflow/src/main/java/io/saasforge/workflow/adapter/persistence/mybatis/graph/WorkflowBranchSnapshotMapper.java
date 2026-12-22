package io.saasforge.workflow.adapter.persistence.mybatis.graph;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface WorkflowBranchSnapshotMapper extends BaseMapper<WorkflowBranchSnapshotEntity> {
}
