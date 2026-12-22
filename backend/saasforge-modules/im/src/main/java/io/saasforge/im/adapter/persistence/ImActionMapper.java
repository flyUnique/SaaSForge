package io.saasforge.im.adapter.persistence;

import io.saasforge.im.core.ImAction;
import io.saasforge.im.core.ImScope;
import java.time.Instant;
import io.saasforge.im.port.ImActionRepository;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ImActionMapper extends ImActionRepository {
    @Override
    @Insert("""
            INSERT INTO im_action (id, tenant_id, source_app_id, conversation_id, subject_id, run_id,
            approval_id, expires_at, created_by, created_at, claimed_by, claimed_at) VALUES (#{r.id},
            #{r.tenantId}, #{r.sourceAppId}, #{r.conversationId}, #{r.subjectId}, #{r.runId},
            #{r.approvalId}, #{r.expiresAt}, #{r.createdBy}, #{r.createdAt}, #{r.claimedBy}, #{r.claimedAt})
            """)
    int insertAction(@Param("r") ImAction r);

    @Override
    @Select("""
            SELECT * FROM im_action WHERE tenant_id = #{s.tenantId} AND source_app_id = #{s.sourceAppId} AND id = #{id}
            """)
    ImAction findAction(@Param("s") ImScope s, @Param("id") Long id);

    @Override
    @Update("""
            UPDATE im_action SET claimed_by = #{subjectId}, claimed_at = #{now} WHERE tenant_id =
            #{s.tenantId} AND source_app_id = #{s.sourceAppId} AND id = #{id} AND subject_id = #{subjectId}
            AND claimed_at IS NULL AND expires_at > #{now}
            """)
    int claim(@Param("s") ImScope s, @Param("id") Long id, @Param("subjectId") Long subjectId, @Param("now") Instant now);

}
