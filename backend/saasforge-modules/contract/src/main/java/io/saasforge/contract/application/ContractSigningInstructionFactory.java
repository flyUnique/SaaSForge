package io.saasforge.contract.application;

import io.saasforge.contract.domain.ContractSignFieldDefinition.CoordinateOrigin;
import io.saasforge.esign.application.command.CreateEsignFlowCommand;
import io.saasforge.esign.application.command.EsignSignFieldCommand;
import io.saasforge.esign.application.command.EsignSignerCommand;
import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSignerType;
import io.saasforge.esign.domain.EsignSubjectRef;
import io.saasforge.esign.domain.EsignSubjectRefType;
import io.saasforge.security.SecurityContext;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class ContractSigningInstructionFactory {

    private static final int MAX_DECIMAL_INPUT_LENGTH = 256;
    private static final int MAX_DECIMAL_PRECISION = 128;
    private static final int MAX_DECIMAL_ABSOLUTE_SCALE = 128;

    private final Clock clock;

    public ContractSigningInstructionFactory(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public CreateEsignFlowCommand create(SecurityContext context, ContractInstanceView instance, int attemptNo) {
        Objects.requireNonNull(context, "context must not be null");
        ContractInstanceView required = Objects.requireNonNull(instance, "instance must not be null");
        if (attemptNo <= 0) {
            throw new IllegalArgumentException("attemptNo must be positive");
        }
        if (required.generatedFileCode() == null || required.generatedFileCode().isBlank()) {
            throw ContractException.instanceInvalid("generated file is required before signing");
        }
        try {
            EsignSignMode signMode = EsignSignMode.valueOf(text(
                    required.signingPolicySnapshot(), "signMode"));
            int deadlineDays = integer(required.signingPolicySnapshot(), "signDeadlineDays");
            List<EsignSignerCommand> signers = required.signerSnapshot().stream()
                    .map(this::signer)
                    .toList();
            List<EsignSignFieldCommand> fields = required.signFieldSnapshot().stream()
                    .map(this::field)
                    .toList();
            return new CreateEsignFlowCommand(
                    context,
                    ContractApplicationService.INSTANCE_BIZ_TYPE,
                    required.id().toString(),
                    required.generatedFileCode(),
                    signMode,
                    signers,
                    fields,
                    clock.instant().plus(deadlineDays, ChronoUnit.DAYS),
                    "contract-esign:" + required.id() + ":" + attemptNo
            );
        } catch (ContractException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw ContractException.instanceInvalid("contract signing snapshot is invalid");
        }
    }

    private EsignSignerCommand signer(Map<String, Object> snapshot) {
        EsignSignerType signerType = EsignSignerType.valueOf(text(snapshot, "signerType"));
        String source = text(snapshot, "source");
        Long signingEntityId = longValue(snapshot, "signingEntityId");
        Long signerProfileId = longValue(snapshot, "signerProfileId");
        Long sealProfileId = longValue(snapshot, "sealProfileId");
        String refType = optionalText(snapshot, "refType");
        String refId = optionalText(snapshot, "refId");
        if (refType == null) {
            refType = source;
        }
        if (refId == null) {
            Long logicalId = signingEntityId != null ? signingEntityId : signerProfileId;
            refId = logicalId == null ? text(snapshot, "signerKey") : logicalId.toString();
        }
        return new EsignSignerCommand(
                text(snapshot, "signerKey"),
                signerType,
                text(snapshot, "signerRole"),
                firstText(snapshot, "name", "signerName"),
                optionalText(snapshot, "mobile"),
                optionalText(snapshot, "email"),
                firstText(snapshot, "organizationName", "entityName"),
                firstText(snapshot, "organizationRegistrationNo", "registrationNo"),
                optionalText(snapshot, "legalRepresentativeName"),
                firstText(snapshot, "operatorName", "signerName"),
                optionalText(snapshot, "mobile"),
                refType,
                refId,
                integer(snapshot, "signOrder"),
                bool(snapshot, "required"),
                ref(EsignSubjectRefType.CONTRACT_SIGNER_PROFILE, signerProfileId),
                ref(EsignSubjectRefType.CONTRACT_SIGNING_ENTITY, signingEntityId),
                ref(EsignSubjectRefType.CONTRACT_SEAL_PROFILE, sealProfileId)
        );
    }

    private EsignSignFieldCommand field(Map<String, Object> snapshot) {
        EsignSignFieldPositionType positionType =
                EsignSignFieldPositionType.valueOf(text(snapshot, "positionType"));
        String width = text(snapshot, "width");
        String height = text(snapshot, "height");
        return new EsignSignFieldCommand(
                text(snapshot, "fieldKey"),
                text(snapshot, "signerKey"),
                EsignSignAction.valueOf(text(snapshot, "action")),
                positionType,
                nullableInteger(snapshot, "pageNo"),
                coordinateX(snapshot, positionType, width),
                coordinateY(snapshot, positionType, height),
                width,
                height,
                optionalText(snapshot, "keyword"),
                keywordOffset(snapshot, positionType, "keywordOffsetX", width),
                keywordOffset(snapshot, positionType, "keywordOffsetY", height),
                keywordOccurrence(snapshot, positionType)
        );
    }

    private static String coordinateX(
            Map<String, Object> snapshot,
            EsignSignFieldPositionType positionType,
            String width
    ) {
        String x = optionalText(snapshot, "x");
        if (positionType != EsignSignFieldPositionType.COORDINATE) {
            return x;
        }
        return providerAnchor(text(snapshot, "x"), width);
    }

    private static Integer keywordOccurrence(
            Map<String, Object> snapshot,
            EsignSignFieldPositionType positionType
    ) {
        if (positionType == EsignSignFieldPositionType.COORDINATE) {
            return null;
        }
        Integer occurrence = nullableInteger(snapshot, "keywordOccurrence");
        if (occurrence == null || occurrence < 1) {
            throw ContractException.instanceInvalid("keywordOccurrence must be positive");
        }
        return occurrence;
    }

    private static String coordinateY(
            Map<String, Object> snapshot,
            EsignSignFieldPositionType positionType,
            String height
    ) {
        String y = optionalText(snapshot, "y");
        if (positionType != EsignSignFieldPositionType.COORDINATE) {
            return y;
        }
        CoordinateOrigin origin = CoordinateOrigin.valueOf(text(snapshot, "coordinateOrigin"));
        if (origin != CoordinateOrigin.PDF_BOTTOM_LEFT) {
            throw ContractException.instanceInvalid("coordinateOrigin must be PDF_BOTTOM_LEFT");
        }
        return providerAnchor(text(snapshot, "y"), height);
    }

    private static String keywordOffset(
            Map<String, Object> snapshot,
            EsignSignFieldPositionType positionType,
            String offsetKey,
            String size
    ) {
        String offset = optionalText(snapshot, offsetKey);
        if (positionType != EsignSignFieldPositionType.KEYWORD) {
            return offset;
        }
        BigDecimal base = offset == null ? BigDecimal.ZERO : decimal(offset);
        return providerAnchor(base, decimal(size));
    }

    private static BigDecimal decimal(String value) {
        if (value.length() > MAX_DECIMAL_INPUT_LENGTH) {
            throw ContractException.instanceInvalid("contract snapshot coordinate is invalid");
        }
        try {
            return bounded(new BigDecimal(value));
        } catch (NumberFormatException exception) {
            throw ContractException.instanceInvalid("contract snapshot coordinate is invalid");
        }
    }

    private static BigDecimal add(BigDecimal left, BigDecimal right) {
        return bounded(bounded(left).add(bounded(right)));
    }

    private static String canonical(BigDecimal value) {
        BigDecimal stripped = bounded(bounded(value).stripTrailingZeros());
        String plain = stripped.signum() == 0 ? "0" : stripped.toPlainString();
        if (plain.length() > MAX_DECIMAL_INPUT_LENGTH) {
            throw ContractException.instanceInvalid("contract snapshot coordinate is invalid");
        }
        return plain;
    }

    private static BigDecimal bounded(BigDecimal value) {
        int scale = value.scale();
        int precision = value.precision();
        long exponent = (long) precision - scale - 1L;
        if (scale < -MAX_DECIMAL_ABSOLUTE_SCALE
                || scale > MAX_DECIMAL_ABSOLUTE_SCALE
                || precision > MAX_DECIMAL_PRECISION
                || exponent < -MAX_DECIMAL_ABSOLUTE_SCALE
                || exponent > MAX_DECIMAL_ABSOLUTE_SCALE) {
            throw ContractException.instanceInvalid("contract snapshot coordinate is invalid");
        }
        return value;
    }

    private static String providerAnchor(String lowerLeft, String size) {
        return providerAnchor(decimal(lowerLeft), decimal(size));
    }

    private static String providerAnchor(BigDecimal lowerLeft, BigDecimal size) {
        return canonical(add(lowerLeft, half(size)));
    }

    private static BigDecimal half(BigDecimal value) {
        return bounded(bounded(value).divide(BigDecimal.valueOf(2)));
    }

    private static EsignSubjectRef ref(EsignSubjectRefType type, Long id) {
        return id == null ? null : new EsignSubjectRef(type, id.toString());
    }

    private static String text(Map<String, Object> values, String key) {
        String value = optionalText(values, key);
        if (value == null) {
            throw ContractException.instanceInvalid("contract snapshot field is required: " + key);
        }
        return value;
    }

    private static String firstText(Map<String, Object> values, String... keys) {
        for (String key : keys) {
            String value = optionalText(values, key);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private static String optionalText(Map<String, Object> values, String key) {
        Object value = values.get(key);
        if (value instanceof String text && !text.isBlank()) {
            return text;
        }
        return null;
    }

    private static Long longValue(Map<String, Object> values, String key) {
        Object value = values.get(key);
        String raw = integerText(value);
        if (raw == null) {
            return null;
        }
        try {
            long parsed = new BigDecimal(raw).longValueExact();
            if (parsed <= 0) {
                throw ContractException.instanceInvalid("contract snapshot integer is invalid");
            }
            return parsed;
        } catch (NumberFormatException | ArithmeticException exception) {
            throw ContractException.instanceInvalid("contract snapshot integer is invalid");
        }
    }

    private static int integer(Map<String, Object> values, String key) {
        Integer value = nullableInteger(values, key);
        if (value == null) {
            throw ContractException.instanceInvalid("contract snapshot integer is required: " + key);
        }
        return value;
    }

    private static Integer nullableInteger(Map<String, Object> values, String key) {
        Object value = values.get(key);
        String raw = integerText(value);
        if (raw == null) {
            return null;
        }
        try {
            return new BigDecimal(raw).intValueExact();
        } catch (NumberFormatException | ArithmeticException exception) {
            throw ContractException.instanceInvalid("contract snapshot integer is invalid");
        }
    }

    private static String integerText(Object value) {
        String raw;
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            raw = number.toString();
        } else if (value instanceof String text && !text.isBlank()) {
            raw = text;
        } else {
            throw ContractException.instanceInvalid("contract snapshot integer is invalid");
        }
        if (raw == null || raw.length() > MAX_DECIMAL_INPUT_LENGTH) {
            throw ContractException.instanceInvalid("contract snapshot integer is invalid");
        }
        return raw;
    }

    private static boolean bool(Map<String, Object> values, String key) {
        Object value = values.get(key);
        if (value instanceof Boolean flag) {
            return flag;
        }
        if (value instanceof String text) {
            return switch (text) {
                case "true" -> true;
                case "false" -> false;
                default -> throw ContractException.instanceInvalid("contract snapshot boolean is invalid");
            };
        }
        throw ContractException.instanceInvalid("contract snapshot boolean is required: " + key);
    }
}
