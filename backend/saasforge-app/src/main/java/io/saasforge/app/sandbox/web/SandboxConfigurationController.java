package io.saasforge.app.sandbox.web;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.sandbox.application.config.SandboxConfigurationService;
import io.saasforge.sandbox.application.config.SandboxConfigurationContentConflictException;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.PublishProfileCommand;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.PublishProviderRouteCommand;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.PublishTemplateCommand;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.SandboxConfigActor;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.SandboxConfigCatalogView;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.SandboxProfileConfigView;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.SandboxProviderRouteConfigView;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.SandboxTemplateConfigView;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.port.SandboxConfigurationConflictException;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;

@RestController
@RequestMapping("/api/v1/sandbox/config")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
@ConditionalOnProperty(prefix = "saasforge.sandbox", name = "enabled", havingValue = "true")
public class SandboxConfigurationController {

    private static final String CONFIG_RESOURCE = "sandbox:config";

    private final SandboxConfigurationService service;
    private final ObjectMapper objectMapper;

    public SandboxConfigurationController(SandboxConfigurationService service, ObjectMapper objectMapper) {
        this.service = Objects.requireNonNull(service, "service must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @GetMapping("/catalog")
    @RequirePermission(
            permissionCode = "sandbox:config:read",
            resourceCode = CONFIG_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<SandboxConfigCatalogView> catalog() {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(service.catalog(context.appId()));
    }

    @PutMapping("/templates/{code}/versions/{version}")
    @RequirePermission(
            permissionCode = "sandbox:config:manage",
            resourceCode = CONFIG_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<SandboxTemplateConfigView> publishTemplate(
            @PathVariable String code,
            @PathVariable int version,
            @RequestBody PublishTemplateRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(config(() -> service.publishTemplate(new PublishTemplateCommand(
                context.appId(),
                requireScope(request.scope()),
                requireText(code, "code"),
                version,
                requireText(request.templateSnapshot(), "templateSnapshot"),
                requireBoolean(request.enabled(), "enabled"),
                optionalNonNegative(request.expectedVersionNo(), "expectedVersionNo"),
                actor(context)
        ))));
    }

    @PutMapping("/profiles/{code}/versions/{version}")
    @RequirePermission(
            permissionCode = "sandbox:config:manage",
            resourceCode = CONFIG_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<SandboxProfileConfigView> publishProfile(
            @PathVariable String code,
            @PathVariable int version,
            @RequestBody PublishProfileRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(config(() -> service.publishProfile(new PublishProfileCommand(
                context.appId(),
                requireScope(request.scope()),
                requireText(code, "code"),
                version,
                requirePositive(request.ttlSeconds(), "ttlSeconds"),
                requireBoolean(request.networkAllowed(), "networkAllowed"),
                requireBoolean(request.backgroundProcessAllowed(), "backgroundProcessAllowed"),
                requireBoolean(request.enabled(), "enabled"),
                optionalNonNegative(request.expectedVersionNo(), "expectedVersionNo"),
                actor(context)
        ))));
    }

    @PutMapping("/provider-routes/{code}/versions/{version}")
    @RequirePermission(
            permissionCode = "sandbox:config:manage",
            resourceCode = CONFIG_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<SandboxProviderRouteConfigView> publishProviderRoute(
            @PathVariable String code,
            @PathVariable int version,
            @RequestBody PublishProviderRouteRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(config(() -> service.publishProviderRoute(new PublishProviderRouteCommand(
                context.appId(),
                requireScope(request.scope()),
                requireText(code, "code"),
                version,
                requireScope(request.templateScope()),
                requireText(request.templateCode(), "templateCode"),
                Math.toIntExact(requirePositive(request.templateVersion(), "templateVersion")),
                requireText(request.providerCode(), "providerCode"),
                requireText(request.protocolVersion(), "protocolVersion"),
                normalizeRouteSnapshot(request.routeSnapshot()),
                requireBoolean(request.enabled(), "enabled"),
                optionalNonNegative(request.expectedVersionNo(), "expectedVersionNo"),
                actor(context), context, request.credentialId()
        ))));
    }

    @GetMapping("/providers")
    @RequirePermission(permissionCode = "sandbox:config:read", resourceCode = CONFIG_RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<List<SandboxConfigurationService.ProviderView>> providers() {
        SecurityContextHolder.requireContext();
        return WebResponse.success(service.providers());
    }

    @PostMapping("/provider-routes/validate")
    @RequirePermission(permissionCode = "sandbox:config:manage", resourceCode = CONFIG_RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<SandboxConfigurationService.RouteCheckResult> validateRoute(@RequestBody RouteCheckRequest request) {
        return checkRoute(request, false);
    }

    @PostMapping("/provider-routes/test-connection")
    @RequirePermission(permissionCode = "sandbox:config:manage", resourceCode = CONFIG_RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<SandboxConfigurationService.RouteCheckResult> testConnection(@RequestBody RouteCheckRequest request) {
        return checkRoute(request, true);
    }

    private WebResponse<SandboxConfigurationService.RouteCheckResult> checkRoute(RouteCheckRequest request, boolean test) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(service.checkRoute(
                new SandboxRuntimeScope(context.tenantId(), context.appId()),
                requireScope(request.scope()),
                requireScope(request.templateScope()),
                requireText(request.templateCode(), "templateCode"),
                Math.toIntExact(requirePositive(request.templateVersion(), "templateVersion")),
                requireText(request.providerCode(), "providerCode"),
                requireText(request.protocolVersion(), "protocolVersion"),
                normalizeRouteSnapshot(request.routeSnapshot()),
                test, context, request.credentialId(), request.routeId()));
    }

    public record RouteCheckRequest(
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"GLOBAL", "APP"}) MetadataScope scope,
            MetadataScope templateScope,
            String templateCode,
            Long templateVersion,
            String providerCode,
            String protocolVersion,
            String routeSnapshot,
            Long credentialId,
            Long routeId
    ) implements io.saasforge.app.web.support.MetadataScopeBodyContract { }

    private record PublishTemplateRequest(
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"GLOBAL", "APP"}) MetadataScope scope,
            String templateSnapshot,
            Boolean enabled,
            Long expectedVersionNo
    ) implements io.saasforge.app.web.support.MetadataScopeBodyContract {
    }

    private record PublishProfileRequest(
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"GLOBAL", "APP"}) MetadataScope scope,
            Long ttlSeconds,
            Boolean networkAllowed,
            Boolean backgroundProcessAllowed,
            Boolean enabled,
            Long expectedVersionNo
    ) implements io.saasforge.app.web.support.MetadataScopeBodyContract {
    }

    private record PublishProviderRouteRequest(
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"GLOBAL", "APP"}) MetadataScope scope,
            MetadataScope templateScope,
            String templateCode,
            Long templateVersion,
            String providerCode,
            String protocolVersion,
            String routeSnapshot,
            Boolean enabled,
            Long expectedVersionNo,
            Long credentialId
    ) implements io.saasforge.app.web.support.MetadataScopeBodyContract {
    }

