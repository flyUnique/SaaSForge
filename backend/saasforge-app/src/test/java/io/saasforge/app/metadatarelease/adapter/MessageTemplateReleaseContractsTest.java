package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.notification.application.release.MessageTemplatePortableContent;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageTemplateDefinition;
import io.saasforge.notification.domain.MessageType;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MessageTemplateReleaseContractsTest {
    @Test void distinctTemplateArtifactsCannotAccidentallyShareEnvironmentBindingChoices() {
        var a = definition("notice-a"); var b = definition("notice-b"); var codec = new MessageTemplatePortableContent();
        var left = MessageTemplateReleaseContracts.requirements(key(a.templateCode()), "source", "1", a, codec.export(a).content());
        var right = MessageTemplateReleaseContracts.requirements(key(b.templateCode()), "source", "1", b, codec.export(b).content());
        assertThat(left).noneMatch(requirement -> right.stream().anyMatch(other -> requirement.logicalKey().equals(other.logicalKey())));
    }
    @Test void theSameCodeFromAnotherSourceVersionOrOriginHasIndependentChoices() {
        var definition = definition("notice"); var portable = new MessageTemplatePortableContent().export(definition).content();
        var original = MessageTemplateReleaseContracts.requirements(key("notice"), "source-a", "1", definition, portable);
        for (var other : List.of(MessageTemplateReleaseContracts.requirements(key("notice"), "source-a", "2", definition, portable),
                MessageTemplateReleaseContracts.requirements(key("notice"), "source-b", "1", definition, portable)))
            assertThat(original).noneMatch(requirement -> other.stream().anyMatch(value -> value.logicalKey().equals(requirement.logicalKey())));
    }
    private static io.saasforge.metadatarelease.core.model.ArtifactKey key(String code) {
        return new io.saasforge.metadatarelease.core.model.ArtifactKey("MESSAGE_TEMPLATE", "APP", "app-a", null, code);
    }
    private static MessageTemplateDefinition definition(String code) {
        return new MessageTemplateDefinition(code, "Notice", List.of(MessageChannel.INBOX), MessageType.OPERATIONS,
                MessageContentFormat.PLAIN_TEXT, "zh-CN", "Subject", "Full body", null, "{}", "{}");
    }
}
