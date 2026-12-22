package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface FileParseGroupMapper extends BaseMapper<FileParseGroupEntity> {

    @Update("""
            update file_parse_group
            set group_type = #{entity.groupType},
                group_order = #{entity.groupOrder},
                state = #{entity.state},
                confidence = #{entity.confidence},
                safe_summary = cast(#{entity.safeSummary} as jsonb),
                version_no = #{entity.versionNo},
                updated_by_type = #{entity.updatedByType},
                updated_by_id = #{entity.updatedById},
                updated_by_ref = #{entity.updatedByRef},
                updated_at = #{entity.updatedAt}
            where tenant_id = #{entity.tenantId}
              and source_app_id = #{entity.sourceAppId}
              and request_id = #{entity.requestId}
              and group_id = #{entity.groupId}
              and group_code = #{entity.groupCode}
              and version_no = #{expectedVersionNo}
            """)
    int compareAndUpdate(
            @Param("entity") FileParseGroupEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo
    );
}
