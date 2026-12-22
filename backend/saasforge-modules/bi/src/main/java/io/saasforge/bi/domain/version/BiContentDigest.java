package io.saasforge.bi.domain.version;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class BiContentDigest {

    private BiContentDigest() {
    }

    public static String sha256(Object... values) {
        Objects.requireNonNull(values, "values");
        MessageDigest digest = messageDigest();
        updateTag(digest, "arguments");
        updateLength(digest, values.length);
        for (Object value : values) {
            update(digest, value);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static void update(MessageDigest digest, Object value) {
        if (value == null) {
            updateTag(digest, "null");
        } else if (value instanceof String string) {
            updateScalar(digest, "string", string);
        } else if (value instanceof Boolean bool) {
            updateScalar(digest, "boolean", Boolean.toString(bool));
        } else if (value instanceof Byte || value instanceof Short
                || value instanceof Integer || value instanceof Long) {
            updateScalar(digest, "integer", BigInteger.valueOf(((Number) value).longValue()).toString());
        } else if (value instanceof BigInteger integer) {
            updateScalar(digest, "integer", integer.toString());
        } else if (value instanceof BigDecimal decimal) {
            updateScalar(digest, "decimal", canonicalDecimal(decimal));
        } else if (value instanceof LocalDate date) {
            updateScalar(digest, "date", date.toString());
        } else if (value instanceof Instant instant) {
            updateScalar(digest, "instant", instant.toString());
        } else if (value instanceof Enum<?> enumeration) {
            updateScalar(digest, "enum", enumeration.name());
        } else if (value instanceof Map<?, ?> map) {
            updateMap(digest, map);
        } else if (value instanceof List<?> list) {
            updateList(digest, list);
        } else if (value instanceof Set<?> set) {
            updateSet(digest, set);
        } else if (value.getClass().isRecord()) {
            updateRecord(digest, value);
        } else {
            throw new IllegalArgumentException(
                    "unsupported digest value type: " + value.getClass().getName());
        }
    }

    private static void updateMap(MessageDigest digest, Map<?, ?> map) {
        updateTag(digest, "map");
        List<Map.Entry<String, Object>> entries = new ArrayList<>(map.size());
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw new IllegalArgumentException("digest map keys must be strings");
            }
            entries.add(new AbstractMap.SimpleImmutableEntry<>(key, entry.getValue()));
        }
        entries.sort(Map.Entry.comparingByKey());
        updateLength(digest, entries.size());
        for (Map.Entry<String, Object> entry : entries) {
            update(digest, entry.getKey());
            update(digest, entry.getValue());
        }
    }

    private static void updateList(MessageDigest digest, List<?> list) {
        updateTag(digest, "list");
        updateLength(digest, list.size());
        list.forEach(value -> update(digest, value));
    }

    private static void updateSet(MessageDigest digest, Set<?> set) {
        updateTag(digest, "set");
        List<byte[]> encoded = set.stream().map(BiContentDigest::encode).sorted(
                Comparator.comparing(HexFormat.of()::formatHex)).toList();
        updateLength(digest, encoded.size());
        encoded.forEach(value -> updateBytes(digest, value));
    }

    private static void updateRecord(MessageDigest digest, Object record) {
        updateTag(digest, "record");
        RecordComponent[] components = record.getClass().getRecordComponents();
        updateLength(digest, components.length);
        for (RecordComponent component : components) {
            update(digest, component.getName());
            try {
                component.getAccessor().trySetAccessible();
                update(digest, component.getAccessor().invoke(record));
            } catch (IllegalAccessException | InvocationTargetException exception) {
                throw new IllegalArgumentException("cannot read digest record component", exception);
            }
        }
    }

    private static byte[] encode(Object value) {
        MessageDigest digest = messageDigest();
        update(digest, value);
        return digest.digest();
    }

    private static String canonicalDecimal(BigDecimal value) {
        BigDecimal normalized = value.signum() == 0 ? BigDecimal.ZERO : value.stripTrailingZeros();
        return normalized.toPlainString();
    }

    private static void updateScalar(MessageDigest digest, String type, String value) {
        updateTag(digest, type);
        updateBytes(digest, value.getBytes(StandardCharsets.UTF_8));
    }

    private static void updateTag(MessageDigest digest, String tag) {
        updateBytes(digest, tag.getBytes(StandardCharsets.UTF_8));
    }

    private static void updateBytes(MessageDigest digest, byte[] value) {
        updateLength(digest, value.length);
        digest.update(value);
    }

    private static void updateLength(MessageDigest digest, int length) {
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(length).array());
    }

    private static MessageDigest messageDigest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
