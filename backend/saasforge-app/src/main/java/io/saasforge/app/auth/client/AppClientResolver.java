package io.saasforge.app.auth.client;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.iam.core.app.IamAppClient;
import io.saasforge.iam.core.app.IamAppClientStatus;
import io.saasforge.iam.core.app.IamAppClientType;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.security.AppContext;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class AppClientResolver {

    private static final Set<String> PUBLIC_BOOTSTRAP_CONFIG_FIELDS = Set.of(
            "brandColor",
            "brandLogoUrl",
            "brandName"
    );

    private final IamAppClientRepository repository;
    private final AuthClientProperties properties;
    private final ClientOriginValidator originValidator;
    private final ObjectMapper objectMapper;

    public AppClientResolver(
            IamAppClientRepository repository,
            AuthClientProperties properties,
            ClientOriginValidator originValidator,
            ObjectMapper objectMapper
    ) {
        this.repository = repository;
        this.properties = properties;
        this.originValidator = originValidator;
        this.objectMapper = objectMapper;
    }

    public AppClientContext resolve(
            String clientCode,
            RefreshClientType expectedClientType,
            String origin
    ) {
        Set<RefreshClientType> expectedClientTypes = expectedClientType == null
                ? Set.of()
                : Set.of(expectedClientType);
        return resolve(clientCode, expectedClientTypes, origin);
    }

    public AppClientContext resolve(
            String clientCode,
            Set<RefreshClientType> expectedClientTypes,
            String origin
    ) {
        return resolve(clientCode, expectedClientTypes, origin, false);
    }

    /** Sensitive browser protocols require an explicitly registered origin even when ordinary login permits an empty list. */
    public AppClientContext resolveRegisteredBrowserOrigin(String clientCode, Set<RefreshClientType> expectedClientTypes, String origin) {
        return resolve(clientCode, expectedClientTypes, origin, true);
    }

    private AppClientContext resolve(String clientCode, Set<RefreshClientType> expectedClientTypes, String origin, boolean registeredOriginRequired) {
        String resolvedClientCode = normalize(clientCode);
        if (resolvedClientCode == null) {
            throw AppClientResolutionException.required();
        }
        IamAppClient client = repository.findByClientCode(resolvedClientCode)
                .orElseThrow(AppClientResolutionException::notFound);
        if (client.status() != IamAppClientStatus.ACTIVE || client.appStatus() != IamAppClientStatus.ACTIVE) {
            throw AppClientResolutionException.disabled();
        }

        RefreshClientType refreshClientType = toRefreshClientType(client.clientType());
        if (expectedClientTypes != null && !expectedClientTypes.isEmpty()
                && !expectedClientTypes.contains(refreshClientType)) {
            throw AppClientResolutionException.typeMismatch();
        }
        IamAppClient configured = withConfiguredAllowedOrigins(client);
        if (registeredOriginRequired) originValidator.validateRegisteredBrowserOrigin(configured, origin);
        else originValidator.validate(configured, origin);
        return new AppClientContext(
                new AppContext(client.appId(), client.appCode(), client.appName(), 0L),
                resolvedClientCode,
                refreshClientType,
                publicConfig(client.configPayload())
        );
    }

    private IamAppClient withConfiguredAllowedOrigins(IamAppClient client) {
        Set<String> additionalAllowedOrigins = properties.additionalAllowedOriginsFor(client.clientCode());
        if (additionalAllowedOrigins.isEmpty()) {
            return client;
        }
        Set<String> allowedOrigins = new LinkedHashSet<>();
        if (client.allowedOrigins() != null) {
            allowedOrigins.addAll(client.allowedOrigins());
        }
        allowedOrigins.addAll(additionalAllowedOrigins);
        return new IamAppClient(
                client.clientId(),
                client.appId(),
                client.appCode(),
                client.appName(),
                client.clientCode(),
                client.clientName(),
                client.clientType(),
                client.status(),
                client.appStatus(),
                Set.copyOf(allowedOrigins),
                client.configPayload()
        );
    }

    private Map<String, Object> publicConfig(String configPayload) {
        if (configPayload == null || configPayload.isBlank()) {
            return Map.of();
        }
        try {
            JsonNode payload = objectMapper.readTree(configPayload);
            if (payload == null || !payload.isObject()) {
                return Map.of();
            }
            Map<String, Object> config = new LinkedHashMap<>();
            payload.properties().iterator().forEachRemaining(entry -> {
                if (PUBLIC_BOOTSTRAP_CONFIG_FIELDS.contains(entry.getKey())) {
                    scalarValue(entry.getValue()).ifPresent(value -> config.put(entry.getKey(), value));
                }
            });
            return Map.copyOf(config);
        } catch (JacksonException exception) {
            return Map.of();
        }
    }

    private java.util.Optional<Object> scalarValue(JsonNode value) {
        if (value.isTextual()) {
            return java.util.Optional.of(value.textValue());
        }
        if (value.isBoolean()) {
            return java.util.Optional.of(value.booleanValue());
        }
        if (value.isIntegralNumber()) {
            return java.util.Optional.of(value.canConvertToLong() ? value.longValue() : value.bigIntegerValue());
        }
        if (value.isFloatingPointNumber()) {
            return java.util.Optional.of(value.decimalValue());
        }
        return java.util.Optional.empty();
    }

    private String normalize(String clientCode) {
        if (clientCode == null || clientCode.isBlank()) {
            return null;
        }
        return clientCode.trim().toLowerCase(Locale.ROOT);
    }

    private RefreshClientType toRefreshClientType(IamAppClientType clientType) {
        return switch (clientType) {
            case ADMIN_WEB -> RefreshClientType.ADMIN_WEB;
            case MINIAPP -> RefreshClientType.MINIAPP;
            case PORTAL_WEB -> RefreshClientType.PORTAL_WEB;
            case BUSINESS_WEB -> RefreshClientType.BUSINESS_WEB;
        };
    }
}
