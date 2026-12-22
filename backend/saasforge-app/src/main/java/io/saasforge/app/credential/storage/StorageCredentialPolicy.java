package io.saasforge.app.credential.storage;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.file.domain.StorageWriteObligation.Target;

import java.net.URI;
import java.util.List;

public final class StorageCredentialPolicy {
    public static final String TYPE = "FILE_STORAGE_TARGET";
    public static final String OBJECTS = "FILE_STORAGE_OBJECTS";
    // Bucket bootstrap is a separate PLATFORM purpose, deliberately not authorized by this App-only bridge.
    static final String BOOTSTRAP = "FILE_STORAGE_BUCKET_BOOTSTRAP";

    public static CredentialConsumerRef consumer(Target target) { return new CredentialConsumerRef(TYPE, target.revisionId()); }
    public static CredentialAuthenticationScheme scheme(Target target) {
        return "MINIO".equals(target.provider()) ? CredentialAuthenticationScheme.AWS_SIGV4
                : CredentialAuthenticationScheme.TENCENT_ACCESS_KEY;
    }
    public static CredentialConsumerPolicy policy(Target target) {
        return policy(target, false);
    }
    /** The offline owner separately verifies that the predecessor's original localhost resolves only to loopback. */
    public static CredentialConsumerPolicy legacyPolicy(Target target) {
        return policy(target, true);
    }
    private static CredentialConsumerPolicy policy(Target target, boolean legacyLocalhost) {
        URI endpoint = URI.create(target.endpoint());
        CredentialTarget destination;
        if ("COS".equals(target.provider())) {
            destination = CredentialTarget.nativeProvider(scheme(target), "COS", "5.6.271", List.of(endpoint));
        } else if ("https".equals(endpoint.getScheme())) {
            destination = CredentialTarget.https(endpoint);
        } else if ("127.0.0.1".equals(endpoint.getHost()) || "[::1]".equals(endpoint.getHost())
                || legacyLocalhost && "localhost".equalsIgnoreCase(endpoint.getHost())) {
            destination = new CredentialTarget(CredentialTarget.Kind.LOOPBACK_HTTP, Sha256Digests.framed(target.endpoint()));
        } else throw StorageExecutionAuthority.denied();
        return new CredentialConsumerPolicy(destination, target.revisionId(), Sha256Digests.framed(
                "file-storage-native-v1", target.revisionId().toString(), target.provider(), target.bucket(),
                target.endpoint(), target.region(), target.boundedReadRegion() == null ? "NO_BOUNDED_READ_REGION" : target.boundedReadRegion(),
                "MINIO".equals(target.provider()) ? "9.0.3" : "5.6.271", "NO_REDIRECT_NO_REPLAY"));
    }
    private StorageCredentialPolicy() { }
}
