package io.saasforge.notification.application;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Security-sensitive mention flag and its owner-controlled epoch. */
public record DingTalkRobotMentionPolicy(boolean atAll, long revision) {
    static final String REVISION_KEY = "_dingTalkMentionRevision";
    private static final JsonMapper JSON = new JsonMapper();
    private static final DingTalkRobotMentionPolicy DEFAULT = new DingTalkRobotMentionPolicy(false, 0);

    public static DingTalkRobotMentionPolicy from(String payload) {
        if (payload == null || payload.isBlank()) return DEFAULT;
        try {
            return from(JSON.readTree(payload));
        } catch (tools.jackson.core.JacksonException malformed) {
            return DEFAULT;
        }
    }

    static DingTalkRobotMentionPolicy from(JsonNode root) {
        if (root == null || !root.isObject()) return DEFAULT;
        var flag = root.path("atAll");
        var revision = root.path(REVISION_KEY);
        return new DingTalkRobotMentionPolicy(flag.isBoolean() && flag.asBoolean(),
                revision.isIntegralNumber() && revision.canConvertToLong() ? Math.max(0, revision.longValue()) : 0);
    }
}
