package io.saasforge.app.security;

import io.saasforge.iam.core.app.IamApp;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;

import java.util.List;
import java.util.Objects;

public class IamAppContextResolver implements AppContextResolver {

    private static final String ACTIVE_STATUS = "ACTIVE";

    private final IamAppRepository appRepository;

    public IamAppContextResolver(IamAppRepository appRepository) {
        this.appRepository = Objects.requireNonNull(appRepository, "appRepository must not be null");
    }

    @Override
    public AppContext requireAppContext(Long appId) {
        Long requiredAppId = Objects.requireNonNull(appId, "appId must not be null");
        return appRepository.findByIds(List.of(requiredAppId)).stream()
                .filter(app -> requiredAppId.equals(app.appId()))
                .filter(app -> ACTIVE_STATUS.equals(app.status()))
                .findFirst()
                .map(this::toAppContext)
                .orElseThrow(() -> new IllegalArgumentException("App is unavailable: " + requiredAppId));
    }

    private AppContext toAppContext(IamApp app) {
        return new AppContext(app.appId(), app.appCode(), app.appName(), 0L);
    }
}
