package io.saasforge.fileparsing.core.debug;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.quality.QualityJsonBounds;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.Objects;

/** An exact publication or an author's immutable draft content, never a fabricated publication. */
public record FileParseDebugTarget(Kind kind, Long profileId, Long versionId, long rowVersion, Long authorId,
        String originalContentHash, FileParseProfileDefinition definition) {
    public enum Kind { PUBLISHED, DRAFT_SNAPSHOT }

    public FileParseDebugTarget {
        Objects.requireNonNull(kind);
        Objects.requireNonNull(definition);
        FileParseDebugRecords.digest(originalContentHash);
        if (profileId == null || profileId < 1 || versionId == null || versionId < 1 || rowVersion < 0
                || definition.appId() < 1 || (kind == Kind.PUBLISHED && authorId != null)
                || (kind == Kind.DRAFT_SNAPSHOT && (authorId == null || authorId < 1))) {
            throw new IllegalArgumentException("FILE_PARSE_DEBUG_TARGET_IDENTITY_INVALID");
        }
        QualityJsonBounds.requireBounded(definition.toSnapshotJson(new JsonMapper()), 64, 100_000,
                (int) FileParseDebugRecords.MAXIMUM_OUTPUT_BYTES);
    }

    public Long appId() { return definition.appId(); }
    public String businessHandlerCode() { return definition.businessHandlerCode(); }

    /** Sort only sets; stage/rule/input order is part of the identity. */
    public JsonNode canonicalSnapshot() {
        var mapper = new JsonMapper();
        var value = mapper.valueToTree(this);
        var input = (tools.jackson.databind.node.ObjectNode) value.path("definition").path("inputPolicy");
        input.set("allowedContentTypes", mapper.valueToTree(definition.inputPolicy().allowedContentTypes().stream().sorted().toList()));
        return value;
    }

    public String digest() { return CanonicalJson.sha256Hex(canonicalSnapshot()); }
}
