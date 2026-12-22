package io.saasforge.externalautomation.port;

/** Encodes plain lease bindings and authenticated encrypted credential material for the function. */
public interface ExternalAutomationCredentialLeaseCodec {
    String encode(ExternalAutomationCredentialLease lease);
}
