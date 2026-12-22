package io.saasforge.verification.port;

@FunctionalInterface
public interface VerificationEmailMasker {

    String mask(String emailAddress);
}
