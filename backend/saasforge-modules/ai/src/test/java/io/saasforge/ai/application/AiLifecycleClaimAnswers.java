package io.saasforge.ai.application;

import org.mockito.stubbing.Answer;

/** Supplies a lifecycle decision with the accepted request in isolated runtime unit tests. */
final class AiLifecycleClaimAnswers {
    private AiLifecycleClaimAnswers() { }
    static Answer<AiInvocationRequestClaim> snapshotClaim(AiInvocationClaimResult result) {
        return call -> new AiInvocationRequestClaim(result,
                call.getArgument(0, AiInvocationLifecycleCommands.CreateOrClaim.class).requestPayload());
    }
}
