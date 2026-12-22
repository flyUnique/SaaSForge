package io.saasforge.im.adapter.persistence;

import io.saasforge.im.core.ImDelivery;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.port.ImDeliveryRepository;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ImDeliveryMapper extends ImDeliveryRepository {
    String COLUMNS = "id,tenant_id,source_app_id,conversation_id,message_id,dispatch_id,channel_id,"
            + "delivery_key,state,attempts,claim_token,claim_until,next_attempt_at,released_by,released_at,"
            + "receipt,failure_code,version,created_at,unresolved_acceptance,terminal_at";

    @Override
    @Insert("""
            INSERT INTO im_delivery (id, tenant_id, source_app_id, conversation_id, message_id, dispatch_id,
            channel_id, delivery_key, state, attempts, claim_token, claim_until, next_attempt_at,
            released_by, released_at, receipt, failure_code, version, created_at, terminal_at, unresolved_acceptance) VALUES (#{r.id},
            #{r.tenantId}, #{r.sourceAppId}, #{r.conversationId}, #{r.messageId}, #{r.dispatchId},
            #{r.channelId}, #{r.deliveryKey}, #{r.state}, #{r.attempts}, #{r.claimToken}, #{r.claimUntil},
            #{r.nextAttemptAt}, #{r.releasedBy}, #{r.releasedAt}, #{r.receipt}, #{r.failureCode},
            #{r.version}, #{r.createdAt}, #{r.terminalAt}, #{r.unresolvedAcceptance})
            """)
    int insertDelivery(@Param("r") ImDelivery r);

    @Override
    @Select("SELECT " + COLUMNS + " FROM im_delivery WHERE tenant_id = #{s.tenantId}"
            + " AND source_app_id = #{s.sourceAppId} AND id = #{id}")
    ImDelivery findDelivery(@Param("s") ImScope s, @Param("id") Long id);

    @Override
    @Update("""
            UPDATE im_delivery SET conversation_id = #{r.conversationId}, message_id = #{r.messageId},
            dispatch_id = #{r.dispatchId}, channel_id = #{r.channelId}, delivery_key = #{r.deliveryKey},
            state = #{r.state}, attempts = #{r.attempts}, claim_token = #{r.claimToken}, claim_until =
            #{r.claimUntil}, next_attempt_at = #{r.nextAttemptAt}, released_by = #{r.releasedBy},
            released_at = #{r.releasedAt}, receipt = #{r.receipt}, failure_code = #{r.failureCode}, version
            = #{r.version}, terminal_at = #{r.terminalAt}, unresolved_acceptance = #{r.unresolvedAcceptance} WHERE tenant_id = #{r.tenantId} AND source_app_id = #{r.sourceAppId} AND id =
            #{r.id} AND version = #{expectedVersion}
            """)
    int updateDelivery(@Param("r") ImDelivery r, @Param("expectedVersion") long expectedVersion);

    @Override
    @Select("SELECT " + COLUMNS + " FROM im_delivery WHERE state IN ('PENDING','RETRYABLE','CLAIMED')"
            + " AND next_attempt_at <= #{now} AND (claim_until IS NULL OR claim_until <= #{now})"
            + " ORDER BY next_attempt_at, id LIMIT #{limit}")
    List<ImDelivery> scanDueSystem(@Param("now") Instant now, @Param("limit") int limit);

    @Override
    @Select("SELECT " + COLUMNS + " FROM im_delivery WHERE tenant_id = #{s.tenantId}"
            + " AND source_app_id = #{s.sourceAppId} AND conversation_id = #{conversationId}"
            + " AND id > #{afterId} ORDER BY id LIMIT #{limit}")
    List<ImDelivery> deliveries(@Param("s") ImScope s, @Param("conversationId") Long conversationId, @Param("afterId") Long afterId, @Param("limit") int limit);

    @Override
    @Update("""
            UPDATE im_delivery SET state = 'PENDING', released_by = #{actorId}, released_at = #{now},
            next_attempt_at = #{now}, terminal_at = null, version = version + 1 WHERE tenant_id = #{s.tenantId} AND
            source_app_id = #{s.sourceAppId} AND message_id = #{messageId} AND state = 'HELD'
            """)
    int releaseHeld(@Param("s") ImScope s, @Param("messageId") Long messageId, @Param("actorId") Long actorId, @Param("now") Instant now);

    @Override
    @Select("SELECT " + COLUMNS + " FROM im_delivery WHERE tenant_id = #{s.tenantId}"
            + " AND source_app_id = #{s.sourceAppId} AND message_id = #{messageId}")
    ImDelivery forMessage(@Param("s") ImScope s, @Param("messageId") Long messageId);
}
