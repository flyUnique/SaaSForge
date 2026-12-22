package io.saasforge.fileparsing.port;

import tools.jackson.databind.JsonNode;

public interface FileParseCandidateDigest {

    String digest(FileParseCandidateDigestContext context, JsonNode candidate);
}
