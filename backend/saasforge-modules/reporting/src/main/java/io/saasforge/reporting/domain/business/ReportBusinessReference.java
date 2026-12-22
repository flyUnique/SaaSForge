package io.saasforge.reporting.domain.business;

public record ReportBusinessReference(String bizType, Long bizId) {

    public ReportBusinessReference {
        if (bizType == null || !bizType.matches("[A-Za-z][A-Za-z0-9_.:-]{0,63}")) {
            throw new IllegalArgumentException("bizType must be a stable business type code");
        }
        requireId(bizId, "bizId");
    }

    public static void requireId(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
