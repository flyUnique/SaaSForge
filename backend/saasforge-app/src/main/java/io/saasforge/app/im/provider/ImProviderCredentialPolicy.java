package io.saasforge.app.im.provider;

import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.app.im.provider.east.YunzhijiaImProviderAdapter;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.im.core.ImException;
import io.saasforge.common.http.HttpsOrigins;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Shared by channel maintenance, runtime vault admission, and the offline adopter. */
public final class ImProviderCredentialPolicy {
    public static final String TYPE = "IM_PROVIDER_CHANNEL";

    private ImProviderCredentialPolicy() { }

    public static CredentialConsumerRef consumer(Long channelId) {
        return new CredentialConsumerRef(TYPE, channelId);
    }

    public static String purpose(String field) {
        if (field == null || !field.matches("[A-Za-z][A-Za-z0-9_]{0,27}")) {
            throw new ImException("IM_PROVIDER_CONFIGURATION_INVALID");
        }
        return "IM_" + field.toUpperCase(Locale.ROOT);
    }

    public static String yunzhijiaOrigin(String sendUrl) {
        return YunzhijiaImProviderAdapter.sendOrigin(sendUrl);
    }

    static String yunzhijiaPinnedOrigin(String setting) {
        var pinned = HttpsOrigins.requireOrigin(setting == null ? null : URI.create(setting));
        if (!pinned.equals(yunzhijiaOrigin(pinned + "/probe"))) {
            throw new IllegalArgumentException("IM_YUNZHIJIA_SEND_ORIGIN_INVALID");
        }
        return pinned;
    }

    public static CredentialConsumerPolicy policy(String provider, String mode, String accountId,
            Map<String, String> settings, String field) {
        var endpoint = switch (provider) {
            case "dingtalk" -> "https://api.dingtalk.com";
            case "feishu" -> "https://open.feishu.cn";
            case "lark" -> "https://open.larksuite.com";
            case "wecom" -> "STREAM".equals(mode) ? "https://openws.work.weixin.qq.com" : "https://qyapi.weixin.qq.com";
            case "slack" -> "https://slack.com";
            case "telegram" -> "https://api.telegram.org";
            case "mattermost" -> settings.get("serverUrl");
            case "wechat" -> settings.getOrDefault("api_origin", "https://ilinkai.weixin.qq.com");
            case "qqbot" -> "https://bots.qq.com";
            case "yunzhijia" -> "media_app_secret".equals(field) ? "https://yunzhijia.com"
                    : settings.get(YunzhijiaImProviderAdapter.SEND_ORIGIN);
            default -> throw new ImException("IM_PROVIDER_UNAVAILABLE");
        };
        try {
            var target = CredentialTarget.https(URI.create(endpoint));
            if ("yunzhijia".equals(provider)) {
                yunzhijiaPinnedOrigin(settings.get(YunzhijiaImProviderAdapter.SEND_ORIGIN));
            }
            var routingSettings = switch (provider) {
                case "dingtalk" -> List.of("corp_id", "robot_code");
                case "feishu", "lark" -> List.of("tenant_key", "bot_user_id");
                case "wecom" -> List.of("agent_id");
                case "slack" -> List.of("appId", "botUserId");
                case "mattermost" -> List.of("serverUrl", "botUserId");
                case "wechat" -> List.of("api_origin", "owner_id");
                case "yunzhijia" -> List.of("chat_id", "media_app_id", YunzhijiaImProviderAdapter.SEND_ORIGIN);
                default -> List.<String>of();
            };
            var routingIdentity = routingSettings.stream().map(key -> settings.getOrDefault(key, "")).toList();
            var digest = AgentCanonicalJson.sha256Value(List.of(TYPE, provider, mode, accountId, routingIdentity, purpose(field)));
            return new CredentialConsumerPolicy(target, 0, digest);
        } catch (IllegalArgumentException | NullPointerException invalid) {
            throw new ImException("IM_PROVIDER_CONFIGURATION_INVALID");
        }
    }
}
