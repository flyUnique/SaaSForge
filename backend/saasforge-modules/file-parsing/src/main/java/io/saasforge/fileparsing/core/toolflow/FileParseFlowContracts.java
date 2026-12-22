package io.saasforge.fileparsing.core.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.common.json.JsonValues;
import io.saasforge.fileparsing.core.quality.QualityJsonBounds;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;

/** Shared bounded contract validation; no execution or implicit context recovery. */
public final class FileParseFlowContracts {
    private FileParseFlowContracts() { }
    public static <E extends Enum<E>> java.util.Set<E> orderedEnums(java.util.Set<E> values) {
        var ordered=new java.util.TreeSet<E>(java.util.Comparator.comparing(Enum::name));ordered.addAll(Objects.requireNonNull(values));
        return java.util.Collections.unmodifiableSet(ordered);
    }
    /** Exact JSON configuration equality across storage number classes; strings and array order remain distinct. */
    public static boolean sameValues(Map<?,?> left,Map<?,?> right) {
        return JsonContractSupport.canonicalImmutableMap(left,"Flow configuration").equals(JsonContractSupport.canonicalImmutableMap(right,"Flow configuration"));
    }
    public static String text(String value, String name) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) throw new IllegalArgumentException(name + " must be explicit");
        return JsonValues.requireValidUtf16(value, name);
    }
    public static String id(String value) {
        if (!text(value, "node id").matches("[a-z][a-z0-9._-]{0,63}")) throw new IllegalArgumentException("invalid flow node id");
        return value;
    }
    public static String code(String value) {
        if (!text(value, "code").matches("[a-z][a-z0-9._-]{0,127}")) throw new IllegalArgumentException("invalid tool code");
        return value;
    }
    public static String portName(String value) {
        if (!text(value, "port name").matches("[A-Za-z_][A-Za-z0-9_]{0,63}"))
            throw new IllegalArgumentException("invalid named input port");
        return value;
    }
    public static String version(String value) {
        if (!text(value, "version").matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")) throw new IllegalArgumentException("invalid exact version");
        return value;
    }
    public static String digest(String value) {
        if (value == null || !value.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("SHA-256 digest required");
        return value;
    }
    public static Long positiveId(Long value) {
        if (value == null || value < 1) throw new IllegalArgumentException("positive internal identity required");
        return value;
    }
    public static String pointer(String value) {
        if (value == null || value.length() > 2048 || (!value.isEmpty() && !value.startsWith("/")))
            throw new IllegalArgumentException("invalid JSON pointer");
        for (int i = 0; i < value.length(); i++) if (value.charAt(i) == '~') {
            if (++i == value.length() || value.charAt(i) != '0' && value.charAt(i) != '1')
                throw new IllegalArgumentException("invalid JSON pointer escape");
        }
        return JsonValues.requireValidUtf16(value, "pointer");
    }
    public static JsonNode json(JsonNode value, int maximumBytes) {
        Objects.requireNonNull(value, "JSON value");
        QualityJsonBounds.requireBounded(value, 64, 200000, maximumBytes);
        if (numericSize(value) > maximumBytes) throw new IllegalArgumentException("numeric expansion exceeds flow budget");
        String canonical = JsonContractSupport.canonicalJson(value);
        if (canonical.length() > maximumBytes || canonical.getBytes(StandardCharsets.UTF_8).length > maximumBytes)
            throw new IllegalArgumentException("flow JSON byte budget exceeded");
        return JsonContractSupport.strictMapper().readTree(canonical);
    }
    public static Map<String, Object> values(Map<String, Object> value, int maximumBytes) {
        var immutable = JsonValues.immutableJsonMap(Objects.requireNonNull(value), "flow payload");
        var tree = json(JsonContractSupport.strictMapper().valueToTree(immutable), maximumBytes);
        return JsonValues.immutableJsonMap(JsonContractSupport.strictMapper().convertValue(tree,
                new TypeReference<Map<String, Object>>() { }), "flow payload");
    }
    public static JsonNode schema(JsonNode value) {
        if (value == null || !value.isObject()) throw new IllegalArgumentException("tool schema must be an object");
        return json(value, 65536);
    }
    private static long numericSize(JsonNode value) {
        if (value.isNumber()) {
            var n = value.decimalValue();
            if (n.signum() == 0) return 1;
            long precision = n.precision(), scale = n.scale();
            return (n.signum() < 0 ? 1 : 0) + (scale <= 0 ? precision - scale : scale < precision ? precision + 1 : scale + 2);
        }
        long sum = 0;
        if (value.isArray() || value.isObject()) for (JsonNode item : value) {
            sum += numericSize(item);
            if (sum > 20L * 1024 * 1024) return sum;
        }
        return sum;
    }
}
