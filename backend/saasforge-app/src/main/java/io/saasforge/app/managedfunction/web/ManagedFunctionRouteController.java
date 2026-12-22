package io.saasforge.app.managedfunction.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.managedfunction.application.ManagedFunctionRoutePublisher;
import io.saasforge.managedfunction.application.ManagedFunctionRouteSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.managedfunction.application.ManagedFunctionRouteValidator.TargetDraft;
import io.saasforge.managedfunction.application.ManagedFunctionRouteView;
import io.saasforge.managedfunction.application.ManagedFunctionSessionRouting;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionSessionRoutingType;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("/api/v1/managed-functions/routes")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class ManagedFunctionRouteController {

    private static final String ROUTE_RESOURCE = "managed-function:route";

    private final ManagedFunctionRoutePublisher publisher;
    private final ManagedFunctionRouteSource routeSource;

    public ManagedFunctionRouteController(
            ManagedFunctionRoutePublisher publisher,
            ManagedFunctionRouteSource routeSource
    ) {
        this.publisher = publisher;
        this.routeSource = routeSource;
    }

    @GetMapping
    @RequirePermission(
            permissionCode = "managed-function:route:read",
            resourceCode = ROUTE_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<List<ManagedFunctionRouteSummaryResponse>> listRoutes() {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(routeSource.list(context.appId()).stream()
                .map(ManagedFunctionRouteSummaryResponse::from)
                .toList());
    }

    @GetMapping("/{functionCode}")
    @RequirePermission(
            permissionCode = "managed-function:route:read",
            resourceCode = ROUTE_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<ManagedFunctionRouteResponse> getRoute(@PathVariable String functionCode) {
        SecurityContext context = SecurityContextHolder.requireContext();
        ManagedFunctionRouteView route = routeSource.find(context.appId(), functionCode)
                .orElseThrow(() -> new ApplicationException(
                        ErrorType.NOT_FOUND,
                        "MANAGED_FUNCTION_ROUTE_NOT_FOUND",
                        "managed function route not found: " + functionCode
                ));
        return WebResponse.success(ManagedFunctionRouteResponse.from(route));
    }

    @PutMapping("/{functionCode}")
    @RequirePermission(
            permissionCode = "managed-function:route:publish",
            resourceCode = ROUTE_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<ManagedFunctionRouteResponse> publishRoute(
            @PathVariable String functionCode,
            @RequestBody PublishRouteRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        String nextFunctionCode = request.functionCode() == null || request.functionCode().isBlank()
                ? functionCode
                : requireText(request.functionCode(), "functionCode");
        ManagedFunctionRouteView published = publisher.publish(
                context.appId(),
                functionCode,
                nextFunctionCode,
                requireScope(request.scope()),
                requireText(request.routeConfigVersion(), "routeConfigVersion"),
                request.targetDrafts(),
                requireNonNegative(request.expectedVersionNo(), "expectedVersionNo"),
                context.actor().actorId()
        );
        return WebResponse.success(ManagedFunctionRouteResponse.from(published));
    }

    @DeleteMapping("/{functionCode}")
    @RequirePermission(
            permissionCode = "managed-function:route:delete",
            resourceCode = ROUTE_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<Void> deleteRoute(
            @PathVariable String functionCode,
            @RequestParam Long expectedVersionNo
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        publisher.delete(
                context.appId(),
                functionCode,
                requireNonNegative(expectedVersionNo, "expectedVersionNo")
        );
        return WebResponse.success(null);
    }

    private record PublishRouteRequest(
            String functionCode,
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"GLOBAL", "APP"}) MetadataScope scope,
            String routeConfigVersion,
            List<PublishRouteTargetRequest> targets,
            Long expectedVersionNo
    ) implements io.saasforge.app.web.support.MetadataScopeBodyContract {

        private List<TargetDraft> targetDrafts() {
            if (targets == null || targets.isEmpty()) {
                throw new IllegalArgumentException("targets must not be empty");
            }
            return targets.stream().map(PublishRouteTargetRequest::toTargetDraft).toList();
        }
    }

    private record PublishRouteTargetRequest(
            String code,
            ManagedFunctionPlatform platform,
            ManagedFunctionTransport transport,
            InvocationMode invocationMode,
            Integer weight,
            Boolean enabled,
            String controlPlaneProfileCode,
            String region,
            String functionName,
            String qualifier,
            String endpoint,
            ManagedFunctionSessionRoutingRequest sessionRouting,
            String timeout
    ) {

        private TargetDraft toTargetDraft() {
            if (weight == null) {
                throw new IllegalArgumentException("weight must not be null");
            }
            if (enabled == null) {
                throw new IllegalArgumentException("enabled must not be null");
            }
            return new TargetDraft(
                    requireText(code, "target code"),
                    platform,
                    transport,
                    invocationMode,
                    weight,
                    enabled,
                    optionalText(controlPlaneProfileCode),
                    optionalText(region),
                    optionalText(functionName),
                    optionalText(qualifier),
                    endpoint == null || endpoint.isBlank() ? null : URI.create(endpoint),
                    sessionRouting == null ? null : sessionRouting.toRouting(),
                    parseDuration(timeout)
            );
        }
    }

    private record ManagedFunctionSessionRoutingRequest(
            ManagedFunctionSessionRoutingType type,
            String keyName
    ) {
        private ManagedFunctionSessionRouting toRouting() {
            return new ManagedFunctionSessionRouting(type, optionalText(keyName));
        }
    }

    private record ManagedFunctionRouteSummaryResponse(
            String functionCode,
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"GLOBAL", "APP"}) MetadataScope scope,
            String routeConfigVersion,
            Instant updatedAt,
            long versionNo
    ) {

        private static ManagedFunctionRouteSummaryResponse from(ManagedFunctionRouteView route) {
            return new ManagedFunctionRouteSummaryResponse(
                    route.functionCode(),
                    route.scope(),
                    route.routeConfigVersion(),
                    route.updatedAt(),
                    route.versionNo()
            );
        }
    }

    private record ManagedFunctionRouteResponse(
            String functionCode,
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"GLOBAL", "APP"}) MetadataScope scope,
            String routeConfigVersion,
            Instant updatedAt,
            long versionNo,
            List<ManagedFunctionTargetResponse> targets
    ) {

        private static ManagedFunctionRouteResponse from(ManagedFunctionRouteView route) {
            return new ManagedFunctionRouteResponse(
                    route.functionCode(),
                    route.scope(),
                    route.routeConfigVersion(),
                    route.updatedAt(),
                    route.versionNo(),
                    route.targets().stream().map(ManagedFunctionTargetResponse::from).toList()
            );
        }
    }

    private record ManagedFunctionTargetResponse(
            String code,
            ManagedFunctionPlatform platform,
            ManagedFunctionTransport transport,
            InvocationMode invocationMode,
            int weight,
            boolean enabled,
            String controlPlaneProfileCode,
            String region,
            String functionName,
            String qualifier,
            URI endpoint,
            ManagedFunctionSessionRouting sessionRouting,
            String timeout
    ) {

        private static ManagedFunctionTargetResponse from(ManagedFunctionTargetSnapshot target) {
            return new ManagedFunctionTargetResponse(
                    target.code(),
                    target.platform(),
                    target.transport(),
                    target.invocationMode(),
                    target.weight(),
                    target.enabled(),
                    target.controlPlaneProfileCode(),
                    target.region(),
                    target.functionName(),
                    target.qualifier(),
                    target.endpoint(),
                    target.sessionRouting(),
                    target.timeout().toString()
            );
        }
    }

    private static Duration parseDuration(String value) {
        String duration = requireText(value, "timeout");
        try {
            return Duration.parse(duration);
        } catch (RuntimeException ignored) {
            if (duration.matches("\\d+[sSmMhH]")) {
                return Duration.parse("PT" + duration.toUpperCase());
            }
            throw new IllegalArgumentException("timeout must be an ISO-8601 duration");
        }
    }

    private static long requireNonNegative(Long value, String field) {
        if (value == null || value < 0) {
            throw new IllegalArgumentException(field + " must be a non-negative integer");
        }
        return value;
    }

    private static MetadataScope requireScope(MetadataScope scope) {
        if (scope == null) {
            throw new IllegalArgumentException("scope must be explicit");
        }
        return scope;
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

    private static String optionalText(String value) {
        return value == null || value.isBlank() ? null : requireText(value, "optional text");
    }
}
