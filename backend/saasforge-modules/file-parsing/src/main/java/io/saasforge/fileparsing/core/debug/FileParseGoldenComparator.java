package io.saasforge.fileparsing.core.debug;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.quality.QualityJsonBounds;
import tools.jackson.databind.JsonNode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** Pure, bounded comparison; execution errors never become ordinary value differences. */
public final class FileParseGoldenComparator {
    /** Counts are produced by the technical executor, never inferred from arbitrary JSON properties. */
    public record Counts(int pageCount, int candidateCount) {
        public Counts {
            if (pageCount < 0 || candidateCount < 0) throw new IllegalArgumentException("negative actual counts");
        }
    }
    public enum Status { PASS, FAIL, ERROR }
    public enum ValueKind { MISSING, NULL, STRING, NUMBER, BOOLEAN, OBJECT, ARRAY }
    public record Difference(String path, String reason, JsonNode expected, JsonNode actual,
            ValueKind expectedKind, ValueKind actualKind) {
        public Difference {
            java.util.Objects.requireNonNull(expectedKind, "expectedKind");
            java.util.Objects.requireNonNull(actualKind, "actualKind");
        }
    }
    public record Result(Status status, List<Difference> differences, boolean truncated, String errorCode) {
        public Result { differences = List.copyOf(differences); }
    }
    public void validateExpected(JsonNode expected, FileParseGoldenAssertions assertions) {
        bound(expected);
        assertions.arrayKeys().forEach((path, key) -> index(expected.at(path), key));
        assertions.decimalTolerances().forEach((path, tolerance) -> {
            if (!expected.at(path).isNumber()) throw new IllegalArgumentException("decimal assertion requires a numeric expectation");
        });
        for (String path : assertions.requiredPaths()) if (expected.at(path).isMissingNode() || expected.at(path).isNull())
            throw new IllegalArgumentException("required expectation is missing");
        for (String path : assertions.absentPaths()) if (!expected.at(path).isMissingNode())
            throw new IllegalArgumentException("absent expectation exists");
        for (String path : assertions.canonicalDatePaths()) if (!date(expected.at(path)))
            throw new IllegalArgumentException("expected date must be canonical ISO local date");
    }
    public Result compare(JsonNode expected, JsonNode actual, FileParseGoldenAssertions assertions, String errorCode) {
        return compare(expected, actual, assertions, errorCode, null);
    }
    public Result compare(JsonNode expected, JsonNode actual, FileParseGoldenAssertions assertions, String errorCode, Counts counts) {
        validateExpected(expected, assertions);
        if (errorCode != null) {
            if (errorCode.equals(assertions.expectedErrorCode())) return new Result(Status.PASS, List.of(), false, null);
            return new Result(Status.ERROR, List.of(), false, errorCode);
        }
        var collector = new Collector(assertions.maximumDifferences());
        if (assertions.expectedErrorCode() != null) {
            collector.add("", "EXPECTED_FAILURE_MISSING", expected, actual);
        } else {
            bound(actual);
            if (assertions.expectedPageCount() != null || assertions.expectedCandidateCount() != null) {
                if (counts == null) throw new IllegalArgumentException("explicit Golden count facts required");
                if (assertions.expectedPageCount() != null && assertions.expectedPageCount() != counts.pageCount())
                    collector.add("/@pageCount", "PAGE_COUNT", tools.jackson.databind.node.IntNode.valueOf(assertions.expectedPageCount()), tools.jackson.databind.node.IntNode.valueOf(counts.pageCount()));
                if (assertions.expectedCandidateCount() != null && assertions.expectedCandidateCount() != counts.candidateCount())
                    collector.add("/@candidateCount", "CANDIDATE_COUNT", tools.jackson.databind.node.IntNode.valueOf(assertions.expectedCandidateCount()), tools.jackson.databind.node.IntNode.valueOf(counts.candidateCount()));
            }
            try { assertions.arrayKeys().forEach((path,key) -> { if(actual.at(path).isArray()) index(actual.at(path),key,false); }); }
            catch (DuplicateArrayKey invalid) { return new Result(Status.ERROR, List.of(), false, "DEBUG_DUPLICATE_ARRAY_KEY"); }
            walk("", expected, actual, assertions, collector);
            for (String path : assertions.requiredPaths()) if (actual.at(path).isMissingNode() || actual.at(path).isNull())
                collector.add(path, "REQUIRED", expected.at(path), actual.at(path));
            for (String path : assertions.absentPaths()) if (!actual.at(path).isMissingNode())
                collector.add(path, "MUST_BE_ABSENT", expected.at(path), actual.at(path));
            for (String path : assertions.canonicalDatePaths()) if (!date(actual.at(path)))
                collector.add(path, "CANONICAL_DATE", expected.at(path), actual.at(path));
        }
        return new Result(collector.items.isEmpty() ? Status.PASS : Status.FAIL, collector.items, collector.truncated, null);
    }
    private void walk(String path, JsonNode expected, JsonNode actual, FileParseGoldenAssertions assertions, Collector differences) {
        if (assertions.ignoredPaths().contains(path)) return;
        if (expected.isNumber() && actual.isNumber()) {
            var tolerance = assertions.decimalTolerances().getOrDefault(path, java.math.BigDecimal.ZERO);
            if (expected.decimalValue().subtract(actual.decimalValue()).abs().compareTo(tolerance) > 0)
                differences.add(path, "DECIMAL", expected, actual);
        } else if (expected.isObject() && actual.isObject()) {
            var names = new TreeSet<String>();
            expected.properties().forEach(entry -> names.add(entry.getKey()));
            actual.properties().forEach(entry -> names.add(entry.getKey()));
            for (String name : names) walk(path + "/" + escape(name), expected.path(name), actual.path(name), assertions, differences);
        } else if (expected.isArray() && actual.isArray()) {
            if (assertions.arrayKeys().containsKey(path)) {
                var left = index(expected, assertions.arrayKeys().get(path));
                Map<String,Indexed> right;
                try { right=index(actual,assertions.arrayKeys().get(path)); }
                catch(InvalidArrayKey invalid) { differences.add(path,"ARRAY_KEY_INVALID",expected,actual); return; }
                var keys = new TreeSet<String>(left.keySet()); keys.addAll(right.keySet());
                for (String key : keys) {
                    var l = left.get(key); var r = right.get(key);
                    if (l == null || r == null) differences.add(path, "ARRAY_KEY_MISSING", l, r);
                    else walk(path + "/" + l.index, l.value, r.value, assertions, differences);
                }
            } else {
                for (int i = 0; i < Math.max(expected.size(), actual.size()); i++)
                    walk(path + "/" + i, expected.path(i), actual.path(i), assertions, differences);
            }
        } else if (!expected.equals(actual)) differences.add(path, "VALUE", expected, actual);
    }
    private record Indexed(int index, JsonNode value) { }
    private static final class DuplicateArrayKey extends IllegalArgumentException {
        private DuplicateArrayKey() { super("array pairing requires unique keys"); }
    }
    private static final class InvalidArrayKey extends IllegalArgumentException {
        private InvalidArrayKey() { super("array pairing requires non-null scalar keys"); }
    }
    private static Map<String, Indexed> index(JsonNode array,String key) { return index(array,key,true); }
    private static Map<String, Indexed> index(JsonNode array, String key,boolean requireValidKeys) {
        if (!array.isArray()) throw new IllegalArgumentException("paired array is missing");
        var result = new LinkedHashMap<String, Indexed>();
        for (int i = 0; i < array.size(); i++) {
            var value = array.get(i).at(key);
            if (value.isMissingNode() || value.isNull() || value.isObject() || value.isArray()) {
                if(requireValidKeys) throw new InvalidArrayKey();
                continue;
            }
            if(result.putIfAbsent(CanonicalJson.toCanonicalString(value),new Indexed(i,array.get(i)))!=null) throw new DuplicateArrayKey();
        }
        return result;
    }
    private static boolean date(JsonNode value) {
        if (!value.isString()) return false;
        try { return LocalDate.parse(value.asString()).toString().equals(value.asString()); }
        catch (java.time.DateTimeException invalid) { return false; }
    }
    private static void bound(JsonNode value) {
        if (value == null) throw new IllegalArgumentException("Golden JSON must not be null");
        QualityJsonBounds.requireBounded(value, 64, 100_000, 20 * 1024 * 1024);
    }
    private static String escape(String value) { return value.replace("~", "~0").replace("/", "~1"); }
    private static final class Collector {
        private final int limit;
        private final List<Difference> items = new ArrayList<>();
        private boolean truncated;
        private Collector(int limit) { this.limit = limit; }
        private void add(String path, String reason, Object expected, Object actual) {
            if (items.size() >= limit) { truncated = true; return; }
            JsonNode left = value(expected), right = value(actual);
            items.add(new Difference(path, reason, snapshot(left), snapshot(right), kind(left), kind(right)));
        }
        private static JsonNode value(Object value) {
            return value instanceof Indexed item ? item.value : (JsonNode) value;
        }
        private static ValueKind kind(JsonNode node) {
            if (node == null || node.isMissingNode()) return ValueKind.MISSING;
            if (node.isNull()) return ValueKind.NULL;
            if (node.isString()) return ValueKind.STRING;
            if (node.isNumber()) return ValueKind.NUMBER;
            if (node.isBoolean()) return ValueKind.BOOLEAN;
            if (node.isObject()) return ValueKind.OBJECT;
            if (node.isArray()) return ValueKind.ARRAY;
            throw new IllegalArgumentException("Golden differences require JSON value kinds");
        }
        private static JsonNode snapshot(JsonNode node) {
            if (node == null || node.isMissingNode()) return null;
            // Differences refer to the bounded output; avoid repeating a whole subtree in every difference file.
            if ((node.isObject() || node.isArray()) || node.toString().length() > 4096) return null;
            return node.deepCopy();
        }
    }
}
