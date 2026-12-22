package io.saasforge.common.provider;

import io.saasforge.common.json.JsonValues;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Explicit safe Provider metadata vocabulary, shared by adapters and usage persistence.
 * Values are identifiers/codes or typed scalars, never response bodies or exception text.
 * New fields require an explicit type declaration here and contract tests.
 */
public final class SafeProviderMetadata {
    private static final Pattern CODE = Pattern.compile("[A-Za-z][A-Za-z0-9_.:-]{0,127}");
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.:-]{0,255}");
    private static final Pattern UNSIGNED_LONG = Pattern.compile("[0-9]{1,19}");
    private static final Pattern DECIMAL = Pattern.compile("[0-9]+(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?");
    private static final String AVAILABILITY_SUFFIX = ".available";
    private static final Map<String, ValueType> FIELDS = Map.of(
            "provider", ValueType.CODE,
            "source", ValueType.CODE,
            "runtime", ValueType.CODE,
            "executionBackend", ValueType.CODE,
            "sandboxId", ValueType.IDENTIFIER,
            "generation", ValueType.UNSIGNED_LONG,
            "available", ValueType.BOOLEAN,
            "cpuCount", ValueType.UNSIGNED_LONG,
            "cpuUsedPercent", ValueType.NON_NEGATIVE_DECIMAL);

    private SafeProviderMetadata() { }

    public static Map<String, String> validate(Map<String, String> metadata) {
        Objects.requireNonNull(metadata, "provider metadata");
        if (metadata.size() > 64) throw new IllegalArgumentException("provider metadata exceeds field budget");
        metadata.forEach((field, value) -> {
            Objects.requireNonNull(field, "provider metadata field");
            ValueType type = FIELDS.get(field);
            if (type == null && field.endsWith(AVAILABILITY_SUFFIX)) {
                String metricCode = field.substring(0, field.length() - AVAILABILITY_SUFFIX.length());
                if (CODE.matcher(metricCode).matches()) type = ValueType.BOOLEAN;
            }
            if (type == null) throw new IllegalArgumentException("undeclared provider metadata field");
            JsonValues.requireValidUtf16(Objects.requireNonNull(value, "provider metadata value"), "provider metadata value");
            if (!type.accepts(value)) throw new IllegalArgumentException("invalid provider metadata value type for " + field);
        });
        return Map.copyOf(metadata);
    }

    private enum ValueType {
        CODE, IDENTIFIER, BOOLEAN, UNSIGNED_LONG, NON_NEGATIVE_DECIMAL;

        boolean accepts(String value) {
            return switch (this) {
                case CODE -> SafeProviderMetadata.CODE.matcher(value).matches();
                case IDENTIFIER -> SafeProviderMetadata.IDENTIFIER.matcher(value).matches();
                case BOOLEAN -> value.equals("true") || value.equals("false");
                case UNSIGNED_LONG -> {
                    if (!SafeProviderMetadata.UNSIGNED_LONG.matcher(value).matches()) yield false;
                    try { yield Long.parseLong(value) >= 0; }
                    catch (NumberFormatException invalid) { yield false; }
                }
                case NON_NEGATIVE_DECIMAL -> {
                    if (value.length() > 32 || !DECIMAL.matcher(value).matches()) yield false;
                    try {
                        var decimal = new BigDecimal(value);
                        yield decimal.signum() >= 0 && decimal.scale() >= -64 && decimal.scale() <= 64;
                    } catch (NumberFormatException invalid) { yield false; }
                }
            };
        }
    }
}
