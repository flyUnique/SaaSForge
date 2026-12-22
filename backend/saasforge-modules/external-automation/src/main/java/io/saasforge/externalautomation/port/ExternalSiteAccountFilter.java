package io.saasforge.externalautomation.port;

import io.saasforge.externalautomation.core.ExternalAccountOwner;

public record ExternalSiteAccountFilter(
        ExternalAccountOwner owner,
        String siteCode
) {
    public ExternalSiteAccountFilter {
        siteCode = normalize(siteCode);
    }

    public static ExternalSiteAccountFilter empty() {
        return new ExternalSiteAccountFilter(null, null);
    }

    private static String normalize(String value) {
        String normalized = value == null ? null : value.trim();
        return normalized == null || normalized.isEmpty() ? null : normalized;
    }
}
