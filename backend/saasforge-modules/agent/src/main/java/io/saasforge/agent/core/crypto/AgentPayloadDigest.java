package io.saasforge.agent.core.crypto;

import io.saasforge.agent.core.support.AgentContracts;

public record AgentPayloadDigest(String digest) {

    public AgentPayloadDigest {
        digest = AgentContracts.requireLowercaseHex64(digest, "digest");
    }
}
