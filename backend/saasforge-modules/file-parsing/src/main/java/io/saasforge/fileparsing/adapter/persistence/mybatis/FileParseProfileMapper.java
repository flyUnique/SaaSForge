package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface FileParseProfileMapper extends BaseMapper<FileParseProfileEntity> {
    @org.apache.ibatis.annotations.Select("<script>select * from file_parse_profile ${ew.customSqlSegment}</script>")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    FileParseProfileEntity selectRuntimeRow(@org.apache.ibatis.annotations.Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<FileParseProfileEntity> selector);
}
