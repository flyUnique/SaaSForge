package io.saasforge.iam.adapter.persistence.mybatis.app;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.iam.core.app.IamAppClient;
import io.saasforge.iam.core.app.IamAppClientStatus;
import io.saasforge.iam.core.app.IamAppClientType;

import java.util.LinkedHashSet;
import java.util.Set;

public class IamAppClientEntityConverter {

    private final ObjectMapper objectMapper;

    public IamAppClientEntityConverter() {
        this(new tools.jackson.databind.json.JsonMapper());
    }

    public IamAppClientEntityConverter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public IamAppClient toDomain(IamAppClientEntity entity) {
        return new IamAppClient(
                entity.getId(),
                entity.getAppId(),
                entity.getAppCode(),
                entity.getAppName(),
                entity.getClientCode(),
                entity.getClientName(),
                IamAppClientType.valueOf(entity.getClientType()),
                IamAppClientStatus.valueOf(entity.getStatus()),
                IamAppClientStatus.valueOf(entity.getAppStatus()),
                normalizeAllowedOrigins(entity.getAllowedOrigins()),
                entity.getConfigPayload()
        );
    }

    private Set<String> normalizeAllowedOrigins(String allowedOrigins) {
        if (allowedOrigins == null || allowedOrigins.isBlank()) {
            return Set.of();
        }
        try {
            JsonNode origins = objectMapper.readTree(allowedOrigins);
            if (origins == null || !origins.isArray()) {
                throw new IllegalArgumentException("allowedOrigins must be a JSON array");
            }
            Set<String> normalizedOrigins = new LinkedHashSet<>();
            for (JsonNode origin : origins) {
                if (origin.isTextual() && !origin.asText().isBlank()) {
                    normalizedOrigins.add(origin.asText().trim());
                }
            }
            return Set.copyOf(normalizedOrigins);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("allowedOrigins must be valid JSON", exception);
        }
    }
}
