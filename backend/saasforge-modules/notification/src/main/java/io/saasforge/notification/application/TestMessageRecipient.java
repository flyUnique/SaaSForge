package io.saasforge.notification.application;

public record TestMessageRecipient(
        String phoneNumber,
        String emailAddress,
        Long channelAccountId
) {
}
