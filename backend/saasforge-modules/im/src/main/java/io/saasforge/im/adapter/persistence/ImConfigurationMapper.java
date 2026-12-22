package io.saasforge.im.adapter.persistence;

import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImBindingHistory;
import org.apache.ibatis.annotations.Options;
import io.saasforge.im.core.ImExternalBinding;
import io.saasforge.im.core.ImScope;
import java.util.List;
import io.saasforge.im.port.ImConfigurationRepository;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ImConfigurationMapper extends ImConfigurationRepository {
    String CHANNEL_COLUMNS = "id, tenant_id, source_app_id, public_key, type, status, definition_id, alias, "
            + "destination, receiver_dedupe, created_by, updated_by, created_at, updated_at, version";

    String BINDING_COLUMNS = "id, tenant_id, source_app_id, channel_id, external_subject, principal_id, status, "
            + "identity_reference, session_id, bound_by, bound_at, activated_by, activated_at, revoked_by, revoked_at";

    @Override
    @Insert("""
            INSERT INTO im_channel (id, tenant_id, source_app_id, public_key, type, status, definition_id,
            alias, destination, receiver_dedupe, created_by, updated_by, created_at,
            updated_at, version) VALUES (#{r.id}, #{r.tenantId}, #{r.sourceAppId}, #{r.publicKey},
            #{r.type}, #{r.status}, #{r.definitionId}, #{r.alias}, #{r.destination},
            #{r.receiverDedupe}, #{r.createdBy}, #{r.updatedBy}, #{r.createdAt}, #{r.updatedAt},
            #{r.version})
            """)
    int insertChannel(@Param("r") ImChannel r);

    @Override
    @Select("SELECT " + CHANNEL_COLUMNS + " FROM im_channel WHERE tenant_id = #{s.tenantId} AND source_app_id = #{s.sourceAppId} AND id = #{id}")
    ImChannel findChannel(@Param("s") ImScope s, @Param("id") Long id);

    @Override
    @Select("SELECT " + CHANNEL_COLUMNS + " FROM im_channel WHERE tenant_id = #{s.tenantId} "
            + "AND source_app_id = #{s.sourceAppId} AND id = #{id} FOR UPDATE")
    @Options(flushCache = Options.FlushCachePolicy.TRUE)
    ImChannel lockChannel(@Param("s") ImScope scope, @Param("id") Long id);

    @Override
    @Update("""
            UPDATE im_channel SET public_key = #{r.publicKey}, type = #{r.type}, status = #{r.status},
            definition_id = #{r.definitionId}, alias = #{r.alias},
            destination = #{r.destination}, receiver_dedupe = #{r.receiverDedupe}, updated_by =
            #{r.updatedBy}, updated_at = #{r.updatedAt}, version = #{r.version} WHERE tenant_id =
            #{r.tenantId} AND source_app_id = #{r.sourceAppId} AND id = #{r.id} AND version =
            #{expectedVersion}
            """)
    int updateChannel(@Param("r") ImChannel r, @Param("expectedVersion") long expectedVersion);

    @Override
    @Insert("""
            INSERT INTO im_external_binding (id, tenant_id, source_app_id, channel_id, external_subject,
            principal_id, status, identity_reference, session_id, bound_by, bound_at, activated_by,
            activated_at, revoked_by, revoked_at, binding_proof_fingerprint) VALUES (#{r.id}, #{r.tenantId}, #{r.sourceAppId},
            #{r.channelId}, #{r.externalSubject}, #{r.principalId}, #{r.status}, #{r.identityReference},
            #{r.sessionId}, #{r.boundBy}, #{r.boundAt}, #{r.activatedBy}, #{r.activatedAt}, #{r.revokedBy},
            #{r.revokedAt}, #{proofFingerprint})
            """)
    int insertExternalBinding(@Param("r") ImExternalBinding row, @Param("proofFingerprint") String proofFingerprint);

    @Override
    @Select("""
            SELECT EXISTS (SELECT 1 FROM im_external_binding
                WHERE tenant_id = #{s.tenantId} AND source_app_id = #{s.sourceAppId}
                AND channel_id = #{channelId} AND binding_proof_fingerprint = #{proofFingerprint})
            """)
    boolean bindingProofUsed(@Param("s") ImScope scope, @Param("channelId") Long channelId,
                             @Param("proofFingerprint") String proofFingerprint);

    @Override
    @Select("SELECT " + BINDING_COLUMNS + " FROM im_external_binding WHERE tenant_id = #{s.tenantId}"
            + " AND source_app_id = #{s.sourceAppId} AND id = #{id}")
    ImExternalBinding findExternalBinding(@Param("s") ImScope s, @Param("id") Long id);

    @Override
    @Update("""
            UPDATE im_external_binding SET channel_id = #{r.channelId}, external_subject =
            #{r.externalSubject}, principal_id = #{r.principalId}, status = #{r.status}, identity_reference
            = #{r.identityReference}, session_id = #{r.sessionId}, bound_by = #{r.boundBy}, bound_at =
            #{r.boundAt}, activated_by = #{r.activatedBy}, activated_at = #{r.activatedAt}, revoked_by =
            #{r.revokedBy}, revoked_at = #{r.revokedAt} WHERE tenant_id = #{r.tenantId} AND source_app_id =
            #{r.sourceAppId} AND id = #{r.id}
            """)
    int updateExternalBinding(@Param("r") ImExternalBinding r);

    @Override
    @Select("SELECT " + CHANNEL_COLUMNS + " FROM im_channel WHERE public_key = #{publicKey}")
    ImChannel findByPublicKey(@Param("publicKey") String publicKey);

    @Override
    @Select("SELECT " + CHANNEL_COLUMNS + " FROM im_channel WHERE tenant_id = #{s.tenantId} AND source_app_id = #{s.sourceAppId}"
            + " AND id > #{afterId} ORDER BY id LIMIT #{limit}")
    List<ImChannel> channels(@Param("s") ImScope s, @Param("afterId") Long afterId, @Param("limit") int limit);

    @Override
    @Select("SELECT " + CHANNEL_COLUMNS + " FROM im_channel WHERE tenant_id = #{s.tenantId} AND source_app_id = #{s.sourceAppId}"
            + " AND id > #{afterId} ORDER BY id LIMIT #{limit} FOR SHARE")
    @Options(flushCache = Options.FlushCachePolicy.TRUE)
    List<ImChannel> channelsForShare(@Param("s") ImScope scope, @Param("afterId") Long afterId, @Param("limit") int limit);

    @Override
    @Select("SELECT " + BINDING_COLUMNS + " FROM im_external_binding WHERE tenant_id = #{s.tenantId}"
            + " AND source_app_id = #{s.sourceAppId} AND channel_id = #{channelId}"
            + " AND external_subject = #{subject} AND status <> 'REVOKED'")
    ImExternalBinding externalBinding(@Param("s") ImScope s, @Param("channelId") Long channelId, @Param("subject") String subject);

    @Override
    @Select("SELECT " + BINDING_COLUMNS + " FROM im_external_binding WHERE tenant_id = #{s.tenantId}"
            + " AND source_app_id = #{s.sourceAppId} AND id = #{id} FOR UPDATE")
    @Options(flushCache = Options.FlushCachePolicy.TRUE)
    ImExternalBinding lockBinding(@Param("s") ImScope s, @Param("id") Long id);

    @Override
    @Insert("""
            INSERT INTO im_binding_history(id, tenant_id, source_app_id, binding_id, action, actor_id, occurred_at)
            VALUES(#{row.id}, #{row.tenantId}, #{row.sourceAppId}, #{row.bindingId}, #{row.action},
            #{row.actorId}, #{row.occurredAt})
            """)
    int insertBindingHistory(@Param("row") ImBindingHistory row);

    @Override
    @Select("""
            SELECT * FROM im_binding_history WHERE tenant_id = #{s.tenantId} AND source_app_id = #{s.sourceAppId}
                AND binding_id = #{bindingId} AND id > #{afterId} ORDER BY id LIMIT #{limit}
            """)
    List<ImBindingHistory> bindingHistory(@Param("s") ImScope s, @Param("bindingId") Long bindingId,
                                        @Param("afterId") Long afterId, @Param("limit") int limit);
}
