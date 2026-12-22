package io.saasforge.im.adapter.persistence;

import io.saasforge.im.core.ImConversation;
import io.saasforge.im.core.ImHistory;
import io.saasforge.im.core.ImParticipant;
import io.saasforge.im.core.ImScope;
import java.util.List;
import io.saasforge.im.port.ImConversationRepository;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ImConversationMapper extends ImConversationRepository {
    @Override
    @Insert("""
            INSERT INTO im_conversation (id, tenant_id, source_app_id, channel_id, external_key, mode,
            handler_id, sequence_no, active_dispatch_id, created_by, updated_by_type, updated_by,
            created_at, updated_at, version) VALUES (#{r.id}, #{r.tenantId}, #{r.sourceAppId},
            #{r.channelId}, #{r.externalKey}, #{r.mode}, #{r.handlerId}, #{r.sequenceNo},
            #{r.activeDispatchId}, #{r.createdBy}, #{r.updatedByType}, #{r.updatedBy}, #{r.createdAt},
            #{r.updatedAt}, #{r.version})
            """)
    int insertConversation(@Param("r") ImConversation r);

    @Override
    @Select("""
            SELECT * FROM im_conversation WHERE tenant_id = #{s.tenantId} AND source_app_id =
            #{s.sourceAppId} AND id = #{id}
            """)
    ImConversation findConversation(@Param("s") ImScope s, @Param("id") Long id);

    @Override
    @Update("""
            UPDATE im_conversation SET channel_id = #{r.channelId}, external_key = #{r.externalKey}, mode =
            #{r.mode}, handler_id = #{r.handlerId}, sequence_no = #{r.sequenceNo}, active_dispatch_id =
            #{r.activeDispatchId}, updated_by_type = #{r.updatedByType}, updated_by = #{r.updatedBy},
            updated_at = #{r.updatedAt}, version = #{r.version} WHERE tenant_id = #{r.tenantId} AND
            source_app_id = #{r.sourceAppId} AND id = #{r.id} AND version = #{expectedVersion}
            """)
    int updateConversation(@Param("r") ImConversation r, @Param("expectedVersion") long expectedVersion);

    @Override
    @Insert("""
            INSERT INTO im_participant (id, tenant_id, source_app_id, conversation_id, principal_id,
            handler, active, read_sequence, bound_by, unbound_by, read_by, bound_at, unbound_at, read_at)
            VALUES (#{r.id}, #{r.tenantId}, #{r.sourceAppId}, #{r.conversationId}, #{r.principalId},
            #{r.handler}, #{r.active}, #{r.readSequence}, #{r.boundBy}, #{r.unboundBy}, #{r.readBy},
            #{r.boundAt}, #{r.unboundAt}, #{r.readAt})
            """)
    int insertParticipant(@Param("r") ImParticipant r);

    @Override
    @Select("""
            SELECT * FROM im_participant WHERE tenant_id = #{s.tenantId} AND source_app_id =
            #{s.sourceAppId} AND id = #{id}
            """)
    ImParticipant findParticipant(@Param("s") ImScope s, @Param("id") Long id);

    @Override
    @Update("""
            UPDATE im_participant SET conversation_id = #{r.conversationId}, principal_id =
            #{r.principalId}, handler = #{r.handler}, active = #{r.active}, read_sequence =
            #{r.readSequence}, bound_by = #{r.boundBy}, unbound_by = #{r.unboundBy}, read_by = #{r.readBy},
            bound_at = #{r.boundAt}, unbound_at = #{r.unboundAt}, read_at = #{r.readAt} WHERE tenant_id =
            #{r.tenantId} AND source_app_id = #{r.sourceAppId} AND id = #{r.id}
            """)
    int updateParticipant(@Param("r") ImParticipant r);

    @Override
    @Insert("""
            INSERT INTO im_history (id, tenant_id, source_app_id, conversation_id, action, actor_id,
            target_id, occurred_at) VALUES (#{r.id}, #{r.tenantId}, #{r.sourceAppId}, #{r.conversationId},
            #{r.action}, #{r.actorId}, #{r.targetId}, #{r.occurredAt})
            """)
    int insertHistory(@Param("r") ImHistory r);

    @Override
    @Select("""
            SELECT * FROM im_history WHERE tenant_id = #{s.tenantId} AND source_app_id = #{s.sourceAppId} AND id = #{id}
            """)
    ImHistory findHistory(@Param("s") ImScope s, @Param("id") Long id);

    @Override
    @Select("""
            SELECT * FROM im_conversation WHERE tenant_id = #{s.tenantId} AND source_app_id =
            #{s.sourceAppId} AND id = #{id} FOR UPDATE
            """)
    @Options(flushCache = Options.FlushCachePolicy.TRUE)
    ImConversation lock(@Param("s") ImScope s, @Param("id") Long id);

    @Override
    @Select("""
            SELECT * FROM im_participant WHERE tenant_id = #{s.tenantId} AND source_app_id =
            #{s.sourceAppId} AND conversation_id = #{conversationId} AND principal_id = #{principalId}
            """)
    ImParticipant participant(@Param("s") ImScope s, @Param("conversationId") Long conversationId, @Param("principalId") Long principalId);

    @Override
    @Select("""
            SELECT c.* FROM im_conversation c JOIN im_participant p ON p.tenant_id = c.tenant_id AND
            p.source_app_id = c.source_app_id AND p.conversation_id = c.id WHERE c.tenant_id = #{s.tenantId}
            AND c.source_app_id = #{s.sourceAppId} AND p.principal_id = #{principalId} AND p.active = true
            AND c.id > #{afterId} ORDER BY c.id LIMIT #{limit}
            """)
    List<ImConversation> conversations(@Param("s") ImScope s, @Param("principalId") Long principalId, @Param("afterId") Long afterId, @Param("limit") int limit);

    @Override
    @Select("""
            SELECT * FROM im_participant WHERE tenant_id = #{s.tenantId} AND source_app_id =
            #{s.sourceAppId} AND conversation_id = #{conversationId} AND id > #{afterId} ORDER BY id LIMIT
            #{limit}
            """)
    List<ImParticipant> participants(@Param("s") ImScope s, @Param("conversationId") Long conversationId, @Param("afterId") Long afterId, @Param("limit") int limit);

    @Override
    @Select("""
            SELECT * FROM im_history WHERE tenant_id = #{s.tenantId} AND source_app_id = #{s.sourceAppId}
            AND conversation_id = #{conversationId} AND id > #{afterId} ORDER BY id LIMIT #{limit}
            """)
    List<ImHistory> history(@Param("s") ImScope s, @Param("conversationId") Long conversationId, @Param("afterId") Long afterId, @Param("limit") int limit);

}
