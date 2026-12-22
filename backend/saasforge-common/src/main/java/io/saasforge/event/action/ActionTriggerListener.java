package io.saasforge.event.action;

public interface ActionTriggerListener {

    String WILDCARD_ACTION_CODE = "*";

    String listenerName();

    String actionCode();

    void onAction(ActionTriggerEnvelope envelope);

    default boolean supports(String candidateActionCode) {
        return WILDCARD_ACTION_CODE.equals(actionCode())
                || actionCode().equals(candidateActionCode);
    }
}
