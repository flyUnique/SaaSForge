package io.saasforge.notification.application.email;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class EmailTemplateStaticResourcesTest {
    @Test
    void includesOnlyDeclaredStaticRolesAndDeduplicatesWithinEachRole() {
        var image = new EmailInlineImageRule("logo", "same-file");
        var configuration = new EmailTemplateConfiguration(new EmailSignatureConfiguration(EmailSignatureMode.TEMPLATE_CUSTOM,
                "Signature", List.of(image)), List.of(image, image),
                List.of(new EmailAttachmentRule(EmailAttachmentSource.STATIC_FILE, "same-file", null, null, true, null),
                        new EmailAttachmentRule(EmailAttachmentSource.CONTEXT_FILE, "must-not-migrate", "runtime", null, true, null)));
        assertThat(EmailTemplateStaticResources.collect(configuration)).containsExactly(
                new EmailTemplateStaticResources.Resource(EmailTemplateStaticResources.SIGNATURE_ROLE, "same-file"),
                new EmailTemplateStaticResources.Resource(EmailTemplateStaticResources.INLINE_IMAGE_ROLE, "same-file"),
                new EmailTemplateStaticResources.Resource(EmailTemplateStaticResources.ATTACHMENT_ROLE, "same-file"));
    }
}
