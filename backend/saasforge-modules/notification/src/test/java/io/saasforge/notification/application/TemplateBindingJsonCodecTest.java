package io.saasforge.notification.application;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.notification.domain.MessageChannel;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TemplateBindingJsonCodecTest {

    private final TemplateBindingJsonCodec codec = new TemplateBindingJsonCodec();
    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper();
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
            "[{\"channel\":\"SMS\",\"templateCode\":\"a\",\"unknown\":true}]",
            "[{\"channel\":\"SMS\",\"templateCode\":\"a\",\"required\":\"false\"}]",
            "[{\"channel\":\"SMS\",\"templateCode\":\"a\",\"routeStrategy\":\"ignored\"}]",
            "[{\"channel\":\"SMS\",\"templateCode\":\"a\",\"templateRoutes\":[\"ignored\"]}]",
            "[{\"channel\":\"SMS\",\"templateCode\":\"a\",\"routeStrategy\":{\"strategyType\":\"SMS_REGION\",\"configPayload\":\"{}\"}}]",
            "[{\"channel\":\"SMS\",\"templateCode\":\"a\",\"templateCode\":\"b\"}]"
    })
    void rejectsIgnoredOrCoercedRouteContent(String input) {
        assertThatThrownBy(() -> codec.parse(input)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void parsesCurrentBindingWithDeclaredRouteDefaults() {
        List<TemplateBinding> bindings = codec.parse(
                "[{\"channel\":\"SMS\",\"templateCode\":\"verification_sms_code\",\"required\":true}]"
        );

        assertThat(bindings).singleElement().satisfies(binding -> {
            assertThat(binding.channel()).isEqualTo(MessageChannel.SMS);
            assertThat(binding.templateCode()).isEqualTo("verification_sms_code");
            assertThat(binding.required()).isTrue();
            assertThat(binding.routeStrategy()).isNull();
            assertThat(binding.templateRoutes()).isEmpty();
            assertThat(binding.fallbackPolicy()).isEqualTo(TemplateRouteFallbackPolicy.DEFAULT_TEMPLATE);
            assertThat(binding.candidateTemplateCodes()).containsExactly("verification_sms_code");
        });
    }

    @Test
    void parsesAndSerializesRoutedBinding() {
        String json = """
                [{
                  "channel":"SMS",
                  "templateCode":"verification_sms_code",
                  "required":true,
                  "routeStrategy":{"strategyType":"SMS_REGION","required":true,"configPayload":{}},
                  "templateRoutes":[
                    {"routeKey":"MAINLAND_CN","templateCode":"verification_sms_code"},
                    {"routeKey":"HONG_KONG","templateCode":"verification_sms_code_hk"}
                  ],
                  "fallbackPolicy":"FAIL"
                }]
                """;

        List<TemplateBinding> bindings = codec.parse(json);
        String serialized = codec.serialize(bindings);

        assertThat(codec.parse(serialized)).isEqualTo(bindings);
        assertThat(bindings).singleElement().satisfies(binding -> {
            assertThat(binding.routeStrategy()).isEqualTo(new TemplateRouteStrategyBinding(
                    "SMS_REGION",
                    true,
                    Map.of()
            ));
            assertThat(binding.templateRoutes()).containsExactly(
                    new TemplateRouteBinding("MAINLAND_CN", "verification_sms_code"),
                    new TemplateRouteBinding("HONG_KONG", "verification_sms_code_hk")
            );
            assertThat(binding.fallbackPolicy()).isEqualTo(TemplateRouteFallbackPolicy.FAIL);
            assertThat(binding.candidateTemplateCodes())
                    .containsExactly("verification_sms_code", "verification_sms_code_hk");
        });
    }

    @Test
    void routedBindingDefaultsFallbackToFail() {
        String json = """
                [{
                  "channel":"SMS",
                  "templateCode":"verification_sms_code",
                  "required":true,
                  "routeStrategy":{"strategyType":"SMS_REGION","configPayload":{}},
                  "templateRoutes":[{"routeKey":"HONG_KONG","templateCode":"verification_sms_code_hk"}]
                }]
                """;

        List<TemplateBinding> bindings = codec.parse(json);

        assertThat(bindings).singleElement().satisfies(binding -> {
            assertThat(binding.routeStrategy()).isEqualTo(new TemplateRouteStrategyBinding(
                    "SMS_REGION",
                    true,
                    Map.of()
            ));
            assertThat(binding.fallbackPolicy()).isEqualTo(TemplateRouteFallbackPolicy.FAIL);
            assertThat(binding.candidateTemplateCodes())
                    .containsExactly("verification_sms_code", "verification_sms_code_hk");
        });
    }

    @Test
    void deserializesRoutedBindingFromApiJsonObjectPayload() throws Exception {
        String value = """
                {
                  "channel":"SMS",
                  "templateCode":"verification_sms_code",
                  "required":true,
                  "routeStrategy":{"strategyType":"SMS_REGION","required":true,"configPayload":{}},
                  "templateRoutes":[
                    {"routeKey":"MAINLAND_CN","templateCode":"verification_sms_code"},
                    {"routeKey":"HONG_KONG","templateCode":"verification_sms_code_hk"}
                  ],
                  "fallbackPolicy":"FAIL"
                }
                """;

        TemplateBinding binding = json.readValue(value, TemplateBinding.class);

        assertThat(binding.routeStrategy()).isEqualTo(new TemplateRouteStrategyBinding(
                "SMS_REGION",
                true,
                Map.of()
        ));
        assertThat(binding.templateRoutes()).containsExactly(
                new TemplateRouteBinding("MAINLAND_CN", "verification_sms_code"),
                new TemplateRouteBinding("HONG_KONG", "verification_sms_code_hk")
        );
        assertThat(binding.fallbackPolicy()).isEqualTo(TemplateRouteFallbackPolicy.FAIL);
    }

    @Test
    void rejectsBlankMainTemplateCodeFromApiJson() {
        String value = """
                {
                  "channel":"SMS",
                  "templateCode":"   ",
                  "required":true
                }
                """;

        assertThatThrownBy(() -> json.readValue(value, TemplateBinding.class))
                .hasRootCauseInstanceOf(IllegalArgumentException.class)
                .hasRootCauseMessage("templateCode must not be blank");
    }
}
