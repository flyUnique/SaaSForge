package io.saasforge.bi.application.port;

import io.saasforge.bi.domain.version.BiContractSupport;

import java.util.Map;
import java.util.Objects;

/** Each field maps to whether it is required; undeclared fields are rejected. */
public record BiDashboardRendererDefinition(
        String rendererKey,
        String contractVersion,
        Map<String, Boolean> dataSlots,
        Map<String, Boolean> optionFields
) {
    public BiDashboardRendererDefinition {
        rendererKey = BiContractSupport.requireCode(rendererKey, "rendererKey");
        contractVersion = token(contractVersion, "contractVersion");
        if (rendererKey.length() > 64) throw new IllegalArgumentException("rendererKey limit exceeded");
        dataSlots = fields(dataSlots);
        optionFields = fields(optionFields);
    }

    private static String token(String value, String name) {
        BiContractSupport.requireText(value, name);
        if (!value.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")) throw new IllegalArgumentException(name + " is invalid");
        return value;
    }

    private static Map<String, Boolean> fields(Map<String, Boolean> values) {
        Objects.requireNonNull(values, "fields");
        if (values.size() > 100) throw new IllegalArgumentException("renderer field limit exceeded");
        values.forEach((key, required) -> {
            token(key, "rendererField");
            Objects.requireNonNull(required, "required");
        });
        return Map.copyOf(values);
    }
}
