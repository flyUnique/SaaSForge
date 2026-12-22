package io.saasforge.esign.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface EsignSignerMapper extends BaseMapper<EsignSignerEntity> {

    @Insert("""
            insert into esign_signer (
                id, tenant_id, source_app_id, flow_id, signer_key, signer_type, signer_role, signer_name, mobile,
                email, organization_name, organization_cert_no, legal_representative_name, operator_name,
                operator_mobile, ref_type, ref_id, sign_order, required, status, provider_signer_id,
                provider_account_id, provider_organization_id, provider_seal_id, sign_url, sign_url_expires_at,
                provider_sms_notice_status, provider_sms_notice_updated_at, provider_sms_notice_failure_reason,
                signed_at, rejected_at, reject_reason, last_callback_payload, created_at, updated_at, version_no
            ) values (
                #{id}, #{tenantId}, #{sourceAppId}, #{flowId}, #{signerKey}, #{signerType}, #{signerRole},
                #{signerName}, #{mobile}, #{email}, #{organizationName}, #{organizationCertNo},
                #{legalRepresentativeName}, #{operatorName}, #{operatorMobile}, #{refType}, #{refId}, #{signOrder},
                #{required}, #{status}, #{providerSignerId}, #{providerAccountId}, #{providerOrganizationId},
                #{providerSealId}, #{signUrl}, #{signUrlExpiresAt}, #{providerSmsNoticeStatus},
                #{providerSmsNoticeUpdatedAt}, #{providerSmsNoticeFailureReason}, #{signedAt}, #{rejectedAt}, #{rejectReason},
                #{lastCallbackPayload,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                #{createdAt}, #{updatedAt}, #{versionNo}
            )
            """)
    int insertSigner(EsignSignerEntity entity);

    @Select("""
            select * from esign_signer
            where tenant_id = #{tenantId} and flow_id = #{flowId}
            order by sign_order, id
            """)
    List<EsignSignerEntity> selectSignersByFlowId(@Param("tenantId") Long tenantId, @Param("flowId") Long flowId);

    @Select("""
            select exists(
                select 1 from esign_signer where id = #{id} and tenant_id = #{tenantId}
            )
            """)
    boolean existsByIdAndTenantId(@Param("id") Long id, @Param("tenantId") Long tenantId);

    @Update("""
            update esign_signer set signer_type = #{signerType}, signer_role = #{signerRole}, signer_name = #{signerName},
                mobile = #{mobile}, email = #{email}, organization_name = #{organizationName},
                organization_cert_no = #{organizationCertNo}, legal_representative_name = #{legalRepresentativeName},
                operator_name = #{operatorName}, operator_mobile = #{operatorMobile}, ref_type = #{refType},
                ref_id = #{refId}, sign_order = #{signOrder}, required = #{required}, status = #{status},
                provider_signer_id = #{providerSignerId}, provider_account_id = #{providerAccountId},
                provider_organization_id = #{providerOrganizationId}, provider_seal_id = #{providerSealId},
                sign_url = #{signUrl}, sign_url_expires_at = #{signUrlExpiresAt},
                provider_sms_notice_status = #{providerSmsNoticeStatus},
                provider_sms_notice_updated_at = #{providerSmsNoticeUpdatedAt},
                provider_sms_notice_failure_reason = #{providerSmsNoticeFailureReason},
                signed_at = #{signedAt}, rejected_at = #{rejectedAt}, reject_reason = #{rejectReason},
                last_callback_payload = #{lastCallbackPayload,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                updated_at = #{updatedAt}, version_no = version_no + 1
            where id = #{id} and tenant_id = #{tenantId} and version_no = #{versionNo}
            """)
    int updateSigner(EsignSignerEntity entity);
}
