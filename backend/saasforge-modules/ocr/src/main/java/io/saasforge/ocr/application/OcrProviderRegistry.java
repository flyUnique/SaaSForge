package io.saasforge.ocr.application;

import io.saasforge.ocr.port.OcrProvider;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/** Immutable provider catalogue; request selection never changes a shared default. */
public final class OcrProviderRegistry {

    private static final Pattern PROVIDER_CODE = Pattern.compile("[a-z0-9][a-z0-9._-]{0,39}");

    private final Map<String, OcrProvider> providers;
    private final String defaultProviderCode;

    public OcrProviderRegistry(Collection<? extends OcrProvider> providers, String defaultProviderCode) {
        Objects.requireNonNull(providers, "providers must not be null");
        Map<String, OcrProvider> indexed = new LinkedHashMap<>();
        for (OcrProvider provider : providers) {
            Objects.requireNonNull(provider, "provider must not be null");
            String code = canonicalCode(provider.providerCode());
            if (indexed.putIfAbsent(code, provider) != null) {
                throw new IllegalArgumentException("Duplicate OCR provider code: " + code);
            }
        }
        if (indexed.isEmpty()) {
            throw new IllegalArgumentException("At least one OCR provider is required");
        }
        this.providers = Collections.unmodifiableMap(indexed);
        this.defaultProviderCode = defaultProviderCode == null ? null : canonicalCode(defaultProviderCode);
        if (this.defaultProviderCode != null && !indexed.containsKey(this.defaultProviderCode)) {
            throw new IllegalArgumentException("Default OCR provider is not registered");
        }
    }

    public OcrProvider select(String requestedProviderCode) {
        if (requestedProviderCode != null) {
            return require(requestedProviderCode);
        }
        if (defaultProviderCode != null) {
            return providers.get(defaultProviderCode);
        }
        return providers.get(uniqueProviderCode());
    }

    java.util.Optional<OcrProvider> findSelected(String requestedProviderCode) {
        if (requestedProviderCode != null) return java.util.Optional.ofNullable(providers.get(canonicalCode(requestedProviderCode)));
        if (defaultProviderCode != null) return java.util.Optional.of(providers.get(defaultProviderCode));
        return providers.size() == 1 ? java.util.Optional.of(providers.values().iterator().next()) : java.util.Optional.empty();
    }

    public OcrProvider require(String providerCode) {
        final String code;
        try {
            code = canonicalCode(providerCode);
        } catch (IllegalArgumentException exception) {
            throw new OcrCapabilityException("OCR_PROVIDER_INVALID", "OCR provider code is invalid", false);
        }
        OcrProvider provider = providers.get(code);
        if (provider == null) {
            throw new OcrCapabilityException("OCR_PROVIDER_NOT_FOUND", "OCR provider is not registered", false);
        }
        return provider;
    }

    public String selectCode(String requestedProviderCode) {
        return canonicalCode(select(requestedProviderCode).providerCode());
    }

    /** Historic tasks without a route may only recover when there is no ambiguity. */
    public String uniqueProviderCode() {
        if (providers.size() != 1) {
            throw new OcrCapabilityException(
                    "OCR_PROVIDER_SELECTION_REQUIRED", "OCR provider must be explicitly selected", false);
        }
        return providers.keySet().iterator().next();
    }

    public Set<String> providerCodes() {
        return providers.keySet();
    }

    public static String canonicalCode(String providerCode) {
        if (providerCode == null) {
            throw new IllegalArgumentException("OCR provider code is required");
        }
        String canonical = providerCode.trim().toLowerCase(Locale.ROOT);
        if (!PROVIDER_CODE.matcher(canonical).matches()) {
            throw new IllegalArgumentException("OCR provider code must contain 1 to 40 safe characters");
        }
        return canonical;
    }
}
