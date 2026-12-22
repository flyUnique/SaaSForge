package io.saasforge.notification.adapter.channel.dingtalk;

public record DingTalkRobotRequest(
        String msgtype,
        Text text,
        Markdown markdown,
        At at
) {

    public static DingTalkRobotRequest text(String content, boolean atAll) {
        return new DingTalkRobotRequest(
                "text",
                new Text(content),
                null,
                new At(atAll)
        );
    }

    public static DingTalkRobotRequest markdown(String title, String text, boolean atAll) {
        return new DingTalkRobotRequest(
                "markdown",
                null,
                new Markdown(title, text),
                new At(atAll)
        );
    }

    public record Text(String content) {
    }

    public record Markdown(
            String title,
            String text
    ) {
    }

    public record At(
            boolean isAtAll
    ) {
    }
}
