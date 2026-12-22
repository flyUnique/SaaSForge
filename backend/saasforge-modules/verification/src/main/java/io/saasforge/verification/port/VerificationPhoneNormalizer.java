package io.saasforge.verification.port;

@FunctionalInterface
public interface VerificationPhoneNormalizer {

    String normalize(String phoneNumber);
}
