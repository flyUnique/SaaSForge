package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.notification.application.release.MessageRulePortableContent;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

public record MessageRuleReleaseContent(MessageRulePortableContent.Portable rule, boolean enabled, Map<String, ArtifactRef> templates) {
    public MessageRuleReleaseContent {
        Objects.requireNonNull(rule); templates = Map.copyOf(templates);
        if (!templates.keySet().equals(rule.templates().stream().map(MessageRulePortableContent.TemplateReference::logicalKey).collect(Collectors.toSet()))) throw invalid();
        for (var template : rule.templates()) {
            var source = templates.get(template.logicalKey());
            if (!source.key().resourceType().equals("MESSAGE_TEMPLATE") || !source.key().resourceCode().equals(template.sourceCode())) throw invalid();
        }
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("MESSAGE_RULE_TEMPLATE_DEPENDENCY_INVALID"); }
}
