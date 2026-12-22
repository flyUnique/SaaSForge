package io.saasforge.notification.application;

public record DingTalkGroupOption(
        Long accountId,
        String groupCode,
        String groupName,
        String robotName
) {
}
