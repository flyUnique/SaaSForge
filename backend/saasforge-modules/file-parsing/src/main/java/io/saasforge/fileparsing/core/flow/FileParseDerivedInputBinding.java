package io.saasforge.fileparsing.core.flow;

import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe;
import java.util.List;
import java.util.Objects;

/** Typed, server-derived provenance. It is never accepted from a candidate payload. */
public record FileParseDerivedInputBinding(Long rootUnitId, String rootPlanDigest, FileParsePreprocessRecipe recipe,
        List<Source> sources) {
    public FileParseDerivedInputBinding {
        if (rootUnitId == null || rootUnitId < 1 || !digest(rootPlanDigest)) throw new IllegalArgumentException("invalid derived root identity");
        Objects.requireNonNull(recipe);
        sources = List.copyOf(sources);
        if (sources.isEmpty() || sources.size() > 4096 || sources.stream().map(Source::originalArtifactId).distinct().count() != sources.size())
            throw new IllegalArgumentException("invalid derived source set");
    }
    public record Source(Long originalArtifactId, String originalDigest, String originalGeometryDigest,
            Long preprocessSourceArtifactId, String preprocessSourceDigest, Long preprocessUnitId, String preprocessPlanDigest,
            long generation, int attempt, Long artifactId, String outputDigest, FileParseAffineGeometry geometry) {
        public Source {
            for (Long id : List.of(originalArtifactId, preprocessSourceArtifactId, preprocessUnitId, artifactId))
                if (id < 1) throw new IllegalArgumentException("invalid derived source identity");
            for (String value : List.of(originalDigest, originalGeometryDigest, preprocessSourceDigest, preprocessPlanDigest, outputDigest))
                if (!digest(value)) throw new IllegalArgumentException("invalid derived source digest");
            if (generation < 0 || attempt < 1) throw new IllegalArgumentException("invalid derived prepare generation");
            Objects.requireNonNull(geometry);
        }
    }
    private static boolean digest(String value) { return value != null && value.matches("[a-f0-9]{64}"); }
}
