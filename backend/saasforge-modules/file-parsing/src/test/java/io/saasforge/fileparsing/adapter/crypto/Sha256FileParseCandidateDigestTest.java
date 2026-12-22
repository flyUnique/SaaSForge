package io.saasforge.fileparsing.adapter.crypto;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.port.FileParseCandidateDigestContext;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class Sha256FileParseCandidateDigestTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    @Test
    void digestIsStableForCanonicalJsonAndNotBoundToContext() {
        Sha256FileParseCandidateDigest digest = new Sha256FileParseCandidateDigest();
        JsonNode first = OBJECT_MAPPER.createObjectNode()
                .put("fullName", "Ada Chan")
                .put("passportNo", "P123456");
        JsonNode reordered = OBJECT_MAPPER.createObjectNode()
                .put("passportNo", "P123456")
                .put("fullName", "Ada Chan");

        String firstDigest = digest.digest(candidateContext(), first);
        String reorderedDigest = digest.digest(candidateContext(), reordered);

        assertThat(firstDigest).isEqualTo("a82e579c5f579fdf17ef0fc47259bfdb39f7e88c681e177d7f9ac11a9483ea69");
        assertThat(firstDigest).isEqualTo(reorderedDigest);
        assertThat(digest.digest(candidateContext(8L, 2L, 302L, 202L, "v2"), first))
                .isEqualTo(firstDigest);
    }

    @Test
    void digestChangesWhenCandidateContentChanges() {
        Sha256FileParseCandidateDigest digest = new Sha256FileParseCandidateDigest();
        JsonNode first = OBJECT_MAPPER.createObjectNode().put("decision", "PASS");
        JsonNode changed = OBJECT_MAPPER.createObjectNode().put("decision", "FAIL");

        assertThat(digest.digest(candidateContext(), first))
                .isEqualTo("a418176f6bb49a979b777b19f815a3b11badf87c769bbfbeb14d225ab17f6c4f");
        assertThat(digest.digest(candidateContext(), changed))
                .isEqualTo("f40754daf368a3f30c1e7704a0018a46fab39b0f4875e79ffbda07c520f80380");
        assertThat(digest.digest(candidateContext(), changed))
                .isNotEqualTo(digest.digest(candidateContext(), first));
    }

    private static FileParseCandidateDigestContext candidateContext() {
        return candidateContext(7L, 1L, 301L, 201L, "v1");
    }

    private static FileParseCandidateDigestContext candidateContext(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Long profileVersionId,
            String schemaVersion
    ) {
        return new FileParseCandidateDigestContext(
                tenantId,
                sourceAppId,
                requestId,
                profileVersionId,
                schemaVersion
        );
    }
}
