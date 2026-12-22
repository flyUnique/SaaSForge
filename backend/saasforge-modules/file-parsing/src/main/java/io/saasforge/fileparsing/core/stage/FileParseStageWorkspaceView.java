package io.saasforge.fileparsing.core.stage;

import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpoint;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import io.saasforge.fileparsing.core.workspace.FileParseIssue;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;

import java.util.List;
import java.util.Optional;

/**
 * Immutable, request-scoped facts available to a stage processor.
 */
public interface FileParseStageWorkspaceView {

    FileParseRequestSnapshot request();

    List<FileParseInputItem> inputItems();

    List<FileParseArtifact> artifacts();

    /** Resolve an original group association to the verified actual recognition input. */
    default Long inputArtifactId(Long originalArtifactId) { return originalArtifactId; }

    /** Request-scoped immutable provenance only; these artifacts are not implicit unit inputs. */
    default List<FileParseArtifact> sourceEvidenceArtifacts() { return artifacts(); }

    List<FileParseGroup> groups();

    List<FileParseGroupItem> groupItems();

    List<FileParseCandidateItem> candidateItems();

    List<FileParseIssue> issues();

    Optional<FileParseCheckpoint> openCheckpoint();
}
