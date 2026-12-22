package io.saasforge.app.workflow.designer;


import io.saasforge.sandbox.core.metadata.SandboxProfile;
import io.saasforge.sandbox.core.metadata.SandboxProviderRoute;
import io.saasforge.sandbox.core.metadata.SandboxTemplate;
import io.saasforge.sandbox.core.scope.SandboxAppMetadataScope;
import io.saasforge.sandbox.core.scope.SandboxMetadataScope;
import io.saasforge.sandbox.port.SandboxProfileRepository;
import io.saasforge.sandbox.port.SandboxProviderRouteRepository;
import io.saasforge.sandbox.port.SandboxTemplateRepository;
import io.saasforge.security.SecurityContext;
import io.saasforge.workflow.core.runtime.WorkflowLoopReducerRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

@Service
public class WorkflowDesignerCatalogService {

    private static final Comparator<CatalogReference> REFERENCE_ORDER = Comparator
            .comparing(CatalogReference::code)
            .thenComparingInt(CatalogReference::version)
            .thenComparing(CatalogReference::scope);

    private final ObjectProvider<SandboxTemplateRepository> templates;
    private final ObjectProvider<SandboxProfileRepository> profiles;
    private final ObjectProvider<SandboxProviderRouteRepository> routes;
    private final ObjectProvider<WorkflowLoopReducerRegistry> reducers;
    private final WorkflowDesignerRuntimeCapabilities runtime;

    public WorkflowDesignerCatalogService(
            ObjectProvider<SandboxTemplateRepository> templates,
            ObjectProvider<SandboxProfileRepository> profiles,
            ObjectProvider<SandboxProviderRouteRepository> routes,
            ObjectProvider<WorkflowLoopReducerRegistry> reducers
    ) {
        this(templates, profiles, routes, reducers, null);
    }

    @Autowired
    public WorkflowDesignerCatalogService(ObjectProvider<SandboxTemplateRepository> templates,
            ObjectProvider<SandboxProfileRepository> profiles, ObjectProvider<SandboxProviderRouteRepository> routes,
            ObjectProvider<WorkflowLoopReducerRegistry> reducers, ObjectProvider<WorkflowDesignerRuntimeCapabilities> runtime) {
        this.runtime = runtime == null ? null : runtime.getIfAvailable();
        this.templates = Objects.requireNonNull(templates, "templates must not be null");
        this.profiles = Objects.requireNonNull(profiles, "profiles must not be null");
        this.routes = Objects.requireNonNull(routes, "routes must not be null");
        this.reducers = Objects.requireNonNull(reducers, "reducers must not be null");
    }

    @Transactional(readOnly = true)
    public WorkflowDesignerCatalog catalog(SecurityContext context, io.saasforge.metadata.MetadataScope scope) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        SandboxAppMetadataScope appScope = new SandboxAppMetadataScope(requiredContext.appId());
        SandboxTemplateRepository templateRepository = templates.getIfAvailable();
        SandboxProfileRepository profileRepository = profiles.getIfAvailable();
        SandboxProviderRouteRepository routeRepository = routes.getIfAvailable();
        WorkflowLoopReducerRegistry reducerRegistry = reducers.getIfAvailable();
        return new WorkflowDesignerCatalog(
                templateRepository == null ? List.of() : references(
                        templateRepository.listEnabledGlobalTemplates(),
                        templateRepository.listEnabledAppTemplates(appScope),
                        SandboxTemplate::scope,
                        SandboxTemplate::code,
                        SandboxTemplate::version
                ),
                profileRepository == null ? List.of() : references(
                        profileRepository.listGlobalProfiles(),
                        profileRepository.listAppProfiles(appScope),
                        SandboxProfile::scope,
                        SandboxProfile::code,
                        SandboxProfile::version
                ),
                routeRepository == null ? List.of() : references(
                        routeRepository.listEnabledGlobalRoutes(),
                        routeRepository.listEnabledAppRoutes(appScope),
                        SandboxProviderRoute::scope,
                        SandboxProviderRoute::code,
                        SandboxProviderRoute::version
                ),
                reducerRegistry == null ? List.of() : List.copyOf(reducerRegistry.keys()),
                runtime == null ? List.of() : runtime.nodeCapabilities(requiredContext),
                runtime == null ? List.of() : runtime.toolCapabilities(requiredContext, scope)
        );
    }

    private static <T> List<CatalogReference> references(
            List<T> global,
            List<T> app,
            Function<T, SandboxMetadataScope> scope,
            Function<T, String> code,
            Function<T, Integer> version
    ) {
        List<T> values = new ArrayList<>();
        values.addAll(Objects.requireNonNull(global, "global references must not be null"));
        values.addAll(Objects.requireNonNull(app, "app references must not be null"));
        Map<String, CatalogReference> deduplicated = new LinkedHashMap<>();
        values.stream()
                .map(value -> reference(scope.apply(value), code.apply(value), version.apply(value)))
                .sorted(REFERENCE_ORDER)
                .forEach(reference -> deduplicated.putIfAbsent(reference.key(), reference));
        return List.copyOf(deduplicated.values());
    }

    private static CatalogReference reference(SandboxMetadataScope scope, String code, Integer version) {
        String scopeType = Objects.requireNonNull(scope, "scope must not be null").type().name();
        return new CatalogReference(
                scopeType,
                code,
                version,
                code + " · v" + version + " · " + scopeType
        );
    }

    public record WorkflowDesignerCatalog(
            List<CatalogReference> sandboxTemplates,
            List<CatalogReference> sandboxProfiles,
            List<CatalogReference> sandboxProviderRoutes,
            List<String> loopReducerKeys,
            List<WorkflowDesignerRuntimeCapabilities.NodeCapability> nodeCapabilities,
            List<WorkflowDesignerRuntimeCapabilities.ToolCapability> toolCapabilities
    ) {

        public WorkflowDesignerCatalog(List<CatalogReference> sandboxTemplates, List<CatalogReference> sandboxProfiles,
                List<CatalogReference> sandboxProviderRoutes, List<String> loopReducerKeys) {
            this(sandboxTemplates, sandboxProfiles, sandboxProviderRoutes, loopReducerKeys, List.of(), List.of());
        }

        public WorkflowDesignerCatalog {
            nodeCapabilities = List.copyOf(nodeCapabilities);
            toolCapabilities = List.copyOf(toolCapabilities);
            sandboxTemplates = List.copyOf(Objects.requireNonNull(
                    sandboxTemplates,
                    "sandboxTemplates must not be null"
            ));
            sandboxProfiles = List.copyOf(Objects.requireNonNull(
                    sandboxProfiles,
                    "sandboxProfiles must not be null"
            ));
            sandboxProviderRoutes = List.copyOf(Objects.requireNonNull(
                    sandboxProviderRoutes,
                    "sandboxProviderRoutes must not be null"
            ));
            loopReducerKeys = List.copyOf(Objects.requireNonNull(
                    loopReducerKeys,
                    "loopReducerKeys must not be null"
            ));
        }
    }

    public record CatalogReference(@com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"GLOBAL", "APP"}) String scope, String code, int version, String displayName) {

        public CatalogReference {
            if (!"APP".equals(scope) && !"GLOBAL".equals(scope)) {
                throw new IllegalArgumentException("scope must be APP or GLOBAL");
            }
            code = requireText(code, "code");
            if (version <= 0) {
                throw new IllegalArgumentException("version must be positive");
            }
            displayName = requireText(displayName, "displayName");
        }

        private String key() {
            return scope + ":" + code + ":" + version;
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value.strip();
    }
}
