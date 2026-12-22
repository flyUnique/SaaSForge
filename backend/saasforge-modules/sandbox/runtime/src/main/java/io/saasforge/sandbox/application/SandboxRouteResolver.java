package io.saasforge.sandbox.application;


import io.saasforge.sandbox.core.metadata.SandboxProfile;
import io.saasforge.sandbox.core.metadata.SandboxProviderRoute;
import io.saasforge.sandbox.core.metadata.SandboxTemplate;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.core.scope.SandboxAppMetadataScope;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.core.scope.SandboxMetadataScope;
import io.saasforge.sandbox.core.scope.SandboxResourceScopes;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.port.SandboxProfileRepository;
import io.saasforge.sandbox.port.SandboxProviderRouteRepository;
import io.saasforge.sandbox.port.SandboxTemplateRepository;

import java.util.Objects;

public final class SandboxRouteResolver {

    private final SandboxTemplateRepository templates;
    private final SandboxProfileRepository profiles;
    private final SandboxProviderRouteRepository routes;

    public SandboxRouteResolver(
            SandboxTemplateRepository templates,
            SandboxProfileRepository profiles,
            SandboxProviderRouteRepository routes
    ) {
        this.templates = Objects.requireNonNull(templates, "templates must not be null");
        this.profiles = Objects.requireNonNull(profiles, "profiles must not be null");
        this.routes = Objects.requireNonNull(routes, "routes must not be null");
    }

    public SandboxResolvedRoute resolve(CreateSandboxCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        if (command.resourceScopes() != null) {
            return resolveScoped(command.scope(), command.templateCode(), command.templateVersion(),
                    command.profileCode(), command.profileVersion(), command.providerRouteCode(),
                    command.providerRouteVersion(), command.resourceScopes());
        }
        return resolve(
                command.scope(),
                command.templateCode(),
                command.templateVersion(),
                command.profileCode(),
                command.profileVersion(),
                command.providerRouteCode(),
                command.providerRouteVersion()
        );
    }

    public SandboxResolvedRoute resolve(
            SandboxRuntimeScope scope,
            String templateCode,
            int templateVersion,
            String profileCode,
            int profileVersion,
            String routeCode,
            int routeVersion
    ) {
        SandboxRuntimeScope requiredScope = Objects.requireNonNull(scope, "scope must not be null");
        SandboxAppMetadataScope appScope = new SandboxAppMetadataScope(requiredScope.sourceAppId());
        SandboxTemplate template = enabledTemplate(templateCode, templateVersion, appScope);
        SandboxProfile profile = enabledProfile(profileCode, profileVersion, appScope);
        SandboxProviderRoute route = enabledRoute(routeCode, routeVersion, appScope);
        return resolvedRoute(template, profile, route);
    }

    public SandboxResolvedRoute resolveScoped(SandboxRuntimeScope scope, String templateCode, int templateVersion,
            String profileCode, int profileVersion, String routeCode, int routeVersion, SandboxResourceScopes selections) {
        Objects.requireNonNull(selections, "resource scopes must not be null");
        SandboxAppMetadataScope app = new SandboxAppMetadataScope(Objects.requireNonNull(scope, "scope").sourceAppId());
        SandboxTemplate template = (selections.template() == MetadataScope.APP
                ? templates.findAppTemplateByCodeVersion(app, templateCode, templateVersion)
                : templates.findGlobalTemplateByCodeVersion(templateCode, templateVersion))
                .filter(value -> matches(value.scope(), selections.template(), app)
                        && value.code().equals(templateCode) && value.version() == templateVersion && value.enabled())
                .orElseThrow(() -> new SandboxProtocolException("selected sandbox template is unavailable"));
        SandboxProfile profile = (selections.profile() == MetadataScope.APP
                ? profiles.findAppProfileByCodeVersion(app, profileCode, profileVersion)
                : profiles.findGlobalProfileByCodeVersion(profileCode, profileVersion))
                .filter(value -> matches(value.scope(), selections.profile(), app)
                        && value.code().equals(profileCode) && value.version() == profileVersion)
                .orElseThrow(() -> new SandboxProtocolException("selected sandbox profile is unavailable"));
        if (!profile.enabled()) {
            throw new SandboxProtocolException("selected sandbox profile is disabled");
        }
        SandboxProviderRoute route = (selections.providerRoute() == MetadataScope.APP
                ? routes.findAppRouteByCodeVersion(app, routeCode, routeVersion)
                : routes.findGlobalRouteByCodeVersion(routeCode, routeVersion))
                .filter(value -> matches(value.scope(), selections.providerRoute(), app)
                        && value.code().equals(routeCode) && value.version() == routeVersion && value.enabled())
                .orElseThrow(() -> new SandboxProtocolException("selected sandbox provider route is unavailable"));
        return resolvedRoute(template, profile, route);
    }

    private static boolean matches(SandboxMetadataScope actual, MetadataScope selected, SandboxAppMetadataScope app) {
        return actual.type() == selected && (selected == MetadataScope.GLOBAL || actual.equals(app));
    }

    private SandboxTemplate enabledTemplate(String code, int version, SandboxAppMetadataScope appScope) {
        SandboxTemplate template = templates.findAppTemplateByCodeVersion(appScope, code, version)
                .or(() -> templates.findGlobalTemplateByCodeVersion(code, version))
                .orElseThrow(() -> new SandboxProtocolException("sandbox template not found"));
        if (!template.enabled()) {
            throw new SandboxProtocolException("sandbox template is disabled");
        }
        return template;
    }

    private SandboxProfile enabledProfile(String code, int version, SandboxAppMetadataScope appScope) {
        SandboxProfile profile = profiles.findAppProfileByCodeVersion(appScope, code, version)
                .or(() -> profiles.findGlobalProfileByCodeVersion(code, version))
                .orElseThrow(() -> new SandboxProtocolException("sandbox profile not found"));
        if (!profile.enabled()) {
            throw new SandboxProtocolException("sandbox profile is disabled");
        }
        return profile;
    }

    private SandboxProviderRoute enabledRoute(String code, int version, SandboxAppMetadataScope appScope) {
        SandboxProviderRoute route = routes.findAppRouteByCodeVersion(appScope, code, version)
                .or(() -> routes.findGlobalRouteByCodeVersion(code, version))
                .orElseThrow(() -> new SandboxProtocolException("sandbox provider route not found"));
        if (!route.enabled()) {
            throw new SandboxProtocolException("sandbox provider route is disabled");
        }
        return route;
    }

    private static SandboxResolvedRoute resolvedRoute(
            SandboxTemplate template,
            SandboxProfile profile,
            SandboxProviderRoute route
    ) {
        if (!route.templateScope().equals(template.scope())
                || !route.templateCode().equals(template.code())
                || route.templateVersion() != template.version()
                || !route.templateDigest().equals(template.digest())) {
            throw new SandboxProtocolException(
                    "sandbox provider route template binding does not match selected template"
            );
        }
        return SandboxResolvedRoute.from(template, profile, route);
    }
}
