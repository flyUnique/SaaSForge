package io.saasforge.payment.adapter.channel.manual;

import io.saasforge.payment.port.PaymentChannelLaunch;

public record ManualTransferInstructions(String transferInstructions) implements PaymentChannelLaunch {

    public ManualTransferInstructions {
        if (transferInstructions == null || transferInstructions.isBlank()) {
            throw new IllegalArgumentException("transferInstructions must not be blank");
        }
    }

    @Override
    public String toString() {
        return "ManualTransferInstructions[transferInstructions=<redacted>]";
    }
}
