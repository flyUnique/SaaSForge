package io.saasforge.verification.port;

@FunctionalInterface
public interface VerificationEmailNormalizer {

    String normalize(String value);
}
