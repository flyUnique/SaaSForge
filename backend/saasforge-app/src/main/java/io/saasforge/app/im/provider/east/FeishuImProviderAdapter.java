package io.saasforge.app.im.provider.east;

import java.time.Clock;

public final class FeishuImProviderAdapter extends LarkPlatformImProviderAdapter {
    public FeishuImProviderAdapter() {
        this(Clock.systemUTC());
    }

    public FeishuImProviderAdapter(Clock clock) {
        super("feishu", "https://open.feishu.cn", clock);
    }
}
