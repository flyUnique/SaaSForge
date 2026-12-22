package io.saasforge.fileparsing.core.stage;

import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import java.util.List;
import java.util.Objects;

/** Current formal execution of the original group effect. Attempts do not change the accepted group identity. */
public record FormalFileParseAiSource(FileParseStorageProof execution, Long groupId, Long profileVersionId, List<Page> pages,
                                      String inputIdentity, String outputSchemaDigest) {
    public static final String JOB_PAYLOAD_KEY = "formalAiOutputContractVersion";
    public static final int VERSION = 1;
    public static final int MAX_PAGES = 1024;
    public static final String INVOCATION_PREFIX = "file-parse-formal-ai:v1:";
    public static final String BIZ_TYPE = "FILE_PARSE_REQUEST";

    public FormalFileParseAiSource {
        Objects.requireNonNull(execution);
        pages = List.copyOf(pages);
        if (execution.stage() == null || groupId == null || groupId < 1 || profileVersionId == null || profileVersionId < 1
                || pages.isEmpty() || pages.size() > MAX_PAGES
                || pages.stream().map(Page::id).distinct().count() != pages.size()
                || inputIdentity == null || !inputIdentity.matches("[a-f0-9]{64}")
                || outputSchemaDigest == null || !outputSchemaDigest.matches("[a-f0-9]{64}")) {
            throw new IllegalArgumentException("Exact formal AI group input required");
        }
    }

    public String invocationKey() { return INVOCATION_PREFIX + groupId; }

    public String businessId() { return execution.requestId().toString(); }

    public JsonNode acceptedSnapshot() {
        var value = JsonNodeFactory.instance.objectNode().put("kind", "FILE_PARSE_FORMAL_AI_V1")
                .put("jobId", execution.jobId().toString()).put("groupId", groupId.toString())
                .put("profileVersionId", profileVersionId.toString())
                .put("inputIdentity", inputIdentity).put("outputSchemaDigest", outputSchemaDigest);
        var inputs = value.putArray("pages");
        pages.forEach(page -> inputs.addObject().put("id", page.id().toString()).put("sha256", page.sha256()));
        return value;
    }

    public record Page(Long id, String sha256) {
        public Page {
            if (id == null || id < 1 || sha256 == null || !sha256.matches("[a-f0-9]{64}"))
                throw new IllegalArgumentException("Exact AI page required");
        }

        public static Page of(FileParseArtifact artifact) {
            if (artifact.artifactRole() != FileParseArtifactRole.PREPROCESS_PAGE)
                throw new IllegalArgumentException("AI source must be a preprocess page");
            return new Page(artifact.artifactId(), artifact.checksumSha256());
        }
    }
}
