package io.saasforge.notification.application;

import io.saasforge.notification.port.SmsProviderSendMode;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public record SmsTemplateInputs(
        SmsProviderSendMode sendMode,
        String providerTemplateId,
        String signName,
        Map<String, String> variables,
        String providerRoute,
        Map<String, String> providerOptions
) {

    public SmsTemplateInputs {
        sendMode = sendMode == null ? SmsProviderSendMode.TEMPLATE_CODE : sendMode;
        if (signName != null && signName.isBlank()) {
            signName = null;
        }
        if (providerRoute != null && providerRoute.isBlank()) {
            providerRoute = null;
        }
        variables = variables == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(variables));
        providerOptions = providerOptions == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(providerOptions));
    }

    public SmsTemplateInputs(
            SmsProviderSendMode sendMode,
            String providerTemplateId,
            String signName,
            Map<String, String> variables
    ) {
        this(sendMode, providerTemplateId, signName, variables, null, Map.of());
    }

    public static SmsTemplateInputs of(
            SmsProviderSendMode sendMode,
            String providerTemplateId,
            Map<String, String> variables
    ) {
        return new SmsTemplateInputs(sendMode, providerTemplateId, null, variables);
    }
}
