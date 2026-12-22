package io.saasforge.contract.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface ContractSealProfileMapper extends BaseMapper<ContractSealProfileEntity> {

    @Select("select * from contract_seal_profile where app_id = #{appId} and id = #{sealProfileId}")
    ContractSealProfileEntity selectByAppIdAndId(
            @Param("appId") Long appId,
            @Param("sealProfileId") Long sealProfileId
    );

    @Select("""
            select * from contract_seal_profile
            where app_id = #{appId} and signing_entity_id = #{signingEntityId} and seal_code = #{sealCode}
            """)
    ContractSealProfileEntity selectByEntityAndCode(
            @Param("appId") Long appId,
            @Param("signingEntityId") Long signingEntityId,
            @Param("sealCode") String sealCode
    );

    @Select("""
            <script>
            select * from contract_seal_profile
            where app_id = #{appId}
            <if test="includeDisabled == false">and status = 'ACTIVE'</if>
            order by signing_entity_id, seal_code, id
            </script>
            """)
    List<ContractSealProfileEntity> selectAllByAppId(
            @Param("appId") Long appId,
            @Param("includeDisabled") boolean includeDisabled
    );

    @Update("""
            update contract_seal_profile set
                seal_code = #{entity.sealCode}, seal_name = #{entity.sealName}, purpose = #{entity.purpose},
                status = #{entity.status}, updated_at = #{entity.updatedAt}, version_no = #{entity.versionNo}
            where app_id = #{entity.appId} and id = #{entity.id} and version_no = #{expectedVersionNo}
            """)
    int updateByAppIdAndVersion(
            @Param("entity") ContractSealProfileEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo
    );
}
