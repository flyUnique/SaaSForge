package io.saasforge.verification.port;

@FunctionalInterface
public interface VerificationCodeHasher {

    String hash(String value);
}
