package io.saasforge.notification.application;

import io.saasforge.notification.domain.MessageChannel;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

public record TemplateBinding(
        MessageChannel channel,
        String templateCode,
        boolean required,
        TemplateRouteStrategyBinding routeStrategy,
        List<TemplateRouteBinding> templateRoutes,
        TemplateRouteFallbackPolicy fallbackPolicy
) {

    public TemplateBinding {
        Objects.requireNonNull(channel, "channel must not be null");
        templateCode = requireText(templateCode, "templateCode");
        templateRoutes = templateRoutes == null ? List.of() : List.copyOf(templateRoutes);
        if (fallbackPolicy == null) {
            fallbackPolicy = routeStrategy == null
                    ? TemplateRouteFallbackPolicy.DEFAULT_TEMPLATE
                    : TemplateRouteFallbackPolicy.FAIL;
        }
    }

    public TemplateBinding(MessageChannel channel, String templateCode, boolean required) {
        this(channel, templateCode, required, null, List.of(), TemplateRouteFallbackPolicy.DEFAULT_TEMPLATE);
    }

    public List<String> candidateTemplateCodes() {
        LinkedHashSet<String> templateCodes = new LinkedHashSet<>();
        addTemplateCode(templateCodes, templateCode);
        for (TemplateRouteBinding route : templateRoutes) {
            addTemplateCode(templateCodes, route.templateCode());
        }
        return List.copyOf(templateCodes);
    }

    public TemplateBinding withTemplateCode(String selectedTemplateCode) {
        return new TemplateBinding(
                channel,
                selectedTemplateCode,
                required,
                null,
                List.of(),
                TemplateRouteFallbackPolicy.DEFAULT_TEMPLATE
        );
    }

    private static void addTemplateCode(LinkedHashSet<String> templateCodes, String value) {
        if (value != null && !value.isBlank()) {
            templateCodes.add(value);
        }
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return Objects.requireNonNull(value, fieldName + " must not be null").trim();
    }
}
