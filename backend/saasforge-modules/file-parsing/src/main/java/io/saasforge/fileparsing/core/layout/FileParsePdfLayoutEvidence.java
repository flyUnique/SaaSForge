package io.saasforge.fileparsing.core.layout;

import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;

/** Producer identity for restricted, per-page PDF layout output. */
public final class FileParsePdfLayoutEvidence {
    public static final String SCHEMA = "pdf-native-layout-v1";

    private FileParsePdfLayoutEvidence() {
    }

    public static String executionRef(long receiptId) {
        return "file-parse-stage:pdf-layout:" + receiptId;
    }

    public static boolean isReadable(FileParseArtifact artifact) {
        return artifact.artifactRole() == FileParseArtifactRole.EVIDENCE && artifact.restricted()
                && "application/json".equals(artifact.contentType()) && artifact.pageIndex() != null
                && "SYSTEM".equals(artifact.producedByType()) && artifact.producedById() == null
                && artifact.stageReceiptId() != null && executionRef(artifact.stageReceiptId()).equals(artifact.producedByRef())
                && SCHEMA.equals(artifact.safeSummary().get("schema"));
    }
}