    private static MetadataScope requireScope(MetadataScope scope) {
        if (scope == null) {
            throw new IllegalArgumentException("scope must not be null");
        }
        return scope;
    }

    private static SandboxConfigActor actor(SecurityContext context) {
        return new SandboxConfigActor(context.actor().actorType(), context.actor().actorId());
    }

    private String normalizeRouteSnapshot(String routeSnapshot) {
        String value = requireText(routeSnapshot, "routeSnapshot");
        try {
            JsonNode node = objectMapper.readTree(value);
            if (!node.isObject()) {
                throw new IllegalArgumentException("routeSnapshot must be a JSON object");
            }
            return objectMapper.writeValueAsString(node);
        } catch (IllegalArgumentException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalArgumentException("routeSnapshot must be a JSON object", exception);
        }
    }

    private static Long optionalNonNegative(Long value, String field) {
        if (value != null && value < 0) {
            throw new IllegalArgumentException(field + " must be a non-negative integer");
        }
        return value;
    }

    private static long requirePositive(Long value, String field) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    private static boolean requireBoolean(Boolean value, String field) {
        if (value == null) {
            throw new IllegalArgumentException(field + " must not be null");
        }
        return value;
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        if (!value.equals(value.trim())) {
            throw new IllegalArgumentException(field + " must not have surrounding whitespace");
        }
        return value;
    }

    private static <T> T config(SandboxConfigCall<T> call) {
        try {
            return call.get();
        } catch (SandboxConfigurationConflictException | SandboxConfigurationContentConflictException exception) {
            throw new ApplicationException(
                    ErrorType.CONFLICT,
                    "SANDBOX_CONFIG_VERSION_CONFLICT",
                    exception.getMessage()
            );
        }
    }

    @FunctionalInterface
    private interface SandboxConfigCall<T> {
        T get();
    }
}
