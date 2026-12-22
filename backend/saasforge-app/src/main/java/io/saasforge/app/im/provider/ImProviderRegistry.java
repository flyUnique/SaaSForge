package io.saasforge.app.im.provider;

import io.saasforge.im.core.ImException;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

final class ImProviderRegistry {
    private static final Map<String, Display> DISPLAY = Map.of(
            "dingtalk", new Display("钉钉", "App Key"),
            "feishu", new Display("飞书", "App ID"),
            "lark", new Display("Lark", "App ID"),
            "wecom", new Display("企业微信", "企业 ID / Bot ID"),
            "slack", new Display("Slack", "Workspace ID"),
            "telegram", new Display("Telegram", "Bot ID"),
            "mattermost", new Display("Mattermost", "Team ID"),
            "wechat", new Display("微信", "iLink Bot ID"),
            "qqbot", new Display("QQ 机器人", "App ID"),
            "yunzhijia", new Display("云之家", "机器人 ID"));
    private static final List<String> ORDER = List.of("dingtalk", "feishu", "lark", "wecom", "slack",
            "telegram", "mattermost", "wechat", "qqbot", "yunzhijia");
    private final Map<String, ImProviderAdapter> adapters;

    ImProviderRegistry(List<ImProviderAdapter> adapters) {
        this.adapters = adapters.stream().collect(Collectors.toUnmodifiableMap(ImProviderAdapter::id, Function.identity()));
    }

    record Display(String label, String accountLabel) { }

    record ModeView(ImProviderAdapter.Mode mode, List<ImProviderAdapter.Field> fields) { }

    record ProviderView(String id, String label, String accountLabel, List<ModeView> modes,
                        ImProviderAdapter.Mode enrollmentMode) { }

    ImProviderAdapter require(String id) {
        var result = id == null ? null : adapters.get(id);
        if (result == null) { throw new ImException("IM_PROVIDER_UNAVAILABLE"); }
        return result;
    }

    List<ProviderView> catalog() {
        return ORDER.stream().filter(adapters::containsKey).map(id -> {
            var adapter = adapters.get(id);
            var display = DISPLAY.get(id);
            var modes = adapter.modes().stream().map(mode -> new ModeView(mode, adapter.fields(mode))).toList();
            var enrollmentMode = adapter instanceof ImProviderEnrollment enrollment ? enrollment.mode() : null;
            return new ProviderView(id, display.label(), display.accountLabel(), modes, enrollmentMode);
        }).toList();
    }
}
