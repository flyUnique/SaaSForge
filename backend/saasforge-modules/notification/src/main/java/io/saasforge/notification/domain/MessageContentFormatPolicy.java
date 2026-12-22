package io.saasforge.notification.domain;

import java.util.List;
import java.util.Objects;

public final class MessageContentFormatPolicy {

    private MessageContentFormatPolicy() {
    }

    public static boolean supports(MessageChannel channel, MessageContentFormat format) {
        Objects.requireNonNull(channel, "channel must not be null");
        Objects.requireNonNull(format, "format must not be null");
        return switch (channel) {
            case INBOX -> format == MessageContentFormat.PLAIN_TEXT
                    || format == MessageContentFormat.MARKDOWN;
            case EMAIL, HTTP_CALLBACK -> true;
            case SMS -> format == MessageContentFormat.PLAIN_TEXT;
            case DINGTALK -> format == MessageContentFormat.PLAIN_TEXT
                    || format == MessageContentFormat.MARKDOWN;
        };
    }

    public static List<MessageChannel> unsupportedChannels(
            List<MessageChannel> channels,
            MessageContentFormat format
    ) {
        Objects.requireNonNull(channels, "channels must not be null");
        return channels.stream().filter(channel -> !supports(channel, format)).toList();
    }
}
