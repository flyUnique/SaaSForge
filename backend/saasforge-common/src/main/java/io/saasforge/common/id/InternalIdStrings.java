package io.saasforge.common.id;

/** External JSON representation of positive internal bigint identifiers. */
public final class InternalIdStrings {
    private InternalIdStrings() { }

    public static Long requirePositive(String value) {
        if (value == null || !value.matches("[1-9][0-9]{0,18}")) {
            throw new IllegalArgumentException("A canonical positive internal ID string is required");
        }
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException("Internal ID exceeds bigint range");
        }
    }
}
