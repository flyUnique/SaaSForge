package io.saasforge.notification.application;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageTemplateStatus;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.port.SmsProviderSendMode;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SmsTemplateInputResolverTest {
    @Test
    void rejectsHistoricalSignatureAliasesAndMalformedProviderValues() {
        for (String config : List.of(
                "{\"providerSendMode\":\"DIRECT_CONTENT\",\"providerSignName\":\"old\"}",
                "{\"providerSendMode\":\"DIRECT_CONTENT\",\"signName\":12}",
                "{\"providerSendMode\":\"DIRECT_CONTENT\",\"providerRoute\":false}",
                "{\"providerSendMode\":\"DIRECT_CONTENT\",\"globalRegion\":[]}",
                "{\"providerSendMode\":\"DIRECT_CONTENT\",\"providerSendMode\":\"TEMPLATE_CODE\"}"
        )) assertThat(SmsTemplateInputResolver.resolve(template(null, config), Map.of())).isEmpty();
    }

    @Test
    void resolvesOptionalSignNameFromTemplateConfig() {
        MessageTemplate template = template(
                "SMS_1",
                "{\"providerSendMode\":\"TEMPLATE_CODE\",\"providerParameterKeys\":[\"code\"],\"signName\":\"模板签名\"}"
        );

        assertThat(SmsTemplateInputResolver.resolve(template, Map.of("code", "123456")))
                .hasValueSatisfying(inputs -> {
                    assertThat(inputs.providerTemplateId()).isEqualTo("SMS_1");
                    assertThat(inputs.signName()).isEqualTo("模板签名");
                    assertThat(inputs.variables()).containsExactly(Map.entry("code", "123456"));
                });
    }

    @Test
    void allowsTemplateWithoutSignName() {
        MessageTemplate template = template(
                "SMS_1",
                "{\"providerSendMode\":\"TEMPLATE_CODE\",\"providerParameterKeys\":[\"code\"]}"
        );

        assertThat(SmsTemplateInputResolver.resolve(template, Map.of("code", "123456")))
                .hasValueSatisfying(inputs -> assertThat(inputs.signName()).isNull());
    }

    @Test
    void resolvesProviderRouteAndOptionsFromTemplateConfig() {
        MessageTemplate template = template(
                null,
                """
                        {
                          "providerSendMode":"DIRECT_CONTENT",
                          "providerRoute":"ALIYUN_GLOBAL",
                          "providerSmsType":"OTP",
                          "globalRegion":"ap-southeast-5"
                        }
                        """
        );

        assertThat(SmsTemplateInputResolver.resolve(template, Map.of("code", "123456")))
                .hasValueSatisfying(inputs -> {
                    assertThat(inputs.sendMode()).isEqualTo(SmsProviderSendMode.DIRECT_CONTENT);
                    assertThat(inputs.providerRoute()).isEqualTo("ALIYUN_GLOBAL");
                    assertThat(inputs.providerOptions()).containsExactly(
                            Map.entry("providerSmsType", "OTP"),
                            Map.entry("globalRegion", "ap-southeast-5")
                    );
                });
    }

    private static MessageTemplate template(String providerTemplateId, String configPayload) {
        Instant now = Instant.parse("2026-07-30T00:00:00Z");
        return new MessageTemplate(
                1L,
                1L,
                1L,
                "verification_sms",
                "验证码短信",
                List.of(MessageChannel.SMS),
                MessageType.VERIFICATION,
                MessageContentFormat.PLAIN_TEXT,
                "zh-HK",
                1,
                MessageTemplateStatus.PUBLISHED,
                null,
                "您的验证码是 {{code}}",
                providerTemplateId,
                "{\"code\":{\"type\":\"string\",\"required\":true}}",
                configPayload,
                now,
                1001L,
                1001L,
                1001L,
                now,
                now,
                1L
        );
    }
}
