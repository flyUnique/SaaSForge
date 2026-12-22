package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface SandboxProviderInboxMapper extends BaseMapper<SandboxProviderInboxEntity> {

    @Insert("""
            insert into sandbox_provider_inbox (
              id, tenant_id, source_app_id, provider_code, provider_binding_digest,
              sandbox_id, capability_nonce_digest, sequence_no, provider_event_id,
              canonical_event_digest, operation_id, fencing_token, acceptance_status,
              accepted_at, created_at
            ) values (
              #{entity.id}, #{entity.tenantId}, #{entity.sourceAppId}, #{entity.providerCode},
              #{entity.providerBindingDigest}, #{entity.sandboxId}, #{entity.capabilityNonceDigest},
              #{entity.sequenceNo}, #{entity.providerEventId}, #{entity.canonicalEventDigest},
              #{entity.operationId}, #{entity.fencingToken}, #{entity.acceptanceStatus},
              #{entity.acceptedAt}, #{entity.createdAt}
            )
            on conflict do nothing
            """)
    int insertIgnore(@Param("entity") SandboxProviderInboxEntity entity);
}
