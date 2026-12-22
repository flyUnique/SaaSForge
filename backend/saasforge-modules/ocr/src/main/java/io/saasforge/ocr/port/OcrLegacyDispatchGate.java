package io.saasforge.ocr.port;

import io.saasforge.credential.core.model.CredentialMaterial.CloudVendor;

/** Holds legacy dispatch authority from before signing until the supplier call has ended. */
@FunctionalInterface
public interface OcrLegacyDispatchGate {
    Lease acquire(CloudVendor vendor);

    interface Lease extends AutoCloseable {
        @Override void close();
    }

    static OcrLegacyDispatchGate unrestricted() {
        return vendor -> () -> { };
    }
}
