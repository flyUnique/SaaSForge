package io.saasforge.verification.domain;

import io.saasforge.event.catalog.EventDefinition;
import io.saasforge.event.catalog.EventDefinitionProvider;
import io.saasforge.event.catalog.EventFieldDefinition;
import io.saasforge.event.catalog.EventFieldType;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Registers verification notification triggers into the event catalog so admin
 * message rules can select them without free-text bypass.
 */
public final class VerificationEventDefinitionProvider implements EventDefinitionProvider {

    public static final String SMS_CODE_REQUESTED_EVENT_TYPE = "verification.sms-code-requested";
    public static final int SMS_CODE_REQUESTED_SCHEMA_VERSION = 1;
    public static final String EMAIL_CODE_REQUESTED_EVENT_TYPE = "verification.email-code-requested";
    public static final int EMAIL_CODE_REQUESTED_SCHEMA_VERSION = 1;

    private static final String SOURCE_MODULE = "verification";
    private static final String PROVIDER_ID = "verification-events";
    private static final String AGGREGATE_TYPE = "verification_challenge";
    private static final List<String> RECOMMENDED_STRATEGY_TYPES = List.of(
            "VERIFICATION_CHALLENGE_RECIPIENT"
    );

    private static final EventDefinition SMS_CODE_REQUESTED = new EventDefinition(
            SMS_CODE_REQUESTED_EVENT_TYPE,
            "验证码短信请求",
            "verification 模块请求发送短信验证码；OTP 明文仅作为模板变量传入 notification",
            SOURCE_MODULE,
            AGGREGATE_TYPE,
            SMS_CODE_REQUESTED_SCHEMA_VERSION,
            true,
            Map.of(
                    "challengeId", field("challengeId", EventFieldType.LONG_ID, false, false, "验证码挑战 ID"),
                    "code", field("code", EventFieldType.STRING, false, true, "一次性验证码"),
                    "bizType", field("bizType", EventFieldType.STRING, true, false, "可选业务类型过滤"),
                    "bizId", field("bizId", EventFieldType.STRING, true, false, "可选业务标识过滤")
            ),
            RECOMMENDED_STRATEGY_TYPES,
            Map.of("challengeId", "3001", "code", "123456", "bizType", "verification", "bizId", "1001")
    );

    private static final EventDefinition EMAIL_CODE_REQUESTED = new EventDefinition(
            EMAIL_CODE_REQUESTED_EVENT_TYPE,
            "验证码邮件请求",
            "verification 模块请求发送邮箱验证码；OTP 明文仅作为模板变量传入 notification",
            SOURCE_MODULE,
            AGGREGATE_TYPE,
            EMAIL_CODE_REQUESTED_SCHEMA_VERSION,
            true,
            Map.of(
                    "challengeId", field("challengeId", EventFieldType.LONG_ID, false, false, "验证码挑战 ID"),
                    "code", field("code", EventFieldType.STRING, false, true, "一次性验证码"),
                    "bizType", field("bizType", EventFieldType.STRING, true, false, "可选业务类型过滤"),
                    "bizId", field("bizId", EventFieldType.STRING, true, false, "可选业务标识过滤")
            ),
            RECOMMENDED_STRATEGY_TYPES,
            Map.of("challengeId", "3001", "code", "123456", "bizType", "verification", "bizId", "1001")
    );

    @Override
    public String sourceModule() {
        return SOURCE_MODULE;
    }

    @Override
    public String providerId() {
        return PROVIDER_ID;
    }

    @Override
    public Collection<EventDefinition> definitions() {
        return List.of(SMS_CODE_REQUESTED, EMAIL_CODE_REQUESTED);
    }

    private static EventFieldDefinition field(
            String fieldName,
            EventFieldType fieldType,
            boolean conditionAllowed,
            boolean templateAllowed,
            String description
    ) {
        return new EventFieldDefinition(
                fieldName,
                fieldType,
                true,
                conditionAllowed,
                templateAllowed,
                false,
                description
        );
    }
}
