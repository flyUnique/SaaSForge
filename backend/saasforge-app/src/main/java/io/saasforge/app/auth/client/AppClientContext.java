package io.saasforge.app.auth.client;

import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.security.AppContext;

import java.util.Map;

public record AppClientContext(
        AppContext appContext,
        String clientCode,
        RefreshClientType refreshClientType,
        Map<String, Object> config
) {

    public AppClientContext {
        config = Map.copyOf(config == null ? Map.of() : config);
    }

    public AppClientContext(
            AppContext appContext,
            String clientCode,
            RefreshClientType refreshClientType
    ) {
        this(appContext, clientCode, refreshClientType, Map.of());
    }
}
