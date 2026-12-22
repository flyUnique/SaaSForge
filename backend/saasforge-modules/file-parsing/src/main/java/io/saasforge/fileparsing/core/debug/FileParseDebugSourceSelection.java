package io.saasforge.fileparsing.core.debug;

import java.util.List;

/** Caller supplies only stable selectors; every fact is resolved from scoped native records. */
public record FileParseDebugSourceSelection(Long sourceRequestId, List<Root> roots) {
    public FileParseDebugSourceSelection {
        if (sourceRequestId == null || sourceRequestId < 1 || roots == null || roots.isEmpty() || roots.size() > 4096)
            throw new IllegalArgumentException("invalid debug source selection");
        roots = List.copyOf(roots);
        if (roots.stream().map(root -> java.util.Objects.toString(root.rootCode(), "INPUT")).distinct().count() != roots.size())
            throw new IllegalArgumentException("duplicate selected root");
    }
    public record Root(Long groupId, String rootCode, List<Long> pageArtifactIds, List<Long> replayArtifactIds) {
        public Root {
            if ((groupId == null) != (rootCode == null) || groupId != null && groupId < 1
                    || rootCode != null && !rootCode.matches("[A-Za-z0-9_.:-]{1,160}"))
                throw new IllegalArgumentException("root requires actual group and unit code");
            pageArtifactIds = ids(pageArtifactIds, false);
            replayArtifactIds = ids(replayArtifactIds, true);
            if (rootCode == null && !replayArtifactIds.isEmpty()) throw new IllegalArgumentException("replay requires actual root");
        }
        private static List<Long> ids(List<Long> values, boolean emptyAllowed) {
            if (values == null || !emptyAllowed && values.isEmpty() || values.size() > 20_000
                    || values.stream().anyMatch(id -> id == null || id < 1) || values.stream().distinct().count() != values.size())
                throw new IllegalArgumentException("invalid ordered artifact selection");
            return List.copyOf(values);
        }
    }
}
