package io.saasforge.bi.domain.semantic;

import io.saasforge.common.crypto.Sha256Digests;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Frozen time-zone identity for {@link TemporalSemantics#ISO_V1}. A catalog change requires a
 * new TemporalSemantics value and a new resource; this version and resource must be retained.
 */
public final class BiIanaZoneCatalog {

    public static final String VERSION = "2024a";
    public static final String EXPECTED_SHA256 =
            "934b06fb67011b823ee3734f0c9c069cffeb6c53f6197c1892c85c9b828993ce";

    private static final int EXPECTED_ZONE_COUNT = 603;
    private static final int MAX_ZONE_ID_LENGTH = 64;
    private static final String RESOURCE = "/io/saasforge/bi/domain/semantic/iana-zone-ids-2024a.txt";
    private static final LoadResult LOAD_RESULT = loadResult();

    private BiIanaZoneCatalog() {
    }

    public static List<String> zoneIds() {
        return catalog().orderedIds();
    }

    static boolean contains(String value) {
        return catalog().ids().contains(value);
    }

    static List<String> loadZoneIds(
            InputStreamSupplier supplier,
            Set<String> runtimeAvailableIds,
            String expectedSha256
    ) {
        Objects.requireNonNull(supplier, "supplier");
        Set<String> runtimeIds = Set.copyOf(
                Objects.requireNonNull(runtimeAvailableIds, "runtimeAvailableIds"));
        String requiredSha256 = Objects.requireNonNull(expectedSha256, "expectedSha256");
        byte[] raw = readRaw(supplier);
        if (!requiredSha256.equals(sha256(raw))) {
            throw catalogFailure("checksum mismatch");
        }
        String content = utf8(raw);
        if (!content.endsWith("\n") || content.indexOf('\r') >= 0) {
            throw catalogFailure("must use UTF-8 LF lines with a final newline");
        }
        String[] values = content.substring(0, content.length() - 1).split("\n", -1);
        List<String> orderedIds = new ArrayList<>(EXPECTED_ZONE_COUNT);
        Set<String> ids = new HashSet<>(EXPECTED_ZONE_COUNT);
        String previous = null;
        for (int index = 0; index < values.length; index++) {
            String value = values[index];
            int line = index + 1;
            validateEntry(value, line);
            if (!ids.add(value)) {
                throw catalogFailure("contains a duplicate at line " + line);
            }
            if (previous != null && previous.compareTo(value) >= 0) {
                throw catalogFailure("is not sorted at line " + line);
            }
            verifyRuntimeRegion(value, runtimeIds);
            orderedIds.add(value);
            previous = value;
        }
        if (orderedIds.size() != EXPECTED_ZONE_COUNT) {
            throw catalogFailure("must contain exactly 603 region IDs");
        }
        return List.copyOf(orderedIds);
    }

    private static Catalog catalog() {
        if (LOAD_RESULT.failure() != null) {
            throw new IllegalStateException(LOAD_RESULT.failure());
        }
        return LOAD_RESULT.catalog();
    }

    private static LoadResult loadResult() {
        try {
            List<String> orderedIds = loadZoneIds(
                    () -> BiIanaZoneCatalog.class.getResourceAsStream(RESOURCE),
                    ZoneId.getAvailableZoneIds(), EXPECTED_SHA256);
            return new LoadResult(
                    new Catalog(orderedIds, Set.copyOf(orderedIds)), null);
        } catch (IllegalStateException exception) {
            return new LoadResult(null, exception.getMessage());
        }
    }

    private static byte[] readRaw(InputStreamSupplier supplier) {
        try (InputStream input = supplier.open()) {
            if (input == null) {
                throw catalogFailure("resource is missing");
            }
            return input.readAllBytes();
        } catch (IOException exception) {
            throw catalogFailure("cannot be read");
        }
    }

    private static String utf8(byte[] raw) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(raw))
                    .toString();
        } catch (CharacterCodingException exception) {
            throw catalogFailure("is not valid UTF-8");
        }
    }

    private static String sha256(byte[] raw) {
        return Sha256Digests.bytes(raw);
    }

    private static void validateEntry(String value, int line) {
        if (value.isBlank() || !value.equals(value.trim())
                || value.length() > MAX_ZONE_ID_LENGTH
                || value.startsWith("+") || value.startsWith("-")
                || value.startsWith("GMT+") || value.startsWith("GMT-")
                || value.startsWith("UTC+") || value.startsWith("UTC-")
                || value.startsWith("UT+") || value.startsWith("UT-")) {
            throw catalogFailure("contains a non-region ID at line " + line);
        }
    }

    private static void verifyRuntimeRegion(String value, Set<String> runtimeAvailableIds) {
        if (!runtimeAvailableIds.contains(value)) {
            throw catalogFailure("Java runtime is missing a frozen baseline region");
        }
        try {
            ZoneId zoneId = ZoneId.of(value);
            if (zoneId instanceof ZoneOffset || !value.equals(zoneId.getId())) {
                throw catalogFailure("contains a non-region ID");
            }
        } catch (DateTimeException exception) {
            throw catalogFailure("Java runtime is missing a frozen baseline region");
        }
    }

    private static IllegalStateException catalogFailure(String detail) {
        return new IllegalStateException(
                "BI IANA zone catalog " + VERSION + " " + detail);
    }

    @FunctionalInterface
    interface InputStreamSupplier {

        InputStream open() throws IOException;
    }

    private record Catalog(List<String> orderedIds, Set<String> ids) {
    }

    private record LoadResult(Catalog catalog, String failure) {
    }
}
