package io.saasforge.metadatarelease.core.routing;

import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.routing.RouteModels.Binding;
import io.saasforge.metadatarelease.core.routing.RouteModels.Mode;
import io.saasforge.metadatarelease.core.routing.RouteModels.VersionReference;

import java.util.List;
import java.util.Objects;

/** The immutable accepting actor and execution scope are part of a request fingerprint, not authorization. */
public final class RouteRequestFingerprint {
    private static final PortableArtifactJson JSON = new PortableArtifactJson();

    private RouteRequestFingerprint() {
    }

    public static String of(MetadataIdentity identity, Long sourceAppId, Long tenantId,
                            String requestedByType, Long requestedBy, String environment,
                            Mode mode, VersionReference requestedReference, String requestDigest) {
        RouteChecks.digest(requestDigest);
        return JSON.digestValue(List.of(identity, sourceAppId.toString(), tenantId.toString(), requestedByType,
                requestedBy.toString(), environment, mode.name(), requestedReference == null ? "" : requestedReference,
                requestDigest));
    }

    public static boolean matchesFixedRequest(Binding binding, String requestDigest) {
        Objects.requireNonNull(binding, "binding");
        return binding.decision().mode() == Mode.FIXED && Objects.equals(binding.requestFingerprint(),
                of(binding.decision().identity(), binding.sourceAppId(), binding.tenantId(), binding.requestedByType(),
                        binding.requestedBy(), binding.environmentCode(), Mode.FIXED,
                        binding.decision().version().reference(), requestDigest));
    }
}
