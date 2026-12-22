package io.saasforge.app.openapi;

import io.saasforge.app.web.security.EndpointSecurityPolicy;
import io.saasforge.app.web.security.EndpointSecurityPolicyResolver;
import io.saasforge.security.AuthenticationMethod;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springdoc.core.models.GroupedOpenApi;
import org.springdoc.core.utils.SpringDocUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.HandlerMethod;

import java.util.Set;

@Configuration
public class OpenApiConfiguration {

    private static final String BEARER_AUTH_SCHEME = "bearerAuth";
    private static final String API_KEY_AUTH_SCHEME = "apiKeyAuth";
    private static final String WRITEBACK_AUTH_SCHEME = "asyncJobWritebackAuth";

    private final EndpointSecurityPolicyResolver policyResolver = new EndpointSecurityPolicyResolver();

    static {
        SpringDocUtils.getConfig()
                .replaceWithSchema(Long.class, new StringSchema())
                .replaceWithSchema(Long.TYPE, new StringSchema());
    }

    @Bean
    public OpenAPI saasforgeOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("SaaSForge API")
                        .version("v1")
                        .description("SaaSForge backend API v1"))
                .components(new Components()
                        .addSecuritySchemes(BEARER_AUTH_SCHEME, new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT"))
                        .addSecuritySchemes(WRITEBACK_AUTH_SCHEME, new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .description("Dedicated async job token scoped to the authorized writeback operation."))
                        .addSecuritySchemes(API_KEY_AUTH_SCHEME, new SecurityScheme()
                                .type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.HEADER)
                                .name("X-Api-Key")));
    }

    @Bean
    public GroupedOpenApi v1Api() {
        return GroupedOpenApi.builder()
                .group("v1")
                .pathsToMatch("/api/v1/**")
                .addOperationCustomizer(this::customizeEndpointSecurity)
                .build();
    }

    @Bean
    public OperationCustomizer endpointSecurityOperationCustomizer() {
        return this::customizeEndpointSecurity;
    }

    private Operation customizeEndpointSecurity(Operation operation, HandlerMethod handlerMethod) {
        EndpointSecurityPolicy policy = policyResolver.resolve(handlerMethod);
        if (policy.publicApi()) {
            operation.setSecurity(null);
            return operation;
        }
        if (!policy.principalTypes().isEmpty()) {
            if (policy.authenticationMethods().contains(AuthenticationMethod.BEARER)) {
                addSecurityRequirement(operation, BEARER_AUTH_SCHEME);
            }
            if (policy.authenticationMethods().contains(AuthenticationMethod.API_KEY)) {
                addSecurityRequirement(operation, API_KEY_AUTH_SCHEME);
            }
        }
        if (policy.asyncJobWritebackOperation() != null) {
            addSecurityRequirement(operation, WRITEBACK_AUTH_SCHEME);
        }
        return operation;
    }

    private static void addSecurityRequirement(Operation operation, String authenticationScheme) {
        SecurityRequirement requirement = new SecurityRequirement().addList(authenticationScheme);
        if (!containsRequirement(operation, requirement.keySet())) {
            operation.addSecurityItem(requirement);
        }
    }

    private static boolean containsRequirement(Operation operation, Set<String> schemes) {
        return operation.getSecurity() != null
                && operation.getSecurity().stream().anyMatch(requirement -> requirement.keySet().equals(schemes));
    }
}
