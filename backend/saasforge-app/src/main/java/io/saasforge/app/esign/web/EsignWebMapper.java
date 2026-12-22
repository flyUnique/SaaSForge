package io.saasforge.app.esign.web;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.esign.application.command.CreateEsignFlowCommand;
import io.saasforge.esign.application.command.EsignSignFieldCommand;
import io.saasforge.esign.application.command.EsignSignerCommand;
import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSignerType;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public final class EsignWebMapper {

    private final ObjectMapper objectMapper;

    public EsignWebMapper(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    public CreateEsignFlowRequest toCreateRequest(JsonNode requestNode) {
        validateRawSignFieldOccurrences(requestNode);
        try {
            return objectMapper.treeToValue(requestNode, CreateEsignFlowRequest.class);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("invalid esign flow request", ex);
        }
    }

    private static void validateRawSignFieldOccurrences(JsonNode requestNode) {
        JsonNode signFields = requestNode.path("signFields");
        if (!signFields.isArray()) {
            return;
        }
        for (JsonNode field : signFields) {
            String positionType = field.path("positionType").asText(null);
            JsonNode occurrence = field.get("keywordOccurrence");
            if ("KEYWORD".equals(positionType)
                    && (occurrence == null
                    || !occurrence.isIntegralNumber()
                    || !occurrence.canConvertToInt()
                    || occurrence.intValue() < 1)) {
                throw new IllegalArgumentException(
                        "keywordOccurrence must be a positive integer for keyword position"
                );
            }
            if ("COORDINATE".equals(positionType)
                    && occurrence != null
                    && !occurrence.isNull()) {
                throw new IllegalArgumentException("keywordOccurrence must be null for coordinate position");
            }
        }
    }

    public CreateEsignFlowCommand toCommand(SecurityContext context, CreateEsignFlowRequest request) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(request, "request must not be null");
        return new CreateEsignFlowCommand(
                context,
                request.bizType(),
                request.bizId(),
                request.sourceFileCode(),
                toEnum(EsignSignMode.class, request.signMode(), "signMode"),
                request.signers().stream().map(EsignWebMapper::toSignerCommand).toList(),
                request.signFields().stream().map(EsignWebMapper::toSignFieldCommand).toList(),
                request.expiresAt(),
                request.idempotencyKey()
        );
    }

    private static EsignSignerCommand toSignerCommand(CreateEsignFlowRequest.SignerRequest request) {
        return new EsignSignerCommand(
                request.signerKey(),
                toEnum(EsignSignerType.class, request.signerType(), "signerType"),
                request.signerRole(),
                request.name(),
                request.mobile(),
                request.email(),
                request.organizationName(),
                request.organizationCertNo(),
                request.legalRepresentativeName(),
                request.operatorName(),
                request.operatorMobile(),
                request.refType(),
                request.refId(),
                request.signOrder(),
                request.required(),
                null,
                null,
                null
        );
    }

    private static EsignSignFieldCommand toSignFieldCommand(CreateEsignFlowRequest.SignFieldRequest request) {
        return new EsignSignFieldCommand(
                request.fieldKey(),
                request.signerKey(),
                toEnum(EsignSignAction.class, request.action(), "action"),
                toEnum(EsignSignFieldPositionType.class, request.positionType(), "positionType"),
                request.pageNo(),
                request.x(),
                request.y(),
                request.width(),
                request.height(),
                request.keyword(),
                request.keywordOffsetX(),
                request.keywordOffsetY(),
                request.keywordOccurrence()
        );
    }

    private static <E extends Enum<E>> E toEnum(Class<E> enumType, String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        try {
            return Enum.valueOf(enumType, value);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("invalid " + fieldName, ex);
        }
    }
}
