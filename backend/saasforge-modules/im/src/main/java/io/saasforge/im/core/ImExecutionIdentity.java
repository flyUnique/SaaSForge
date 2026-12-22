package io.saasforge.im.core;


public record ImExecutionIdentity(String reference, ImScope scope, Long principalId, Long sessionId) {
    public ImExecutionIdentity {
        ImRules.text(reference, 512); ImRules.id(principalId); ImRules.id(sessionId);
        java.util.Objects.requireNonNull(scope);
    }
    public void matches(ImActor actor) {
        ImRules.require(scope.equals(actor.scope()) && principalId.equals(actor.principalId())
                && sessionId.equals(actor.sessionId()), "IM_IDENTITY_MISMATCH");
    }
}
