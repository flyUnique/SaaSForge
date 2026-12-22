package io.saasforge.app.auth.external;

import java.net.URI;
import java.time.Instant;

public record ExternalLoginStart(URI authorizationUri, Instant expiresAt) {
}
