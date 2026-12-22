package io.saasforge.im.adapter.persistence;

import io.saasforge.im.core.ImDispatch;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.core.ImThreadBinding;
import java.util.List;
import java.time.Instant;
import io.saasforge.im.port.ImDispatchRepository;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ImDispatchMapper extends ImDispatchRepository {
    @Override
    @Insert("""
            INSERT INTO im_dispatch (id, tenant_id, source_app_id, conversation_id, message_id,
            requested_by, session_id, identity_reference, external_binding_id, state, thread_id, run_id,
            claim_token, claim_until, next_attempt_at, attempts, cancel_requested, cancel_requested_by,
            cancel_session_id, cancel_identity_reference, failure_code, version, created_at) VALUES
            (#{r.id}, #{r.tenantId}, #{r.sourceAppId}, #{r.conversationId}, #{r.messageId},
            #{r.requestedBy}, #{r.sessionId}, #{r.identityReference}, #{r.externalBindingId}, #{r.state},
            #{r.threadId}, #{r.runId}, #{r.claimToken}, #{r.claimUntil}, #{r.nextAttemptAt}, #{r.attempts},
            #{r.cancelRequested}, #{r.cancelRequestedBy}, #{r.cancelSessionId},
            #{r.cancelIdentityReference}, #{r.failureCode}, #{r.version}, #{r.createdAt})
            """)
    int insertDispatch(@Param("r") ImDispatch r);

    @Override
    @Select("""
            SELECT * FROM im_dispatch WHERE tenant_id = #{s.tenantId} AND source_app_id = #{s.sourceAppId}
            AND id = #{id}
            """)
    ImDispatch findDispatch(@Param("s") ImScope s, @Param("id") Long id);

    @Override
    @org.apache.ibatis.annotations.Options(flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            SELECT * FROM im_dispatch WHERE tenant_id = #{s.tenantId} AND source_app_id = #{s.sourceAppId}
            AND id = #{id} FOR UPDATE
            """)
    ImDispatch lockDispatch(@Param("s") ImScope s, @Param("id") Long id);

    @Override
    @Update("""
            UPDATE im_dispatch SET conversation_id = #{r.conversationId}, message_id = #{r.messageId},
            requested_by = #{r.requestedBy}, session_id = #{r.sessionId}, identity_reference =
            #{r.identityReference}, external_binding_id = #{r.externalBindingId}, state = #{r.state},
            thread_id = #{r.threadId}, run_id = #{r.runId}, claim_token = #{r.claimToken}, claim_until =
            #{r.claimUntil}, next_attempt_at = #{r.nextAttemptAt}, attempts = #{r.attempts},
            cancel_requested = #{r.cancelRequested}, cancel_requested_by = #{r.cancelRequestedBy},
            cancel_session_id = #{r.cancelSessionId}, cancel_identity_reference =
            #{r.cancelIdentityReference}, failure_code = #{r.failureCode}, version = #{r.version} WHERE
            tenant_id = #{r.tenantId} AND source_app_id = #{r.sourceAppId} AND id = #{r.id} AND version =
            #{expectedVersion}
            """)
    int updateDispatch(@Param("r") ImDispatch r, @Param("expectedVersion") long expectedVersion);

    @Override
    @Insert("""
            INSERT INTO im_thread_binding (id, tenant_id, source_app_id, conversation_id, principal_id,
            thread_id, bound_by, bound_at) VALUES (#{r.id}, #{r.tenantId}, #{r.sourceAppId},
            #{r.conversationId}, #{r.principalId}, #{r.threadId}, #{r.boundBy}, #{r.boundAt})
            """)
    int insertThreadBinding(@Param("r") ImThreadBinding r);

    @Override
    @Select("""
            SELECT * FROM im_thread_binding WHERE tenant_id = #{s.tenantId} AND source_app_id =
            #{s.sourceAppId} AND id = #{id}
            """)
    ImThreadBinding findThreadBinding(@Param("s") ImScope s, @Param("id") Long id);

    @Override
    @Select("""
            SELECT d.* FROM im_dispatch d JOIN im_message m
                ON m.tenant_id = d.tenant_id AND m.source_app_id = d.source_app_id AND m.id = d.message_id
            WHERE d.tenant_id = #{s.tenantId} AND d.source_app_id = #{s.sourceAppId}
                AND d.conversation_id = #{conversationId} AND d.state = 'QUEUED'
            ORDER BY m.sequence_no LIMIT 1
            """)
    ImDispatch nextQueued(@Param("s") ImScope s, @Param("conversationId") Long conversationId);

    @Override
    @Select("""
            SELECT * FROM im_thread_binding WHERE tenant_id = #{s.tenantId} AND source_app_id =
            #{s.sourceAppId} AND conversation_id = #{conversationId} AND principal_id = #{principalId}
            """)
    ImThreadBinding threadBinding(@Param("s") ImScope s, @Param("conversationId") Long conversationId, @Param("principalId") Long principalId);

    @Override
    @Select("""
            SELECT d.* FROM im_dispatch d JOIN im_conversation c
                ON c.tenant_id = d.tenant_id AND c.source_app_id = d.source_app_id AND c.id = d.conversation_id
            WHERE d.next_attempt_at <= #{now} AND (d.claim_until IS NULL OR d.claim_until <= #{now})
                AND ((d.state IN ('CLAIMED','ACTIVE') AND c.active_dispatch_id = d.id)
                    OR (d.state = 'QUEUED' AND c.mode = 'BOT' AND c.active_dispatch_id IS NULL AND d.id =
            (SELECT q.id FROM im_dispatch q JOIN im_message qm
                            ON qm.tenant_id = q.tenant_id AND qm.source_app_id = q.source_app_id AND qm.id = q.message_id
                        WHERE q.tenant_id = d.tenant_id AND q.source_app_id = d.source_app_id
                            AND q.conversation_id = d.conversation_id AND q.state = 'QUEUED' ORDER BY qm.sequence_no LIMIT 1)))
            ORDER BY d.next_attempt_at, d.id LIMIT #{limit}
            """)
    List<ImDispatch> scanDueSystem(@Param("now") Instant now, @Param("limit") int limit);

}
