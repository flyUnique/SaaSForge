package io.saasforge.payment.adapter.channel.manual;

import io.saasforge.payment.application.PaymentException;
import io.saasforge.payment.domain.PaymentAttemptStatus;
import io.saasforge.payment.domain.PaymentChannel;
import io.saasforge.payment.port.PaymentChannelCloseRequest;
import io.saasforge.payment.port.PaymentChannelPort;
import io.saasforge.payment.port.PaymentChannelQuery;
import io.saasforge.payment.port.PaymentChannelStartRequest;
import io.saasforge.payment.port.PaymentChannelStartResult;
import io.saasforge.payment.port.PaymentNotificationRequest;
import io.saasforge.payment.port.PaymentTransactionSnapshot;
import io.saasforge.payment.port.VerifiedPaymentNotification;

import java.util.Objects;

public class ManualTransferPaymentChannelAdapter implements PaymentChannelPort {

    private final ManualTransferInstructions instructions;

    public ManualTransferPaymentChannelAdapter(ManualTransferInstructions instructions) {
        this.instructions = Objects.requireNonNull(instructions, "instructions must not be null");
    }

    @Override
    public PaymentChannel channel() {
        return PaymentChannel.MANUAL_TRANSFER;
    }

    @Override
    public PaymentChannelStartResult start(PaymentChannelStartRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        return new PaymentChannelStartResult(PaymentAttemptStatus.WAITING_MANUAL_CONFIRMATION, instructions);
    }

    @Override
    public PaymentTransactionSnapshot query(PaymentChannelQuery request) {
        Objects.requireNonNull(request, "request must not be null");
        throw PaymentException.channelOperationUnsupported();
    }

    @Override
    public void close(PaymentChannelCloseRequest request) {
        Objects.requireNonNull(request, "request must not be null");
    }

    @Override
    public VerifiedPaymentNotification verifyAndParse(PaymentNotificationRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        throw PaymentException.channelOperationUnsupported();
    }
}
