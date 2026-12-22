package io.saasforge.usage;

/** A typed measurement; null means unknown, zero means measured zero. */
public record UsageMeasurement(String metricCode, Long quantity, String unit) {
    public UsageMeasurement {
        metricCode = UsageContracts.text(metricCode, "metricCode");
        unit = UsageContracts.text(unit, "unit");
        if (quantity != null && quantity < 0) throw new IllegalArgumentException("quantity must be non-negative or unknown");
    }
}
