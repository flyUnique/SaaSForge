package io.saasforge.im.core;

import java.time.Instant;

public record ImMessage(
        Long id,
        Long tenantId,
        Long sourceAppId,
        Long conversationId,
        long sequenceNo,
        ImMessageRole role,
        Long senderId,
        Long recipientId,
        ImVisibility visibility,
        boolean draft,
        Long replyToId,
        Long runId,
        String resultKey,
        String content,
        Instant createdAt) {

    @Override
    public String toString() {
        return "ImMessage[id=" + id + ", tenantId=" + tenantId + ", sourceAppId=" + sourceAppId
                + ", conversationId=" + conversationId + ", sequenceNo=" + sequenceNo
                + ", role=" + role + "]";
    }
}
