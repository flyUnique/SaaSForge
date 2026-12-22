package io.saasforge.im.adapter.persistence;

import io.saasforge.im.core.ImFeedback;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.port.ImFeedbackRepository;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface ImFeedbackMapper extends ImFeedbackRepository {
    @Override
    @Select("select true from im_message where tenant_id=#{s.tenantId} and source_app_id=#{s.sourceAppId} and id=#{messageId} for update")
    boolean lockMessage(@Param("s") ImScope scope, @Param("messageId") Long messageId);

    @Override
    @Select("select id,tenant_id,source_app_id,conversation_id,message_id,revision_no,rating,reason_code,"
            + "submitted_by,session_id,operation_key,request_digest,created_at from im_feedback_revision"
            + " where tenant_id=#{s.tenantId} and source_app_id=#{s.sourceAppId}"
            + " and submitted_by=#{actorId} and operation_key=#{operationKey}")
    @ConstructorArgs({
            @Arg(column = "id", javaType = Long.class, id = true),
            @Arg(column = "tenant_id", javaType = Long.class),
            @Arg(column = "source_app_id", javaType = Long.class),
            @Arg(column = "conversation_id", javaType = Long.class),
            @Arg(column = "message_id", javaType = Long.class),
            @Arg(column = "revision_no", javaType = long.class),
            @Arg(column = "rating", javaType = ImFeedback.Rating.class),
            @Arg(column = "reason_code", javaType = ImFeedback.Reason.class),
            @Arg(column = "submitted_by", javaType = Long.class),
            @Arg(column = "session_id", javaType = Long.class),
            @Arg(column = "operation_key", javaType = String.class),
            @Arg(column = "request_digest", javaType = String.class),
            @Arg(column = "created_at", javaType = Instant.class)
    })
    ImFeedback findOperation(@Param("s") ImScope scope, @Param("actorId") Long actorId,
                             @Param("operationKey") String operationKey);

    @Override
    @Select("select coalesce(max(revision_no),0)+1 from im_feedback_revision where tenant_id=#{s.tenantId} and source_app_id=#{s.sourceAppId} and message_id=#{messageId} and submitted_by=#{actorId}")
    long nextRevision(@Param("s") ImScope scope, @Param("messageId") Long messageId,
                      @Param("actorId") Long actorId);

    @Override
    @Insert("insert into im_feedback_revision(id,tenant_id,source_app_id,conversation_id,message_id,revision_no,rating,reason_code,submitted_by,session_id,operation_key,request_digest,created_at) values(#{id},#{tenantId},#{sourceAppId},#{conversationId},#{messageId},#{revisionNo},#{rating},#{reason},#{submittedBy},#{sessionId},#{operationKey},#{requestDigest},#{createdAt})")
    int insert(ImFeedback feedback);

    @Override
    @Select("select id,tenant_id,source_app_id,conversation_id,message_id,revision_no,rating,reason_code,"
            + "submitted_by,session_id,operation_key,request_digest,created_at from im_feedback_revision"
            + " where tenant_id=#{s.tenantId} and source_app_id=#{s.sourceAppId} and message_id=#{messageId}"
            + " and submitted_by=#{actorId} and id>#{afterId} order by id limit #{limit}")
    @ConstructorArgs({
            @Arg(column = "id", javaType = Long.class, id = true),
            @Arg(column = "tenant_id", javaType = Long.class),
            @Arg(column = "source_app_id", javaType = Long.class),
            @Arg(column = "conversation_id", javaType = Long.class),
            @Arg(column = "message_id", javaType = Long.class),
            @Arg(column = "revision_no", javaType = long.class),
            @Arg(column = "rating", javaType = ImFeedback.Rating.class),
            @Arg(column = "reason_code", javaType = ImFeedback.Reason.class),
            @Arg(column = "submitted_by", javaType = Long.class),
            @Arg(column = "session_id", javaType = Long.class),
            @Arg(column = "operation_key", javaType = String.class),
            @Arg(column = "request_digest", javaType = String.class),
            @Arg(column = "created_at", javaType = Instant.class)
    })
    List<ImFeedback> list(@Param("s") ImScope scope, @Param("messageId") Long messageId,
                          @Param("actorId") Long actorId, @Param("afterId") long afterId,
                          @Param("limit") int limit);
}
