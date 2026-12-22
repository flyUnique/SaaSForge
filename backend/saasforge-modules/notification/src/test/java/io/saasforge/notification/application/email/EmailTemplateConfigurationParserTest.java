package io.saasforge.notification.application.email;

import io.saasforge.notification.application.NotificationException;
import io.saasforge.notification.application.SimpleMessageTemplateRenderer;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class EmailTemplateConfigurationParserTest {

    private final EmailTemplateConfigurationParser parser = new EmailTemplateConfigurationParser();

    @Test
    void rejectsUnknownAndInactiveEmailFieldsInsteadOfSilentlyDroppingThem() {
        var parser = new EmailTemplateConfigurationParser();
        for (var config : java.util.List.of(
                "{\"email\":{\"unknown\":true}}",
                "{\"email\":{\"signature\":{\"mode\":\"NONE\",\"contentTemplate\":\"ignored\"}}}",
                "{\"email\":{\"signature\":{\"mode\":\"ACCOUNT_DEFAULT\",\"inlineImages\":[{\"cid\":\"logo\",\"fileCode\":\"FILE\"}]}}}",
                "{\"email\":{\"inlineImages\":[{\"cid\":\"logo\",\"fileCode\":\"FILE\",\"unknown\":1}]}}",
                "{\"email\":{\"attachments\":[{\"source\":\"STATIC_FILE\",\"fileCode\":\"FILE\",\"variableName\":\"ignored\"}]}}",
                "{\"email\":{\"attachments\":[{\"source\":\"CONTEXT_FILE\",\"variableName\":\"file\",\"fileCode\":\"ignored\",\"binding\":{\"bizTypeField\":\"type\",\"bizIdField\":\"id\",\"bizRole\":\"attachment\"}}]}}")) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> parser.parse(config, "{\"file\":{\"type\":\"string\",\"required\":true}}"))
                    .isInstanceOf(NotificationException.class);
        }
    }

    @Test
    void parsesEmailTemplateConfiguration() {
        EmailTemplateConfiguration configuration = parser.parse(template("""
                {
                  "email": {
                    "inlineImages": [
                      {
                        "cid": "platform-logo",
                        "fileCode": "FILE_BODY_LOGO"
                      }
                    ],
                    "signature": {
                      "mode": "TEMPLATE_CUSTOM",
                      "contentTemplate": "Regards {{customerName}} <img src=\\"cid:signature-logo\\" alt=\\"Platform Console\\">",
                      "inlineImages": [
                        {
                          "cid": "signature-logo",
                          "fileCode": "FILE_TEMPLATE_LOGO"
                        }
                      ]
                    },
                    "attachments": [
                      {
                        "source": "STATIC_FILE",
                        "fileCode": "FILE_SERVICE_GUIDE",
                        "displayName": "服务说明.pdf",
                        "required": true
                      },
                      {
                        "source": "CONTEXT_FILE",
                        "variableName": "kycReportFileCode",
                        "displayName": "KYC审核报告.pdf",
                        "required": false,
                        "binding": {
                          "bizTypeField": "bizType",
                          "bizIdField": "bizId",
                          "bizRole": "document_report"
                        }
                      }
                    ]
                  }
                }
                """));

        assertThat(Arrays.stream(EmailTemplateConfiguration.class.getRecordComponents())
                .map(component -> component.getName()))
                .doesNotContain("contentType");
        assertThat(configuration.signature().mode()).isEqualTo(EmailSignatureMode.TEMPLATE_CUSTOM);
        assertThat(configuration.signature().contentTemplate())
                .isEqualTo("Regards {{customerName}} <img src=\"cid:signature-logo\" alt=\"Platform Console\">");
        assertThat(configuration.signature().inlineImages())
                .containsExactly(new EmailInlineImageRule("signature-logo", "FILE_TEMPLATE_LOGO"));
        assertThat(configuration.inlineImages())
                .containsExactly(new EmailInlineImageRule("platform-logo", "FILE_BODY_LOGO"));
        assertThat(configuration.attachments())
                .extracting(EmailAttachmentRule::source)
                .containsExactly(EmailAttachmentSource.STATIC_FILE, EmailAttachmentSource.CONTEXT_FILE);
        assertThat(configuration.attachments().get(0).fileCode()).isEqualTo("FILE_SERVICE_GUIDE");
        assertThat(configuration.attachments().get(1).variableName()).isEqualTo("kycReportFileCode");
        assertThat(configuration.attachments().get(1).binding().bizRole()).isEqualTo("document_report");
    }

    @Test
    void missingEmailConfigurationKeepsEmptyExtensions() {
        EmailTemplateConfiguration configuration = parser.parse(template("""
                {"signName":"利柏思商务"}
                """));

        assertThat(configuration.signature().mode()).isEqualTo(EmailSignatureMode.NONE);
        assertThat(configuration.attachments()).isEmpty();
    }

    @Test
    void rendersTemplateFragments() {
        SimpleMessageTemplateRenderer renderer = new SimpleMessageTemplateRenderer();

        assertThat(renderer.renderFragment("Regards {{customerName}}", Map.of("customerName", "Acme")))
                .isEqualTo("Regards Acme");
    }

    @Test
    void rejectsInvalidSignatureRules() {
        assertInvalid("""
                {"email":{"signature":{"mode":"TEMPLATE_CUSTOM","contentTemplate":"   "}}}
                """);
        assertInvalid("""
                {"email":{"signature":{"mode":"TEMPLATE_CUSTOM","contentTemplate":"Regards {{missingName}}"}}}
                """);
        assertInvalid("""
                {"email":{"signature":{"mode":"TEMPLATE_CUSTOM","contentTemplate":"Regards","inlineImages":[{"cid":"bad cid","fileCode":"FILE_LOGO"}]}}}
                """);
        assertInvalid("""
                {"email":{"signature":{"mode":"TEMPLATE_CUSTOM","contentTemplate":"Regards","inlineImages":[{"cid":"logo","fileCode":"FILE_1"},{"cid":"logo","fileCode":"FILE_2"}]}}}
                """);
        assertInvalid("""
                {"email":{"inlineImages":[{"cid":"bad cid","fileCode":"FILE_LOGO"}]}}
                """);
        assertInvalid("""
                {"email":{"inlineImages":[{"cid":"logo","fileCode":"FILE_1"},{"cid":"logo","fileCode":"FILE_2"}]}}
                """);
    }

    @Test
    void rejectsInvalidAttachmentRules() {
        assertInvalid("""
                {"email":{"attachments":[{"source":"STATIC_FILE","required":true}]}}
                """);
        assertInvalid("""
                {"email":{"attachments":[{"source":"CONTEXT_FILE","required":true}]}}
                """);
        assertInvalid("""
                {"email":{"attachments":[{"source":"CONTEXT_FILE","variableName":"kycReportFileCode","binding":{"bizTypeField":"bizType"}}]}}
                """);
        assertInvalid("""
                {"email":{"attachments":[{"source":"STATIC_FILE","fileCode":"FILE_SERVICE_GUIDE","displayName":"bad\\u0001name.pdf"}]}}
                """);
        assertInvalid("""
                {"email":{"attachments":[%s]}}
                """.formatted(elevenStaticAttachments()));
    }

    private void assertInvalid(String configPayload) {
        NotificationException exception = catchThrowableOfType(
                () -> parser.parse(template(configPayload)),
                NotificationException.class
        );

        assertThat(exception).isNotNull();
        assertThat(exception.errorCode()).isEqualTo("EMAIL_TEMPLATE_CONFIG_INVALID");
    }

    private static String elevenStaticAttachments() {
        return IntStream.rangeClosed(1, 11)
                .mapToObj(index -> """
                        {"source":"STATIC_FILE","fileCode":"FILE_%s"}
                        """.formatted(index))
                .collect(Collectors.joining(","));
    }

    private static MessageTemplate template(String configPayload) {
        Instant now = Instant.parse("2026-08-02T00:00:00Z");
        return MessageTemplate.draft(
                1001L,
                1L,
                1L,
                "kyc-approved-email",
                "KYC approved email",
                MessageChannel.EMAIL,
                MessageType.TRANSACTIONAL,
                "zh-HK",
                1,
                "KYC approved",
                "Hello {{customerName}}",
                null,
                """
                        {
                          "customerName":{"type":"string","required":true},
                          "kycReportFileCode":{"type":"string","required":false},
                          "bizType":{"type":"string","required":true},
                          "bizId":{"type":"string","required":true}
                        }
                        """,
                configPayload,
                1001L,
                now
        );
    }
}
