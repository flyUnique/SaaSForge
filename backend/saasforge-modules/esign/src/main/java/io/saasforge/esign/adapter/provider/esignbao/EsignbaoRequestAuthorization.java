package io.saasforge.esign.adapter.provider.esignbao;

import java.net.URI;
import java.time.Instant;

/** Owned, single-request authorization for e签宝 OpenAPI. Presigned transfers use their original authorization. */
@FunctionalInterface
public interface EsignbaoRequestAuthorization {

    Lease open(URI target, String providerAppId, String method, String signedPath, byte[] body);

    enum Observation { CONFIRMED, REJECTED }

    interface Lease extends AutoCloseable {
        String signature();
        Instant expiresAt();
        void admit();
        default void observed(Observation observation, String providerResourceId) { }
        default void observed(Observation observation, String providerResourceId, URI sensitiveReceipt, Instant expiresAt) {
            observed(observation, providerResourceId);
        }
        @Override
        void close();
    }
}
