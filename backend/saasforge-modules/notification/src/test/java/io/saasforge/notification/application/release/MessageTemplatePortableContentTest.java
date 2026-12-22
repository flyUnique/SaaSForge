package io.saasforge.notification.application.release;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageTemplateDefinition;
import io.saasforge.notification.domain.MessageType;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MessageTemplatePortableContentTest {
    private final MessageTemplatePortableContent codec = new MessageTemplatePortableContent();
    @Test void navigationValuesAreDetachedWhileRuntimeContextFieldNamesRemainAuthoredContent() {
        var source = definition(List.of(MessageChannel.INBOX), null,
                "{\"actionPayload\":{\"target\":\"SOURCE_PAGE\",\"path\":\"/source/detail?tenant=source-tenant\",\"idField\":\"document\",\"idParam\":\"id\"}}");
        var exported = codec.export(source);
        assertThat(exported.content().content().contentJson()).doesNotContain("SOURCE_PAGE", "/source/detail", "source-tenant").contains("document", "idParam");
        assertThat(exported.sourceValues()).hasSize(2);
        Map<String, String> target = new LinkedHashMap<>();
        exported.sourceValues().forEach((key, value) -> target.put(key, value.equals("SOURCE_PAGE") ? "TARGET_PAGE" : "/target/detail"));
        assertThat(codec.attach(exported.content(), target).configPayload()).contains("TARGET_PAGE", "/target/detail", "document");
    }

    @Test void extractsEveryNativeStaticRoleAndProviderReferenceWhilePreservingAuthoredAndDynamicContent() {
        String config = """
                {"providerRoute":"SOURCE_ROUTE","signName":"SOURCE_SIGN","globalFrom":"SOURCE_FROM",
                 "providerSendMode":"DIRECT_CONTENT","globalRegion":"SOURCE_REGION","globalEndpointOverride":"SOURCE_ENDPOINT",
                 "globalChannelId":"SOURCE_CHANNEL","globalTaskId":"SOURCE_TASK","providerSmsType":"OTP","globalValidityPeriod":120,
                 "email":{"signature":{"mode":"TEMPLATE_CUSTOM","contentTemplate":"Signed {{document}}",
                    "inlineImages":[{"cid":"signature","fileCode":"SOURCE_SIGNATURE"}]},
                   "inlineImages":[{"cid":"logo1","fileCode":"SOURCE_LOGO"},{"cid":"logo2","fileCode":"SOURCE_LOGO"}],
                   "attachments":[{"source":"STATIC_FILE","fileCode":"SOURCE_GUIDE","required":false},
                     {"source":"CONTEXT_FILE","variableName":"document","binding":{"bizTypeField":"bizType","bizIdField":"bizId","bizRole":"DOCUMENT"}}]}}
                """;
        var source = definition(List.of(MessageChannel.EMAIL, MessageChannel.SMS), "SOURCE_PROVIDER_TEMPLATE", config);
        var exported = codec.export(source);
        assertThat(exported.content().content().contentJson()).doesNotContain("SOURCE_")
                .contains("Signed", "document", "bizType", "DOCUMENT", "OTP", "120", "logo1", "logo2");
        assertThat(exported.sourceValues()).hasSize(11).containsValue("SOURCE_LOGO");
        Map<String, String> target = new LinkedHashMap<>();
        exported.sourceValues().forEach((key, value) -> target.put(key, value.replace("SOURCE_", "TARGET_")));
        var restored = codec.attach(exported.content(), target);
        assertThat(restored.bodyTemplate()).isEqualTo(source.bodyTemplate());
        assertThat(restored.subjectTemplate()).isEqualTo(source.subjectTemplate());
        assertThat(restored.variablesSchema()).isEqualTo(new io.saasforge.notification.application.MessageTemplateDefinitionCodec().normalize(source).variablesSchema());
        assertThat(restored.providerTemplateId()).isEqualTo("TARGET_PROVIDER_TEMPLATE");
        assertThat(restored.configPayload()).doesNotContain("SOURCE_").contains("TARGET_LOGO", "logo1", "logo2", "CONTEXT_FILE", "required");
        assertThat(codec.export(restored).content()).isEqualTo(exported.content());
    }

    @Test void tamperingWithDeclaredReferenceSlotsCannotSmuggleSourceFileOrProviderIdentities() {
        var portable = codec.export(definition(List.of(MessageChannel.EMAIL), null,
                "{\"email\":{\"inlineImages\":[{\"cid\":\"logo\",\"fileCode\":\"source\"}]}}")).content();
        var key = portable.references().getFirst().logicalKey();
        assertThatThrownBy(() -> codec.attach(portable, Map.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> codec.attach(new MessageTemplatePortableContent.Portable(portable.content(), List.of()), Map.of(key, "target")))
                .isInstanceOf(IllegalArgumentException.class);
        var partial = new io.saasforge.metadatarelease.core.PortableContentReferences.Detached(1,
                new io.saasforge.notification.application.MessageTemplateDefinitionCodec().snapshot(definition(List.of(MessageChannel.EMAIL), null,
                        "{\"email\":{\"inlineImages\":[{\"cid\":\"logo\",\"fileCode\":\"source\"}]}}")).canonicalJson(),
                portable.content().jsonFields(), List.of());
        assertThatThrownBy(() -> codec.attach(new MessageTemplatePortableContent.Portable(partial, List.of()), Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static MessageTemplateDefinition definition(List<MessageChannel> channels, String providerId, String config) {
        return new MessageTemplateDefinition("notice", "完整模板", channels, MessageType.OPERATIONS, MessageContentFormat.PLAIN_TEXT,
                "zh-CN", "Notice {{document}}", "Full body {{document}}", providerId,
                "{\"document\":{\"type\":\"STRING\",\"required\":false}}", config);
    }
}
