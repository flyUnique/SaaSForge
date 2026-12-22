package io.saasforge.contract.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface ContractSigningEntityMapper extends BaseMapper<ContractSigningEntityEntity> {

    @Select("select * from contract_signing_entity where app_id = #{appId} and id = #{entityId}")
    ContractSigningEntityEntity selectByAppIdAndId(
            @Param("appId") Long appId,
            @Param("entityId") Long entityId
    );

    @Select("select * from contract_signing_entity where app_id = #{appId} and entity_code = #{entityCode}")
    ContractSigningEntityEntity selectByAppIdAndCode(
            @Param("appId") Long appId,
            @Param("entityCode") String entityCode
    );

    @Select("""
            <script>
            select * from contract_signing_entity
            where app_id = #{appId}
            <if test="includeDisabled == false">and status = 'ACTIVE'</if>
            order by entity_code, id
            </script>
            """)
    List<ContractSigningEntityEntity> selectAllByAppId(
            @Param("appId") Long appId,
            @Param("includeDisabled") boolean includeDisabled
    );

    @Update("""
            update contract_signing_entity set
                entity_code = #{entity.entityCode}, entity_name = #{entity.entityName},
                registration_no = #{entity.registrationNo}, jurisdiction = #{entity.jurisdiction},
                registered_address = #{entity.registeredAddress}, status = #{entity.status},
                updated_at = #{entity.updatedAt}, version_no = #{entity.versionNo}
            where app_id = #{entity.appId} and id = #{entity.id} and version_no = #{expectedVersionNo}
            """)
    int updateByAppIdAndVersion(
            @Param("entity") ContractSigningEntityEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo
    );
}
