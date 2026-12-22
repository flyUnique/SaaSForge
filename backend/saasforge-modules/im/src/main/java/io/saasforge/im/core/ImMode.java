package io.saasforge.im.core;


public enum ImMode {
    BOT, WAIT_HUMAN, HUMAN;
    public ImMode transition(ImMode next) {
        ImRules.require((this == BOT && next == WAIT_HUMAN) || (this == WAIT_HUMAN && next == HUMAN)
                || (this == HUMAN && next == BOT), "IM_INVALID_MODE_TRANSITION");
        return next;
    }
}
