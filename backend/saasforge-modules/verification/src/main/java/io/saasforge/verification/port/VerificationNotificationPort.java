package io.saasforge.verification.port;

@FunctionalInterface
public interface VerificationNotificationPort {

    boolean send(SendVerificationCodeCommand command);
}
