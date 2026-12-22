package io.saasforge.app.im.provider.east;

import java.time.Clock;

public final class LarkImProviderAdapter extends LarkPlatformImProviderAdapter {
    public LarkImProviderAdapter() {
        this(Clock.systemUTC());
    }

    public LarkImProviderAdapter(Clock clock) {
        super("lark", "https://open.larksuite.com", clock);
    }
}
