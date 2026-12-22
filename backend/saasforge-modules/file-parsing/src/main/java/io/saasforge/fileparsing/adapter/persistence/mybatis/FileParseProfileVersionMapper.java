package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface FileParseProfileVersionMapper extends BaseMapper<FileParseProfileVersionEntity> {
    @org.apache.ibatis.annotations.Select("<script>select <choose><when test='ew.sqlSelect != null'>${ew.sqlSelect}</when><otherwise>*</otherwise></choose> from file_parse_profile_version ${ew.customSqlSegment}</script>")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    FileParseProfileVersionEntity selectRuntimeRow(@org.apache.ibatis.annotations.Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<FileParseProfileVersionEntity> selector);

    @org.apache.ibatis.annotations.Select("""
            <script>
            select * from file_parse_profile_version where
            <foreach collection="references" item="ref" separator=" or ">
                (app_id=#{ref.identity.appId} and profile_id=cast(#{ref.identity.resourceKey} as bigint)
                 and id=#{ref.versionId} and row_version_no=cast(#{ref.contentRevision} as bigint))
            </foreach>
            </script>
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<FileParseProfileVersionEntity> selectExactContent(
            @org.apache.ibatis.annotations.Param("references") java.util.List<io.saasforge.metadatachange.core.MetadataContentReference> references);
}
