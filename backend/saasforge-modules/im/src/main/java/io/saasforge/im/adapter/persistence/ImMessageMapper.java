package io.saasforge.im.adapter.persistence;

import io.saasforge.im.core.ImInbox;
import io.saasforge.im.core.ImMessage;
import io.saasforge.im.core.ImScope;
import java.util.List;
import io.saasforge.im.port.ImMessageRepository;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ImMessageMapper extends ImMessageRepository {
    @Override
    @Insert("""
            INSERT INTO im_message (id, tenant_id, source_app_id, conversation_id, sequence_no, role,
            sender_id, recipient_id, visibility, draft, reply_to_id, run_id, result_key, content,
            created_at) VALUES (#{r.id}, #{r.tenantId}, #{r.sourceAppId}, #{r.conversationId},
            #{r.sequenceNo}, #{r.role}, #{r.senderId}, #{r.recipientId}, #{r.visibility}, #{r.draft},
            #{r.replyToId}, #{r.runId}, #{r.resultKey}, cast(#{r.content} as jsonb), #{r.createdAt})
            """)
    int insertMessage(@Param("r") ImMessage r);

    @Override
    @Select("""
            SELECT * FROM im_message WHERE tenant_id = #{s.tenantId} AND source_app_id = #{s.sourceAppId} AND id = #{id}
            """)
    ImMessage findMessage(@Param("s") ImScope s, @Param("id") Long id);

    @Override
    @Insert("""
            INSERT INTO im_inbox (id, tenant_id, source_app_id, channel_id, external_message_key,
            fingerprint, message_id, dispatch_id, received_by, received_at) VALUES (#{r.id}, #{r.tenantId},
            #{r.sourceAppId}, #{r.channelId}, #{r.externalMessageKey}, #{r.fingerprint}, #{r.messageId},
            #{r.dispatchId}, #{r.receivedBy}, #{r.receivedAt})
            """)
    int insertInbox(@Param("r") ImInbox r);

    @Override
    @Select("""
            SELECT * FROM im_inbox WHERE tenant_id = #{s.tenantId} AND source_app_id = #{s.sourceAppId} AND id = #{id}
            """)
    ImInbox findInbox(@Param("s") ImScope s, @Param("id") Long id);

    @Override
    @Select("""
            SELECT * FROM im_inbox WHERE tenant_id = #{s.tenantId} AND source_app_id = #{s.sourceAppId} AND
            channel_id = #{channelId} AND external_message_key = #{externalMessageKey}
            """)
    ImInbox inbox(@Param("s") ImScope s, @Param("channelId") Long channelId, @Param("externalMessageKey") String externalMessageKey);

    @Override
    @Select("""
            SELECT * FROM im_message WHERE tenant_id = #{s.tenantId} AND source_app_id = #{s.sourceAppId}
            AND conversation_id = #{conversationId} AND sequence_no > #{afterSequence} AND ((draft = false
            AND (visibility = 'PUBLIC' OR recipient_id = #{principalId} OR sender_id = #{principalId})) OR
            #{handler} = true) ORDER BY sequence_no LIMIT #{limit}
            """)
    List<ImMessage> visibleMessages(@Param("s") ImScope s, @Param("conversationId") Long conversationId, @Param("principalId") Long principalId, @Param("handler") boolean handler, @Param("afterSequence") long afterSequence, @Param("limit") int limit);

    @Override
    @Select("""
            SELECT * FROM im_message WHERE tenant_id = #{s.tenantId} AND source_app_id = #{s.sourceAppId}
            AND conversation_id = #{conversationId} AND (#{beforeSequence} = 0 OR sequence_no < #{beforeSequence})
            AND ((draft = false AND (visibility = 'PUBLIC' OR recipient_id = #{principalId}
            OR sender_id = #{principalId})) OR #{handler} = true) ORDER BY sequence_no DESC LIMIT #{limit}
            """)
    List<ImMessage> recentVisibleMessages(@Param("s") ImScope s, @Param("conversationId") Long conversationId,
            @Param("principalId") Long principalId, @Param("handler") boolean handler,
            @Param("beforeSequence") long beforeSequence, @Param("limit") int limit);

    @Override
    @Select("""
            SELECT coalesce(max(sequence_no),0) FROM im_message WHERE tenant_id = #{s.tenantId} AND
            source_app_id = #{s.sourceAppId} AND conversation_id = #{conversationId} AND ((draft = false AND
            (visibility = 'PUBLIC' OR recipient_id = #{principalId} OR sender_id = #{principalId})) OR
            #{handler} = true)
            """)
    Long maxVisibleSequence(@Param("s") ImScope s, @Param("conversationId") Long conversationId, @Param("principalId") Long principalId, @Param("handler") boolean handler);

    @Override
    @Select("""
            SELECT #{conversationId}::bigint AS conversation_id, #{readSequence}::bigint AS read_sequence,
                coalesce(max(sequence_no),0) AS latest_visible_sequence,
                count(*) FILTER (WHERE sequence_no > #{readSequence}) AS unread_count
            FROM im_message WHERE tenant_id = #{s.tenantId} AND source_app_id = #{s.sourceAppId}
                AND conversation_id = #{conversationId} AND ((draft = false
                AND (visibility = 'PUBLIC' OR recipient_id = #{principalId} OR sender_id = #{principalId}))
                OR #{handler} = true)
            """)
    io.saasforge.im.core.ImReadState readState(@Param("s") ImScope s,
            @Param("conversationId") Long conversationId, @Param("principalId") Long principalId,
            @Param("handler") boolean handler, @Param("readSequence") long readSequence);

    @Override
    @Update("""
            UPDATE im_message SET draft = false WHERE tenant_id = #{s.tenantId} AND source_app_id =
            #{s.sourceAppId} AND id = #{id} AND draft = true
            """)
    int publish(@Param("s") ImScope s, @Param("id") Long id);

    @Override
    @Select("""
            SELECT EXISTS(SELECT 1 FROM im_message WHERE tenant_id = #{s.tenantId} AND source_app_id = #{s.sourceAppId}
                AND conversation_id = #{conversationId} AND sequence_no = #{sequence}
            AND ((draft = false AND (visibility = 'PUBLIC' OR recipient_id = #{principalId} OR sender_id =
            #{principalId}))
                    OR #{handler} = true))
            """)
    boolean visibleSequence(@Param("s") ImScope s, @Param("conversationId") Long conversationId,
            @Param("principalId") Long principalId, @Param("handler") boolean handler, @Param("sequence") long sequence);
}
