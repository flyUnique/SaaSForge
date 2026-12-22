package io.saasforge.fileparsing.core.debug;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** Immutable assertion snapshot. Tolerances and array pairing are always explicit. */
public record FileParseGoldenAssertions(List<String> ignoredPaths, Map<String, BigDecimal> decimalTolerances,
        Map<String, String> arrayKeys, List<String> requiredPaths, List<String> absentPaths,
        List<String> canonicalDatePaths, String expectedErrorCode, int maximumDifferences, Integer expectedPageCount, Integer expectedCandidateCount) {
    public FileParseGoldenAssertions(List<String> ignoredPaths, Map<String, BigDecimal> decimalTolerances,
            Map<String, String> arrayKeys, List<String> requiredPaths, List<String> absentPaths,
            List<String> canonicalDatePaths, String expectedErrorCode, int maximumDifferences) {
        this(ignoredPaths, decimalTolerances, arrayKeys, requiredPaths, absentPaths, canonicalDatePaths,
                expectedErrorCode, maximumDifferences, null, null);
    }
    public FileParseGoldenAssertions withCounts(Integer pages, Integer candidates) {
        return new FileParseGoldenAssertions(ignoredPaths, decimalTolerances, arrayKeys, requiredPaths, absentPaths,
                canonicalDatePaths, expectedErrorCode, maximumDifferences, pages, candidates);
    }
    public FileParseGoldenAssertions {
        ignoredPaths = List.copyOf(ignoredPaths);
        decimalTolerances = Map.copyOf(decimalTolerances);
        arrayKeys = Map.copyOf(arrayKeys);
        requiredPaths = List.copyOf(requiredPaths);
        absentPaths = List.copyOf(absentPaths);
        canonicalDatePaths = List.copyOf(canonicalDatePaths);
        java.util.stream.Stream.of(ignoredPaths, decimalTolerances.keySet(), arrayKeys.keySet(),
                arrayKeys.values(), requiredPaths, absentPaths, canonicalDatePaths).flatMap(java.util.Collection::stream)
                .forEach(FileParseGoldenAssertions::requirePointer);
        if (expectedPageCount != null && expectedPageCount < 0 || expectedCandidateCount != null && expectedCandidateCount < 0)
            throw new IllegalArgumentException("Golden counts must not be negative");
        if (decimalTolerances.values().stream().anyMatch(value -> value.signum() < 0)
                || maximumDifferences < 1 || maximumDifferences > 1000
                || expectedErrorCode != null && !expectedErrorCode.matches("[A-Z][A-Z0-9_]{0,127}")) {
            throw new IllegalArgumentException("invalid Golden assertion limits or error code");
        }
    }
    public static FileParseGoldenAssertions exact() {
        return new FileParseGoldenAssertions(List.of(), Map.of(), Map.of(), List.of(), List.of(), List.of(), null, 100);
    }
    private static void requirePointer(String value) {
        if (value.length() > 4096 || !value.isEmpty() && (!value.startsWith("/") || value.matches(".*~(?![01]).*")))
            throw new IllegalArgumentException("assertion requires a valid JSON pointer");
    }
}
