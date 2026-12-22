package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface SandboxWorkspaceArtifactMapper extends BaseMapper<SandboxWorkspaceArtifactEntity> {
}
