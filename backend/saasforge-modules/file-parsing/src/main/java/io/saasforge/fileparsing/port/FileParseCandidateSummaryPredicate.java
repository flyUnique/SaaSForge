package io.saasforge.fileparsing.port;

import java.util.List;

public record FileParseCandidateSummaryPredicate(
        List<CoalescedTextRange> textRanges,
        List<TextEquality> textEqualities
) {
    private static final int MAX_PREDICATES = 8;

    public FileParseCandidateSummaryPredicate {
        textRanges = textRanges == null ? List.of() : List.copyOf(textRanges);
        textEqualities = textEqualities == null ? List.of() : List.copyOf(textEqualities);
        if (textRanges.size() + textEqualities.size() > MAX_PREDICATES) {
            throw new IllegalArgumentException("candidate summary predicate supports at most " + MAX_PREDICATES + " terms");
        }
    }

    public static FileParseCandidateSummaryPredicate none() {
        return new FileParseCandidateSummaryPredicate(List.of(), List.of());
    }

    public record CoalescedTextRange(
            List<String> paths,
            String lowerInclusive,
            String upperInclusive,
            boolean includeMissing
    ) {
        public CoalescedTextRange {
            paths = requirePaths(paths);
            if (lowerInclusive == null && upperInclusive == null) {
                throw new IllegalArgumentException("candidate summary text range requires a bound");
            }
        }
    }

    public record TextEquality(String path, String expected, boolean ignoreCase) {
        public TextEquality {
            path = requirePath(path);
            if (expected == null) {
                throw new IllegalArgumentException("candidate summary equality value must not be null");
            }
        }
    }

    private static List<String> requirePaths(List<String> paths) {
        if (paths == null || paths.isEmpty() || paths.size() > 8) {
            throw new IllegalArgumentException("candidate summary text range requires 1 to 8 paths");
        }
        return paths.stream().map(FileParseCandidateSummaryPredicate::requirePath).toList();
    }

    private static String requirePath(String path) {
        if (path == null || !path.matches("[A-Za-z0-9_-]+(?:\\.[A-Za-z0-9_-]+){0,7}")) {
            throw new IllegalArgumentException("candidate summary path is invalid");
        }
        return path;
    }
}
