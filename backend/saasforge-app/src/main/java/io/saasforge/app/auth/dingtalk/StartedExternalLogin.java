package io.saasforge.app.auth.dingtalk;
import java.net.URI;
import java.time.Instant;
public record StartedExternalLogin(URI scanUri, Instant expiresAt) { }
