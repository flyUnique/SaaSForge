package io.saasforge.fileparsing.core.quality;

import io.saasforge.common.json.JsonValues;
import io.saasforge.fileparsing.core.business.FileParseCandidateView;

import java.util.List;

/** Immutable business extension input; root identities and source references are supplied by the runtime. */
public record FileParseQualityView(FileParseCandidateView candidate, List<Unit> units,
        List<PostQualityProjection.Pending> pending) {
    public FileParseQualityView {
        candidate = new FileParseCandidateView(candidate.identity(),
                JsonValues.immutableJsonMap(candidate.candidate(), "quality candidate"), candidate.issues(), candidate.qualityScore());
        units = List.copyOf(units);
        pending = List.copyOf(pending);
    }

    public record Unit(String unitCode, List<Long> sourceArtifactIds, String selectedResultDigest) {
        public Unit { sourceArtifactIds = List.copyOf(sourceArtifactIds); }
    }
}
