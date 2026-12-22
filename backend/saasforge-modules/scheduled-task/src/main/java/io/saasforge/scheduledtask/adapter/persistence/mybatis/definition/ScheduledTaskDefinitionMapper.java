package io.saasforge.scheduledtask.adapter.persistence.mybatis.definition;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface ScheduledTaskDefinitionMapper extends BaseMapper<ScheduledTaskDefinitionEntity> {

    @Select("select exists(select 1 from scheduled_task_schedule where definition_id = #{definitionId} and execution_scope = 'APP' and source_app_id <> #{appId})")
    boolean hasSchedulesOutsideApp(@Param("definitionId") Long definitionId, @Param("appId") Long appId);
}
