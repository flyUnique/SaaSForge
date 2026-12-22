package io.saasforge.iam.application;

public record IamOtpLoginCandidate(
        Long userId,
        IamOtpLoginChannel channel,
        String recipientAddress
) {
}
