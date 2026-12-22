package io.saasforge.fileparsing.core.quality;

import io.saasforge.fileparsing.core.transform.FileParseProjectionInput;
import java.util.List;

/** Read only: independently qualify the actual initial NORMALIZE receipt/proof and return its retained root values.
 * It never runs NORMALIZE, creates an execution identity or permits a repair selection to reuse initial authority. */
@FunctionalInterface
public interface FileParseInitialNormalizationProjection {
    List<FileParseProjectionInput.Candidate> verify(FileParseQualityFlowProjection.Input input,String sourceView);
}
