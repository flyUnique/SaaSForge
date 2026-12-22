package io.saasforge.esign.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface EsignSignFieldMapper extends BaseMapper<EsignSignFieldEntity> {

    @Insert("""
            insert into esign_sign_field (
                id, tenant_id, source_app_id, flow_id, signer_id, field_key, action, position_type, page_no,
                position_x, position_y, width, height, keyword, keyword_offset_x, keyword_offset_y,
                keyword_occurrence, provider_field_id, created_at, updated_at, version_no
            ) values (
                #{id}, #{tenantId}, #{sourceAppId}, #{flowId}, #{signerId}, #{fieldKey}, #{action}, #{positionType},
                #{pageNo}, #{x}, #{y}, #{width}, #{height}, #{keyword}, #{keywordOffsetX}, #{keywordOffsetY},
                #{keywordOccurrence}, #{providerFieldId}, #{createdAt}, #{updatedAt}, #{versionNo}
            )
            """)
    int insertSignField(EsignSignFieldEntity entity);

    @Select("""
            select id,
                   tenant_id as tenantId,
                   source_app_id as sourceAppId,
                   flow_id as flowId,
                   signer_id as signerId,
                   field_key as fieldKey,
                   action,
                   position_type as positionType,
                   page_no as pageNo,
                   position_x as x,
                   position_y as y,
                   width,
                   height,
                   keyword,
                   keyword_offset_x as keywordOffsetX,
                   keyword_offset_y as keywordOffsetY,
                   keyword_occurrence as keywordOccurrence,
                   provider_field_id as providerFieldId,
                   created_at as createdAt,
                   updated_at as updatedAt,
                   version_no as versionNo
            from esign_sign_field
            where tenant_id = #{tenantId} and flow_id = #{flowId}
            order by id
            """)
    List<EsignSignFieldEntity> selectSignFieldsByFlowId(@Param("tenantId") Long tenantId, @Param("flowId") Long flowId);
}
