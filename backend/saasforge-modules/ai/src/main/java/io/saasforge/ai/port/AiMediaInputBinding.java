package io.saasforge.ai.port;

/** Internal server contract only; positions refer to the original governed command messages. */
public record AiMediaInputBinding(int messageIndex, int partIndex, Long mediaId) {
    public AiMediaInputBinding {
        if (messageIndex < 0 || partIndex < 0 || mediaId == null || mediaId < 1) throw new IllegalArgumentException("invalid media binding");
    }
}
