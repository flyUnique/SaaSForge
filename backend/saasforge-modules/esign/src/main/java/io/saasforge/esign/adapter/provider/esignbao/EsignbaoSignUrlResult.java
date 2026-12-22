package io.saasforge.esign.adapter.provider.esignbao;

import java.net.URI;
import java.time.Instant;
import java.util.Objects;

public record EsignbaoSignUrlResult(URI signUrl, Instant expiresAt) {
    public EsignbaoSignUrlResult {
        Objects.requireNonNull(signUrl, "signUrl must not be null");
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        if (!signUrl.isAbsolute()) {
            throw new IllegalArgumentException("signUrl must be absolute");
        }
    }
}
