package io.saasforge.notification.application;

import io.saasforge.notification.application.email.EmailAttachmentSource;
import io.saasforge.notification.application.email.EmailTemplateConfigurationParser;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageTemplateDefinition;
import io.saasforge.notification.domain.MessageType;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MessageTemplateInstallationContentTest {
    @Test void nestedActionConfigurationCannotContainStaticOrUndeclaredIdentities() {
        var source = new MessageTemplateDefinition("inbox", "Valid", List.of(MessageChannel.INBOX), MessageType.OPERATIONS,
                MessageContentFormat.PLAIN_TEXT, "zh-CN", null, "Body", null, "{}",
                "{\"actionPayload\":{\"target\":\"DETAIL\",\"path\":\"/detail\",\"id\":\"source-id\"}}");
        assertThatThrownBy(() -> validate(source)).isInstanceOf(RuntimeException.class);
    }
    @Test void unknownConfigurationCannotHideEnvironmentIdentitiesInUninterpretedPayload() {
        assertThatThrownBy(() -> validate(definition("Valid", "{\"sourceTenantId\":\"970753\"}"))).isInstanceOf(RuntimeException.class);
    }
    @Test void providerConfigurationCannotBeSilentlyInactiveForAnotherChannel() {
        assertThatThrownBy(() -> validate(definition("Valid", "{\"providerRoute\":\"unused-sms-route\"}"))).isInstanceOf(RuntimeException.class);
    }
    @Test void completeContentValidatesWithoutInventingANativeVersionIdentity() {
        String config = "{\"email\":{\"signature\":{\"mode\":\"NONE\"},\"inlineImages\":[{\"cid\":\"logo\",\"fileCode\":\"logo-file\"}],"
                + "\"attachments\":[{\"source\":\"STATIC_FILE\",\"fileCode\":\"static-file\",\"required\":true},"
                + "{\"source\":\"CONTEXT_FILE\",\"variableName\":\"document\",\"binding\":{\"bizTypeField\":\"bizType\",\"bizIdField\":\"bizId\",\"bizRole\":\"DOCUMENT\"}}]}}";
        var content = definition("Valid", config);
        validate(content);
        assertThat(content.configPayload()).isEqualTo(config);
        var email = new EmailTemplateConfigurationParser().parse(content.configPayload(), content.variablesSchema());
        assertThat(email.attachments()).extracting(value -> value.source()).containsExactly(EmailAttachmentSource.STATIC_FILE, EmailAttachmentSource.CONTEXT_FILE);
        assertThat(email.inlineImages().getFirst().fileCode()).isEqualTo("logo-file");
    }
    @Test void malformedDefinitionAndAmbiguousConfigurationBlockBeforePublication() {
        assertThatThrownBy(() -> validate(definition("", "{}"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> validate(definition("Valid", "{\"a\":1,\"a\":2}"))).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> validate(definition("Valid", "{} {}"))).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> validate(definition("Valid", "{\"email\":{\"contentType\":\"HTML\"}}"))).isInstanceOf(RuntimeException.class);
    }
    private static void validate(MessageTemplateDefinition value) {
        new MessageTemplateDefinitionValidator(new TemplateVariableSchemaParser(), new EmailTemplateConfigurationParser()).validate(value);
    }
    private static MessageTemplateDefinition definition(String name, String config) {
        return new MessageTemplateDefinition("mail", name, List.of(MessageChannel.EMAIL), MessageType.OPERATIONS,
                MessageContentFormat.HTML, "zh-CN", null, "Hello {{document}}", null,
                "{\"document\":{\"type\":\"STRING\",\"required\":false}}", config);
    }
}
