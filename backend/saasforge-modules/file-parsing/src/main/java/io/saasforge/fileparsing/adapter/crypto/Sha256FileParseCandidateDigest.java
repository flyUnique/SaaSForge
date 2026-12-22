package io.saasforge.fileparsing.adapter.crypto;

import tools.jackson.databind.JsonNode;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.port.FileParseCandidateDigest;
import io.saasforge.fileparsing.port.FileParseCandidateDigestContext;

import java.util.Objects;

public final class Sha256FileParseCandidateDigest implements FileParseCandidateDigest {

    @Override
    public String digest(FileParseCandidateDigestContext context, JsonNode candidate) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(candidate, "candidate must not be null");
        return CanonicalJson.sha256Hex(candidate);
    }
}
