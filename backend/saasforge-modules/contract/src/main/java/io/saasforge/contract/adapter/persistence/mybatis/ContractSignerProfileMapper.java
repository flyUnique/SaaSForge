package io.saasforge.contract.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface ContractSignerProfileMapper extends BaseMapper<ContractSignerProfileEntity> {

    @Select("select * from contract_signer_profile where app_id = #{appId} and id = #{signerProfileId}")
    ContractSignerProfileEntity selectByAppIdAndId(
            @Param("appId") Long appId,
            @Param("signerProfileId") Long signerProfileId
    );

    @Select("select * from contract_signer_profile where app_id = #{appId} and signer_code = #{signerCode}")
    ContractSignerProfileEntity selectByAppIdAndCode(
            @Param("appId") Long appId,
            @Param("signerCode") String signerCode
    );

    @Select("""
            <script>
            select * from contract_signer_profile
            where app_id = #{appId}
            <if test="includeDisabled == false">and status = 'ACTIVE'</if>
            order by signer_code, id
            </script>
            """)
    List<ContractSignerProfileEntity> selectAllByAppId(
            @Param("appId") Long appId,
            @Param("includeDisabled") boolean includeDisabled
    );

    @Update("""
            update contract_signer_profile set
                signer_code = #{entity.signerCode}, signer_name = #{entity.signerName},
                mobile = #{entity.mobile}, email = #{entity.email}, status = #{entity.status},
                updated_at = #{entity.updatedAt}, version_no = #{entity.versionNo}
            where app_id = #{entity.appId} and id = #{entity.id} and version_no = #{expectedVersionNo}
            """)
    int updateByAppIdAndVersion(
            @Param("entity") ContractSignerProfileEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo
    );
}
