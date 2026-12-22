package io.saasforge.verification.port;

@FunctionalInterface
public interface VerificationCodeGenerator {

    String generate();
}
