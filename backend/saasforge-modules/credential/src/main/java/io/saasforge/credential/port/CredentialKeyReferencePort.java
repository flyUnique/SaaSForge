package io.saasforge.credential.port;

/** Counts other capability-owned envelopes under the platform key retirement write lease. */
@FunctionalInterface
public interface CredentialKeyReferencePort {
    long countForKey(String keyVersion);
}
