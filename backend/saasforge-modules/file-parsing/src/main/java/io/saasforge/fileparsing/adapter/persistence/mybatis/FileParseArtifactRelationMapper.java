package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface FileParseArtifactRelationMapper extends BaseMapper<FileParseArtifactRelationEntity> {
}
