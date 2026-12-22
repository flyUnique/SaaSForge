package io.saasforge.ai.application;

import java.util.List;

public record AiInvocationDebugView(
        AiInvocationView invocation,
        String contextSnapshotPayload,
        List<AiInvocationAttemptView> attempts
) {
    public AiInvocationDebugView {
        attempts = List.copyOf(attempts);
    }
}
