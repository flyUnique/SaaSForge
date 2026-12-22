package io.saasforge.app.im.web;

import io.saasforge.im.core.ImParticipant;
import java.time.Instant;

/** Current authorized member metadata; displayName is not a historical identity snapshot. */
public record ImMemberView(Long id, Long tenantId, Long sourceAppId, Long conversationId,
        Long principalId, boolean handler, boolean active, long readSequence, Long boundBy,
        Long unboundBy, Long readBy, Instant boundAt, Instant unboundAt, Instant readAt,
        String displayName) {
    public static ImMemberView of(ImParticipant member, String displayName) {
        return new ImMemberView(member.id(), member.tenantId(), member.sourceAppId(), member.conversationId(),
                member.principalId(), member.handler(), member.active(), member.readSequence(), member.boundBy(),
                member.unboundBy(), member.readBy(), member.boundAt(), member.unboundAt(), member.readAt(),
                member.active() ? displayName : null);
    }
}
